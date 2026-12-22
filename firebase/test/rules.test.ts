import { readFileSync } from 'node:fs';
import { assertFails, initializeTestEnvironment, type RulesTestEnvironment } from '@firebase/rules-unit-testing';
import { doc, getDoc, setDoc } from 'firebase/firestore';
import { getBytes, ref, uploadString } from 'firebase/storage';
import { afterAll, beforeAll, describe, it } from 'vitest';

let env: RulesTestEnvironment;

beforeAll(async () => {
  env = await initializeTestEnvironment({
    projectId: 'demo-netprotect',
    firestore: { rules: readFileSync('firestore.rules', 'utf8') },
    storage: { rules: readFileSync('storage.rules', 'utf8') },
  });
});

afterAll(() => env.cleanup());

const users = {
  'a signed-out visitor': () => env.unauthenticatedContext(),
  'a signed-in stranger': () => env.authenticatedContext('stranger'),
};

describe.each(Object.entries(users))('%s', (_, context) => {
  it('cannot read or write the database', async () => {
    const db = context().firestore();
    await assertFails(getDoc(doc(db, 'households/home_01')));
    await assertFails(setDoc(doc(db, 'households/home_01'), { version: 1 }));
  });

  it('cannot read or write storage', async () => {
    const file = ref(context().storage(), 'clips/clip_001.mp4');
    await assertFails(getBytes(file));
    await assertFails(uploadString(file, 'x'));
  });
});
