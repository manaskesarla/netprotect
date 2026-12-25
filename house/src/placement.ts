/** Where each phone is, in the device placement format from docs/shared-contracts.md. */
import { centre, distance, edges, interiorPoint, project, strictlyInside, tidy, type Point } from './geometry';
import type { Plan } from './plan';

export type Placement = {
  version: 1;
  deviceId: string;
  position: Point;
  height: number;
  yaw: number;
  pitch: number;
  horizontalFov: number;
  verticalFov: number;
  rangeMetres: number;
  openingId: string | null;
  calibration?: Calibration;
};

/** Four floor points marked in the camera's picture and on the plan, with what they were marked on. */
export type Calibration = {
  /** Parts of the picture's width and height. */
  picture: Point[];
  floor: Point[];
  width: number;
  height: number;
  /** How the phone was placed at the time. */
  pose: { position: Point; height: number; yaw: number; pitch: number };
  at: number;
};

const isPoint = (p: unknown): p is Point => Array.isArray(p) && p.length === 2 && p.every((n) => Number.isFinite(n));
const isCalibration = (c: Calibration) =>
  [c?.picture, c?.floor].every((list) => Array.isArray(list) && list.length === 4 && list.every(isPoint)) &&
  [c.width, c.height, c.at, c.pose?.height, c.pose?.yaw, c.pose?.pitch].every((n) => Number.isFinite(n)) && isPoint(c.pose.position);

/** A phone that can be placed. The app knows its lens; a browser doesn't. */
export type Camera = { id: string; name: string; horizontalFov?: number; verticalFov?: number; movedAt?: number };

export const DEFAULT_FOV = { horizontal: 65, vertical: 50 };
/** Closer to a wall than this counts as inside it. */
const WALL_CLEARANCE = 0.1;

const degrees = (radians: number) => (radians * 180) / Math.PI;
export const radians = (deg: number) => (deg * Math.PI) / 180;
/** 0 to 359.9: yaw 0 points along +x and 90 along +y. */
export const wrap360 = (deg: number) => tidy((((deg % 360) + 360) % 360) % 360);
/** -180 to 180, so that 359° and 1° are 2° apart. */
export const wrap180 = (deg: number) => ((((deg + 180) % 360) + 360) % 360) - 180;
export const bearing = (from: Point, to: Point) => wrap360(degrees(Math.atan2(to[1] - from[1], to[0] - from[0])));
const clamp = (n: number, low: number, high: number) => Math.min(high, Math.max(low, n));

/** Moves a point into the nearest room, clear of its walls. */
export function intoRoom(plan: Plan, p: Point): Point {
  const clear = (q: Point) =>
    plan.rooms.some((r) => strictlyInside(q, r.polygon) && edges(r.polygon).every((e) => project(q, e).distance >= WALL_CLEARANCE - 0.001));
  if (clear(p) || !plan.rooms.length) return [tidy(p[0]), tidy(p[1])];
  let best: Point | null = null;
  for (const room of plan.rooms) {
    const inner = interiorPoint(room.polygon);
    for (const edge of edges(room.polygon)) {
      const { at } = project(p, edge);
      const [a, b] = edge;
      const length = distance(a, b) || 1;
      // Both sides of the wall: one of them is inside the room.
      for (const side of [1, -1]) {
        const q: Point = [tidy(at[0] - (side * (b[1] - a[1]) * WALL_CLEARANCE) / length), tidy(at[1] + (side * (b[0] - a[0]) * WALL_CLEARANCE) / length)];
        // At the end of a wall, step along it away from the corner.
        for (const nudge of [0, WALL_CLEARANCE, -WALL_CLEARANCE]) {
          const r: Point = [tidy(q[0] + ((b[0] - a[0]) * nudge) / length), tidy(q[1] + ((b[1] - a[1]) * nudge) / length)];
          if (clear(r) && (!best || distance(p, r) < distance(p, best))) best = r;
        }
      }
    }
    best ??= clear(inner) ? inner : centre(room.polygon);
  }
  return best ?? p;
}

export const inHouse = (plan: Plan, p: Point) => plan.rooms.some((r) => strictlyInside(p, r.polygon));

export function newPlacement(plan: Plan, camera: Camera): Placement {
  const room = plan.rooms[0];
  return {
    version: 1,
    deviceId: camera.id,
    position: intoRoom(plan, room ? interiorPoint(room.polygon) : [1, 1]),
    height: 2,
    yaw: 0,
    pitch: -20,
    horizontalFov: camera.horizontalFov ?? DEFAULT_FOV.horizontal,
    verticalFov: camera.verticalFov ?? DEFAULT_FOV.vertical,
    rangeMetres: 8,
    openingId: null,
  };
}

/** Keeps edited numbers possible. */
export function tidyPlacement(p: Placement): Placement {
  return {
    ...p,
    height: tidy(clamp(p.height, 0.1, 6)),
    yaw: wrap360(p.yaw),
    pitch: tidy(clamp(p.pitch, -90, 90)),
    horizontalFov: tidy(clamp(p.horizontalFov, 10, 170)),
    verticalFov: tidy(clamp(p.verticalFov, 10, 170)),
    rangeMetres: tidy(clamp(p.rangeMetres, 0.5, 30)),
  };
}

/** The owner stands where the side edge of the camera's picture meets the floor and marks it. */
export function fromSideEdge(p: Placement, mark: Point): Placement {
  const off = Math.abs(wrap180(bearing(p.position, mark) - p.yaw));
  return tidyPlacement({ ...p, horizontalFov: Math.round(off * 2) });
}

/** The same for the bottom edge of the picture. */
export function fromBottomEdge(p: Placement, mark: Point): Placement {
  const down = degrees(Math.atan2(p.height, distance(p.position, mark)));
  return tidyPlacement({ ...p, verticalFov: Math.round((down + p.pitch) * 2) });
}

const NUMBERS = ['height', 'yaw', 'pitch', 'horizontalFov', 'verticalFov', 'rangeMetres'] as const;
const KEYS = ['version', 'deviceId', 'position', 'openingId', ...NUMBERS];

/** Reads saved placements. Throws if they aren't in the shared format. */
export function parsePlacements(source: string): Placement[] {
  const data = JSON.parse(source) as unknown;
  const sound = (p: Record<string, unknown>) =>
    Object.keys(p).every((key) => KEYS.includes(key) || key === 'calibration') &&
    (p.calibration === undefined || isCalibration(p.calibration as Calibration)) &&
    p.version === 1 &&
    typeof p.deviceId === 'string' && /^dev_[a-z0-9_]+$/.test(p.deviceId) &&
    Array.isArray(p.position) && p.position.length === 2 && p.position.every((n) => Number.isFinite(n)) &&
    NUMBERS.every((key) => Number.isFinite(p[key])) &&
    (p.openingId === null || typeof p.openingId === 'string');
  if (!Array.isArray(data) || data.length > 20 || !data.every((p) => typeof p === 'object' && p !== null && sound(p))) {
    throw new Error('The camera positions are not in the expected format.');
  }
  return data as Placement[];
}
