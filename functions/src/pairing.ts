import { randomBytes } from 'node:crypto';
import { getAuth } from 'firebase-admin/auth';
import { FieldValue, getFirestore, Timestamp } from 'firebase-admin/firestore';
import { HttpsError, onCall } from 'firebase-functions/v2/https';
import { requireVerifiedUser } from './auth.js';
import { hash, newSecret, newTypedCode, tidyTypedCode } from './codes.js';
import { endSessions } from './live.js';
import { deviceName } from './names.js';

/** Most active camera and vibration phones per household. */
export const PHONE_LIMIT = 5;
const CODE_SECONDS = 300;
/** A phone that lost the reply may ask again for this long. */
const RETRY_SECONDS = 300;
const WRONG_TRIES = 10;
const WRONG_WINDOW_SECONDS = 600;

export const deviceUid = (deviceId: string) => `device_${deviceId}`;

/** The household's ID, if the caller is its owner. */
async function ownedHousehold(uid: string): Promise<string> {
  const db = getFirestore();
  const id = (await db.doc(`users/${uid}`).get()).get('householdId');
  const household = id ? await db.doc(`households/${id}`).get() : null;
  if (!household?.exists || household.get('ownerId') !== uid || household.get('deleting')) {
    throw new HttpsError('permission-denied', 'Only the owner of a household can do this.');
  }
  return id;
}

export const createPairingCode = onCall(async (request) => {
  const householdId = await ownedHousehold(requireVerifiedUser(request.auth));
  const secret = newSecret();
  const code = newTypedCode();
  // One document per household, so making a code cancels the one before.
  await getFirestore()
    .doc(`pairingCodes/${householdId}`)
    .set({
      version: 1,
      householdId,
      secretHash: hash(secret),
      codeHash: hash(code),
      expiresAt: Timestamp.fromMillis(Date.now() + CODE_SECONDS * 1000),
      usedAt: null,
    });
  // A duration, not a time: the phone's clock may be wrong.
  return { secret, code, expiresInSeconds: CODE_SECONDS };
});

/**
 * Swaps a pairing code for a sign-in token that identifies one phone. No sign-in is needed:
 * holding an unexpired code is the permission.
 */
export const redeemPairingCode = onCall(async (request) => {
  const { secret, code, installationId, role } = request.data ?? {};
  const byQr = typeof secret === 'string';
  const value = byQr ? secret : typeof code === 'string' ? tidyTypedCode(code) : '';
  if (!value || typeof installationId !== 'string' || !/^[a-zA-Z0-9-]{16,64}$/.test(installationId)) {
    throw new HttpsError('invalid-argument', 'That code is not valid.');
  }
  if (role !== 'camera' && role !== 'vibration') throw new HttpsError('invalid-argument', 'Choose a job.');
  const name = deviceName(request.data?.name);

  const db = getFirestore();
  const attempts = db.doc(`pairingAttempts/${hash(request.rawRequest.ip ?? 'unknown')}`);
  const recent = await attempts.get();
  const windowOpen = recent.exists && Date.now() - recent.get('since').toMillis() < WRONG_WINDOW_SECONDS * 1000;
  if (windowOpen && recent.get('count') >= WRONG_TRIES) {
    throw new HttpsError('resource-exhausted', 'Too many wrong codes. Wait 10 minutes.');
  }

  const joined = await db.runTransaction(async (tx) => {
    const found = await tx.get(
      db.collection('pairingCodes').where(byQr ? 'secretHash' : 'codeHash', '==', hash(value)).limit(1),
    );
    const pairing = found.docs[0];
    if (!pairing) return null;

    const householdId: string = pairing.get('householdId');
    const household = db.doc(`households/${householdId}`);
    const installation = hash(installationId);
    const usedAt: Timestamp | null = pairing.get('usedAt');
    if (usedAt) {
      // The same phone asking again after a lost reply gets the same device.
      const again = pairing.get('installationHash') === installation && Date.now() - usedAt.toMillis() < RETRY_SECONDS * 1000;
      if (!again) throw new HttpsError('failed-precondition', 'That code has already been used.');
      const device = await tx.get(household.collection('devices').doc(pairing.get('deviceId')));
      if (!device.get('active')) throw new HttpsError('failed-precondition', 'That code has already been used.');
      return { householdId, deviceId: device.id };
    }
    if (pairing.get('expiresAt').toMillis() < Date.now()) {
      throw new HttpsError('failed-precondition', 'That code has expired. Make a new one.');
    }
    if ((await tx.get(household)).get('deleting') !== false) return null;

    const active = await tx.get(household.collection('devices').where('active', '==', true));
    if (active.size >= PHONE_LIMIT) {
      throw new HttpsError('resource-exhausted', `This household already has ${PHONE_LIMIT} phones.`);
    }

    const device = household.collection('devices').doc(`dev_${randomBytes(12).toString('hex')}`);
    tx.create(device, {
      version: 1,
      deviceId: device.id,
      householdId,
      name,
      role,
      active: true,
      status: 'online',
      lastSeenAt: FieldValue.serverTimestamp(),
    });
    // Writing to the code and the household makes two phones racing for a place take turns.
    tx.update(pairing.ref, { usedAt: Timestamp.now(), deviceId: device.id, installationHash: installation });
    tx.update(household, { lastPairedAt: FieldValue.serverTimestamp() });
    return { householdId, deviceId: device.id };
  });

  if (!joined) {
    await attempts.set(
      windowOpen ? { count: FieldValue.increment(1) } : { count: 1, since: Timestamp.now() },
      { merge: true },
    );
    throw new HttpsError('not-found', 'That code is not valid.');
  }

  const token = await getAuth().createCustomToken(deviceUid(joined.deviceId), joined);
  return { ...joined, token };
});

/** Ends a phone's access. The rules check `active`, so tokens it already holds stop working at once. */
export const removeDevice = onCall(async (request) => {
  const householdId = await ownedHousehold(requireVerifiedUser(request.auth));
  const deviceId = request.data?.deviceId;
  if (typeof deviceId !== 'string' || !/^dev_[a-z0-9]+$/.test(deviceId)) {
    throw new HttpsError('invalid-argument', 'Unknown phone.');
  }
  const device = getFirestore().doc(`households/${householdId}/devices/${deviceId}`);
  if (!(await device.get()).exists) throw new HttpsError('not-found', 'Unknown phone.');
  await device.update({ active: false, status: 'offline' });
  // The other phones stop recognising its certificate.
  await getFirestore().doc(`households/${householdId}/peers/${deviceId}`).delete();
  await endSessions(householdId, deviceId);
  await endSignIn(deviceId);
  return { removed: true };
});

/** Stops a phone signing in again or refreshing its token. */
export async function endSignIn(deviceId: string) {
  try {
    await getAuth().updateUser(deviceUid(deviceId), { disabled: true });
    await getAuth().revokeRefreshTokens(deviceUid(deviceId));
  } catch (error) {
    // A phone that never finished signing in has no account yet.
    if ((error as { code?: string }).code !== 'auth/user-not-found') throw error;
  }
}

/** Removes a phone's account altogether, when its household is deleted. */
export async function deleteSignIn(deviceId: string) {
  try {
    await getAuth().deleteUser(deviceUid(deviceId));
  } catch (error) {
    if ((error as { code?: string }).code !== 'auth/user-not-found') throw error;
  }
}
