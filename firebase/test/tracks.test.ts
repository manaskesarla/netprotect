import { readFileSync } from 'node:fs';
import { assertFails, assertSucceeds, initializeTestEnvironment, type RulesTestEnvironment } from '@firebase/rules-unit-testing';
import { doc, getDoc, setDoc, Timestamp } from 'firebase/firestore';
import { afterAll, beforeAll, beforeEach, describe, it } from 'vitest';

const HOME = 'households/home_t';
let env: RulesTestEnvironment;

beforeAll(async () => {
  env = await initializeTestEnvironment({ projectId: 'demo-netprotect', firestore: { rules: readFileSync('firestore.rules', 'utf8') } });
});
afterAll(() => env.cleanup());

beforeEach(async () => {
  await env.clearFirestore();
  await env.withSecurityRulesDisabled(async (server) => {
    const db = server.firestore();
    await setDoc(doc(db, HOME), { version: 1, name: 'Home', ownerId: 'alice', deleting: false });
    await setDoc(doc(db, `${HOME}/members/alice`), { version: 1, role: 'owner' });
    await setDoc(doc(db, `${HOME}/members/bob`), { version: 1, role: 'member' });
    await setDoc(doc(db, `${HOME}/devices/dev_cam`), { active: true, role: 'camera', name: 'Hall' });
  });
});

const camera = () => env.authenticatedContext('device_dev_cam', { householdId: 'home_t', deviceId: 'dev_cam' }).firestore();
const person = (uid: string) => env.authenticatedContext(uid).firestore();
const track = (extra = {}) => ({
  version: 1, eventId: 'evt_1', deviceId: 'dev_cam', startedAt: Timestamp.now(),
  expiresAt: Timestamp.fromMillis(Date.now() + 7 * 86_400_000), width: 480, height: 640, samples: '[]', ...extra,
});

describe('saved positions', () => {
  it('are written by the camera that saw them and read by the owner only', async () => {
    await assertSucceeds(setDoc(doc(camera(), `${HOME}/tracks/evt_1`), track()));
    await assertSucceeds(getDoc(doc(person('alice'), `${HOME}/tracks/evt_1`)));
    await assertFails(getDoc(doc(person('bob'), `${HOME}/tracks/evt_1`)));
    await assertFails(getDoc(doc(camera(), `${HOME}/tracks/evt_1`)));
  });

  it('cannot be written as another phone, kept for long, or changed', async () => {
    await assertFails(setDoc(doc(camera(), `${HOME}/tracks/evt_1`), track({ deviceId: 'dev_other' })));
    await assertFails(setDoc(doc(camera(), `${HOME}/tracks/evt_1`), track({ expiresAt: Timestamp.fromMillis(Date.now() + 30 * 86_400_000) })));
    await assertFails(setDoc(doc(person('alice'), `${HOME}/tracks/evt_1`), track()));
    await assertSucceeds(setDoc(doc(camera(), `${HOME}/tracks/evt_1`), track()));
    await assertFails(setDoc(doc(camera(), `${HOME}/tracks/evt_1`), track({ samples: '[1]' })));
  });
});
