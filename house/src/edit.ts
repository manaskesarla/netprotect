/** Changes to a plan. Every function returns a new plan and leaves the old one alone. */
import {
  bounds, centre, distance, edges, inside, onSegment, project, snap, tidy, type Edge, type Point,
} from './geometry';
import { newId, type Obstacle, type Opening, type Plan, type Room } from './plan';

/** Corners this close to another room's wall line jump onto it, so walls are shared. */
export const JOIN = 0.25;

export const rectangle = (x: number, y: number, width: number, length: number): Point[] => [
  [tidy(x), tidy(y)],
  [tidy(x + width), tidy(y)],
  [tidy(x + width), tidy(y + length)],
  [tidy(x), tidy(y + length)],
];

/** How far a coordinate must move to line up with the nearest of `targets`, or 0. */
function pull(values: number[], targets: number[]) {
  let best = 0;
  let found = JOIN + 1e-9;
  for (const value of values) {
    for (const target of targets) {
      const d = Math.abs(target - value);
      if (d < found) [best, found] = [target - value, d];
    }
  }
  return best;
}

/** Snaps to the grid, then to the lines of other corners. */
export function snapCorner(plan: Plan, p: Point, skip?: { room: string; corner: number }): Point {
  const others = plan.rooms.flatMap((room) =>
    room.polygon.filter((_, i) => !(skip?.room === room.id && skip.corner === i)),
  );
  const [x, y] = [snap(p[0]), snap(p[1])];
  return [tidy(x + pull([x], others.map((o) => o[0]))), tidy(y + pull([y], others.map((o) => o[1])))];
}

/** Which two spaces a wall segment separates, or null if it isn't on a wall. */
export function connectsFor(rooms: Room[], from: Point, to: Point): [string, string] | null {
  const found = rooms.filter((room) => edges(room.polygon).some((edge) => onSegment(from, edge) && onSegment(to, edge)));
  if (found.length === 0) return null;
  return found.length === 1 ? ['outside', found[0]!.id] : [found[0]!.id, found[1]!.id];
}

/** Openings keep the right neighbours after walls move. */
function reconnect(plan: Plan): Plan {
  return {
    ...plan,
    openings: plan.openings.map((o) => ({ ...o, connects: connectsFor(plan.rooms, o.from, o.to) ?? o.connects })),
  };
}

/** Puts an opening of the same width on a new wall, about `along` metres from its start. */
function onEdge(opening: Opening, [a, b]: Edge, along: number): Opening {
  const length = distance(a, b);
  const width = Math.min(distance(opening.from, opening.to), length);
  const start = Math.min(Math.max(0, along), length - width);
  const at = (d: number): Point => [tidy(a[0] + ((b[0] - a[0]) * d) / length), tidy(a[1] + ((b[1] - a[1]) * d) / length)];
  return length === 0 ? opening : { ...opening, from: at(start), to: at(start + width) };
}

/** Replaces a room's outline. Its openings move with their walls. */
export function reshape(plan: Plan, roomId: string, polygon: Point[], oldEdgeOf = (i: number) => i): Plan {
  const room = plan.rooms.find((r) => r.id === roomId)!;
  const before = edges(room.polygon);
  const after = edges(polygon);
  const openings = plan.openings.map((opening) => {
    const i = before.findIndex((edge) => onSegment(opening.from, edge) && onSegment(opening.to, edge));
    if (i < 0) return opening;
    const [a, b] = before[i]!;
    const nearer = distance(a, opening.from) <= distance(a, opening.to) ? opening.from : opening.to;
    const moved = after.findIndex((_, j) => oldEdgeOf(j) === i);
    return moved < 0 ? opening : onEdge(opening, after[moved]!, project(nearer, [a, b]).t * distance(a, b));
  });
  const rooms = plan.rooms.map((r) => (r.id === roomId ? { ...r, polygon } : r));
  return reconnect({ ...plan, rooms, openings });
}

export function addRoom(plan: Plan, polygon: Point[], name?: string): { plan: Plan; id: string } {
  const id = newId(plan.rooms, 'room');
  const room = { id, name: name ?? `Room ${plan.rooms.length + 1}`, polygon };
  return { plan: reconnect({ ...plan, rooms: [...plan.rooms, room] }), id };
}

export const renameRoom = (plan: Plan, id: string, name: string): Plan => ({
  ...plan,
  rooms: plan.rooms.map((r) => (r.id === id ? { ...r, name: name.trim().slice(0, 80) || r.name } : r)),
});

/** Keeps the top-left corner. Only for rectangles. */
export function resizeRoom(plan: Plan, id: string, width: number, length: number): Plan {
  const room = plan.rooms.find((r) => r.id === id)!;
  const { minX, minY, maxX, maxY } = bounds(room.polygon);
  return reshape(plan, id, room.polygon.map(([x, y]): Point => [
    Math.abs(x - maxX) < Math.abs(x - minX) ? tidy(minX + width) : x,
    Math.abs(y - maxY) < Math.abs(y - minY) ? tidy(minY + length) : y,
  ]));
}

export const isRectangle = (polygon: Point[]) => {
  const { minX, minY, maxX, maxY } = bounds(polygon);
  return polygon.length === 4 && polygon.every(([x, y]) => (x === minX || x === maxX) && (y === minY || y === maxY));
};

/** Moves a room with the furniture in it. It snaps against neighbouring walls. */
export function moveRoom(plan: Plan, id: string, dx: number, dy: number): Plan {
  const room = plan.rooms.find((r) => r.id === id)!;
  const others = plan.rooms.filter((r) => r.id !== id).flatMap((r) => r.polygon);
  let shifted = room.polygon.map(([x, y]): Point => [x + snap(dx), y + snap(dy)]);
  const jx = pull(shifted.map((p) => p[0]), others.map((p) => p[0]));
  const jy = pull(shifted.map((p) => p[1]), others.map((p) => p[1]));
  shifted = shifted.map(([x, y]): Point => [tidy(x + jx), tidy(y + jy)]);
  const [mx, my] = [shifted[0]![0] - room.polygon[0]![0], shifted[0]![1] - room.polygon[0]![1]];
  const obstacles = plan.obstacles.map((o) =>
    inside(centre(o.polygon), room.polygon)
      ? { ...o, polygon: o.polygon.map(([x, y]): Point => [tidy(x + mx), tidy(y + my)]) }
      : o,
  );
  return reshape({ ...plan, obstacles }, id, shifted);
}

export function moveCorner(plan: Plan, id: string, corner: number, to: Point): Plan {
  const room = plan.rooms.find((r) => r.id === id)!;
  const target = snapCorner(plan, to, { room: id, corner });
  return reshape(plan, id, room.polygon.map((p, i) => (i === corner ? target : p)));
}

/** Adds a corner in the middle of a wall. Openings on that wall stay on its first half. */
export function addCorner(plan: Plan, id: string, edge: number): Plan {
  const room = plan.rooms.find((r) => r.id === id)!;
  const [a, b] = edges(room.polygon)[edge]!;
  const middle: Point = [tidy((a[0] + b[0]) / 2), tidy((a[1] + b[1]) / 2)];
  const polygon = [...room.polygon.slice(0, edge + 1), middle, ...room.polygon.slice(edge + 1)];
  return reshape(plan, id, polygon, (j) => (j <= edge ? j : j - 1));
}

export function removeCorner(plan: Plan, id: string, corner: number): Plan {
  const room = plan.rooms.find((r) => r.id === id)!;
  if (room.polygon.length <= 3) return plan;
  const polygon = room.polygon.filter((_, i) => i !== corner);
  return reshape(plan, id, polygon, (j) => (j < corner ? j : j + 1));
}

export function duplicateRoom(plan: Plan, id: string): { plan: Plan; id: string } {
  const room = plan.rooms.find((r) => r.id === id)!;
  const { minX, maxX } = bounds(room.polygon);
  const right = Math.max(...plan.rooms.flatMap((r) => r.polygon.map((p) => p[0])));
  const shift = right + 0.5 - minX;
  return addRoom(plan, room.polygon.map(([x, y]): Point => [tidy(x + shift), y]), `${room.name} copy`.slice(0, 80));
}

/** Also removes openings that no longer lie on any wall. */
export function deleteRoom(plan: Plan, id: string): Plan {
  const rooms = plan.rooms.filter((r) => r.id !== id);
  return reconnect({ ...plan, rooms, openings: plan.openings.filter((o) => connectsFor(rooms, o.from, o.to)) });
}

const DEFAULT_WIDTH = { door: 0.9, window: 1.2 };

/** The wall nearest a point, within `reach` metres. */
export function nearestWall(plan: Plan, p: Point, reach: number) {
  let best: { edge: Edge; distance: number; t: number } | null = null;
  for (const room of plan.rooms) {
    for (const edge of edges(room.polygon)) {
      const found = project(p, edge);
      if (found.distance <= reach && (!best || found.distance < best.distance)) best = { edge, ...found };
    }
  }
  return best;
}

/** A sensible opening time, which the owner can change. */
const openTime = (type: 'door' | 'window', outside: boolean) => (type === 'window' ? 30 : outside ? 10 : 2);

/** An opening centred on the wall nearest `p`, or null if there is no wall there. */
function place(plan: Plan, opening: Opening, p: Point, reach: number): Opening | null {
  const wall = nearestWall(plan, p, reach);
  if (!wall) return null;
  const width = distance(opening.from, opening.to);
  const length = distance(...wall.edge);
  const placed = onEdge(opening, wall.edge, snap(wall.t * length - width / 2));
  return { ...placed, connects: connectsFor(plan.rooms, placed.from, placed.to)! };
}

export function addOpening(plan: Plan, type: 'door' | 'window', p: Point, reach = 0.4): { plan: Plan; id: string } | null {
  const id = newId(plan.openings, type);
  const draft: Opening = { id, type, from: [0, 0], to: [DEFAULT_WIDTH[type], 0], connects: ['outside', 'outside'], openSeconds: 0 };
  const placed = place(plan, draft, p, reach);
  if (!placed) return null;
  placed.openSeconds = openTime(type, placed.connects.includes('outside'));
  return { plan: { ...plan, openings: [...plan.openings, placed] }, id };
}

const changeOpening = (plan: Plan, id: string, change: (o: Opening) => Opening): Plan => ({
  ...plan,
  openings: plan.openings.map((o) => (o.id === id ? change(o) : o)),
});

export const slideOpening = (plan: Plan, id: string, p: Point, reach = 0.6) =>
  changeOpening(plan, id, (o) => place(plan, o, p, reach) ?? o);

export const setOpeningType = (plan: Plan, id: string, type: 'door' | 'window') =>
  changeOpening(plan, id, (o) => ({ ...o, type }));

export const setOpenSeconds = (plan: Plan, id: string, seconds: number) =>
  changeOpening(plan, id, (o) => ({ ...o, openSeconds: Math.max(0, seconds) }));

/** Widens or narrows about the middle, staying on its wall. */
export function setOpeningWidth(plan: Plan, id: string, width: number): Plan {
  return changeOpening(plan, id, (o) => {
    const middle: Point = [(o.from[0] + o.to[0]) / 2, (o.from[1] + o.to[1]) / 2];
    const length = distance(o.from, o.to) || 1;
    const half: Point = [((o.to[0] - o.from[0]) / length) * (width / 2), ((o.to[1] - o.from[1]) / length) * (width / 2)];
    const resized: Opening = {
      ...o,
      from: [tidy(middle[0] - half[0]), tidy(middle[1] - half[1])],
      to: [tidy(middle[0] + half[0]), tidy(middle[1] + half[1])],
    };
    return connectsFor(plan.rooms, resized.from, resized.to) ? resized : (place(plan, resized, middle, 0.05) ?? resized);
  });
}

export const deleteOpening = (plan: Plan, id: string): Plan => ({ ...plan, openings: plan.openings.filter((o) => o.id !== id) });

export const FURNITURE = {
  wardrobe: { width: 1.2, depth: 0.6, height: 2.0 },
  bed: { width: 1.5, depth: 2.0, height: 0.5 },
  sofa: { width: 2.0, depth: 0.9, height: 0.9 },
  table: { width: 1.4, depth: 0.8, height: 0.8 },
  box: { width: 0.6, depth: 0.6, height: 1.0 },
};
export type Furniture = keyof typeof FURNITURE;

/** The kind of furniture is kept in its ID, so the plan format needs no extra field. */
export const kindOf = (obstacle: Obstacle): Furniture => {
  const kind = obstacle.id.split('_')[0]!;
  return kind in FURNITURE ? (kind as Furniture) : 'box';
};

export type Box = { x: number; y: number; width: number; depth: number; degrees: number };

export function boxCorners({ x, y, width, depth, degrees }: Box): Point[] {
  const angle = (degrees * Math.PI) / 180;
  const [cos, sin] = [Math.cos(angle), Math.sin(angle)];
  const corners: Point[] = [[-1, -1], [1, -1], [1, 1], [-1, 1]];
  return corners.map(([sx, sy]): Point => {
    const [dx, dy] = [(sx * width) / 2, (sy * depth) / 2];
    return [tidy(x + dx * cos - dy * sin), tidy(y + dx * sin + dy * cos)];
  });
}

/** Reads the position, size and rotation back from a saved rectangle. */
export function boxOf(polygon: Point[]): Box {
  const [a, b, c] = polygon as [Point, Point, Point];
  const [x, y] = centre(polygon);
  const degrees = (Math.round((Math.atan2(b[1] - a[1], b[0] - a[0]) * 180) / Math.PI) + 360) % 360;
  const round = (n: number) => Math.round(n * 100) / 100;
  return { x: tidy(x), y: tidy(y), width: round(distance(a, b)), depth: round(distance(b, c)), degrees };
}

export function addFurniture(plan: Plan, kind: Furniture, at: Point): { plan: Plan; id: string } {
  const id = newId(plan.obstacles, kind);
  const { width, depth, height } = FURNITURE[kind];
  const polygon = boxCorners({ x: snap(at[0]), y: snap(at[1]), width, depth, degrees: 0 });
  return { plan: { ...plan, obstacles: [...plan.obstacles, { id, polygon, height }] }, id };
}

export function changeFurniture(plan: Plan, id: string, change: Partial<Box> & { height?: number }): Plan {
  return {
    ...plan,
    obstacles: plan.obstacles.map((o) => {
      if (o.id !== id) return o;
      const { height = o.height, ...box } = change;
      return { ...o, height, polygon: Object.keys(box).length ? boxCorners({ ...boxOf(o.polygon), ...box }) : o.polygon };
    }),
  };
}

export const deleteFurniture = (plan: Plan, id: string): Plan => ({ ...plan, obstacles: plan.obstacles.filter((o) => o.id !== id) });
