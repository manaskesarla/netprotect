import { getFirestore, Timestamp, type DocumentData } from 'firebase-admin/firestore';
import { logger } from 'firebase-functions/v2';
import { HttpsError, onCall } from 'firebase-functions/v2/https';
import { onSchedule } from 'firebase-functions/v2/scheduler';
import { requireUser } from './auth.js';
import { inUse, unavailable, UNUSED_SESSION_MS, VIEWERS_PER_CAMERA } from './liveRules.js';
import { relayServers } from './relay.js';

const usage = (session: DocumentData) => ({
  state: session.state as string,
  expiresAtMs: session.expiresAt.toMillis() as number,
  seenMs: session.seenAt?.toMillis() as number | undefined,
});

/** The caller's household, if they are a member of one that is open. */
async function memberHousehold(uid: string): Promise<string> {
  const db = getFirestore();
  const id = (await db.doc(`users/${uid}`).get()).get('householdId');
  if (id) {
    const [household, member] = await db.getAll(db.doc(`households/${id}`), db.doc(`households/${id}/members/${uid}`));
    if (member!.exists && household!.get('deleting') === false) return id;
  }
  throw new HttpsError('permission-denied', 'Only a member of the household can watch.');
}

/** A household member asks to watch one camera. The camera phone does the rest. */
export const requestLiveView = onCall(async (request) => {
  const uid = requireUser(request.auth);
  const { deviceId, quality, kind = 'live' } = request.data ?? {};
  if (kind !== 'live' && kind !== 'recordings' && kind !== 'positions') throw new HttpsError('invalid-argument', 'Unknown request.');
  if (typeof deviceId !== 'string' || !/^dev_[a-z0-9_]+$/.test(deviceId)) {
    throw new HttpsError('invalid-argument', 'Unknown phone.');
  }
  if (quality !== 'grid' && quality !== 'single') throw new HttpsError('invalid-argument', 'Unknown quality.');
  const householdId = await memberHousehold(uid);

  const db = getFirestore();
  const household = db.doc(`households/${householdId}`);
  const sessions = household.collection('sessions');
  const session = sessions.doc();
  await db.runTransaction(async (tx) => {
    const device = await tx.get(household.collection('devices').doc(deviceId));
    if (!device.get('active') || device.get('role') !== 'camera') throw new HttpsError('not-found', 'Unknown camera.');
    const now = Date.now();
    const why = unavailable(
      { status: device.get('status'), health: device.get('health'), lastSeenMs: device.get('lastSeenAt')?.toMillis() },
      now,
    );
    if (why) throw new HttpsError('failed-precondition', why);

    const others = (await tx.get(sessions.where('deviceId', '==', deviceId))).docs.filter((found) =>
      inUse(usage(found.data()), now),
    );
    // Asking again replaces the caller's own earlier session, such as after a lost connection.
    const mine = others.filter((found) => found.get('viewerId') === uid);
    if (others.length - mine.length >= VIEWERS_PER_CAMERA) {
      throw new HttpsError('resource-exhausted', 'Two people are already watching this camera.');
    }
    mine.forEach((found) => tx.update(found.ref, { state: 'ended' }));
    tx.create(session, {
      version: 1,
      sessionId: session.id,
      householdId,
      deviceId,
      viewerId: uid,
      quality,
      kind,
      state: 'requested',
      createdAt: Timestamp.fromMillis(now),
      expiresAt: Timestamp.fromMillis(now + UNUSED_SESSION_MS),
      cameraCandidates: [],
      viewerCandidates: [],
    });
  });
  logger.info('Live view requested', { sessionId: session.id });
  return { sessionId: session.id };
});

/** Temporary relay passwords, for the two ends of one session only. */
export const relayAccess = onCall(async (request) => {
  const uid = requireUser(request.auth);
  const { sessionId } = request.data ?? {};
  if (typeof sessionId !== 'string' || !/^[A-Za-z0-9]{1,40}$/.test(sessionId)) {
    throw new HttpsError('invalid-argument', 'Unknown session.');
  }
  const token = request.auth!.token;
  const isDevice = uid === `device_${token.deviceId}`;
  const householdId = isDevice ? (token.householdId as string) : await memberHousehold(uid);

  const db = getFirestore();
  const session = await db.doc(`households/${householdId}/sessions/${sessionId}`).get();
  let allowed = session.exists && inUse(usage(session.data()!), Date.now());
  if (allowed && isDevice) {
    const device = await db.doc(`households/${householdId}/devices/${token.deviceId}`).get();
    allowed = device.get('active') === true && session.get('deviceId') === token.deviceId;
  } else if (allowed) {
    allowed = session.get('viewerId') === uid;
  }
  if (!allowed) throw new HttpsError('permission-denied', 'You are not part of this session.');
  try {
    return { iceServers: await relayServers(sessionId) };
  } catch (error) {
    // A direct connection may still work. The message never includes a password.
    logger.error('No relay password', { sessionId, error: String(error) });
    return { iceServers: [] };
  }
});

/** Ends every session of a phone that is being removed. */
export async function endSessions(householdId: string, deviceId: string) {
  const found = await getFirestore().collection(`households/${householdId}/sessions`).where('deviceId', '==', deviceId).get();
  await Promise.all(found.docs.map((session) => session.ref.update({ state: 'ended' })));
}

/** Deletes old session records. */
export const cleanSessions = onSchedule('every 5 minutes', async () => {
  const before = Date.now() - 10 * 60_000;
  const old = await getFirestore().collectionGroup('sessions').where('expiresAt', '<', Timestamp.fromMillis(before)).get();
  const unused = old.docs.filter((found) => (found.get('seenAt')?.toMillis() ?? 0) < before);
  await Promise.all(unused.map((found) => found.ref.delete()));
});
