/** Points are metres on the floor plan: x goes right, y goes down. */
export type Point = [number, number];
export type Edge = [Point, Point];

/** Drawn points snap to this. */
export const GRID = 0.1;
/** Two points closer than this are the same point. */
export const SAME = 0.005;

/** Removes floating point noise. Plans are exact to a millimetre. */
export const tidy = (n: number) => Math.round(n * 1000) / 1000 || 0;
export const snap = (n: number) => tidy(Math.round(n / GRID) * GRID);
export const snapPoint = ([x, y]: Point): Point => [snap(x), snap(y)];

/** What part of the plan the drawing area shows. `scale` is pixels per metre. */
export type View = { scale: number; offsetX: number; offsetY: number };

/** The only conversion between the screen and the house. */
export const toPlan = (view: View, x: number, y: number): Point => [(x - view.offsetX) / view.scale, (y - view.offsetY) / view.scale];
export const toScreen = (view: View, [x, y]: Point): Point => [x * view.scale + view.offsetX, y * view.scale + view.offsetY];

/** Zooms while keeping the house point under the finger where it is. */
export function zoomAt(view: View, x: number, y: number, factor: number): View {
  const scale = Math.min(300, Math.max(10, view.scale * factor));
  const [px, py] = toPlan(view, x, y);
  return { scale, offsetX: x - px * scale, offsetY: y - py * scale };
}

export const distance = (a: Point, b: Point) => Math.hypot(b[0] - a[0], b[1] - a[1]);
export const edges = (polygon: Point[]): Edge[] => polygon.map((p, i) => [p, polygon[(i + 1) % polygon.length]!]);
export const samePoint = (a: Point, b: Point) => distance(a, b) <= SAME;

/** How far along a-b the nearest point to p is, from 0 to 1, and how far away p is. */
export function project(p: Point, [a, b]: Edge) {
  const dx = b[0] - a[0];
  const dy = b[1] - a[1];
  const length2 = dx * dx + dy * dy;
  const t = length2 === 0 ? 0 : Math.min(1, Math.max(0, ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / length2));
  const at: Point = [a[0] + dx * t, a[1] + dy * t];
  return { t, at, distance: distance(p, at) };
}

export const onSegment = (p: Point, edge: Edge) => project(p, edge).distance <= SAME;
export const onBoundary = (p: Point, polygon: Point[]) => edges(polygon).some((edge) => onSegment(p, edge));

/** Inside the polygon and not on its edge. */
export function strictlyInside(p: Point, polygon: Point[]) {
  if (onBoundary(p, polygon)) return false;
  const crossings = edges(polygon).filter(
    ([a, b]) => a[1] > p[1] !== b[1] > p[1] && p[0] < a[0] + ((p[1] - a[1]) / (b[1] - a[1])) * (b[0] - a[0]),
  );
  return crossings.length % 2 === 1;
}

export const inside = (p: Point, polygon: Point[]) => onBoundary(p, polygon) || strictlyInside(p, polygon);

const side = (a: Point, b: Point, c: Point) => {
  const cross = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
  return Math.abs(cross) <= SAME * distance(a, b) ? 0 : Math.sign(cross);
};

/** True when two segments pass through each other. Touching or running along is not crossing. */
export function crosses([a, b]: Edge, [c, d]: Edge) {
  const [s1, s2, s3, s4] = [side(a, b, c), side(a, b, d), side(c, d, a), side(c, d, b)];
  return s1 * s2 < 0 && s3 * s4 < 0;
}

export function selfCrossing(polygon: Point[]) {
  const list = edges(polygon);
  const touches = polygon.some((p, i) =>
    list.some((edge, j) => j !== i && j !== (i + polygon.length - 1) % polygon.length && onSegment(p, edge)),
  );
  return touches || list.some((a, i) => list.some((b, j) => j > i && crosses(a, b)));
}

export function area(polygon: Point[]) {
  return Math.abs(edges(polygon).reduce((sum, [a, b]) => sum + a[0] * b[1] - b[0] * a[1], 0)) / 2;
}

export function bounds(points: Point[]) {
  const xs = points.map((p) => p[0]);
  const ys = points.map((p) => p[1]);
  return { minX: Math.min(...xs), minY: Math.min(...ys), maxX: Math.max(...xs), maxY: Math.max(...ys) };
}

export const centre = (polygon: Point[]): Point => [
  polygon.reduce((s, p) => s + p[0], 0) / polygon.length,
  polygon.reduce((s, p) => s + p[1], 0) / polygon.length,
];

/** A point safely inside a simple polygon, even an L-shaped one. */
export function interiorPoint(polygon: Point[]): Point {
  const middle = centre(polygon);
  if (strictlyInside(middle, polygon)) return middle;
  const n = polygon.length;
  for (let i = 0; i < n; i++) {
    const candidate = centre([polygon[i]!, polygon[(i + 1) % n]!, polygon[(i + 2) % n]!]);
    if (strictlyInside(candidate, polygon)) return candidate;
  }
  return middle;
}
