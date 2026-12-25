/**
 * Turning boxes in a camera's picture into moving figures on the floor plan. No screen code, and
 * no clock of its own, so the same input always gives the same movement.
 */
import { look, solids } from './coverage';
import { distance, inside, interiorPoint, tidy, type Point } from './geometry';
import { wrap180, type Calibration, type Placement } from './placement';
import type { Plan } from './plan';

export const MAX_ERROR_METRES = 0.5;
/** A box reaching this far down the picture may be hiding the feet. */
const BOTTOM_EDGE = 0.98;
const MATCH_METRES = 1;
/** How much further someone may have got for each second since they were last seen. */
const WALKING = 1.5;
export const FORGET_MS = 3_000;
const SAME_PERSON_METRES = 0.7;
const SAME_PERSON_MS = 1_000;
const SMOOTH = 0.6;

/** A box in the upright picture, as parts of its width and height. */
export type Box = [left: number, top: number, right: number, bottom: number, confidence: number];

export type Observation = {
  at: number;
  deviceId: string;
  roomId: string;
  /** Null when only the room is known. */
  position: Point | null;
  confidence: number;
};

export type Figure = {
  id: string;
  deviceId: string;
  roomId: string;
  position: Point | null;
  /** Direction of movement in degrees, or null before there is any. */
  heading: number | null;
  confidence: number;
  seenAt: number;
  trail: Point[];
};

/** Solves a small linear system, or null when the points don't pin it down. */
function solve(rows: number[][], values: number[]): number[] | null {
  const m = rows.map((row, i) => [...row, values[i]!]);
  const n = values.length;
  for (let column = 0; column < n; column++) {
    let best = column;
    for (let r = column + 1; r < n; r++) if (Math.abs(m[r]![column]!) > Math.abs(m[best]![column]!)) best = r;
    if (Math.abs(m[best]![column]!) < 1e-9) return null;
    [m[column], m[best]] = [m[best]!, m[column]!];
    for (let r = 0; r < n; r++) {
      if (r === column) continue;
      const factor = m[r]![column]! / m[column]![column]!;
      for (let c = column; c <= n; c++) m[r]![c]! -= factor * m[column]![c]!;
    }
  }
  return m.map((row, i) => row[n]! / row[i]!);
}

/** Whether three of the points are nearly in one line, which pins nothing down. */
function inLine(points: Point[], enough: number) {
  return points.some((a, i) => points.some((b, j) => j > i && points.some((c, k) => {
    if (k <= j) return false;
    const twiceArea = Math.abs((b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]));
    return twiceArea < enough;
  })));
}

/** The conversion from picture to floor that takes the four picture points to the four plan points. */
export function homography(picture: Point[], floor: Point[]): number[] | null {
  if (picture.length !== 4 || floor.length !== 4 || inLine(picture, 0.005) || inLine(floor, 0.2)) return null;
  const rows: number[][] = [];
  const values: number[] = [];
  picture.forEach(([u, v], i) => {
    const [x, y] = floor[i]!;
    rows.push([u, v, 1, 0, 0, 0, -u * x, -v * x], [0, 0, 0, u, v, 1, -u * y, -v * y]);
    values.push(x, y);
  });
  const h = solve(rows, values);
  return h ? [...h, 1] : null;
}

/** Where on the floor a point of the picture is, or null if it is at or above the horizon. */
export function toFloor(h: number[], [u, v]: Point, calibrated: Point[]): Point | null {
  const w = h[6]! * u + h[7]! * v + h[8]!;
  const [cu, cv] = calibrated[0]!;
  // Beyond the horizon the sign flips, and the answer would be behind the camera.
  if (Math.abs(w) < 1e-9 || Math.sign(w) !== Math.sign(h[6]! * cu + h[7]! * cv + h[8]!)) return null;
  return [tidy((h[0]! * u + h[1]! * v + h[2]!) / w), tidy((h[3]! * u + h[4]! * v + h[5]!) / w)];
}

/** How far out the calibration puts a fifth point, in metres. */
export function testError(calibration: Pick<Calibration, 'picture' | 'floor'>, picture: Point, floor: Point): number {
  const h = homography(calibration.picture, calibration.floor);
  const found = h && toFloor(h, picture, calibration.picture);
  return found ? distance(found, floor) : Infinity;
}

export type Picture = { width: number; height: number };

/**
 * Why a camera's calibration can't be used, or null if it can. [movedAt] is when the phone last
 * felt itself being moved.
 */
export function outOfDate(p: Placement, picture?: Picture, movedAt?: number | null): string | null {
  const c = p.calibration;
  if (!c) return 'not calibrated';
  const { position, height, yaw, pitch } = c.pose;
  if (distance(position, p.position) > 0.05 || Math.abs(height - p.height) > 0.05 || Math.abs(wrap180(yaw - p.yaw)) > 2 ||
    Math.abs(pitch - p.pitch) > 2) return 'its place on the plan has changed';
  // The same picture resized keeps its shape, and the points are parts of it, so they still fit.
  if (picture && Math.abs(picture.width / picture.height - c.width / c.height) > 0.02) return 'its picture has turned or changed shape';
  if (movedAt && movedAt > c.at) return 'the phone has been moved';
  return null;
}

const roomAt = (plan: Plan, p: Point) => plan.rooms.find((r) => inside(p, r.polygon))?.id ?? null;

/** Where the person in a box is standing. Without a trustworthy answer, only the camera's room. */
export function locate(plan: Plan, placement: Placement, box: Box, picture: Picture, at: number, movedAt?: number | null): Observation | null {
  const [left, , right, bottom, confidence] = box;
  const facing: Point = [
    placement.position[0] + Math.cos((placement.yaw * Math.PI) / 180) * 0.5,
    placement.position[1] + Math.sin((placement.yaw * Math.PI) / 180) * 0.5,
  ];
  const room = roomAt(plan, facing) ?? roomAt(plan, placement.position);
  if (!room) return null;
  const roomOnly: Observation = { at, deviceId: placement.deviceId, roomId: room, position: null, confidence };
  const c = placement.calibration;
  if (!c || outOfDate(placement, picture, movedAt) || bottom >= BOTTOM_EDGE) return roomOnly;
  const h = homography(c.picture, c.floor);
  const found = h && toFloor(h, [(left + right) / 2, bottom], c.picture);
  if (!found) return roomOnly;
  const foundRoom = roomAt(plan, found);
  if (!foundRoom) return roomOnly;
  const { reason } = look(plan, solids(plan, true), placement, found);
  if (reason === 'blocked' || reason === 'too-far') return roomOnly;
  return { ...roomOnly, roomId: foundRoom, position: found };
}

const heading = (from: Point, to: Point) => (Math.atan2(to[1] - from[1], to[0] - from[0]) * 180) / Math.PI;
const reach = (ms: number) => MATCH_METRES + (WALKING * ms) / 1000;

/** Whether two rooms share a door. */
const joined = (plan: Plan, a: string, b: string) =>
  plan.openings.some((o) => o.type === 'door' && o.connects.includes(a) && o.connects.includes(b));

/** Follows people from one sighting to the next and merges what two cameras both see. */
export class Tracker {
  private figures: Figure[] = [];
  private next = 1;

  constructor(private readonly plan: Plan) {}

  /** One camera's sightings at one moment. */
  add(seen: Observation[]) {
    if (!seen.length) return;
    const at = seen[0]!.at;
    this.forget(at);
    const taken = new Set<Figure>();
    for (const one of seen) {
      const figure = this.match(one, taken);
      if (figure) {
        this.move(figure, one);
        taken.add(figure);
      } else {
        const created: Figure = {
          id: `person_${this.next++}`, deviceId: one.deviceId, roomId: one.roomId, position: one.position, heading: null,
          confidence: one.confidence, seenAt: at, trail: one.position ? [one.position] : [],
        };
        this.figures.push(created);
        taken.add(created);
      }
    }
  }

  private match(one: Observation, taken: Set<Figure>): Figure | undefined {
    const free = this.figures.filter((f) => !taken.has(f));
    if (!one.position) return free.find((f) => f.roomId === one.roomId && (f.deviceId === one.deviceId || !f.position));
    const near = free
      .map((f) => {
        if (!f.position) return { f, far: f.roomId === one.roomId ? MATCH_METRES : Infinity };
        const far = distance(f.position, one.position!);
        const age = one.at - f.seenAt;
        // Two cameras must agree closely before two figures become one.
        const sameView = f.deviceId === one.deviceId;
        const throughDoor = f.roomId !== one.roomId && age > SAME_PERSON_MS && joined(this.plan, f.roomId, one.roomId);
        const allowed = sameView || throughDoor ? reach(age) : age <= SAME_PERSON_MS ? SAME_PERSON_METRES : 0;
        return { f, far: far <= allowed ? far : Infinity };
      })
      .filter((m) => m.far !== Infinity)
      .sort((a, b) => a.far - b.far);
    return near[0]?.f;
  }

  private move(figure: Figure, one: Observation) {
    // The surer of two views counts for more.
    const weight = figure.deviceId === one.deviceId ? SMOOTH : one.confidence / (one.confidence + figure.confidence);
    let to = one.position;
    if (to && figure.position) {
      to = [tidy(figure.position[0] + (to[0] - figure.position[0]) * weight), tidy(figure.position[1] + (to[1] - figure.position[1]) * weight)];
      if (distance(figure.position, to) > 0.1) figure.heading = heading(figure.position, to);
    }
    // A second camera that only knows the room doesn't take a known place away.
    if (!to && figure.position && figure.deviceId !== one.deviceId && figure.roomId === one.roomId) {
      figure.seenAt = one.at;
      return;
    }
    Object.assign(figure, { deviceId: one.deviceId, roomId: one.roomId, position: to, confidence: one.confidence, seenAt: one.at });
    if (to) figure.trail = [...figure.trail, to].slice(-12);
  }

  private forget(now: number) {
    this.figures = this.figures.filter((f) => now - f.seenAt < FORGET_MS);
  }

  /** Who is there at [now]. */
  at(now: number): Figure[] {
    this.forget(now);
    return this.figures;
  }
}

/** The figures at one moment of a recording. The sightings must be in time order. */
export function figuresAt(plan: Plan, seen: Observation[], now: number): Figure[] {
  const tracker = new Tracker(plan);
  let group: Observation[] = [];
  const flush = () => {
    tracker.add(group);
    group = [];
  };
  for (const one of seen) {
    if (one.at > now) break;
    if (group.length && (group[0]!.at !== one.at || group[0]!.deviceId !== one.deviceId)) flush();
    group.push(one);
  }
  flush();
  return tracker.at(now);
}

/** Where to put a figure known only to be in a room. */
export const roomCentre = (plan: Plan, roomId: string): Point | null => {
  const room = plan.rooms.find((r) => r.id === roomId);
  return room ? interiorPoint(room.polygon) : null;
};
