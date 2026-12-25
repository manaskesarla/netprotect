/**
 * The security review's sweep: one household full of data, and everyone who must not reach it.
 * Then the household is deleted and nothing of it may be left.
 */
import { readFileSync } from 'node:fs';
import { initializeTestEnvironment, type RulesTestEnvironment } from '@firebase/rules-unit-testing';
import { deleteApp, initializeApp, type FirebaseApp } from 'firebase/app';
import { connectAuthEmulator, createUserWithEmailAndPassword, getAuth, sendEmailVerification, signInWithCustomToken } from 'firebase/auth';
import { connectFirestoreEmulator, deleteDoc, doc, getDoc, getFirestore, setDoc, Timestamp, updateDoc } from 'firebase/firestore';
import { connectFunctionsEmulator, getFunctions, httpsCallable } from 'firebase/functions';
import { connectStorageEmulator, getBytes, getStorage, ref, uploadBytes } from 'firebase/storage';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';

const PROJECT = 'demo-netprotect';
const BUCKET = `${PROJECT}.appspot.com`;
let env: RulesTestEnvironment;
const apps: FirebaseApp[] = [];
let count = 0;

function phone() {
  const app = initializeApp({ apiKey: 'demo-key', projectId: PROJECT, storageBucket: BUCKET }, `sweep-${Date.now()}-${count++}`);
  apps.push(app);
  const auth = getAuth(app);
  connectAuthEmulator(auth, 'http://127.0.0.1:9099', { disableWarnings: true });
  const db = getFirestore(app);
  connectFirestoreEmulator(db, '127.0.0.1', 8085);
  const functions = getFunctions(app);
  connectFunctionsEmulator(functions, '127.0.0.1', 5001);
  const storage = getStorage(app);
  connectStorageEmulator(storage, '127.0.0.1', 9199);
  const call = async <T>(name: string, data: object = {}) => (await httpsCallable<object, T>(functions, name)(data)).data;
  return { auth, db, storage, call };
}
type Phone = ReturnType<typeof phone>;

async function owner() {
  const me = phone();
  const email = `sweep-${Date.now()}-${count++}@example.com`;
  const { user } = await createUserWithEmailAndPassword(me.auth, email, 'correct-horse');
  await sendEmailVerification(user);
  const codes = await (await fetch(`http://127.0.0.1:9099/emulator/v1/projects/${PROJECT}/oobCodes`)).json();
  await fetch(codes.oobCodes.findLast((c: { email: string }) => c.email === email).oobLink);
  await user.reload();
  await user.getIdToken(true);
  const { householdId } = await me.call<{ householdId: string }>('createHousehold', { name: 'Home' });
  return { ...me, uid: user.uid, householdId };
}

async function paired(home: Awaited<ReturnType<typeof owner>>) {
  const device = phone();
  const { secret } = await home.call<{ secret: string }>('createPairingCode');
  const joined = await device.call<{ deviceId: string; token: string }>('redeemPairingCode', {
    secret, installationId: `installation-${Date.now()}-${count++}`, name: 'Hall', role: 'camera',
  });
  await signInWithCustomToken(device.auth, joined.token);
  return { ...device, ...joined };
}

let home: Awaited<ReturnType<typeof owner>>;
let stranger: Awaited<ReturnType<typeof owner>>;
let camera: Awaited<ReturnType<typeof paired>>;
let outsiders: [string, Phone][];
let records: string[];
let clipFile: string;

beforeAll(async () => {
  env = await initializeTestEnvironment({ projectId: PROJECT, firestore: { rules: readFileSync('firestore.rules', 'utf8') } });
  await env.clearFirestore();
  home = await owner();
  stranger = await owner();
  camera = await paired(home);
  const removed = await paired(home);
  const other = await paired(stranger);

  // One record of every kind the app keeps.
  const at = `households/${home.householdId}`;
  records = [
    at,
    `${at}/members/${home.uid}`,
    `${at}/devices/${camera.deviceId}`,
    `${at}/events/evt_1`,
    `${at}/clips/clip_1`,
    `${at}/sessions/session1`,
    `${at}/tracks/evt_1`,
    `${at}/private/house`,
    `${at}/private/weakest`,
    `${at}/keys/bb_${'a'.repeat(32)}`,
    `${at}/peers/${camera.deviceId}`,
    `${at}/usage/2026-01-01`,
    `users/${home.uid}`,
    `users/${home.uid}/tokens/token1`,
    `pairingCodes/${home.householdId}`,
  ];
  await env.withSecurityRulesDisabled(async (server) => {
    const db = server.firestore();
    for (const path of records.slice(3)) {
      if (path.startsWith('users/') && !path.includes('tokens')) continue;
      await setDoc(doc(db, path), {
        version: 1, deviceId: camera.deviceId, eventId: 'evt_1', viewerId: home.uid, state: 'requested', clipId: null,
        expiresAt: Timestamp.fromMillis(Date.now() + 3_600_000),
      });
    }
  });
  clipFile = `households/${home.householdId}/clips/clip_1.mp4`;
  const put = await fetch(`http://127.0.0.1:9199/upload/storage/v1/b/${BUCKET}/o?uploadType=media&name=${encodeURIComponent(clipFile)}`, {
    method: 'POST', headers: { Authorization: 'Bearer owner', 'Content-Type': 'video/mp4' }, body: 'not really a video',
  });
  expect(put.ok).toBe(true);

  await home.call('removeDevice', { deviceId: removed.deviceId });
  outsiders = [
    ['signed out', phone()],
    ['another owner', stranger],
    ["another household's phone", other],
    ['a removed phone', removed],
  ];
});
afterAll(async () => {
  await Promise.all(apps.map((app) => deleteApp(app)));
  await env.cleanup();
});

/** True if the rules or the server said no. Anything else is a failure of the test. */
async function refused(work: Promise<unknown>) {
  try {
    await work;
    return false;
  } catch (error) {
    const code = (error as { code?: string }).code ?? '';
    if (/permission-denied|unauthorized|unauthenticated|failed-precondition|not-found|invalid-argument/.test(code)) return true;
    throw error;
  }
}

describe('everyone outside the household', () => {
  it('can read, change and delete none of its records', async () => {
    const reached: string[] = [];
    for (const [who, client] of outsiders) {
      for (const path of records) {
        const target = doc(client.db, path);
        if (!(await refused(getDoc(target)))) reached.push(`${who} read ${path}`);
        if (!(await refused(updateDoc(target, { name: 'x' })))) reached.push(`${who} changed ${path}`);
        if (!(await refused(setDoc(target, { version: 1 })))) reached.push(`${who} replaced ${path}`);
        if (!(await refused(deleteDoc(target)))) reached.push(`${who} deleted ${path}`);
      }
      if (!(await refused(getBytes(ref(client.storage, clipFile))))) reached.push(`${who} fetched a clip`);
      const upload = uploadBytes(ref(client.storage, clipFile.replace('clip_1', 'clip_2')), new Uint8Array(4), { contentType: 'video/mp4' });
      if (!(await refused(upload))) reached.push(`${who} uploaded a clip`);
    }
    expect(reached).toEqual([]);
  });

  it('gets nothing from any server function', async () => {
    const calls: [string, object][] = [
      ['createPairingCode', {}],
      ['removeDevice', { deviceId: camera.deviceId }],
      ['deleteClip', { clipId: 'clip_1' }],
      ['requestUpload', { clipId: 'clip_1' }],
      ['finishUpload', { clipId: 'clip_1' }],
      ['requestLiveView', { deviceId: camera.deviceId, quality: 'single' }],
      ['relayAccess', { sessionId: 'session1' }],
    ];
    const allowed: string[] = [];
    for (const [who, client] of outsiders) {
      for (const [name, data] of calls) {
        // Another owner may call these for their own home, which reaches nothing of this one.
        if (who === 'another owner' && (name === 'createPairingCode' || name === 'deleteClip')) continue;
        if (!(await refused(client.call(name, data)))) allowed.push(`${who} called ${name}`);
      }
    }
    expect(allowed).toEqual([]);
  });

  it('leaves the household as it was', async () => {
    await env.withSecurityRulesDisabled(async (server) => {
      const db = server.firestore();
      expect((await getDoc(doc(db, records[2]!))).get('active')).toBe(true);
      expect((await getDoc(doc(db, records[4]!))).exists()).toBe(true);
    });
    await expect(getBytes(ref(home.storage, clipFile))).resolves.toBeDefined();
  });
});

describe('deleting the household', () => {
  /** Every document under a place, including ones whose parent is missing. */
  async function everything(parent = ''): Promise<string[]> {
    const root = `projects/${PROJECT}/databases/(default)/documents`;
    const api = `http://127.0.0.1:8085/v1/${root}${parent}`;
    const headers = { Authorization: 'Bearer owner' };
    const { collectionIds = [] } = await (await fetch(`${api}:listCollectionIds`, { method: 'POST', headers })).json();
    const found: string[] = [];
    for (const collection of collectionIds) {
      const { documents = [] } = await (await fetch(`${api}/${collection}?showMissing=true&pageSize=300`, { headers })).json();
      for (const { name, fields, createTime } of documents) {
        const path = name.slice(root.length);
        if (fields || createTime) found.push(path);
        found.push(...(await everything(path)));
      }
    }
    return found;
  }

  it('leaves no record, file or phone account behind', async () => {
    const before = await everything();
    expect(before).toContain(`/users/${home.uid}/tokens/token1`);
    await home.call('deleteHousehold', { name: 'Home' });
    const left = (await everything()).filter((path) => path.includes(home.householdId) || path.includes(home.uid));
    expect(left).toEqual([]);
    const listed = await (await fetch(`http://127.0.0.1:9199/storage/v1/b/${BUCKET}/o?prefix=households/${home.householdId}/`, {
      headers: { Authorization: 'Bearer owner' },
    })).json();
    expect(listed.items ?? []).toEqual([]);
    await expect(camera.auth.currentUser!.getIdToken(true)).rejects.toThrow();
  });
});
