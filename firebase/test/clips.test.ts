import { readFileSync } from 'node:fs';
import { assertFails, assertSucceeds, initializeTestEnvironment, type RulesTestEnvironment } from '@firebase/rules-unit-testing';
import { collectionGroup, doc, getDoc, getDocs, setDoc, Timestamp, updateDoc } from 'firebase/firestore';
import { deleteApp, initializeApp, type FirebaseApp } from 'firebase/app';
import { connectAuthEmulator, createUserWithEmailAndPassword, getAuth, sendEmailVerification, signInWithCustomToken } from 'firebase/auth';
import { connectFunctionsEmulator, getFunctions, httpsCallable } from 'firebase/functions';
import { deleteObject, getBytes, ref, uploadBytes } from 'firebase/storage';
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest';

const PROJECT = 'demo-netprotect';
const BUCKET = `gs://${PROJECT}.appspot.com`;
const HOME = 'households/home_c';
const VIDEO = new Uint8Array(50);
const THUMB = new Uint8Array(10);
const mp4 = { contentType: 'video/mp4' };
const jpg = { contentType: 'image/jpeg' };
let env: RulesTestEnvironment;

beforeAll(async () => {
  env = await initializeTestEnvironment({
    projectId: PROJECT,
    firestore: { rules: readFileSync('firestore.rules', 'utf8') },
    storage: { rules: readFileSync('storage.rules', 'utf8') },
  });
});
afterAll(() => env.cleanup());

const camera = (id = 'dev_1', home = 'home_c') =>
  env.authenticatedContext(`device_${id}`, { householdId: home, deviceId: id });
const owner = () => env.authenticatedContext('alice');
const store = (who: ReturnType<typeof owner>) => who.storage(BUCKET);

const start = Timestamp.fromMillis(Date.now() - 60_000);
const record = (clipId: string, extra = {}) => ({
  version: 1, clipId, deviceId: 'dev_1', eventId: 'evt_1', startedAt: start, durationSeconds: 22, source: 'person',
  uploadStatus: 'waiting', expiresAt: Timestamp.fromMillis(start.toMillis() + 7 * 86_400_000),
  sizeBytes: VIDEO.length, thumbBytes: THUMB.length, ...extra,
});
const video = (clipId = 'clip_1') => `${HOME}/clips/${clipId}.mp4`;

async function asServer(work: (context: Parameters<Parameters<RulesTestEnvironment['withSecurityRulesDisabled']>[0]>[0]) => Promise<unknown>) {
  await env.withSecurityRulesDisabled(async (context) => void (await work(context)));
}
const approve = (clipId: string) =>
  asServer((server) => updateDoc(doc(server.firestore(), `${HOME}/clips/${clipId}`), { uploadStatus: 'uploading' }));

beforeEach(async () => {
  await env.clearFirestore();
  await env.clearStorage();
  await asServer(async (server) => {
    const db = server.firestore();
    await setDoc(doc(db, HOME), { version: 1, name: 'Home', ownerId: 'alice', deleting: false });
    await setDoc(doc(db, `${HOME}/members/alice`), { version: 1, role: 'owner' });
    for (const id of ['dev_1', 'dev_2']) await setDoc(doc(db, `${HOME}/devices/${id}`), { active: true });
    await setDoc(doc(db, `${HOME}/clips/clip_1`), record('clip_1'));
  });
});

describe('clip records', () => {
  it('lets a camera announce its own clip, and only that', async () => {
    const put = (who: ReturnType<typeof camera>, id: string, extra = {}) =>
      setDoc(doc(who.firestore(), `${HOME}/clips/${id}`), record(id, extra));
    await assertSucceeds(put(camera(), 'clip_2'));
    await assertFails(put(camera('dev_2'), 'clip_3'));
    await assertFails(put(camera(), 'clip_4', { uploadStatus: 'uploaded' }));
    await assertFails(put(camera(), 'clip_5', { sizeBytes: 30_000_000 }));
    await assertFails(put(camera(), 'clip_6', { expiresAt: Timestamp.fromMillis(Date.now() + 90 * 86_400_000) }));
    await assertFails(updateDoc(doc(camera().firestore(), `${HOME}/clips/clip_1`), { uploadStatus: 'uploaded' }));
  });

  it('shows records to members only', async () => {
    await assertSucceeds(getDoc(doc(owner().firestore(), `${HOME}/clips/clip_1`)));
    await assertFails(getDoc(doc(env.authenticatedContext('mallory').firestore(), `${HOME}/clips/clip_1`)));
    await assertFails(getDoc(doc(env.unauthenticatedContext().firestore(), `${HOME}/clips/clip_1`)));
    await assertFails(getDocs(collectionGroup(owner().firestore(), 'clips')));
  });
});

describe('clip files', () => {
  it('accepts files only for an approved clip, from its own camera, at the announced size, once', async () => {
    const upload = (who: ReturnType<typeof camera>, bytes = VIDEO, type = mp4, path = video()) =>
      uploadBytes(ref(store(who), path), bytes, type);
    await assertFails(upload(camera())); // Not approved yet.
    await approve('clip_1');
    await assertFails(upload(camera('dev_2')));
    await assertFails(upload(owner()));
    await assertFails(upload(camera(), new Uint8Array(51)));
    await assertFails(upload(camera(), VIDEO, jpg));
    await assertFails(upload(camera(), VIDEO, mp4, video('clip_9')));
    await assertSucceeds(upload(camera()));
    await assertSucceeds(upload(camera(), THUMB, jpg, `${HOME}/clips/clip_1.jpg`));
    await assertFails(upload(camera())); // No overwriting.
    await assertFails(deleteObject(ref(store(camera()), video())));
    await assertFails(deleteObject(ref(store(owner()), video())));
  });

  it('refuses a removed camera', async () => {
    await approve('clip_1');
    await asServer((server) => updateDoc(doc(server.firestore(), `${HOME}/devices/dev_1`), { active: false }));
    await assertFails(uploadBytes(ref(store(camera()), video()), VIDEO, mp4));
  });

  it('opens a clip to members, not to strangers, other households or removed members', async () => {
    await asServer((server) => uploadBytes(ref(server.storage(BUCKET), video()), VIDEO, mp4));
    await assertSucceeds(getBytes(ref(store(owner()), video())));
    for (const stranger of [env.unauthenticatedContext(), env.authenticatedContext('mallory'), camera(),
      camera('dev_9', 'home_other')]) {
      await assertFails(getBytes(ref(store(stranger), video())));
    }
    await asServer((server) => updateDoc(doc(server.firestore(), HOME), { deleting: true }));
    await assertFails(getBytes(ref(store(owner()), video())));
  });
});

const apps: FirebaseApp[] = [];
let count = 0;
afterAll(() => Promise.all(apps.map((app) => deleteApp(app))));

/** One phone signed in to the emulators, for calling server functions. */
function phone() {
  const app = initializeApp({ apiKey: 'demo-key', projectId: PROJECT }, `clips-${Date.now()}-${count++}`);
  apps.push(app);
  const auth = getAuth(app);
  connectAuthEmulator(auth, 'http://127.0.0.1:9099', { disableWarnings: true });
  const functions = getFunctions(app);
  connectFunctionsEmulator(functions, '127.0.0.1', 5001);
  const call = async (name: string, data: object = {}) =>
    (await httpsCallable(functions, name)(data)).data as Record<string, any>;
  return { auth, call };
}

/** A real household with its owner and a paired camera. */
async function household() {
  const me = phone();
  const email = `clips-${Date.now()}-${count++}@example.com`;
  const { user } = await createUserWithEmailAndPassword(me.auth, email, 'correct-horse');
  await sendEmailVerification(user);
  const codes = await (await fetch(`http://127.0.0.1:9099/emulator/v1/projects/${PROJECT}/oobCodes`)).json();
  await fetch(codes.oobCodes.findLast((c: { email: string }) => c.email === email).oobLink);
  await user.reload();
  await user.getIdToken(true);
  const { householdId } = await me.call('createHousehold', { name: 'Home' });
  const { secret } = await me.call('createPairingCode');
  const camera = phone();
  const joined = await camera.call('redeemPairingCode', { secret, installationId: `installation-${String(count++).padStart(8, '0')}`, name: 'Hall', role: 'camera' });
  await signInWithCustomToken(camera.auth, joined.token);
  return { me, camera, home: `households/${householdId}`, deviceId: joined.deviceId as string };
}

describe('uploading and deleting', () => {
  const announce = async (home: string, deviceId: string, clipId: string, extra = {}) =>
    asServer(async (server) => {
      const db = server.firestore();
      await setDoc(doc(db, `${home}/clips/${clipId}`), record(clipId, { deviceId, ...extra }));
      await setDoc(doc(db, `${home}/events/evt_1`), { type: 'person', deviceId, clipId: null, startedAt: start });
    });
  const put = (home: string, clipId: string) =>
    asServer(async (server) => {
      await uploadBytes(ref(server.storage(BUCKET), `${home}/clips/${clipId}.mp4`), VIDEO, mp4);
      await uploadBytes(ref(server.storage(BUCKET), `${home}/clips/${clipId}.jpg`), THUMB, jpg);
    });
  const read = async (path: string) => {
    let data: Record<string, any> | undefined;
    await asServer(async (server) => void (data = (await getDoc(doc(server.firestore(), path))).data()));
    return data;
  };
  const exists = async (path: string) => {
    let found = true;
    await asServer((server) => getBytes(ref(server.storage(BUCKET), path)).catch(() => (found = false)));
    return found;
  };

  it('marks a clip uploaded only when both files really arrived', async () => {
    const { camera, home, deviceId } = await household();
    await announce(home, deviceId, 'clip_a');
    await expect(camera.call('requestUpload', { clipId: 'clip_a' })).resolves.toEqual(
      { done: false, limit: false, video: false, thumbnail: false });
    await expect(camera.call('finishUpload', { clipId: 'clip_a' })).rejects.toThrow('has not arrived');
    expect((await read(`${home}/clips/clip_a`))?.uploadStatus).toBe('uploading');

    await put(home, 'clip_a');
    // A lost reply: asking again says what is already there.
    await expect(camera.call('requestUpload', { clipId: 'clip_a' })).resolves.toMatchObject({ video: true, thumbnail: true });
    await camera.call('finishUpload', { clipId: 'clip_a' });
    await camera.call('finishUpload', { clipId: 'clip_a' });
    expect((await read(`${home}/clips/clip_a`))?.uploadStatus).toBe('uploaded');
    expect((await read(`${home}/events/evt_1`))?.clipId).toBe('clip_a');
    await expect(camera.call('requestUpload', { clipId: 'clip_a' })).resolves.toMatchObject({ done: true });
  });

  it('refuses a file that is not the announced size', async () => {
    const { camera, home, deviceId } = await household();
    await announce(home, deviceId, 'clip_a', { sizeBytes: 49 });
    await put(home, 'clip_a');
    await expect(camera.call('finishUpload', { clipId: 'clip_a' })).rejects.toThrow('not the one expected');
    expect(await exists(`${home}/clips/clip_a.mp4`)).toBe(false);
  });

  it('stops at the daily limit', async () => {
    const { camera, home, deviceId } = await household();
    await announce(home, deviceId, 'clip_a');
    const today = new Date().toISOString().slice(0, 10);
    await asServer((server) => setDoc(doc(server.firestore(), `${home}/usage/${today}`), { bytes: 2_000_000_000 }));
    await expect(camera.call('requestUpload', { clipId: 'clip_a' })).resolves.toMatchObject({ limit: true });
    expect(await read(`${home}/clips/clip_a`)).toMatchObject({ uploadStatus: 'waiting', note: 'daily_limit' });
    expect((await read(`${home}/usage/${today}`))?.limitReached).toBe(true);
  });

  it('refuses a removed camera', async () => {
    const { me, camera, home, deviceId } = await household();
    await announce(home, deviceId, 'clip_a');
    await me.call('removeDevice', { deviceId });
    await expect(camera.call('requestUpload', { clipId: 'clip_a' })).rejects.toThrow();
  });

  it('lets the owner delete a clip, twice safely, and nobody else', async () => {
    const { me, camera, home, deviceId } = await household();
    const other = await household();
    await announce(home, deviceId, 'clip_a');
    await put(home, 'clip_a');
    await camera.call('finishUpload', { clipId: 'clip_a' });
    await expect(camera.call('deleteClip', { clipId: 'clip_a' })).rejects.toThrow();
    await other.me.call('deleteClip', { clipId: 'clip_a' }); // Only ever looks in their own household.
    expect(await exists(`${home}/clips/clip_a.mp4`)).toBe(true);
    await me.call('deleteClip', { clipId: 'clip_a' });
    await me.call('deleteClip', { clipId: 'clip_a' });
    expect(await exists(`${home}/clips/clip_a.mp4`)).toBe(false);
    expect(await read(`${home}/clips/clip_a`)).toBeUndefined();
    expect((await read(`${home}/events/evt_1`))?.clipId).toBeNull();
  });

  it('removes expired clips and their files', async () => {
    const { home, deviceId } = await household();
    await announce(home, deviceId, 'clip_old', { expiresAt: Timestamp.fromMillis(Date.now() - 1000) });
    await announce(home, deviceId, 'clip_new');
    await put(home, 'clip_old');
    await fetch(`http://127.0.0.1:5001/${PROJECT}/us-central1/cleanClips-0`, { method: 'POST' });
    await expect.poll(() => read(`${home}/clips/clip_old`), { timeout: 10_000 }).toBeUndefined();
    expect(await exists(`${home}/clips/clip_old.mp4`)).toBe(false);
    expect(await read(`${home}/clips/clip_new`)).toBeDefined();
  });
});
