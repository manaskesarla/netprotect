import { randomBytes } from 'node:crypto';
import { FieldValue, getFirestore } from 'firebase-admin/firestore';
import { getStorage } from 'firebase-admin/storage';
import { HttpsError, onCall } from 'firebase-functions/v2/https';
import { requireRecentSignIn, requireVerifiedUser } from './auth.js';
import { householdName } from './names.js';
import { deleteSignIn } from './pairing.js';
import { withRetry } from './retry.js';

/**
 * Creates the caller's household. Calling it again returns the same one, so a double tap
 * or a retry after a lost connection can't create a second household.
 */
export const createHousehold = onCall(async (request) => {
  const uid = requireVerifiedUser(request.auth);
  const name = householdName(request.data?.name);
  const db = getFirestore();
  const user = db.doc(`users/${uid}`);

  return db.runTransaction(async (tx) => {
    const existing = (await tx.get(user)).get('householdId');
    if (existing) return { householdId: existing as string };

    const household = db.doc(`households/home_${randomBytes(12).toString('hex')}`);
    tx.create(household, { version: 1, name, ownerId: uid, createdAt: FieldValue.serverTimestamp(), deleting: false });
    tx.create(household.collection('members').doc(uid), {
      version: 1,
      role: 'owner',
      joinedAt: FieldValue.serverTimestamp(),
    });
    tx.set(user, { version: 1, householdId: household.id });
    return { householdId: household.id };
  });
});

/**
 * Deletes the caller's household and everything in it. All household data must live under
 * households/{id}/ in the database and in storage, so that this finds it.
 *
 * Safe to retry: access is blocked first, and the household record is removed last.
 */
export const deleteHousehold = onCall({ timeoutSeconds: 540 }, async (request) => {
  const uid = requireRecentSignIn(request.auth);
  const db = getFirestore();
  const user = db.doc(`users/${uid}`);
  const householdId = (await user.get()).get('householdId');
  if (!householdId) return { deleted: true };

  const household = db.doc(`households/${householdId}`);
  const snapshot = await household.get();
  if (snapshot.exists) {
    if (snapshot.get('ownerId') !== uid) throw new HttpsError('permission-denied', 'Only the owner can delete it.');
    if (request.data?.name !== snapshot.get('name')) {
      throw new HttpsError('invalid-argument', 'The name does not match.');
    }
    // Each part is safe to repeat, so a passing database error doesn't leave the job half done.
    await withRetry(async () => {
      await household.update({ deleting: true });

      // Stops a camera uploading a clip while the files are being removed.
      const cameras = (await household.collection('devices').get()).docs;
      await Promise.all(cameras.map((device) => device.ref.update({ active: false })));
      await getStorage().bucket().deleteFiles({ prefix: `households/${householdId}/` });
      await db.doc(`pairingCodes/${householdId}`).delete();
      for (const device of (await household.collection('devices').get()).docs) await deleteSignIn(device.id);
      for (const collection of await household.listCollections()) {
        if (collection.id !== 'members') await db.recursiveDelete(collection);
      }
      for (const member of (await household.collection('members').get()).docs) {
        // With everything under it, such as where to send notifications.
        await db.recursiveDelete(db.doc(`users/${member.id}`));
        await member.ref.delete();
      }
      await household.delete();
    });
  }
  await withRetry(() => db.recursiveDelete(user));
  return { deleted: true };
});
