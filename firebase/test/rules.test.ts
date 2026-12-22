import { readFileSync } from 'node:fs';
import {
  assertFails,
  assertSucceeds,
  initializeTestEnvironment,
  type RulesTestContext,
  type RulesTestEnvironment,
} from '@firebase/rules-unit-testing';
import { collection, deleteDoc, doc, getDoc, getDocs, setDoc, updateDoc } from 'firebase/firestore';
import { getBytes, ref, uploadString } from 'firebase/storage';
import { afterAll, beforeAll, beforeEach, describe, it } from 'vitest';

let env: RulesTestEnvironment;

beforeAll(async () => {
  env = await initializeTestEnvironment({
    // A separate project ID, so these tests can run beside the function tests.
    projectId: 'demo-netprotect-rules',
    firestore: { rules: readFileSync('firestore.rules', 'utf8') },
    storage: { rules: readFileSync('storage.rules', 'utf8') },
  });
});

afterAll(() => env.cleanup());

// Two households that must never see each other.
beforeEach(async () => {
  await env.clearFirestore();
  await env.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    for (const [home, owner] of [['home_a', 'alice'], ['home_b', 'bob']]) {
      await setDoc(doc(db, `households/${home}`), { version: 1, name: 'Home', ownerId: owner, deleting: false });
      await setDoc(doc(db, `households/${home}/members/${owner}`), { version: 1, role: 'owner' });
      await setDoc(doc(db, `users/${owner}`), { version: 1, householdId: home });
    }
  });
});

const signedOut = () => env.unauthenticatedContext().firestore();
const alice = () => env.authenticatedContext('alice').firestore();
const bob = () => env.authenticatedContext('bob').firestore();

describe('a signed-out visitor', () => {
  it('cannot read or write anything', async () => {
    const db = signedOut();
    await assertFails(getDoc(doc(db, 'households/home_a')));
    await assertFails(getDoc(doc(db, 'households/home_a/members/alice')));
    await assertFails(getDoc(doc(db, 'users/alice')));
    await assertFails(updateDoc(doc(db, 'households/home_a'), { name: 'Mine' }));
  });
});

describe('the owner', () => {
  it('can read their household, its members and their own record', async () => {
    const db = alice();
    await assertSucceeds(getDoc(doc(db, 'households/home_a')));
    await assertSucceeds(getDocs(collection(db, 'households/home_a/members')));
    await assertSucceeds(getDoc(doc(db, 'users/alice')));
  });

  it('can rename the household', async () => {
    await assertSucceeds(updateDoc(doc(alice(), 'households/home_a'), { name: 'Cabin' }));
  });

  it('cannot use an empty or very long name', async () => {
    await assertFails(updateDoc(doc(alice(), 'households/home_a'), { name: '' }));
    await assertFails(updateDoc(doc(alice(), 'households/home_a'), { name: 'x'.repeat(41) }));
  });

  it('cannot change the owner, roles or records directly', async () => {
    const db = alice();
    await assertFails(updateDoc(doc(db, 'households/home_a'), { ownerId: 'bob' }));
    await assertFails(updateDoc(doc(db, 'households/home_a'), { name: 'Cabin', deleting: true }));
    await assertFails(setDoc(doc(db, 'households/home_a/members/bob'), { role: 'owner' }));
    await assertFails(updateDoc(doc(db, 'households/home_a/members/alice'), { role: 'viewer' }));
    await assertFails(setDoc(doc(db, 'users/alice'), { householdId: 'home_b' }));
    await assertFails(setDoc(doc(db, 'households/home_c'), { ownerId: 'alice' }));
    await assertFails(deleteDoc(doc(db, 'households/home_a')));
  });

  it('loses access once deletion starts', async () => {
    await env.withSecurityRulesDisabled((context) =>
      updateDoc(doc(context.firestore(), 'households/home_a'), { deleting: true }),
    );
    await assertFails(getDoc(doc(alice(), 'households/home_a')));
  });
});

describe("another household's owner", () => {
  it('cannot read or change it', async () => {
    const db = bob();
    await assertFails(getDoc(doc(db, 'households/home_a')));
    await assertFails(getDocs(collection(db, 'households/home_a/members')));
    await assertFails(getDoc(doc(db, 'users/alice')));
    await assertFails(updateDoc(doc(db, 'households/home_a'), { name: 'Taken' }));
  });
});

describe('storage', () => {
  const contexts: Record<string, () => RulesTestContext> = {
    'a signed-out visitor': () => env.unauthenticatedContext(),
    'the owner': () => env.authenticatedContext('alice'),
  };

  it.each(Object.keys(contexts))('is closed to %s until clips are added', async (who) => {
    const file = ref(contexts[who]().storage(), 'households/home_a/clips/clip_001.mp4');
    await assertFails(getBytes(file));
    await assertFails(uploadString(file, 'x'));
  });
});
