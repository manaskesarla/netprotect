/** Mistakes in a plan, each with words for how to fix it. */
import { connectsFor, kindOf } from './edit';
import { area, crosses, distance, edges, inside, interiorPoint, project, selfCrossing, strictlyInside, type Point } from './geometry';
import type { Plan, Room } from './plan';

export type ProblemKind =
  | 'empty' | 'overlap' | 'crossing' | 'off-wall' | 'openings-overlap' | 'no-way-in' | 'furniture-outside' | 'size';
/** `ids` are the things to highlight. */
export type Problem = { kind: ProblemKind; message: string; ids: string[] };

const middles = (polygon: Point[]): Point[] => edges(polygon).map(([a, b]) => [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2]);

function overlap(a: Room, b: Room) {
  if (edges(a.polygon).some((e) => edges(b.polygon).some((f) => crosses(e, f)))) return true;
  const reaches = (from: Room, into: Room) =>
    [...from.polygon, ...middles(from.polygon), interiorPoint(from.polygon)].some((p) => strictlyInside(p, into.polygon));
  return reaches(a, b) || reaches(b, a);
}

export function findProblems(plan: Plan): Problem[] {
  const found: Problem[] = [];
  const add = (kind: ProblemKind, message: string, ...ids: string[]) => found.push({ kind, message, ids });
  const { rooms, openings, obstacles } = plan;
  if (rooms.length === 0) add('empty', 'There are no rooms yet. Choose Room and drag to draw one.');
  if (plan.wallHeight < 1.8 || plan.wallHeight > 6) add('size', 'Wall height must be between 1.8 and 6 m. Change it in the menu.');

  for (const room of rooms) {
    if (selfCrossing(room.polygon)) {
      add('crossing', `The walls of ${room.name} cross each other. Drag its corners apart.`, room.id);
    } else if (area(room.polygon) < 1 || edges(room.polygon).some(([a, b]) => distance(a, b) < 0.2)) {
      add('size', `${room.name} is too small to be a room. Make it larger or delete it.`, room.id);
    }
  }
  rooms.forEach((a, i) =>
    rooms.slice(i + 1).forEach((b) => {
      if (overlap(a, b)) add('overlap', `${a.name} and ${b.name} overlap. Move one until their walls only touch.`, a.id, b.id);
    }),
  );

  const label = (type: string) => (type === 'door' ? 'A door' : 'A window');
  openings.forEach((opening, i) => {
    const width = distance(opening.from, opening.to);
    const connects = connectsFor(rooms, opening.from, opening.to);
    if (!connects || [...connects].sort().join() !== [...opening.connects].sort().join()) {
      add('off-wall', `${label(opening.type)} is not on a wall. Drag it onto one or delete it.`, opening.id);
    }
    const [min, max] = opening.type === 'door' ? [0.5, 3] : [0.3, 4];
    if (width < min - 0.001 || width > max + 0.001) {
      add('size', `${label(opening.type)} is ${width.toFixed(2)} m wide. Use ${min} to ${max} m.`, opening.id);
    }
    openings.slice(i + 1).forEach((other) => {
      const along = [other.from, other.to, [(other.from[0] + other.to[0]) / 2, (other.from[1] + other.to[1]) / 2] as Point];
      const shared = along.filter((p) => {
        const at = project(p, [opening.from, opening.to]);
        return at.distance < 0.01 && at.t > 0.01 && at.t < 0.99;
      });
      if (shared.length) add('openings-overlap', 'Two openings overlap. Move one along the wall.', opening.id, other.id);
    });
  });

  // Walk from outside through doors. Windows are not a way in for the people who live there.
  const reached = new Set(['outside']);
  for (let grew = true; grew; ) {
    grew = false;
    for (const { type, connects: [a, b] } of openings) {
      if (type === 'door' && reached.has(a) !== reached.has(b)) {
        reached.add(a).add(b);
        grew = true;
      }
    }
  }
  for (const room of rooms) {
    if (!reached.has(room.id)) add('no-way-in', `${room.name} has no way in. Add a door to it from outside or another room.`, room.id);
  }

  for (const item of obstacles) {
    const name = kindOf(item);
    const fits = rooms.some(
      (room) =>
        item.polygon.every((p) => inside(p, room.polygon)) &&
        !edges(item.polygon).some((e) => edges(room.polygon).some((f) => crosses(e, f))),
    );
    if (!fits) add('furniture-outside', `The ${name} is not inside a room. Move it so it fits within the walls.`, item.id);
    const sides = edges(item.polygon).map(([a, b]) => distance(a, b));
    if (Math.min(...sides) < 0.099 || Math.max(...sides) > 6 || item.height < 0.1 || item.height > plan.wallHeight) {
      add('size', `The ${name} has an impossible size. Use 0.1 to 6 m, and no taller than the walls.`, item.id);
    }
  }
  return found;
}

/** A plan with mistakes is kept as a draft, but coverage and path calculations must not use it. */
export const isReady = (plan: Plan) => findProblems(plan).length === 0;
