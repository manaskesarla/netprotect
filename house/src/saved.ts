/** The last weakest path result, as kept by the app (for the owner only) or the browser. */
import type { Placement } from './placement';
import type { Plan } from './plan';
import type { Choices, Result } from './route';

export type Saved = Choices &
  Result & {
    version: 1;
    calculatedAt: number;
    /** Which house and positions this was worked out for. */
    basis: string;
    /** Only the phones working at that moment were counted. */
    current: boolean;
    sensors: string[];
  };

/** Changes whenever the house or a placement does. */
export function basisOf(plan: Plan, placements: Placement[]) {
  let hash = 2166136261;
  for (const c of JSON.stringify([plan, placements])) hash = Math.imul(hash ^ c.charCodeAt(0), 16777619) >>> 0;
  return hash.toString(16);
}

const texts = (v: unknown): v is string[] => Array.isArray(v) && v.every((t) => typeof t === 'string');

export function parseSaved(source: string | null): Saved | null {
  try {
    const saved = JSON.parse(source ?? '') as Saved;
    const sound = saved.version === 1 && typeof saved.basis === 'string' && typeof saved.current === 'boolean' &&
      Number.isFinite(saved.calculatedAt) && [saved.excluded, saved.rooms, saved.unreachable, saved.sensors].every(texts) &&
      saved.routes.every((r) => Number.isFinite(r.cost) && Number.isFinite(r.time) && r.steps.length > 1 && Array.isArray(r.openings) && r.noticed !== undefined);
    return sound ? saved : null;
  } catch {
    return null;
  }
}
