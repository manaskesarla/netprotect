import { readFileSync } from 'node:fs';
import { assertFails, assertSucceeds, initializeTestEnvironment, type RulesTestEnvironment } from '@firebase/rules-unit-testing';
import { doc, getDoc, setDoc, Timestamp, updateDoc } from 'firebase/firestore';
import { getBytes, ref, uploadBytes } from 'firebase/storage';
import { afterAll, beforeAll, beforeEach, describe, it } from 'vitest';

const BUCKET = 'gs://demo-netprotect.appspot.com';
const HOME = 'households/home_b';
const SESSION = `bb_${'a'.repeat(32)}`;
const CLIP = `clip_${SESSION}_42`;
const SEALED = new Uint8Array(60);
const binary = { contentType: 'application/octet-stream' };
let env: RulesTestEnvironment;

beforeAll(async () => {
  env = await initializeTestEnvironment({
    projectId: 'demo-netprotect',
    firestore: { rules: readFileSync('firestore.rules', 'utf8') },
    storage: { rules: readFileSync('storage.rules', 'utf8') },
  });
});
afterAll(() => env.cleanup());

/** dev_cam films, dev_keep stores its copy, dev_other is one more phone. */
const phone = (id: string, home = 'home_b') => env.authenticatedContext(`device_${id}`, { householdId: home, deviceId: id });
const owner = () => env.authenticatedContext('alice');
const asServer = (work: Parameters<RulesTestEnvironment['withSecurityRulesDisabled']>[0]) => env.withSecurityRulesDisabled(work);

beforeEach(async () => {
  await env.clearFirestore();
  await env.clearStorage();
  await asServer(async (server) => {
    const db = server.firestore();
    await setDoc(doc(db, HOME), { version: 1, name: 'Home', ownerId: 'alice', deleting: false });
    await setDoc(doc(db, `${HOME}/members/alice`), { version: 1, role: 'owner' });
    await setDoc(doc(db, `${HOME}/members/bob`), { version: 1, role: 'member' });
    for (const [id, role] of [['dev_cam', 'camera'], ['dev_keep', 'vibration'], ['dev_other', 'camera']]) {
      await setDoc(doc(db, `${HOME}/devices/${id}`), { active: true, role, name: id });
    }
  });
});

const key = (extra = {}) => ({
  version: 1, deviceId: 'dev_cam', key: 'b'.repeat(64), createdAt: Timestamp.now(),
  expiresAt: Timestamp.fromMillis(Date.now() + 9 * 86_400_000), ...extra,
});
const start = Timestamp.fromMillis(Date.now() - 30_000);
const clip = (extra = {}) => ({
  version: 1, clipId: CLIP, deviceId: 'dev_cam', eventId: 'evt_1', startedAt: start, durationSeconds: 30, source: 'black_box',
  uploadStatus: 'waiting', expiresAt: Timestamp.fromMillis(start.toMillis() + 7 * 86_400_000), sizeBytes: SEALED.length,
  thumbBytes: 0, uploadedBy: 'dev_keep', encryption: { method: 'AES-256-GCM', keyId: SESSION }, ...extra,
});
const tamper = (extra = {}) => ({
  version: 1, eventId: 'evt_1', householdId: 'home_b', deviceId: 'dev_cam', type: 'tamper', startedAt: Timestamp.now(),
  endedAt: Timestamp.now(), confidence: 1, clipId: null, reportedBy: 'dev_keep', reason: 'disappeared', quiet: false, ...extra,
});

describe('black box keys', () => {
  const at = `${HOME}/keys/${SESSION}`;
  it('are registered by the camera and read only by it and the owner', async () => {
    await assertFails(setDoc(doc(phone('dev_keep').firestore(), at), key()));
    await assertSucceeds(setDoc(doc(phone('dev_cam').firestore(), at), key()));
    await assertSucceeds(getDoc(doc(owner().firestore(), at)));
    await assertSucceeds(getDoc(doc(phone('dev_cam').firestore(), at)));
    await assertFails(getDoc(doc(phone('dev_keep').firestore(), at)));
    await assertFails(getDoc(doc(phone('dev_other').firestore(), at)));
    await assertFails(getDoc(doc(env.authenticatedContext('bob').firestore(), at)));
    await assertFails(getDoc(doc(env.authenticatedContext('mallory').firestore(), at)));
    await assertFails(setDoc(doc(phone('dev_cam').firestore(), at), key({ key: 'c'.repeat(64) })));
  });
});

describe('phone certificates', () => {
  const at = `${HOME}/peers/dev_keep`;
  const peer = { version: 1, certificate: 'd'.repeat(64), score: 3, at: Timestamp.now() };
  it('are listed by each phone for the others, and for nobody outside', async () => {
    await assertFails(setDoc(doc(phone('dev_cam').firestore(), at), peer));
    await assertSucceeds(setDoc(doc(phone('dev_keep').firestore(), at), peer));
    await assertSucceeds(getDoc(doc(phone('dev_cam').firestore(), at)));
    await assertFails(getDoc(doc(phone('dev_x', 'home_other').firestore(), at)));
  });
});

describe('a saved copy', () => {
  it('raises a tamper event only about a camera of the household, in the reporter’s name', async () => {
    const write = (data: object, who = 'dev_keep') => setDoc(doc(phone(who).firestore(), `${HOME}/events/evt_1`), data);
    await assertFails(write(tamper(), 'dev_other'));
    await assertFails(write(tamper({ deviceId: 'dev_keep' })));
    await assertFails(write(tamper({ reason: 'burglar' })));
    await assertSucceeds(write(tamper()));
  });

  it('is announced and uploaded by the phone holding it, and opened only by members', async () => {
    const record = (who: string, data: object) => setDoc(doc(phone(who).firestore(), `${HOME}/clips/${CLIP}`), data);
    await assertFails(record('dev_other', clip()));
    await assertFails(record('dev_keep', clip({ source: 'person' })));
    await assertSucceeds(record('dev_keep', clip()));
    const file = (who: ReturnType<typeof owner>) => ref(who.storage(BUCKET), `${HOME}/clips/${CLIP}.bin`);
    await assertFails(uploadBytes(file(phone('dev_keep')), SEALED, binary));
    await asServer((s) => updateDoc(doc(s.firestore(), `${HOME}/clips/${CLIP}`), { uploadStatus: 'uploading' }));
    await assertFails(uploadBytes(file(phone('dev_cam')), SEALED, binary));
    await assertSucceeds(uploadBytes(file(phone('dev_keep')), SEALED, binary));
    await assertSucceeds(getBytes(file(owner())));
    await assertFails(getBytes(file(env.authenticatedContext('mallory'))));
    await assertFails(getBytes(file(phone('dev_other'))));
  });
});

describe('“I’m moving this phone”', () => {
  const until = (minutes: number) => ({ movingUntil: Timestamp.fromMillis(Date.now() + minutes * 60_000) });
  it('can be said only by the owner, and only for minutes', async () => {
    const set = (who: ReturnType<typeof owner>, minutes: number) =>
      updateDoc(doc(who.firestore(), `${HOME}/devices/dev_cam`), until(minutes));
    await assertSucceeds(set(owner(), 5));
    await assertFails(set(owner(), 60));
    await assertFails(set(env.authenticatedContext('bob'), 5));
    await assertFails(set(phone('dev_cam'), 5));
  });
});
