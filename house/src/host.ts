/**
 * Where the plan is kept. In the Android app it is exchanged with the app through messages;
 * in a browser it is kept in the browser's own storage. Nothing else touches files.
 */
import { parsePlacements, type Camera, type Placement } from './placement';
import { emptyPlan, MAX_PLAN_CHARACTERS, parsePlan, serialize, type Plan } from './plan';

export type Loaded = {
  plan: Plan;
  placements: Placement[];
  /** The household's camera phones, or null in a browser, where any number can be made up. */
  cameras: Camera[] | null;
};

export interface Host {
  load(): Promise<Loaded>;
  save(plan: Plan, ready: boolean, placements: Placement[]): void;
  exportFile(plan: Plan): void;
}

/** The app adds this object for this page only. */
type AppPort = { postMessage(message: string): void; onmessage: ((event: { data: string }) => void) | null };

const isCamera = (c: unknown): c is Camera => {
  const camera = c as Camera;
  return typeof camera?.id === 'string' && /^dev_[a-z0-9_]+$/.test(camera.id) && typeof camera.name === 'string' &&
    [camera.horizontalFov, camera.verticalFov].every((v) => v === undefined || (Number.isFinite(v) && v > 0 && v < 180));
};

/** The one message the app sends: the saved plan and camera positions, if any, and the phones. */
export function readLoadMessage(data: string): Loaded & { householdId: string } {
  const message = JSON.parse(data) as Record<string, unknown>;
  const { type, householdId, plan, placements, cameras } = message;
  const unknown = new Error('Unknown message from the app.');
  if (type !== 'load' || typeof householdId !== 'string' || !/^home_[a-z0-9_]+$/.test(householdId)) throw unknown;
  if ((plan !== null && typeof plan !== 'string') || (placements !== null && typeof placements !== 'string')) throw unknown;
  if (!Array.isArray(cameras) || !cameras.every(isCamera)) throw unknown;
  return {
    householdId,
    plan: plan === null ? emptyPlan(householdId) : { ...parsePlan(plan), householdId },
    placements: placements === null ? [] : parsePlacements(placements),
    cameras,
  };
}

function appHost(port: AppPort): Host {
  const send = (message: object) => port.postMessage(JSON.stringify(message));
  return {
    load: () =>
      new Promise((resolve, reject) => {
        port.onmessage = (event) => {
          try {
            resolve(readLoadMessage(event.data));
          } catch (error) {
            reject(error as Error);
          }
        };
        send({ type: 'ready' });
      }),
    save: (plan, ready, placements) =>
      send({ type: 'save', plan: serialize(plan), ready, placements: JSON.stringify(placements) }),
    exportFile: (plan) => send({ type: 'export', plan: serialize(plan) }),
  };
}

const KEY = 'netprotect.house';
const PLACEMENTS_KEY = 'netprotect.placements';

function browserHost(): Host {
  return {
    async load() {
      const saved = localStorage.getItem(KEY);
      const placed = localStorage.getItem(PLACEMENTS_KEY);
      return {
        plan: saved && saved.length <= MAX_PLAN_CHARACTERS ? parsePlan(saved) : emptyPlan(),
        placements: placed ? parsePlacements(placed) : [],
        cameras: null,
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
  };
}

export function createHost(): Host {
  const port = (window as { netprotect?: AppPort }).netprotect;
  return port ? appHost(port) : browserHost();
}
