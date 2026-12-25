import { FieldValue, getFirestore, Timestamp, type DocumentReference, type DocumentSnapshot } from 'firebase-admin/firestore';
import { getStorage } from 'firebase-admin/storage';
import { logger } from 'firebase-functions/v2';
import { HttpsError, onCall, type CallableRequest } from 'firebase-functions/v2/https';
import { onSchedule } from 'firebase-functions/v2/scheduler';
import { requireUser } from './auth.js';
import { clipPath, day, fits, isClipId, soundSealed, soundSizes } from './clipRules.js';

const file = (householdId: string, clipId: string, type: 'mp4' | 'jpg' | 'bin') =>
  getStorage().bucket().file(clipPath(householdId, clipId, type));

/** The calling camera phone and the clip it names. */
function cameraCall(request: CallableRequest) {
  const uid = requireUser(request.auth);
  const { householdId, deviceId } = request.auth!.token;
  const { clipId } = request.data ?? {};
  if (uid !== `device_${deviceId}` || typeof householdId !== 'string') {
    throw new HttpsError('permission-denied', 'Only a camera phone can upload.');
  }
  if (!isClipId(clipId)) throw new HttpsError('invalid-argument', 'Unknown clip.');
  const household = getFirestore().doc(`households/${householdId}`);
  return {
    householdId,
    clipId,
    deviceId: deviceId as string,
    household,
    clip: household.collection('clips').doc(clipId),
    device: household.collection('devices').doc(deviceId as string),
  };
}

/** The camera's own clip, or one this phone holds sealed for a camera. */
const mayUpload = (clip: DocumentSnapshot, deviceId: string) =>
  clip.exists && (clip.get('source') === 'black_box' ? clip.get('uploadedBy') : clip.get('deviceId')) === deviceId;

/**
 * A camera asks before it uploads. The storage rules only accept files for a clip that was
 * approved here, so the daily limit can't be passed. Asking again is free.
 */
export const requestUpload = onCall(async (request) => {
  const call = cameraCall(request);
  const now = Date.now();
  const answer = await getFirestore().runTransaction(async (tx) => {
    const [home, device, clip] = [await tx.get(call.household), await tx.get(call.device), await tx.get(call.clip)];
    if (home.get('deleting') !== false || device.get('active') !== true) {
      throw new HttpsError('permission-denied', 'This phone was removed.');
    }
    if (!mayUpload(clip, call.deviceId)) throw new HttpsError('not-found', 'Unknown clip.');
    if (clip.get('uploadStatus') === 'uploaded') return 'done';
    if (clip.get('expiresAt').toMillis() <= now) throw new HttpsError('not-found', 'This clip has expired.');
    const size = clip.get('sizeBytes') + clip.get('thumbBytes');
    const sound = clip.get('source') === 'black_box' ? soundSealed : soundSizes;
    if (!sound(clip.get('sizeBytes'), clip.get('thumbBytes'))) {
      throw new HttpsError('invalid-argument', 'This clip is too large.');
    }
    const usage = call.household.collection('usage').doc(day(now));
    if (clip.get('reservedDay') !== day(now)) {
      const used = (await tx.get(usage)).get('bytes') ?? 0;
      if (!fits(used, size)) {
        tx.set(usage, { bytes: used, limitReached: true });
        tx.update(call.clip, { uploadStatus: 'waiting', note: 'daily_limit' });
        return 'limit';
      }
      tx.set(usage, { bytes: used + size }, { merge: true });
    }
    tx.update(call.clip, { uploadStatus: 'uploading', reservedDay: day(now), note: FieldValue.delete() });
    return 'upload';
  });
  if (answer !== 'upload') return { done: answer === 'done', limit: answer === 'limit' };
  // Tells a phone that lost an earlier reply what it needn't send again.
  const sealed = (await call.clip.get()).get('source') === 'black_box';
  const [[video], [thumbnail]] = await Promise.all([
    file(call.householdId, call.clipId, sealed ? 'bin' : 'mp4').exists(),
    file(call.householdId, call.clipId, 'jpg').exists(),
  ]);
  return { done: false, limit: false, video, thumbnail };
});

/** Checks what really arrived. Only then can the clip be played. */
export const finishUpload = onCall(async (request) => {
  const call = cameraCall(request);
  const [device, clip] = [await call.device.get(), await call.clip.get()];
  // A removed phone's token lasts a while yet, so its record is what counts.
  if (device.get('active') !== true) throw new HttpsError('permission-denied', 'This phone was removed.');
  if (!mayUpload(clip, call.deviceId)) throw new HttpsError('not-found', 'Unknown clip.');
  if (clip.get('uploadStatus') === 'uploaded') return { done: true };

  const expected =
    clip.get('source') === 'black_box'
      ? [{ type: 'bin' as const, contentType: 'application/octet-stream', size: clip.get('sizeBytes') }]
      : [
          { type: 'mp4' as const, contentType: 'video/mp4', size: clip.get('sizeBytes') },
          { type: 'jpg' as const, contentType: 'image/jpeg', size: clip.get('thumbBytes') },
        ];
  for (const part of expected) {
    const found = file(call.householdId, call.clipId, part.type);
    if (!(await found.exists())[0]) throw new HttpsError('failed-precondition', 'The file has not arrived.');
    const [info] = await found.getMetadata();
    if (Number(info.size) !== part.size || info.contentType !== part.contentType) {
      await found.delete({ ignoreNotFound: true });
      throw new HttpsError('failed-precondition', 'The file is not the one expected.');
    }
  }
  await getFirestore().runTransaction(async (tx) => {
    const latest = await tx.get(call.clip);
    if (!latest.exists) return;
    const event = call.household.collection('events').doc(latest.get('eventId'));
    const found = await tx.get(event);
    tx.update(call.clip, { uploadStatus: 'uploaded' });
    // A long event has several clips. It points at the first one that arrives.
    if (found.exists && found.get('clipId') === null) tx.update(event, { clipId: call.clipId });
  });
  return { done: true };
});

/** Removes the files and then the record. Safe to repeat. */
async function remove(household: DocumentReference, clipId: string) {
  await file(household.id, clipId, 'mp4').delete({ ignoreNotFound: true });
  await file(household.id, clipId, 'jpg').delete({ ignoreNotFound: true });
  await file(household.id, clipId, 'bin').delete({ ignoreNotFound: true });
  const clip = household.collection('clips').doc(clipId);
  const found = await clip.get();
  if (found.exists) {
    const events = await household.collection('events').where('clipId', '==', clipId).get();
    await Promise.all(events.docs.map((event) => event.ref.update({ clipId: null })));
    // The saved positions of an event go with its video.
    const eventId = found.get('eventId');
    if (typeof eventId === 'string' && /^[A-Za-z0-9_]+$/.test(eventId)) {
      await household.collection('tracks').doc(eventId).delete();
    }
  }
  await clip.delete();
}

export const deleteClip = onCall(async (request) => {
  const uid = requireUser(request.auth);
  const { clipId } = request.data ?? {};
  if (!isClipId(clipId)) throw new HttpsError('invalid-argument', 'Unknown clip.');
  const db = getFirestore();
  const householdId = (await db.doc(`users/${uid}`).get()).get('householdId');
  const household = householdId ? await db.doc(`households/${householdId}`).get() : null;
  if (household?.get('ownerId') !== uid || household.get('deleting') !== false) {
    throw new HttpsError('permission-denied', 'Only the owner can delete clips.');
  }
  await remove(household.ref, clipId);
  return { deleted: true };
});

/** Deletes clips past their 7 days, whether or not they were ever uploaded. */
export const cleanClips = onSchedule('every 60 minutes', async () => {
  // Black box keys outlive the clips they open by a couple of days.
  const keys = await getFirestore().collectionGroup('keys').where('expiresAt', '<', Timestamp.now()).limit(400).get();
  await Promise.all(keys.docs.map((key) => key.ref.delete()));
  // Saved positions go when the video of their event would.
  const tracks = await getFirestore().collectionGroup('tracks').where('expiresAt', '<', Timestamp.now()).limit(400).get();
  await Promise.all(tracks.docs.map((track) => track.ref.delete()));
  const old = await getFirestore().collectionGroup('clips').where('expiresAt', '<', Timestamp.now()).limit(400).get();
  for (const clip of old.docs) {
    try {
      await remove(clip.ref.parent.parent!, clip.id);
    } catch (error) {
      // The next run tries again.
      logger.warn('Could not delete an expired clip', { clipId: clip.id, error: String(error) });
    }
  }
});
