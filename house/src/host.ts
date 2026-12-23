/**
 * Where the plan is kept. In the Android app it is exchanged with the app through messages;
 * in a browser it is kept in the browser's own storage. Nothing else touches files.
 */
import { emptyPlan, MAX_PLAN_CHARACTERS, parsePlan, serialize, type Plan } from './plan';

export interface Host {
  load(): Promise<Plan>;
  save(plan: Plan, ready: boolean): void;
  exportFile(plan: Plan): void;
}

/** The app adds this object for this page only. */
type AppPort = { postMessage(message: string): void; onmessage: ((event: { data: string }) => void) | null };

/** The one message the app sends: the saved plan, if any, and whose house it is. */
export function readLoadMessage(data: string): { householdId: string; plan: Plan } {
  const message = JSON.parse(data) as { type?: unknown; householdId?: unknown; plan?: unknown };
  if (message.type !== 'load' || typeof message.householdId !== 'string' || !/^home_[a-z0-9_]+$/.test(message.householdId)) {
    throw new Error('Unknown message from the app.');
  }
  if (message.plan === null) return { householdId: message.householdId, plan: emptyPlan(message.householdId) };
  if (typeof message.plan !== 'string') throw new Error('Unknown message from the app.');
  return { householdId: message.householdId, plan: { ...parsePlan(message.plan), householdId: message.householdId } };
}

function appHost(port: AppPort): Host {
  const send = (message: object) => port.postMessage(JSON.stringify(message));
  return {
    load: () =>
      new Promise((resolve, reject) => {
        port.onmessage = (event) => {
          try {
            resolve(readLoadMessage(event.data).plan);
          } catch (error) {
            reject(error as Error);
          }
        };
        send({ type: 'ready' });
      }),
    save: (plan, ready) => send({ type: 'save', plan: serialize(plan), ready }),
    exportFile: (plan) => send({ type: 'export', plan: serialize(plan) }),
  };
}

const KEY = 'netprotect.house';

function browserHost(): Host {
  return {
    async load() {
      const saved = localStorage.getItem(KEY);
      return saved && saved.length <= MAX_PLAN_CHARACTERS ? parsePlan(saved) : emptyPlan();
    },
    save: (plan) => localStorage.setItem(KEY, serialize(plan)),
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
