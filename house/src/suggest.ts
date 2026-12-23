/** Looks for one phone move that lets the working cameras see more of the floor. */
import { cameraCoverage, floorCells, solids } from './coverage';
import { distance, edges, interiorPoint, project, tidy, type Point } from './geometry';
import { inHouse, wrap360, type Placement } from './placement';
import type { Plan } from './plan';

/** Squares this close to a way in count three times. */
const ENTRY_METRES = 1.5;
const ENTRY_WEIGHT = 3;
/** A move is only worth suggesting if it shows this much more of the floor. */
export const WORTHWHILE_PERCENT = 5;
const WALL_STEP = 1;
const INSET = 0.15;

export type Suggestion = { placement: Placement; before: number; after: number };

/** Places against the walls of every room, each with the direction away from the wall. */
export function wallSpots(plan: Plan): { at: Point; inward: number }[] {
  return plan.rooms.flatMap((room) =>
    edges(room.polygon).flatMap(([a, b]) => {
      const length = distance(a, b);
      if (length < 2 * INSET) return [];
      const [ux, uy] = [(b[0] - a[0]) / length, (b[1] - a[1]) / length];
      const middle = interiorPoint(room.polygon);
      const side = (middle[0] - a[0]) * -uy + (middle[1] - a[1]) * ux >= 0 ? 1 : -1;
      const inward = wrap360((Math.atan2(side * ux, -side * uy) * 180) / Math.PI);
      const count = Math.max(1, Math.round((length - 2 * INSET) / WALL_STEP));
      return Array.from({ length: count + 1 }, (_, i) => {
        const along = INSET + (i * (length - 2 * INSET)) / count;
        const at: Point = [tidy(a[0] + ux * along - side * uy * INSET), tidy(a[1] + uy * along + side * ux * INSET)];
        return { at, inward };
      }).filter((spot) => inHouse(plan, spot.at));
    }),
  );
}

/** Only working cameras are moved or counted. Doors count as closed. */
export function suggestMove(plan: Plan, working: Placement[]): Suggestion | null {
  const cells = floorCells(plan).filter((c) => !c.blocked);
  const walls = solids(plan, false);
  const entries = plan.openings
    .filter((o) => o.connects.includes('outside'))
    .map((o) => [o.from, o.to] as const);
  const weight = cells.map((c) => (entries.some((e) => project(c.centre, [e[0], e[1]]).distance <= ENTRY_METRES) ? ENTRY_WEIGHT : 1));
  const views = working.map((p) => cameraCoverage(plan, cells, walls, p).reasons.map((r) => r === 'visible'));
  const count = views.length ? cells.filter((_, i) => views.some((v) => v[i])).length : 0;
  const percent = (seen: number) => Math.round((100 * seen) / (cells.length || 1));
  const spots = wallSpots(plan);

  let best: (Suggestion & { gain: number }) | null = null;
  working.forEach((camera, moved) => {
    const others = cells.map((_, i) => views.some((v, n) => n !== moved && v[i]));
    // Only squares the other cameras miss can differ between one place and another.
    const open = cells.map((_, i) => i).filter((i) => !others[i]);
    const openCells = open.map((i) => cells[i]!);
    const now = open.reduce((sum, i) => sum + (views[moved]![i] ? weight[i]! : 0), 0);
    const alreadySeen = others.filter(Boolean).length;
    for (const { at, inward } of spots) {
      for (let turn = -60; turn <= 60; turn += 15) {
        const placement = { ...camera, position: at, yaw: wrap360(Math.round((inward + turn) / 15) * 15) };
        const { reasons } = cameraCoverage(plan, openCells, walls, placement);
        let gain = -now;
        let seen = alreadySeen;
        reasons.forEach((reason, n) => {
          if (reason !== 'visible') return;
          gain += weight[open[n]!]!;
          seen++;
        });
        if ((100 * (seen - count)) / (cells.length || 1) >= WORTHWHILE_PERCENT && gain > (best?.gain ?? 0)) {
          best = { placement, before: percent(count), after: percent(seen), gain };
        }
      }
    }
  });
  if (!best) return null;
  const { placement, before, after } = best as Suggestion;
  return { placement, before, after };
}
