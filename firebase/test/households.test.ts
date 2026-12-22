import { readFileSync } from 'node:fs';
import { initializeTestEnvironment, type RulesTestEnvironment } from '@firebase/rules-unit-testing';
import { deleteApp, initializeApp, type FirebaseApp } from 'firebase/app';
import { connectAuthEmulator, createUserWithEmailAndPassword, getAuth, sendEmailVerification } from 'firebase/auth';
import { collection, doc, getDoc, getDocs, setDoc } from 'firebase/firestore';
import { connectFunctionsEmulator, getFunctions, httpsCallable } from 'firebase/functions';
import { listAll, ref, uploadString } from 'firebase/storage';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';

const PROJECT = 'demo-netprotect';
let env: RulesTestEnvironment;
const apps: FirebaseApp[] = [];

beforeAll(async () => {
  env = await initializeTestEnvironment({
    projectId: PROJECT,
    firestore: { rules: readFileSync('firestore.rules', 'utf8') },
    storage: { rules: readFileSync('storage.rules', 'utf8') },
  });
  await env.clearFirestore();
});

afterAll(async () => {
  await Promise.all(apps.map((app) => deleteApp(app)));
  await env.cleanup();
});

/** A signed-in app user talking to the emulators, as a phone would. */
async function newUser(email: string, { verified = true } = {}) {
  const app = initializeApp({ apiKey: 'demo-key', projectId: PROJECT }, email);
  apps.push(app);
  const auth = getAuth(app);
  connectAuthEmulator(auth, 'http://127.0.0.1:9099', { disableWarnings: true });
  const functions = getFunctions(app);
  connectFunctionsEmulator(functions, '127.0.0.1', 5001);
  const { user } = await createUserWithEmailAndPassword(auth, email, 'correct-horse');

  if (verified) {
    await sendEmailVerification(user);
    const codes = await (await fetch(`http://127.0.0.1:9099/emulator/v1/projects/${PROJECT}/oobCodes`)).json();
    const mail = codes.oobCodes.findLast((c: { email: string }) => c.email === email);
    await fetch(mail.oobLink);
    await user.reload();
    await user.getIdToken(true);
  }

  return {
    uid: user.uid,
    create: (name: string) =>
      httpsCallable<{ name: string }, { householdId: string }>(functions, 'createHousehold')({ name }),
    remove: (name: string) => httpsCallable(functions, 'deleteHousehold')({ name }),
  };
}

/** Reads the database and storage without rules, to see what really exists. */
async function asServer<T>(work: (db: ReturnType<typeof adminDb>, storage: ReturnType<typeof adminStorage>) => Promise<T>) {
  let result!: T;
  await env.withSecurityRulesDisabled(async (context) => {
    result = await work(context.firestore(), context.storage(`gs://${PROJECT}.appspot.com`));
  });
  return result;
}
const adminDb = () => env.unauthenticatedContext().firestore();
// The server's default bucket in the emulators. A real project supplies its own.
const adminStorage = () => env.unauthenticatedContext().storage(`gs://${PROJECT}.appspot.com`);

describe('createHousehold', () => {
  it('creates one household when called twice at once', async () => {
    const owner = await newUser('double@example.com');
    const [first, second] = await Promise.all([owner.create('Home'), owner.create('Home')]);
    expect(first.data.householdId).toBe(second.data.householdId);

    await asServer(async (db) => {
      const households = (await getDocs(collection(db, 'households'))).docs;
      expect(households.filter((h) => h.get('ownerId') === owner.uid)).toHaveLength(1);
      expect((await getDoc(doc(db, `households/${first.data.householdId}/members/${owner.uid}`))).get('role')).toBe('owner');
      expect((await getDoc(doc(db, `users/${owner.uid}`))).get('householdId')).toBe(first.data.householdId);
    });
  });

  it('refuses an unverified user', async () => {
    const stranger = await newUser('unverified@example.com', { verified: false });
    await expect(stranger.create('Home')).rejects.toThrow('Verify your email');
  });
});

describe('deleteHousehold', () => {
  it('removes every record and file, and leaves other households alone', async () => {
    const owner = await newUser('delete@example.com');
    const other = await newUser('keep@example.com');
    const id = (await owner.create('Home')).data.householdId;
    const otherId = (await other.create('Home')).data.householdId;

    // Add data of the kinds later steps will store.
    await asServer(async (db, storage) => {
      for (const home of [id, otherId]) {
        for (const path of ['devices/dev_a1', 'events/evt_001', 'housePlan/current', 'devices/dev_a1/health/latest']) {
          await setDoc(doc(db, `households/${home}/${path}`), { version: 1 });
        }
        await uploadString(ref(storage, `households/${home}/clips/clip_001.mp4`), 'x');
      }
    });

    await expect(owner.remove('Wrong name')).rejects.toThrow('does not match');
    await owner.remove('Home');
    await owner.remove('Home'); // A retry is harmless.

    await asServer(async (db, storage) => {
      for (const path of ['', '/members/' + owner.uid, '/devices/dev_a1', '/events/evt_001', '/housePlan/current', '/devices/dev_a1/health/latest']) {
        expect((await getDoc(doc(db, `households/${id}${path}`))).exists(), path).toBe(false);
      }
      expect((await getDoc(doc(db, `users/${owner.uid}`))).exists()).toBe(false);
      expect((await listAll(ref(storage, `households/${id}/clips`))).items).toHaveLength(0);

      expect((await getDoc(doc(db, `households/${otherId}/devices/dev_a1`))).exists()).toBe(true);
      expect((await listAll(ref(storage, `households/${otherId}/clips`))).items).toHaveLength(1);
    });
  });
});
