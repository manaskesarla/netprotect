/**
 * The weakest path: the way from an entry to a protected room with the lowest estimated chance
 * of being noticed. It compares layouts. It is not a prediction and does not guarantee safety.
 */
import { cameraCoverage, CELL, floorCells, look, solids, type Cell } from './coverage';
import { centre, crosses, distance, edges, inside, project, type Point } from './geometry';
import type { Placement } from './placement';
import type { Opening, Plan } from './plan';
import { pieces } from './walls';

/** Assumptions, to be replaced by measured results from steps 6 and 13. */
export const WALK_SPEED = 1.4;
export const NEAR_CHANCE = 0.6;
export const NEAR_METRES = 2;
export const FAR_CHANCE = 0.1;
export const VIBRATION_CHANCE = 0.9;
export const HIGHEST_CHANCE = 0.99;
/** Makes the faster of two equal routes win. It is not part of the score. */
const TIE_PER_SECOND = 1e-6;
const MAX_ROOMS = 3;

export const cost = (chance: number) => -Math.log(1 - Math.min(HIGHEST_CHANCE, Math.max(0, chance)));
export const score = (total: number) => Math.round(100 * (1 - Math.exp(-total)));

/** Chance per second of being noticed by one camera that sees the spot. */
export function chanceAt(metres: number, range: number) {
  if (metres <= NEAR_METRES || range <= NEAR_METRES) return NEAR_CHANCE;
  const along = Math.min(1, (metres - NEAR_METRES) / (range - NEAR_METRES));
  return NEAR_CHANCE + (FAR_CHANCE - NEAR_CHANCE) * along;
}

export type Step = { at: Point; time: number; cost: number };
export type Crossing = { id: string; at: number; seconds: number };
export type Route = { entry: string; room: string; cost: number; time: number; unseen: number; steps: Step[]; openings: Crossing[];
  /** The first moment a camera or sensor has a chance of noticing. */
  noticed: { at: Point; time: number } | null;
};

type Link = {
  to: number;
  seconds: number;
  /** The opening passed through, if any. */
  opening?: Opening;
  /** The squares whose detection rate applies, each for part of the time. */
  parts: [cell: number, seconds: number][];
};

export type Graph = {
  cells: Cell[];
  links: Link[][];
  /** Where each way in starts. It is outside, where nothing on this plan can see. */
  starts: { id: string; at: Point; links: Link[] }[];
};

export const outsideOpenings = (plan: Plan) => plan.openings.filter((o) => o.connects.includes('outside'));

/** The movement map: open 25 cm squares, joined to their neighbours where one can walk. */
export function graph(plan: Plan, entries: string[]): Graph {
  const cells = floorCells(plan);
  // Every opening is a gap to walk or climb through. What is left at floor height is wall.
  const walls = pieces({ ...plan, openings: plan.openings.map((o) => ({ ...o, type: 'door' as const })) }).filter((p) => p.bottom === 0);
  const furniture = plan.obstacles.flatMap((o) => edges(o.polygon));
  const through = (a: Point, b: Point) => plan.openings.find((o) => crosses([a, b], [o.from, o.to]));
  const blockedLine = (a: Point, b: Point) =>
    walls.some((w) => meets(a, b, w.from, w.to)) || furniture.some(([c, d]) => meets(a, b, c, d));

  const key = ([x, y]: Point) => `${Math.round(x * 1000)},${Math.round(y * 1000)}`;
  const byPlace = new Map(cells.map((c, i) => [key(c.centre), i]));
  const at = (x: number, y: number) => {
    const found = byPlace.get(key([x, y]));
    return found === undefined || cells[found]!.blocked ? undefined : found;
  };

  const links: Link[][] = cells.map(() => []);
  cells.forEach((cell, i) => {
    if (cell.blocked) return;
    const [x, y] = cell.centre;
    for (const dx of [-CELL, 0, CELL]) {
      for (const dy of [-CELL, 0, CELL]) {
        const j = dx || dy ? at(x + dx, y + dy) : undefined;
        if (j === undefined) continue;
        // No squeezing diagonally past a blocked corner.
        if (dx && dy && (at(x + dx, y) === undefined || at(x, y + dy) === undefined)) continue;
        const to = cells[j]!.centre;
        if (blockedLine(cell.centre, to)) continue;
        const opening = through(cell.centre, to);
        // Rooms connect only through openings.
        if (cell.room !== cells[j]!.room && !opening) continue;
        const seconds = distance(cell.centre, to) / WALK_SPEED;
        const parts: Link['parts'] = [[i, seconds / 2], [j, seconds / 2]];
        // While it is being opened, the walker stands on the near side.
        if (opening) parts.push([i, opening.openSeconds]);
        links[i]!.push({ to: j, seconds: seconds + (opening?.openSeconds ?? 0), opening, parts });
      }
    }
  });

  const starts = outsideOpenings(plan)
    .filter((o) => entries.includes(o.id))
    .map((opening) => {
      const middle = centre([opening.from, opening.to]);
      const room = opening.connects.find((c) => c !== 'outside');
      const near = cells.flatMap((c, i) => {
        const far = distance(middle, c.centre);
        if (c.blocked || c.room !== room || far > CELL * 1.5) return [];
        // Start a hair inside, so the wall holding the door does not count as in the way.
        const from: Point = [middle[0] + ((c.centre[0] - middle[0]) * 0.02) / far, middle[1] + ((c.centre[1] - middle[1]) * 0.02) / far];
        if (blockedLine(from, c.centre)) return [];
        const walk = far / WALK_SPEED;
        return [{ to: i, seconds: opening.openSeconds + walk, opening, parts: [[i, walk]] as Link['parts'] }];
      });
      return { id: opening.id, at: middle, links: near };
    });

  return { cells, links, starts };
}

/** Whether a-b touches the wall c-d anywhere. */
function meets(a: Point, b: Point, c: Point, d: Point) {
  return crosses([a, b], [c, d]) || [c, d].some((p) => project(p, [a, b]).distance < 0.001) || [a, b].some((p) => project(p, [c, d]).distance < 0.001);
}

export type Sensors = {
  /** Summed cost per second of every camera that sees each square. */
  rate: number[];
  /** One-off cost of using each opening. */
  opening: Map<string, number>;
};

/** What one camera adds to each square. Doors count as closed. */
export function cameraRates(plan: Plan, cells: Cell[], camera: Placement): number[] {
  const { reasons, distances } = cameraCoverage(plan, cells, solids(plan, false), camera);
  return reasons.map((r, i) => (r === 'visible' && !cells[i]!.blocked ? cost(chanceAt(distances[i]!, camera.rangeMetres)) : 0));
}

export function sensorsFrom(plan: Plan, cells: Cell[], placements: Placement[]): Sensors {
  const rate: number[] = cells.map(() => 0);
  const opening = new Map<string, number>();
  for (const p of placements) {
    if (p.openingId !== null) opening.set(p.openingId, (opening.get(p.openingId) ?? 0) + cost(VIBRATION_CHANCE));
    else cameraRates(plan, cells, p).forEach((r, i) => (rate[i]! += r));
  }
  return { rate, opening };
}

const linkCost = (link: Link, sensors: Sensors) =>
  link.parts.reduce((sum, [cell, seconds]) => sum + sensors.rate[cell]! * seconds, 0) +
  (link.opening ? (sensors.opening.get(link.opening.id) ?? 0) : 0);

/** The walkable square closest to the middle of a room, or -1. */
export function targetCell(plan: Plan, cells: Cell[], roomId: string) {
  const room = plan.rooms.find((r) => r.id === roomId);
  if (!room) return -1;
  const middle = centre(room.polygon);
  let best = -1;
  cells.forEach((c, i) => {
    if (c.room !== roomId || c.blocked || !inside(c.centre, room.polygon)) return;
    if (best < 0 || distance(c.centre, middle) < distance(cells[best]!.centre, middle)) best = i;
  });
  return best;
}

/** Smallest first. */
class Queue {
  private items: [number, number][] = [];
  push(priority: number, value: number) {
    let i = this.items.push([priority, value]) - 1;
    while (i > 0) {
      const up = (i - 1) >> 1;
      if (this.items[up]![0] <= priority) break;
      [this.items[i], this.items[up]] = [this.items[up]!, this.items[i]!];
      i = up;
    }
  }
  pop(): number | undefined {
    const top = this.items[0];
    const last = this.items.pop();
    if (!top || !last) return undefined;
    if (this.items.length) {
      this.items[0] = last;
      for (let i = 0; ; ) {
        let low = i;
        for (const child of [2 * i + 1, 2 * i + 2]) if (child < this.items.length && this.items[child]![0] < this.items[low]![0]) low = child;
        if (low === i) break;
        [this.items[i], this.items[low]] = [this.items[low]!, this.items[i]!];
        i = low;
      }
    }
    return top[1];
  }
}

/** Dijkstra from every entry at once. One route for each room that can be reached, weakest first. */
export function findRoutes(plan: Plan, map: Graph, sensors: Sensors, rooms: string[]): Route[] {
  const count = map.cells.length;
  const best: number[] = new Array(count).fill(Infinity);
  const from: ({ previous: number; link: Link; start?: number } | null)[] = new Array(count).fill(null);
  const done: boolean[] = new Array(count).fill(false);
  const queue = new Queue();
  const reach = (link: Link, previous: number, so: number, start?: number) => {
    const total = so + linkCost(link, sensors) + TIE_PER_SECOND * link.seconds;
    if (total < best[link.to]!) {
      best[link.to] = total;
      from[link.to] = { previous, link, start };
      queue.push(total, link.to);
    }
  };
  map.starts.forEach((start, n) => start.links.forEach((link) => reach(link, -1, 0, n)));
  for (let i = queue.pop(); i !== undefined; i = queue.pop()) {
    if (done[i]) continue;
    done[i] = true;
    for (const link of map.links[i]!) reach(link, i, best[i]!);
  }

  return rooms
    .slice(0, MAX_ROOMS)
    .flatMap((room) => {
      const target = targetCell(plan, map.cells, room);
      if (target < 0 || best[target] === Infinity) return [];
      const path: { link: Link; to: number }[] = [];
      let start = 0;
      for (let i = target; i >= 0; ) {
        const step = from[i]!;
        path.unshift({ link: step.link, to: i });
        if (step.start !== undefined) start = step.start;
        i = step.previous;
      }
      return [describe(map, sensors, start, path, room)];
    })
    .sort((a, b) => a.cost - b.cost || a.time - b.time);
}

function describe(map: Graph, sensors: Sensors, start: number, path: { link: Link; to: number }[], room: string): Route {
  const entry = map.starts[start]!;
  const route: Route = { entry: entry.id, room, cost: 0, time: 0, unseen: 0, steps: [{ at: entry.at, time: 0, cost: 0 }], openings: [], noticed: null };
  for (const { link, to } of path) {
    if (link.opening) {
      // An inside door is opened from the near square; a way in, from outside.
      const before = route.steps.length === 1 ? 0 : link.parts[0]![1];
      route.openings.push({ id: link.opening.id, at: route.time + before, seconds: link.opening.openSeconds });
    }
    const outside = link.seconds - link.parts.reduce((sum, [, s]) => sum + s, 0);
    route.unseen += outside + link.parts.reduce((sum, [cell, s]) => sum + (sensors.rate[cell]! > 0 ? 0 : s), 0);
    if (!route.noticed && linkCost(link, sensors) > 0) route.noticed = noticedIn(map, sensors, link, route.time, route.steps);
    route.time += link.seconds;
    route.cost += linkCost(link, sensors);
    route.steps.push({ at: map.cells[to]!.centre, time: route.time, cost: route.cost });
  }
  return route;
}

/** When, during one move, the first camera or sensor could notice. */
function noticedIn(map: Graph, sensors: Sensors, link: Link, now: number, steps: Step[]) {
  const here = steps.at(-1)!.at;
  const there = map.cells[link.to]!.centre;
  const sensor = link.opening !== undefined && (sensors.opening.get(link.opening.id) ?? 0) > 0;
  const watched = (part: Link['parts'][number] | undefined) => part !== undefined && sensors.rate[part[0]]! > 0;
  // From outside: the sensor on the way in at once, otherwise nothing until it is open.
  if (steps.length === 1) return sensor ? { at: here, time: now } : { at: there, time: now + link.seconds - link.parts[0]![1] };
  const [near, far] = link.parts;
  if (watched(near)) return { at: here, time: now };
  if (sensor) return { at: here, time: now + near![1] };
  return { at: there, time: now + link.seconds - far![1] };
}

export type Choices = {
  /** Outside doors and windows that can't be used. All others are ways in. */
  excluded: string[];
  rooms: string[];
};

export const entriesFor = (plan: Plan, choices: Choices) =>
  outsideOpenings(plan).map((o) => o.id).filter((id) => !choices.excluded.includes(id));

/** Why nothing can be calculated, or null. */
export function missing(plan: Plan, choices: Choices): string | null {
  if (!entriesFor(plan, choices).length) return 'Choose at least one way in: an outside door or window.';
  if (!choices.rooms.some((id) => plan.rooms.some((r) => r.id === id))) return 'Choose a room to protect.';
  return null;
}

export type Result = {
  /** Weakest first. The first one is the home's score. */
  routes: Route[];
  /** Protected rooms that no way in leads to. */
  unreachable: string[];
};

export function analyse(plan: Plan, placements: Placement[], choices: Choices): Result {
  const map = graph(plan, entriesFor(plan, choices));
  const rooms = choices.rooms.filter((id) => plan.rooms.some((r) => r.id === id)).slice(0, MAX_ROOMS);
  const routes = findRoutes(plan, map, sensorsFrom(plan, map.cells, placements), rooms);
  return { routes, unreachable: rooms.filter((id) => !routes.some((r) => r.room === id)) };
}

/** Which cameras see any part of the route, and which vibration phones are on it. */
export function sensorsAlong(plan: Plan, route: Route, placements: Placement[]): string[] {
  const walls = solids(plan, false);
  return placements
    .filter((p) =>
      p.openingId !== null
        ? route.openings.some((o) => o.id === p.openingId)
        : route.steps.slice(1).some((s) => look(plan, walls, p, s.at).reason === 'visible'),
    )
    .map((p) => p.deviceId);
}
