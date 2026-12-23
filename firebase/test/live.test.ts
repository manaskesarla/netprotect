import { readFileSync } from 'node:fs';
import { assertFails, assertSucceeds, initializeTestEnvironment, type RulesTestEnvironment } from '@firebase/rules-unit-testing';
import { doc, getDoc, serverTimestamp, setDoc, Timestamp, updateDoc } from 'firebase/firestore';
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest';

const HOME = 'households/home_l';
const SESSION = `${HOME}/sessions/s1`;
let env: RulesTestEnvironment;

beforeAll(async () => {
  env = await initializeTestEnvironment({
    projectId: 'demo-netprotect',
    firestore: { rules: readFileSync('firestore.rules', 'utf8') },
  });
});
afterAll(() => env.cleanup());

beforeEach(async () => {
  await env.clearFirestore();
  await env.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await setDoc(doc(db, HOME), { version: 1, name: 'Home', ownerId: 'alice', deleting: false });
    await setDoc(doc(db, `${HOME}/members/alice`), { version: 1, role: 'owner' });
    await setDoc(doc(db, `${HOME}/members/carol`), { version: 1, role: 'owner' });
    for (const id of ['dev_1', 'dev_2']) await setDoc(doc(db, `${HOME}/devices/${id}`), { active: true });
    await setDoc(doc(db, SESSION), {
      deviceId: 'dev_1',
      viewerId: 'alice',
      state: 'requested',
      expiresAt: Timestamp.now(),
    });
  });
});

const as = (uid: string, claims?: object) => env.authenticatedContext(uid, claims).firestore();
const camera = (id = 'dev_1') => as(`device_${id}`, { householdId: 'home_l', deviceId: id });

describe('a live session', () => {
  it('can be read only by its viewer and its camera', async () => {
    await assertSucceeds(getDoc(doc(as('alice'), SESSION)));
    await assertSucceeds(getDoc(doc(camera(), SESSION)));
    await assertFails(getDoc(doc(as('carol'), SESSION))); // Another member.
    await assertFails(getDoc(doc(as('bob'), SESSION))); // Another household.
    await assertFails(getDoc(doc(camera('dev_2'), SESSION)));
    await assertFails(getDoc(doc(env.unauthenticatedContext().firestore(), SESSION)));
  });

  it('lets each end write only its own part', async () => {
    await assertFails(setDoc(doc(as('alice'), `${HOME}/sessions/mine`), { viewerId: 'alice', deviceId: 'dev_1' }));
    await assertFails(updateDoc(doc(as('alice'), SESSION), { offer: 'x' }));
    await assertFails(updateDoc(doc(camera(), SESSION), { answer: 'x' }));
    await assertFails(updateDoc(doc(camera(), SESSION), { viewerId: 'bob' }));
    await assertSucceeds(updateDoc(doc(camera(), SESSION), { offer: 'o', state: 'connecting', seenAt: serverTimestamp() }));
    await assertSucceeds(updateDoc(doc(as('alice'), SESSION), { answer: 'a', state: 'live' }));
    await assertSucceeds(updateDoc(doc(camera(), SESSION), { seenAt: serverTimestamp() }));
    await assertSucceeds(updateDoc(doc(as('alice'), SESSION), { state: 'ended' }));
    // An ended session can't be brought back.
    await assertFails(updateDoc(doc(as('alice'), SESSION), { state: 'live' }));
    await assertFails(updateDoc(doc(camera(), SESSION), { seenAt: serverTimestamp() }));
  });

  it('closes to a removed phone', async () => {
    await env.withSecurityRulesDisabled((context) =>
      updateDoc(doc(context.firestore(), `${HOME}/devices/dev_1`), { active: false }),
    );
    await assertFails(getDoc(doc(camera(), SESSION)));
  });
});

describe('old session records', () => {
  it('are deleted, but not ones in use', async () => {
    const long = Timestamp.fromMillis(Date.now() - 11 * 60_000);
    await env.withSecurityRulesDisabled(async (context) => {
      await setDoc(doc(context.firestore(), `${HOME}/sessions/old`), { expiresAt: long });
      await setDoc(doc(context.firestore(), `${HOME}/sessions/watched`), { expiresAt: long, seenAt: serverTimestamp() });
    });
    // The scheduled job, which the emulator serves over HTTP.
    await fetch('http://127.0.0.1:5001/demo-netprotect/us-central1/cleanSessions-0', { method: 'POST' });
    await env.withSecurityRulesDisabled(async (context) => {
      const exists = async (id: string) => (await getDoc(doc(context.firestore(), `${HOME}/sessions/${id}`))).exists();
      expect(await exists('old')).toBe(false);
      expect(await exists('watched')).toBe(true);
    });
  });
});
