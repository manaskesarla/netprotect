import { readFileSync } from 'node:fs';
import { assertFails, assertSucceeds, initializeTestEnvironment, type RulesTestEnvironment } from '@firebase/rules-unit-testing';
import { deleteDoc, doc, getDoc, setDoc, updateDoc } from 'firebase/firestore';
import { afterAll, beforeAll, beforeEach, describe, it } from 'vitest';

const HOME = 'households/home_h';
const HOUSE = `${HOME}/private/house`;
let env: RulesTestEnvironment;

beforeAll(async () => {
  env = await initializeTestEnvironment({ projectId: 'demo-netprotect', firestore: { rules: readFileSync('firestore.rules', 'utf8') } });
});
afterAll(() => env.cleanup());

const plan = { version: 1, plan: '{}', ready: false, updatedAt: 1 };

beforeEach(async () => {
  await env.clearFirestore();
  await env.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await setDoc(doc(db, HOME), { version: 1, name: 'Home', ownerId: 'alice', deleting: false });
    for (const id of ['alice', 'bob']) await setDoc(doc(db, `${HOME}/members/${id}`), { version: 1, role: 'member' });
    await setDoc(doc(db, `${HOME}/devices/dev_1`), { active: true });
  });
});

const house = (who: ReturnType<RulesTestEnvironment['authenticatedContext']>) => doc(who.firestore(), HOUSE);

describe('house plan', () => {
  it('can be read and changed by the owner', async () => {
    const mine = house(env.authenticatedContext('alice'));
    await assertSucceeds(setDoc(mine, plan));
    await assertSucceeds(updateDoc(mine, { plan: '{"a":1}', updatedAt: 2 }));
    await assertSucceeds(getDoc(mine));
    await assertSucceeds(deleteDoc(mine));
  });

  it('is closed to other members, paired phones, strangers and signed-out users', async () => {
    await assertSucceeds(setDoc(house(env.authenticatedContext('alice')), plan));
    for (const other of [
      env.authenticatedContext('bob'),
      env.authenticatedContext('device_dev_1', { householdId: 'home_h', deviceId: 'dev_1' }),
      env.authenticatedContext('mallory'),
      env.unauthenticatedContext(),
    ]) {
      await assertFails(getDoc(house(other)));
      await assertFails(setDoc(house(other), plan));
    }
  });

  it('accepts only the expected fields, at a sensible size', async () => {
    const mine = house(env.authenticatedContext('alice'));
    await assertFails(setDoc(mine, { ...plan, extra: 1 }));
    await assertFails(setDoc(mine, { ...plan, plan: 'x'.repeat(200_001) }));
    await assertFails(setDoc(mine, { ...plan, updatedAt: 'now' }));
    await assertSucceeds(setDoc(mine, { ...plan, placements: '[]' }));
    await assertFails(setDoc(mine, { ...plan, placements: 'x'.repeat(50_001) }));
    await assertFails(setDoc(mine, { ...plan, placements: 1 }));
    await assertFails(setDoc(doc(env.authenticatedContext('alice').firestore(), `${HOME}/private/other`), plan));
  });
});

describe('weakest path result', () => {
  const result = { version: 1, result: '{}', updatedAt: 1 };
  const weakest = (who: ReturnType<RulesTestEnvironment['authenticatedContext']>) => doc(who.firestore(), `${HOME}/private/weakest`);

  it('is for the owner only, with the expected fields', async () => {
    const mine = weakest(env.authenticatedContext('alice'));
    await assertSucceeds(setDoc(mine, result));
    await assertSucceeds(getDoc(mine));
    await assertFails(setDoc(mine, { ...result, extra: 1 }));
    await assertFails(setDoc(mine, { ...result, result: 'x'.repeat(100_001) }));
    for (const other of [
      env.authenticatedContext('bob'),
      env.authenticatedContext('device_dev_1', { householdId: 'home_h', deviceId: 'dev_1' }),
      env.authenticatedContext('mallory'),
      env.unauthenticatedContext(),
    ]) {
      await assertFails(getDoc(weakest(other)));
      await assertFails(setDoc(weakest(other), result));
    }
  });
});
