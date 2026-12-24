/**
 * The burglar simulation's timeline: where the figure is, and what has noticed it, at any moment
 * of a step 11 route. Nothing here is random and nothing is drawn.
 */
import { floorCells } from './coverage';
import type { Point } from './geometry';
import { openingName } from './names';
import type { Placement } from './placement';
import type { Plan } from './plan';
import { cameraRates, cost, score, VIBRATION_CHANCE, type Route } from './route';

export type Phase = {
  kind: 'walk' | 'open';
  start: number;
  end: number;
  from: Point;
  to: Point;
  /** The way the figure faces, in radians from +x towards +y. */
  heading: number;
  opening: string | null;
  room: string | null;
  /** Cameras that see the figure during this phase. */
  cameras: string[];
  /** Vibration phones set off by this phase. */
  sensors: string[];
  /** Cost when the phase starts, the one-off part, and how much it adds over its length. */
  before: number;
  jump: number;
  added: number;
  unseenBefore: number;
};

export type Timeline = {
  route: Route;
  phases: Phase[];
  duration: number;
  /** When the figure could first be noticed, and when that became more likely than not. */
  noticedAt: number | null;
  likelyAt: number | null;
};

const LIKELY = Math.log(2);

export function timeline(plan: Plan, route: Route, placements: Placement[]): Timeline {
  const cells = floorCells(plan);
  const byPlace = new Map(cells.map((c, i) => [`${c.centre}`, i]));
  const cameras = placements.filter((p) => p.openingId === null).map((p) => ({ id: p.deviceId, rates: cameraRates(plan, cells, p) }));
  const phases: Phase[] = [];
  let total = 0;
  let unseen = 0;

  const add = (kind: Phase['kind'], start: number, end: number, from: Point, to: Point, facing: Point, opening: string | null, cell: number | null) => {
    const seeing = cell === null ? [] : cameras.filter((c) => c.rates[cell]! > 0);
    const sensors = kind === 'open' ? placements.filter((p) => p.openingId !== null && p.openingId === opening).map((p) => p.deviceId) : [];
    const jump = sensors.length * cost(VIBRATION_CHANCE);
    const added = seeing.reduce((sum, c) => sum + c.rates[cell!]!, 0) * (end - start);
    phases.push({
      kind, start, end, from, to, opening,
      heading: Math.atan2(facing[1], facing[0]),
      room: cell === null ? null : cells[cell]!.room,
      cameras: seeing.map((c) => c.id),
      sensors,
      before: total,
      jump,
      added,
      unseenBefore: unseen,
    });
    total += jump + added;
    if (!seeing.length) unseen += end - start;
  };

  for (let k = 1; k < route.steps.length; k++) {
    const [a, b] = [route.steps[k - 1]!, route.steps[k]!];
    const facing: Point = [b.at[0] - a.at[0], b.at[1] - a.at[1]];
    const crossing = route.openings.find((o) => o.at >= a.time - 1e-9 && o.at < b.time - 1e-9);
    const to = byPlace.get(`${b.at}`)!;
    if (k === 1) {
      // Opened from outside, where only a sensor on it can tell.
      const open = crossing!.seconds;
      add('open', 0, open, a.at, a.at, facing, crossing!.id, null);
      add('walk', open, b.time, a.at, b.at, facing, null, to);
      continue;
    }
    const near = byPlace.get(`${a.at}`)!;
    const middle: Point = [(a.at[0] + b.at[0]) / 2, (a.at[1] + b.at[1]) / 2];
    const open = crossing?.seconds ?? 0;
    const half = (b.time - a.time - open) / 2;
    add('walk', a.time, a.time + half, a.at, middle, facing, null, near);
    if (crossing) add('open', a.time + half, a.time + half + open, middle, middle, facing, crossing.id, near);
    add('walk', b.time - half, b.time, middle, b.at, facing, null, to);
  }

  const noticed = phases.find((p) => p.jump + p.added > 0);
  const crossed = phases.find((p) => p.before + p.jump + p.added >= LIKELY);
  let likelyAt: number | null = null;
  if (crossed) {
    const short = LIKELY - crossed.before - crossed.jump;
    likelyAt = short <= 0 ? crossed.start : crossed.start + ((crossed.end - crossed.start) * short) / crossed.added;
  }
  return { route, phases, duration: route.time, noticedAt: noticed?.start ?? null, likelyAt };
}

export type Moment = {
  time: number;
  at: Point;
  heading: number;
  action: 'walking' | 'opening' | 'finished';
  room: string | null;
  cost: number;
  score: number;
  unseen: number;
  /** Cameras seeing the figure right now. */
  cameras: string[];
  /** Vibration phones set off right now. */
  sensors: string[];
  /** How far each opening on the route has been opened, from 0 to 1. */
  doors: Record<string, number>;
  /** The next opening or sensor ahead. */
  next: { opening: string } | { camera: string } | null;
};

/** Turning takes this long, so the figure doesn't snap round. */
const TURN_SECONDS = 0.3;

const headingAt = (line: Timeline, time: number) => {
  let x = 0;
  let y = 0;
  for (const p of line.phases) {
    const overlap = Math.min(p.end, time + TURN_SECONDS / 2) - Math.max(p.start, time - TURN_SECONDS / 2);
    if (overlap <= 0) continue;
    x += Math.cos(p.heading) * overlap;
    y += Math.sin(p.heading) * overlap;
  }
  return Math.hypot(x, y) < 1e-6 ? null : Math.atan2(y, x);
};

export function moment(line: Timeline, when: number): Moment {
  const time = Math.min(line.duration, Math.max(0, when));
  const finished = time >= line.duration - 1e-9;
  const i = finished ? line.phases.length - 1 : line.phases.findIndex((p) => time < p.end);
  const phase = line.phases[i]!;
  const t = phase.end > phase.start ? Math.min(1, (time - phase.start) / (phase.end - phase.start)) : 1;
  const total = phase.before + phase.jump + phase.added * t;
  const later = line.phases.slice(i + 1);
  const ahead = later.find((p) => p.opening !== null || p.cameras.some((c) => !phase.cameras.includes(c)));
  return {
    time,
    at: [phase.from[0] + (phase.to[0] - phase.from[0]) * t, phase.from[1] + (phase.to[1] - phase.from[1]) * t],
    heading: headingAt(line, time) ?? phase.heading,
    action: finished ? 'finished' : phase.kind === 'open' ? 'opening' : 'walking',
    room: phase.room,
    cost: total,
    score: score(total),
    unseen: phase.unseenBefore + (phase.cameras.length ? 0 : time - phase.start),
    cameras: phase.cameras,
    sensors: phase.sensors,
    doors: Object.fromEntries(
      line.phases.filter((p) => p.kind === 'open').map((p) => [p.opening!, p.end > p.start ? Math.min(1, Math.max(0, (time - p.start) / (p.end - p.start))) : Number(time >= p.start)]),
    ),
    next: !ahead ? null : ahead.opening !== null ? { opening: ahead.opening } : { camera: ahead.cameras.find((c) => !phase.cameras.includes(c))! },
  };
}

/** The result in a few sentences. The warning about estimates is shown beside it. */
export function ending(plan: Plan, line: Timeline): string {
  const { route, noticedAt } = line;
  const room = (id: string | null) => plan.rooms.find((r) => r.id === id)?.name ?? 'a removed room';
  const reached = `The figure reached ${room(route.room)} in ${Math.round(route.time)} seconds.`;
  const entry = openingName(plan, plan.openings.find((o) => o.id === route.entry));
  const gap = `The biggest gap is the ${entry[0]!.toLowerCase()}${entry.slice(1)}.`;
  if (noticedAt === null) return `${reached} No sensor covered the route. ${gap}`;
  const first = line.phases.find((p) => p.start === noticedAt && p.jump + p.added > 0)!;
  const where = first.sensors.length ? `at the ${openingName(plan, plan.openings.find((o) => o.id === first.opening)).toLowerCase()}` : `in the ${room(first.room)}`;
  const chance = `The estimated chance of being noticed reached ${score(route.cost)} out of 100.`;
  if (noticedAt > route.time / 2) return `${reached} It could only be noticed late, after ${Math.round(noticedAt)} seconds, ${where}. ${chance} ${gap}`;
  return `${reached} It could be noticed early, from second ${Math.round(noticedAt)}, ${where}. ${chance}`;
}
