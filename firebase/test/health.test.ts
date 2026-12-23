import { readFileSync } from 'node:fs';
import { assertFails, assertSucceeds, initializeTestEnvironment, type RulesTestEnvironment } from '@firebase/rules-unit-testing';
import { collection, doc, getDoc, getDocs, serverTimestamp, setDoc, Timestamp, updateDoc } from 'firebase/firestore';
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest';

const PROJECT = 'demo-netprotect';
const HOME = 'households/home_h';
const DEVICE = `${HOME}/devices/dev_h1`;
let env: RulesTestEnvironment;

beforeAll(async () => {
  env = await initializeTestEnvironment({ projectId: PROJECT, firestore: { rules: readFileSync('firestore.rules', 'utf8') } });
});
afterAll(() => env.cleanup());

const report = (changes: object = {}) => ({
  version: 1,
  deviceId: 'dev_h1',
  batteryPercent: 80,
  charging: true,
  batteryTemperature: 30,
  freeStorageGb: 10,
  recording: true,
  healthState: 'normal',
  stoppedForHeat: false,
  ...changes,
});

async function asServer<T>(work: (db: ReturnType<typeof phoneDb>) => Promise<T>) {
  let result!: T;
  await env.withSecurityRulesDisabled(async (context) => {
    result = await work(context.firestore());
  });
  return result;
}

beforeEach(async () => {
  await env.clearFirestore();
  await asServer(async (db) => {
    await setDoc(doc(db, HOME), { version: 1, name: 'Home', ownerId: 'alice', deleting: false });
    await setDoc(doc(db, `${HOME}/members/alice`), { version: 1, role: 'owner' });
    await setDoc(doc(db, DEVICE), { version: 1, name: 'Hall', role: 'camera', active: true, status: 'online', lastSeenAt: Timestamp.now() });
  });
});

const phoneDb = () =>
  env.authenticatedContext('device_dev_h1', { householdId: 'home_h', deviceId: 'dev_h1' }).firestore();

const send = (changes: object = {}) =>
  updateDoc(doc(phoneDb(), DEVICE), { status: 'online', lastSeenAt: serverTimestamp(), health: report(changes) });

const events = () => asServer(async (db) => (await getDocs(collection(db, `${HOME}/events`))).docs.map((d) => d.data()));

/** Server triggers run after the write returns. */
async function eventually(check: () => Promise<void>) {
  for (let attempt = 0; ; attempt++) {
    try {
      return await check();
    } catch (error) {
      if (attempt > 40) throw error;
      await new Promise((resolve) => setTimeout(resolve, 250));
    }
  }
}
const settle = () => new Promise((resolve) => setTimeout(resolve, 2000));

/** What the scheduler does every minute in a real project. The emulator serves the job over HTTP. */
async function runOfflineCheck() {
  const ran = await fetch(`http://127.0.0.1:5001/${PROJECT}/us-central1/checkOffline-0`, { method: 'POST' });
  expect(ran.ok).toBe(true);
}

describe('a phone report', () => {
  it('can be written by its own phone, with known fields only', async () => {
    await assertSucceeds(send());
    await assertSucceeds(send({ horizontalFov: 48.5, verticalFov: 77.3 }));
    await assertFails(send({ secret: 'x' }));
    await assertFails(updateDoc(doc(phoneDb(), DEVICE), { lastSeenAt: serverTimestamp(), batteryAlerted: [] }));
    await assertFails(setDoc(doc(phoneDb(), `${HOME}/events/fake`), { type: 'offline' }));
  });

  it('raises events the owner can read and others cannot', async () => {
    await send({ batteryPercent: 19, charging: false });
    await eventually(async () => expect((await events()).map((e) => e.type)).toEqual(['low_battery']));
    await send({ batteryPercent: 18, charging: false });
    await send({ batteryPercent: 4, charging: false });
    await eventually(async () => expect(await events()).toHaveLength(2));
    await send({ batteryPercent: 4, charging: false, healthState: 'too_hot', stoppedForHeat: true });
    await eventually(async () => expect((await events()).map((e) => e.type)).toContain('overheat'));
    await settle();
    expect(await events()).toHaveLength(3);

    const owner = env.authenticatedContext('alice').firestore();
    await assertSucceeds(getDocs(collection(owner, `${HOME}/events`)));
    await assertFails(getDocs(collection(env.authenticatedContext('bob').firestore(), `${HOME}/events`)));
    await assertFails(getDocs(collection(phoneDb(), `${HOME}/events`)));
  });
});

describe('a silent phone', () => {
  const silentFor = (ms: number) =>
    asServer((db) => updateDoc(doc(db, DEVICE), { lastSeenAt: Timestamp.fromMillis(Date.now() - ms) }));
  const status = () => asServer(async (db) => (await getDoc(doc(db, DEVICE))).get('status'));

  it('is left alone for under 3 minutes', async () => {
    await silentFor(150_000);
    await runOfflineCheck();
    await settle();
    expect(await status()).toBe('online');
    expect(await events()).toHaveLength(0);
  });

  it('gets one offline event, closed when reports return', async () => {
    await silentFor(200_000);
    await runOfflineCheck();
    await eventually(async () => expect(await status()).toBe('offline'));
    await runOfflineCheck();
    await settle();
    let found = await events();
    expect(found.map((e) => e.type)).toEqual(['offline']);
    expect(found[0].endedAt).toBeNull();

    await send();
    await eventually(async () => expect((await events())[0].endedAt).not.toBeNull());
    found = await events();
    expect(found).toHaveLength(1);
  });
});
