/** The house plan format from docs/shared-contracts.md. No drawing happens here. */
import type { Point } from './geometry';

export type Room = { id: string; name: string; polygon: Point[] };
export type Opening = {
  id: string;
  type: 'door' | 'window';
  from: Point;
  to: Point;
  connects: [string, string];
  openSeconds: number;
};
export type Obstacle = { id: string; polygon: Point[]; height: number };
export type Plan = {
  version: 1;
  householdId: string;
  wallHeight: number;
  rooms: Room[];
  openings: Opening[];
  obstacles: Obstacle[];
};

export const MAX_PLAN_CHARACTERS = 200_000;

export const emptyPlan = (householdId = 'home_local'): Plan => ({
  version: 1,
  householdId,
  wallHeight: 2.5,
  rooms: [],
  openings: [],
  obstacles: [],
});

type Check = (value: unknown, at: string) => string | null;

const number: Check = (v, at) => (typeof v === 'number' && Number.isFinite(v) && Math.abs(v) <= 1000 ? null : `${at} must be a number`);
const text: Check = (v, at) => (typeof v === 'string' && v.length >= 1 && v.length <= 80 ? null : `${at} must be a short text`);
const list = (item: Check, min = 0, max = 500): Check => (v, at) => {
  if (!Array.isArray(v) || v.length < min || v.length > max) return `${at} must be a list of ${min} to ${max}`;
  for (let i = 0; i < v.length; i++) {
    const problem = item(v[i], `${at}[${i}]`);
    if (problem) return problem;
  }
  return null;
};
const object = (fields: Record<string, Check>): Check => (v, at) => {
  if (typeof v !== 'object' || v === null || Array.isArray(v)) return `${at} must be an object`;
  const record = v as Record<string, unknown>;
  const extra = Object.keys(record).find((key) => !(key in fields));
  if (extra) return `${at} has an unknown field "${extra}"`;
  for (const [key, check] of Object.entries(fields)) {
    const problem = check(record[key], `${at}.${key}`);
    if (problem) return problem;
  }
  return null;
};
const point: Check = list(number, 2, 2);
const unique = (items: { id: string }[]) => new Set(items.map((i) => i.id)).size === items.length;

/** A draft may still be empty or have mistakes, so this checks only the shape of the data. */
const shape = object({
  version: (v) => (v === 1 ? null : 'This file is from a different version of NetProtect'),
  householdId: (v, at) => (typeof v === 'string' && /^home_[a-z0-9_]+$/.test(v) ? null : `${at} is not a household ID`),
  wallHeight: number,
  rooms: list(object({ id: text, name: text, polygon: list(point, 3, 100) }), 0, 100),
  openings: list(
    object({
      id: text,
      type: (v, at) => (v === 'door' || v === 'window' ? null : `${at} must be a door or a window`),
      from: point,
      to: point,
      connects: list(text, 2, 2),
      openSeconds: (v, at) => number(v, at) ?? ((v as number) >= 0 ? null : `${at} can't be negative`),
    }),
  ),
  obstacles: list(object({ id: text, polygon: list(point, 3, 100), height: number })),
});

/** Reads a saved or exported plan. Throws a readable message if it isn't one. */
export function parsePlan(source: string): Plan {
  if (source.length > MAX_PLAN_CHARACTERS) throw new Error('This file is too large to be a house plan.');
  let data: unknown;
  try {
    data = JSON.parse(source);
  } catch {
    throw new Error('This file is not a house plan.');
  }
  const problem = shape(data, 'plan');
  if (problem) throw new Error(`This file is not a house plan: ${problem}.`);
  const plan = data as Plan;
  if (![plan.rooms, plan.openings, plan.obstacles].every(unique)) {
    throw new Error('This file is not a house plan: two items share an ID.');
  }
  return plan;
}

export const serialize = (plan: Plan) => JSON.stringify(plan);

/** The first free ID, such as room_3. */
export function newId(items: { id: string }[], kind: string) {
  let n = 1;
  while (items.some((item) => item.id === `${kind}_${n}`)) n++;
  return `${kind}_${n}`;
}
