import { readFileSync } from 'node:fs';
import { assertFails, assertSucceeds, initializeTestEnvironment, type RulesTestEnvironment } from '@firebase/rules-unit-testing';
import { collection, doc, getDocs, setDoc, Timestamp, updateDoc } from 'firebase/firestore';
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest';

const HOME = 'households/home_p';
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
    for (const id of ['dev_1', 'dev_2']) {
      await setDoc(doc(db, `${HOME}/devices/${id}`), { active: true, name: 'Hallway', role: 'camera' });
    }
  });
});

const owner = () => env.authenticatedContext('alice').firestore();
const camera = (id = 'dev_1') =>
  env.authenticatedContext(`device_${id}`, { householdId: 'home_p', deviceId: id }).firestore();

const visit = (id: string, startedAt = Date.now(), changes: object = {}) => ({
  version: 1,
  eventId: id,
  householdId: 'home_p',
  deviceId: 'dev_1',
  type: 'person',
  startedAt: Timestamp.fromMillis(startedAt),
  endedAt: null,
  confidence: 0.8,
  clipId: null,
  ...changes,
});
const create = (id: string, data = visit(id), db = camera()) => setDoc(doc(db, `${HOME}/events/${id}`), data);

describe('a person event', () => {
  it('can be written only by the camera that saw it', async () => {
    await assertSucceeds(create('evt_1'));
    await assertSucceeds(updateDoc(doc(camera(), `${HOME}/events/evt_1`), { endedAt: Timestamp.now(), confidence: 0.9 }));
    await assertFails(create('evt_2', visit('evt_2'), camera('dev_2'))); // In another camera's name.
    await assertFails(create('evt_3', visit('evt_3', Date.now(), { type: 'offline' })));
    await assertFails(create('evt_4', visit('evt_4', Date.now(), { extra: 1 })));
    await assertFails(create('evt_5', visit('evt_5'), owner()));
    await assertFails(updateDoc(doc(camera(), `${HOME}/events/evt_1`), { notAPerson: true }));
    await assertFails(updateDoc(doc(camera('dev_2'), `${HOME}/events/evt_1`), { confidence: 0.1 }));
  });

  it('lets the owner say it was not a person, and change nothing else', async () => {
    await create('evt_1');
    await assertSucceeds(updateDoc(doc(owner(), `${HOME}/events/evt_1`), { notAPerson: true }));
    await assertFails(updateDoc(doc(owner(), `${HOME}/events/evt_1`), { confidence: 0 }));
  });

  it('follows the owner settings, which only the owner can change', async () => {
    await assertSucceeds(updateDoc(doc(owner(), `${HOME}/devices/dev_1`), { sensitivity: 'high', alertsOff: true }));
    await assertFails(updateDoc(doc(owner(), `${HOME}/devices/dev_1`), { sensitivity: 'extreme' }));
    await assertFails(updateDoc(doc(camera(), `${HOME}/devices/dev_1`), { alertsOff: false }));
  });

  it('keeps push addresses private to their user', async () => {
    await assertSucceeds(setDoc(doc(owner(), 'users/alice/tokens/t1'), { at: Timestamp.now() }));
    await assertFails(setDoc(doc(owner(), 'users/bob/tokens/t2'), { at: Timestamp.now() }));
    await assertFails(getDocs(collection(env.authenticatedContext('bob').firestore(), 'users/alice/tokens')));
  });

  const notified = async () => {
    let ids: string[] = [];
    await env.withSecurityRulesDisabled(async (context) => {
      ids = (await getDocs(collection(context.firestore(), `${HOME}/notifications`))).docs.map((d) => d.id);
    });
    return ids.sort();
  };
  const settle = () => new Promise((resolve) => setTimeout(resolve, 3000));

  it('notifies once for two quick visits, and again for a later one', async () => {
    const now = Date.now();
    await create('evt_1', visit('evt_1', now));
    await settle();
    await create('evt_2', visit('evt_2', now + 30_000));
    await create('evt_3', visit('evt_3', now + 130_000));
    await settle();
    expect(await notified()).toEqual(['evt_1', 'evt_3']);
    // Neither the owner nor the camera can read or write the server's record.
    await assertFails(getDocs(collection(owner(), `${HOME}/notifications`)));
  });

  it('notifies nobody when alerts are off', async () => {
    await updateDoc(doc(owner(), `${HOME}/devices/dev_1`), { alertsOff: true });
    await create('evt_1');
    await settle();
    expect(await notified()).toEqual([]);
  });
});

describe('a movement event', () => {
  const felt = (id: string, changes: object = {}) =>
    visit(id, Date.now(), { deviceId: 'dev_3', type: 'knock', endedAt: Timestamp.now(), ...changes });
  const sensor = () => env.authenticatedContext('device_dev_3', { householdId: 'home_p', deviceId: 'dev_3' }).firestore();

  beforeEach(() =>
    env.withSecurityRulesDisabled((context) =>
      setDoc(doc(context.firestore(), `${HOME}/devices/dev_3`), { active: true, name: 'Front door', role: 'vibration' }),
    ),
  );

  it('can be written only by the vibration phone that felt it', async () => {
    await assertSucceeds(create('evt_1', felt('evt_1'), sensor()));
    await assertSucceeds(create('evt_2', felt('evt_2', { type: 'forced_entry' }), sensor()));
    await assertFails(create('evt_3', felt('evt_3', { type: 'offline' }), sensor()));
    await assertFails(create('evt_4', felt('evt_4', { type: 'person' }), camera('dev_2')));
    await assertFails(create('evt_5', felt('evt_5', { deviceId: 'dev_1' }), camera())); // A camera phone.
    await assertFails(create('evt_6', felt('evt_6'), owner()));
    await assertFails(updateDoc(doc(sensor(), `${HOME}/events/evt_1`), { confidence: 0.1 }));
  });
});
