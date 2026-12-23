/**
 * Which parts of the floor each camera can see. It is an estimate: the camera's picture is
 * treated as simple angles, and lens bending is ignored.
 */
import { bounds, distance, edges, inside, project, strictlyInside, tidy, type Edge, type Point } from './geometry';
import { bearing, radians, wrap180, type Placement } from './placement';
import type { Plan } from './plan';
import { pieces, type Piece } from './walls';

export const CELL = 0.25;
/** The camera should see something this high above each square. */
export const TARGET_HEIGHT = 1.0;

export type Cell = { room: string; centre: Point; blocked: boolean };
export type Reason = 'visible' | 'too-far' | 'outside-view' | 'blocked';

/** Squares whose centres are inside a room. Those under furniture are marked blocked. */
export function floorCells(plan: Plan): Cell[] {
  const points = plan.rooms.flatMap((r) => r.polygon);
  if (!points.length) return [];
  const { minX, minY, maxX, maxY } = bounds(points);
  const cells: Cell[] = [];
  for (let row = 0; minY + row * CELL < maxY; row++) {
    for (let column = 0; minX + column * CELL < maxX; column++) {
      const centre: Point = [tidy(minX + (column + 0.5) * CELL), tidy(minY + (row + 0.5) * CELL)];
      const room = plan.rooms.find((r) => inside(centre, r.polygon));
      if (room) cells.push({ room: room.id, centre, blocked: plan.obstacles.some((o) => inside(centre, o.polygon)) });
    }
  }
  return cells;
}

/** What can block a view. With doors closed they count as wall. */
export function solids(plan: Plan, doorsOpen: boolean): Piece[] {
  const openings = doorsOpen ? plan.openings : plan.openings.filter((o) => o.type !== 'door');
  // Walls reach the ceiling, so nothing looks over them however high the camera is.
  return pieces({ ...plan, openings }).map((p) => (p.top >= plan.wallHeight ? { ...p, top: Infinity } : p));
}

const TOLERANCE = 0.002;

/** Where along from-to it meets the segment, or null. Touching an end counts, so corners block. */
function meets(from: Point, to: Point, [a, b]: Edge): number | null {
  const [dx, dy] = [to[0] - from[0], to[1] - from[1]];
  const [ex, ey] = [b[0] - a[0], b[1] - a[1]];
  const length = Math.hypot(dx, dy);
  const wall = Math.hypot(ex, ey);
  const cross = dx * ey - dy * ex;
  if (Math.abs(cross) < 1e-9 * length * wall) {
    // Parallel. Looking along a wall is blocked.
    const on = [a, b].map((p) => project(p, [from, to])).find((found) => found.distance <= TOLERANCE);
    return on ? on.t : null;
  }
  const t = ((a[0] - from[0]) * ey - (a[1] - from[1]) * ex) / cross;
  const u = ((a[0] - from[0]) * dy - (a[1] - from[1]) * dx) / cross;
  const slackT = TOLERANCE / length;
  const slackU = TOLERANCE / wall;
  return t >= -slackT && t <= 1 + slackT && u >= -slackU && u <= 1 + slackU ? t : null;
}

/** A camera mounted on a wall starts just inside the room it faces. */
export function viewpoint(plan: Plan, camera: Placement): Point {
  const facing: Point = [Math.cos(radians(camera.yaw)), Math.sin(radians(camera.yaw))];
  let [x, y] = camera.position;
  for (const room of plan.rooms) {
    for (const [a, b] of edges(room.polygon)) {
      if (project([x, y], [a, b]).distance > 0.02) continue;
      const length = distance(a, b) || 1;
      let normal: Point = [-(b[1] - a[1]) / length, (b[0] - a[0]) / length];
      if (normal[0] * facing[0] + normal[1] * facing[1] < 0) normal = [-normal[0], -normal[1]];
      [x, y] = [x + normal[0] * 0.03, y + normal[1] * 0.03];
    }
  }
  return [x, y];
}

function hidden(plan: Plan, walls: Piece[], from: Point, height: number, to: Point): boolean {
  const heightAt = (t: number) => height + (TARGET_HEIGHT - height) * t;
  const throughWall = walls.some((wall) => {
    const t = meets(from, to, [wall.from, wall.to]);
    return t !== null && heightAt(t) >= wall.bottom - 1e-9 && heightAt(t) <= wall.top + 1e-9;
  });
  if (throughWall) return true;
  return plan.obstacles.some((item) => {
    const stops = [0, 1, ...edges(item.polygon).map((e) => meets(from, to, e)).filter((t) => t !== null)].sort((a, b) => a - b);
    return stops.some((start, i) => {
      const end = stops[i + 1];
      if (end === undefined || end - start < 1e-6) return false;
      const middle = (start + end) / 2;
      const over: Point = [from[0] + (to[0] - from[0]) * middle, from[1] + (to[1] - from[1]) * middle];
      // The line is straight, so its lowest point over the item is at one end.
      return strictlyInside(over, item.polygon) && Math.min(heightAt(start), heightAt(end)) <= item.height;
    });
  });
}

/** Whether one camera can see a point 1 m above this place, and if not, why. */
export function look(plan: Plan, walls: Piece[], camera: Placement, target: Point): { reason: Reason; distance: number } {
  const far = distance(camera.position, target);
  const answer = (reason: Reason) => ({ reason, distance: far });
  if (far > camera.rangeMetres) return answer('too-far');
  const up = (Math.atan2(TARGET_HEIGHT - camera.height, far) * 180) / Math.PI;
  const across = far < 0.01 ? 0 : wrap180(bearing(camera.position, target) - camera.yaw);
  if (Math.abs(across) > camera.horizontalFov / 2 || Math.abs(up - camera.pitch) > camera.verticalFov / 2) return answer('outside-view');
  return answer(hidden(plan, walls, viewpoint(plan, camera), camera.height, target) ? 'blocked' : 'visible');
}

export type CameraResult = { deviceId: string; reasons: Reason[]; distances: number[] };

export function cameraCoverage(plan: Plan, cells: Cell[], walls: Piece[], camera: Placement): CameraResult {
  const seen = cells.map((cell) => look(plan, walls, camera, cell.centre));
  return { deviceId: camera.deviceId, reasons: seen.map((s) => s.reason), distances: seen.map((s) => Math.round(s.distance * 100) / 100) };
}

export type Coverage = {
  cells: Cell[];
  cameras: CameraResult[];
  /** How many cameras see each square. */
  seenBy: number[];
  /** Percentage of open floor seen by at least one camera. Null for a room that is all furniture. */
  rooms: { id: string; percent: number | null }[];
  percent: number | null;
};

export function combine(plan: Plan, cells: Cell[], cameras: CameraResult[]): Coverage {
  const seenBy = cells.map((_, i) => cameras.filter((c) => c.reasons[i] === 'visible').length);
  const percent = (wanted: (cell: Cell) => boolean) => {
    const open = cells.map((cell, i) => ({ cell, i })).filter(({ cell }) => !cell.blocked && wanted(cell));
    return open.length ? Math.round((100 * open.filter(({ i }) => seenBy[i]! > 0).length) / open.length) : null;
  };
  return {
    cells,
    cameras,
    seenBy,
    rooms: plan.rooms.map((r) => ({ id: r.id, percent: percent((c) => c.room === r.id) })),
    percent: percent(() => true),
  };
}

/** Recalculates only the cameras that changed since the last call. */
export class CoverageCalculator {
  private house = '';
  private cells: Cell[] = [];
  private walls: Piece[] = [];
  private readonly known = new Map<string, CameraResult>();
  /** How many cameras have been worked out, for tests. */
  calculations = 0;

  update(plan: Plan, placements: Placement[], doorsOpen: boolean): Coverage {
    const house = JSON.stringify([plan, doorsOpen]);
    if (house !== this.house) {
      this.house = house;
      this.cells = floorCells(plan);
      this.walls = solids(plan, doorsOpen);
      this.known.clear();
    }
    const results = placements.map((camera) => {
      const key = JSON.stringify(camera);
      let result = this.known.get(key);
      if (!result) {
        result = cameraCoverage(plan, this.cells, this.walls, camera);
        this.calculations++;
      }
      return [key, result] as const;
    });
    this.known.clear();
    for (const [key, result] of results) this.known.set(key, result);
    return combine(plan, this.cells, results.map(([, result]) => result));
  }
}

const WHY: Record<Reason, string> = {
  visible: 'can see it',
  'too-far': 'too far away',
  'outside-view': 'outside the view',
  blocked: 'view is blocked',
};

/** Why each camera does or doesn't see a square. */
export function explain(coverage: Coverage, index: number, name: (deviceId: string) => string): string[] {
  if (coverage.cells[index]!.blocked) return ['Furniture stands here.'];
  if (!coverage.cameras.length) return ['No camera is placed yet.'];
  return coverage.cameras.map(
    (c) => `${name(c.deviceId)}: ${WHY[c.reasons[index]!]} (${c.distances[index]!.toFixed(1)} m)`,
  );
}

/** The square containing a point, or -1. */
export const cellAt = (cells: Cell[], p: Point) =>
  cells.findIndex((c) => Math.abs(c.centre[0] - p[0]) <= CELL / 2 && Math.abs(c.centre[1] - p[1]) <= CELL / 2);
