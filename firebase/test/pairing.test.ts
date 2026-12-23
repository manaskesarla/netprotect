import { readFileSync } from 'node:fs';
import { initializeTestEnvironment, type RulesTestEnvironment } from '@firebase/rules-unit-testing';
import { deleteApp, initializeApp, type FirebaseApp } from 'firebase/app';
import {
  connectAuthEmulator,
  createUserWithEmailAndPassword,
  getAuth,
  sendEmailVerification,
  signInWithCustomToken,
} from 'firebase/auth';
import {
  collection,
  connectFirestoreEmulator,
  doc,
  getDoc,
  getDocs,
  getFirestore,
  serverTimestamp,
  setDoc,
  updateDoc,
} from 'firebase/firestore';
import { connectFunctionsEmulator, getFunctions, httpsCallable } from 'firebase/functions';
import { connectStorageEmulator, getStorage, ref, uploadString } from 'firebase/storage';
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest';

const PROJECT = 'demo-netprotect';
let env: RulesTestEnvironment;
const apps: FirebaseApp[] = [];
let count = 0;

beforeAll(async () => {
  env = await initializeTestEnvironment({ projectId: PROJECT, firestore: { rules: readFileSync('firestore.rules', 'utf8') } });
});
beforeEach(() => env.clearFirestore()); // Also resets the wrong-code counter.
afterAll(async () => {
  await Promise.all(apps.map((app) => deleteApp(app)));
  await env.cleanup();
});

/** One phone's connection to the emulators. */
function phone() {
  const app = initializeApp(
    { apiKey: 'demo-key', projectId: PROJECT, storageBucket: `${PROJECT}.appspot.com` },
    `phone-${Date.now()}-${count++}`,
  );
  apps.push(app);
  const auth = getAuth(app);
  connectAuthEmulator(auth, 'http://127.0.0.1:9099', { disableWarnings: true });
  const db = getFirestore(app);
  connectFirestoreEmulator(db, '127.0.0.1', 8085);
  const functions = getFunctions(app);
  connectFunctionsEmulator(functions, '127.0.0.1', 5001);
  const storage = getStorage(app);
  connectStorageEmulator(storage, '127.0.0.1', 9199);
  const call = async <T>(name: string, data: object = {}) =>
    (await httpsCallable<object, T>(functions, name)(data)).data;
  return { auth, db, storage, call };
}

async function owner() {
  const me = phone();
  const email = `owner-${Date.now()}-${count++}@example.com`;
  const { user } = await createUserWithEmailAndPassword(me.auth, email, 'correct-horse');
  await sendEmailVerification(user);
  const codes = await (await fetch(`http://127.0.0.1:9099/emulator/v1/projects/${PROJECT}/oobCodes`)).json();
  await fetch(codes.oobCodes.findLast((c: { email: string }) => c.email === email).oobLink);
  await user.reload();
  await user.getIdToken(true);
  const { householdId } = await me.call<{ householdId: string }>('createHousehold', { name: 'Home' });
  const newCode = () => me.call<{ secret: string; code: string; expiresInSeconds: number }>('createPairingCode');
  return { ...me, householdId, newCode };
}

type Joined = { householdId: string; deviceId: string; token: string };
let installs = 0;
const install = () => `installation-${String(installs++).padStart(8, '0')}`;
const join = (how: { secret: string } | { code: string }, installationId = install(), device = phone()) =>
  device.call<Joined>('redeemPairingCode', { ...how, installationId, name: 'Hallway', role: 'camera' });

async function pairedPhone(home: Awaited<ReturnType<typeof owner>>) {
  const device = phone();
  const joined = await join({ secret: (await home.newCode()).secret }, install(), device);
  await signInWithCustomToken(device.auth, joined.token);
  return { ...device, ...joined };
}

/** Reads and writes without rules, as the server would. */
async function asServer(work: (db: ReturnType<typeof getFirestore>) => Promise<void>) {
  await env.withSecurityRulesDisabled((context) => work(context.firestore() as never));
}

describe('codes', () => {
  it('are only made for the owner', async () => {
    await expect(phone().call('createPairingCode')).rejects.toThrow('Sign in first');
    const home = await owner();
    const device = await pairedPhone(home);
    await expect(device.call('createPairingCode')).rejects.toThrow('Verify your email');
  });

  it('are stored only as hashes and use unambiguous characters', async () => {
    const home = await owner();
    const made = await home.newCode();
    expect(made.code).toMatch(/^[A-HJ-NP-Z2-9]{8}$/);
    expect(made.expiresInSeconds).toBe(300);
    await asServer(async (db) => {
      const stored = JSON.stringify((await getDoc(doc(db, `pairingCodes/${home.householdId}`))).data());
      expect(stored).not.toContain(made.secret);
      expect(stored).not.toContain(made.code);
    });
  });

  it('work by QR secret or typed code, once', async () => {
    const home = await owner();
    const first = await home.newCode();
    await expect(join({ secret: first.secret })).resolves.toMatchObject({ householdId: home.householdId });
    await expect(join({ secret: first.secret })).rejects.toThrow('already been used');
    const second = await home.newCode();
    await expect(join({ code: ` ${second.code.toLowerCase().replace(/(.{4})/, '$1-')} ` })).resolves.toBeDefined();
  });

  it('are refused when made up, cancelled or expired', async () => {
    const home = await owner();
    await expect(join({ code: 'ABCDEFGH' })).rejects.toThrow('not valid');
    const old = await home.newCode();
    const current = await home.newCode();
    await expect(join({ secret: old.secret })).rejects.toThrow('not valid');
    await asServer((db) => updateDoc(doc(db, `pairingCodes/${home.householdId}`), { expiresAt: new Date(Date.now() - 1000) }));
    await expect(join({ secret: current.secret })).rejects.toThrow('expired');
  });

  it('are refused after too many wrong tries', async () => {
    const guesser = phone();
    for (let i = 0; i < 10; i++) await expect(join({ code: 'ABCDEFGH' }, install(), guesser)).rejects.toThrow('not valid');
    await expect(join({ code: 'ABCDEFGH' }, install(), guesser)).rejects.toThrow('Too many');
  });
});

describe('joining', () => {
  it('lets only one of two phones use a code', async () => {
    const home = await owner();
    const { secret } = await home.newCode();
    const results = await Promise.allSettled([join({ secret }), join({ secret })]);
    expect(results.filter((r) => r.status === 'fulfilled')).toHaveLength(1);
  });

  it('lets the same installation retry after a lost reply', async () => {
    const home = await owner();
    const { secret } = await home.newCode();
    const installation = install();
    const first = await join({ secret }, installation);
    expect((await join({ secret }, installation)).deviceId).toBe(first.deviceId);
  });

  it('refuses a sixth phone, and frees the place when one is removed', async () => {
    const home = await owner();
    const paired = [];
    for (let i = 0; i < 5; i++) paired.push(await join({ secret: (await home.newCode()).secret }));
    await expect(join({ secret: (await home.newCode()).secret })).rejects.toThrow('already has 5 phones');
    await home.call('removeDevice', { deviceId: paired[0].deviceId });
    await expect(join({ secret: (await home.newCode()).secret })).resolves.toBeDefined();
  });
});

describe('a paired phone', () => {
  it('is not the owner', async () => {
    const home = await owner();
    const device = await pairedPhone(home);
    const at = `households/${home.householdId}`;
    await expect(getDoc(doc(device.db, `${at}/devices/${device.deviceId}`))).resolves.toBeDefined();
    await expect(updateDoc(doc(device.db, `${at}/devices/${device.deviceId}`), { status: 'online', lastSeenAt: serverTimestamp() })).resolves.toBeUndefined();
    await expect(getDocs(collection(device.db, `${at}/members`))).rejects.toThrow();
    await expect(getDocs(collection(device.db, `${at}/devices`))).rejects.toThrow();
    await expect(updateDoc(doc(device.db, `${at}/devices/${device.deviceId}`), { name: 'Mine' })).rejects.toThrow();
    await expect(updateDoc(doc(device.db, `${at}/devices/${device.deviceId}`), { active: true })).rejects.toThrow();
    await expect(updateDoc(doc(device.db, at), { name: 'Mine' })).rejects.toThrow();
  });

  it('loses access as soon as it is removed, even with its old token', async () => {
    const home = await owner();
    const device = await pairedPhone(home);
    const at = `households/${home.householdId}`;
    await home.call('removeDevice', { deviceId: device.deviceId });

    await expect(getDoc(doc(device.db, at))).rejects.toThrow();
    await expect(getDoc(doc(device.db, `${at}/devices/${device.deviceId}`))).rejects.toThrow();
    await expect(setDoc(doc(device.db, `${at}/devices/${device.deviceId}`), { status: 'online', lastSeenAt: serverTimestamp() }, { merge: true })).rejects.toThrow();
    await expect(uploadString(ref(device.storage, `${at}/clips/clip_001.mp4`), 'x')).rejects.toThrow();
    await expect(device.auth.currentUser!.getIdToken(true)).rejects.toThrow();
  });

  it('cannot be removed by another household', async () => {
    const home = await owner();
    const other = await owner();
    const device = await pairedPhone(home);
    await expect(other.call('removeDevice', { deviceId: device.deviceId })).rejects.toThrow('Unknown phone');
  });

  it('is cut off when the household is deleted', async () => {
    const home = await owner();
    const device = await pairedPhone(home);
    await home.newCode();
    await home.call('deleteHousehold', { name: 'Home' });
    await expect(device.auth.currentUser!.getIdToken(true)).rejects.toThrow();
    await asServer(async (db) => {
      expect((await getDoc(doc(db, `pairingCodes/${home.householdId}`))).exists()).toBe(false);
      expect((await getDocs(collection(db, `households/${home.householdId}/devices`))).size).toBe(0);
    });
  });
});

describe('asking for a live view', () => {
  const watch = (who: { call: ReturnType<typeof phone>['call'] }, deviceId: string) =>
    who.call<{ sessionId: string }>('requestLiveView', { deviceId, quality: 'single' });

  it('is refused to anyone outside the household', async () => {
    const home = await owner();
    const camera = await pairedPhone(home);
    await expect(watch(phone(), camera.deviceId)).rejects.toThrow('Sign in first');
    await expect(watch(camera, camera.deviceId)).rejects.toThrow('Only a member');
    const stranger = await owner();
    await expect(watch(stranger, camera.deviceId)).rejects.toThrow('Unknown camera');
  });

  it('gives relay access to the two ends only, and ends with the camera', async () => {
    const home = await owner();
    const camera = await pairedPhone(home);
    const { sessionId } = await watch(home, camera.deviceId);
    const session = `households/${home.householdId}/sessions/${sessionId}`;
    await expect(home.call('relayAccess', { sessionId })).resolves.toHaveProperty('iceServers');
    await expect(camera.call('relayAccess', { sessionId })).resolves.toHaveProperty('iceServers');
    const other = await pairedPhone(home);
    await expect(other.call('relayAccess', { sessionId })).rejects.toThrow('not part');

    // Asking again replaces the earlier session rather than taking a second place.
    await watch(home, camera.deviceId);
    expect((await getDoc(doc(home.db, session))).get('state')).toBe('ended');
    await expect(home.call('relayAccess', { sessionId })).rejects.toThrow('not part');

    const last = await watch(home, camera.deviceId);
    await home.call('removeDevice', { deviceId: camera.deviceId });
    const after = await getDoc(doc(home.db, `households/${home.householdId}/sessions/${last.sessionId}`));
    expect(after.get('state')).toBe('ended');
    await expect(watch(home, camera.deviceId)).rejects.toThrow('Unknown camera');
  });

  it('allows two viewers on a camera at most', async () => {
    const home = await owner();
    const camera = await pairedPhone(home);
    await asServer(async (db) => {
      for (const viewerId of ['one', 'two']) {
        await setDoc(doc(db, `households/${home.householdId}/sessions/${viewerId}`), {
          deviceId: camera.deviceId,
          viewerId,
          state: 'live',
          expiresAt: new Date(Date.now() + 60_000),
        });
      }
    });
    await expect(watch(home, camera.deviceId)).rejects.toThrow('already watching');
  });
});
