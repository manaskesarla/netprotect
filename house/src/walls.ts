/** Turns room outlines into wall pieces, shared walls only once, with holes for openings. */
import { distance, edges, onSegment, project, SAME, tidy, type Point } from './geometry';
import type { Plan } from './plan';

/** Display heights in metres. They are not part of the plan. */
export const DOOR_HEIGHT = 2.0;
export const WINDOW_BOTTOM = 0.9;
export const WINDOW_TOP = 2.1;
export const WALL_THICKNESS = 0.1;

export type Wall = { from: Point; to: Point; rooms: string[] };
export type Piece = Wall & { bottom: number; top: number };

/** Every stretch of wall once, split wherever another room's corner meets it. */
export function walls(plan: Plan): Wall[] {
  const corners = plan.rooms.flatMap((room) => room.polygon);
  const found = new Map<string, Wall>();
  for (const room of plan.rooms) {
    for (const edge of edges(room.polygon)) {
      const stops = [edge[0], edge[1], ...corners.filter((p) => onSegment(p, edge))]
        .map((p) => ({ p, t: project(p, edge).t }))
        .sort((a, b) => a.t - b.t);
      for (let i = 1; i < stops.length; i++) {
        const [a, b] = [stops[i - 1]!.p, stops[i]!.p];
        if (distance(a, b) <= SAME) continue;
        const [from, to] = a[0] < b[0] || (a[0] === b[0] && a[1] < b[1]) ? [a, b] : [b, a];
        const key = [from, to].map((p) => p.map((n) => Math.round(n * 100)).join()).join();
        const wall = found.get(key) ?? { from, to, rooms: [] };
        if (!wall.rooms.includes(room.id)) wall.rooms.push(room.id);
        found.set(key, wall);
      }
    }
  }
  return [...found.values()];
}

/** Solid boxes to draw: full wall, plus the parts above doors and around windows. */
export function pieces(plan: Plan): Piece[] {
  const height = plan.wallHeight;
  return walls(plan).flatMap((wall) => {
    const length = distance(wall.from, wall.to);
    const holes = plan.openings
      .map((opening) => {
        const line: [Point, Point] = [wall.from, wall.to];
        const ends = [opening.from, opening.to];
        // The part of the opening that lies along this stretch of wall.
        const onLine = ends.every((p) => {
          const [dx, dy] = [wall.to[0] - wall.from[0], wall.to[1] - wall.from[1]];
          return Math.abs(dx * (p[1] - wall.from[1]) - dy * (p[0] - wall.from[0])) / length <= SAME;
        });
        if (!onLine) return null;
        const [a, b] = ends.map((p) => project(p, line).t).sort((x, y) => x - y) as [number, number];
        return (b - a) * length > SAME ? { a, b, opening } : null;
      })
      .filter((hole) => hole !== null)
      .sort((x, y) => x.a - y.a);

    const at = (t: number): Point => [
      tidy(wall.from[0] + (wall.to[0] - wall.from[0]) * t),
      tidy(wall.from[1] + (wall.to[1] - wall.from[1]) * t),
    ];
    const made: Piece[] = [];
    const add = (a: number, b: number, bottom: number, top: number) => {
      if ((b - a) * length > SAME && top - bottom > SAME) made.push({ from: at(a), to: at(b), rooms: wall.rooms, bottom, top });
    };
    let done = 0;
    for (const { a, b, opening } of holes) {
      add(done, a, 0, height);
      if (opening.type === 'door') {
        add(a, b, Math.min(DOOR_HEIGHT, height), height);
      } else {
        add(a, b, 0, Math.min(WINDOW_BOTTOM, height));
        add(a, b, Math.min(WINDOW_TOP, height), height);
      }
      done = Math.max(done, b);
    }
    add(done, 1, 0, height);
    return made;
  });
}
