/**
 * Where the plan is kept. In the Android app it is exchanged with the app through messages;
 * in a browser it is kept in the browser's own storage. Nothing else touches files.
 */
import type { Sensor } from './sensors';
import type { PhoneStatus } from './fog';
import { parsePlacements, type Camera, type Placement } from './placement';
import { emptyPlan, MAX_PLAN_CHARACTERS, parsePlan, serialize, type Plan } from './plan';

export type Loaded = {
  plan: Plan;
  placements: Placement[];
  /** The household's camera phones, or null in a browser, where any number can be made up. */
  cameras: Camera[] | null;
  /** What was last seen, as saved by the fog view. */
  fog: string | null;
  /** The last weakest path result. */
  weakest: string | null;
  /** Vibration phones. Only the app has any. */
  sensors?: Sensor[];
};

/** Sent by the app while the page is open. */
export type Update =
  | { type: 'health'; offline: boolean; sensors: Sensor[]; phones: (PhoneStatus & Camera)[] }
  | { type: 'plan'; plan: Plan; placements: Placement[] };

export interface Host {
  load(): Promise<Loaded>;
  save(plan: Plan, ready: boolean, placements: Placement[]): void;
  exportFile(plan: Plan): void;
  saveFog(memory: string): void;
  saveWeakest(result: string): void;
  /** Phone health and changes made on another phone. A browser has neither. */
  watch(changed: (update: Update) => void): void;
}

/** The app adds this object for this page only. */
type AppPort = { postMessage(message: string): void; onmessage: ((event: { data: string }) => void) | null };

const isCamera = (c: unknown): c is Camera => {
  const camera = c as Camera;
  return typeof camera?.id === 'string' && /^dev_[a-z0-9_]+$/.test(camera.id) && typeof camera.name === 'string' &&
    [camera.horizontalFov, camera.verticalFov].every((v) => v === undefined || (Number.isFinite(v) && v > 0 && v < 180));
};

const isPhone = (p: unknown): p is PhoneStatus & Camera => {
  const phone = p as PhoneStatus & Camera;
  const health = phone?.health;
  return isCamera(phone) && (phone.status === null || typeof phone.status === 'string') &&
    (phone.lastSeenAt === null || Number.isFinite(phone.lastSeenAt)) &&
    (health === null || (typeof health?.recording === 'boolean' && typeof health.healthState === 'string' &&
      typeof health.stoppedForHeat === 'boolean'));
};

const timeOrNull = (t: unknown) => t === null || Number.isFinite(t);
const areSensors = (list: unknown): list is Sensor[] =>
  Array.isArray(list) && list.every((s: Sensor) =>
    typeof s?.id === 'string' && /^dev_[a-z0-9_]+$/.test(s.id) && typeof s.name === 'string' && typeof s.listening === 'boolean' &&
    (s.status === null || typeof s.status === 'string') && timeOrNull(s.lastSeenAt) && timeOrNull(s.lastEventAt));

export function readUpdate(data: string, householdId: string): Update {
  const message = JSON.parse(data) as Record<string, unknown>;
  const { type, offline, phones, plan, placements, sensors = [] } = message;
  if (type === 'health' && typeof offline === 'boolean' && Array.isArray(phones) && phones.every(isPhone) && areSensors(sensors)) {
    return { type, offline, phones, sensors };
  }
  if (type === 'plan' && typeof plan === 'string' && (placements === null || typeof placements === 'string')) {
    return { type, plan: { ...parsePlan(plan), householdId }, placements: placements === null ? [] : parsePlacements(placements) };
  }
  throw new Error('Unknown message from the app.');
}

/** The app's first message: the saved plan and camera positions, if any, and the phones. */
export function readLoadMessage(data: string): Loaded & { householdId: string } {
  const message = JSON.parse(data) as Record<string, unknown>;
  const { type, householdId, plan, placements, cameras, fog, weakest, sensors = [] } = message;
  const unknown = new Error('Unknown message from the app.');
  if (type !== 'load' || typeof householdId !== 'string' || !/^home_[a-z0-9_]+$/.test(householdId)) throw unknown;
  if ((plan !== null && typeof plan !== 'string') || (placements !== null && typeof placements !== 'string')) throw unknown;
  if (!Array.isArray(cameras) || !cameras.every(isCamera) || (fog !== null && typeof fog !== 'string')) throw unknown;
  if (weakest !== null && typeof weakest !== 'string') throw unknown;
  if (!areSensors(sensors)) throw unknown;
  return {
    householdId,
    plan: plan === null ? emptyPlan(householdId) : { ...parsePlan(plan), householdId },
    placements: placements === null ? [] : parsePlacements(placements),
    cameras,
    fog,
    weakest,
    sensors,
  };
}

function appHost(port: AppPort): Host {
  let householdId = '';
  const send = (message: object) => port.postMessage(JSON.stringify(message));
  return {
    load: () =>
      new Promise((resolve, reject) => {
        port.onmessage = (event) => {
          try {
            const loaded = readLoadMessage(event.data);
            householdId = loaded.householdId;
            resolve(loaded);
          } catch (error) {
            reject(error as Error);
          }
        };
        send({ type: 'ready' });
      }),
    save: (plan, ready, placements) =>
      send({ type: 'save', plan: serialize(plan), ready, placements: JSON.stringify(placements) }),
    exportFile: (plan) => send({ type: 'export', plan: serialize(plan) }),
    saveFog: (memory) => send({ type: 'fog', memory }),
    saveWeakest: (result) => send({ type: 'weakest', result }),
    watch(changed) {
      port.onmessage = (event) => changed(readUpdate(event.data, householdId));
      send({ type: 'watch' });
    },
  };
}

const KEY = 'netprotect.house';
const PLACEMENTS_KEY = 'netprotect.placements';
const FOG_KEY = 'netprotect.fog';
const WEAKEST_KEY = 'netprotect.weakest';

function browserHost(): Host {
  return {
    async load() {
      const saved = localStorage.getItem(KEY);
      const placed = localStorage.getItem(PLACEMENTS_KEY);
      return {
        plan: saved && saved.length <= MAX_PLAN_CHARACTERS ? parsePlan(saved) : emptyPlan(),
        placements: placed ? parsePlacements(placed) : [],
        cameras: null,
        fog: localStorage.getItem(FOG_KEY),
        weakest: localStorage.getItem(WEAKEST_KEY),
      };
    },
    save(plan, _ready, placements) {
      localStorage.setItem(KEY, serialize(plan));
      localStorage.setItem(PLACEMENTS_KEY, JSON.stringify(placements));
    },
    exportFile(plan) {
      const link = document.createElement('a');
      link.href = URL.createObjectURL(new Blob([JSON.stringify(plan, null, 2)], { type: 'application/json' }));
      link.download = 'house.json';
      link.click();
      setTimeout(() => URL.revokeObjectURL(link.href), 1000);
    },
    saveFog: (memory) => localStorage.setItem(FOG_KEY, memory),
    saveWeakest: (result) => localStorage.setItem(WEAKEST_KEY, result),
    watch() {},
  };
}

export function createHost(): Host {
  const port = (window as { netprotect?: AppPort }).netprotect;
  return port ? appHost(port) : browserHost();
}
