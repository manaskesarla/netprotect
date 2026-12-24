import { describe, expect, it } from 'vitest';
import five from '../../sample-data/houses/five-room.json';
import two from '../../sample-data/houses/two-room.json';
import fiveGood from '../../sample-data/placements/five-room-good.json';
import fivePoor from '../../sample-data/placements/five-room-poor.json';
import twoGood from '../../sample-data/placements/two-room-good.json';
import { betterLayout } from '../src/better';
import { inside, strictlyInside, type Point } from '../src/geometry';
import { parsePlacements } from '../src/placement';
import { parsePlan, type Plan } from '../src/plan';
import {
  analyse, chanceAt, cost, findRoutes, graph, missing, score, sensorsFrom, type Choices, type Graph, type Sensors,
} from '../src/route';

const plan = (data: unknown) => parsePlan(JSON.stringify(data));
const placed = (data: unknown) => parsePlacements(JSON.stringify(data));
const home = plan(two);
const big = plan(five);
const front: Choices = { excluded: ['bedroom_window'], rooms: ['bedroom'] };
const everywhere: Choices = { excluded: [], rooms: ['living', 'bedroom', 'kitchen'] };

/** The two-room sample with the worked example's test sensors. */
function example(hall: boolean, door: boolean) {
  const map = graph(home, ['front_door']);
  const sensors: Sensors = {
    rate: map.cells.map((c) => (hall && c.room === 'hall' ? cost(0.2) : 0)),
    opening: new Map(door ? [['front_door', cost(0.9)]] : []),
  };
  return findRoutes(home, map, sensors, ['bedroom'])[0]!;
}

describe('the worked examples', () => {
  it('takes about 16.3 seconds from the front door to the bedroom', () => {
    expect(example(false, false).time).toBeGreaterThan(16);
    expect(example(false, false).time).toBeLessThan(17);
  });
  it.each([
    [false, false, 0],
    [true, false, 66],
    [false, true, 90],
    [true, true, 97],
  ])('hall sensor %s, door sensor %s gives %i', (hall, door, expected) => {
    expect(Math.abs(score(example(hall, door).cost) - expected)).toBeLessThanOrEqual(1);
  });
  it('says when it could first be noticed', () => {
    expect(example(false, false).noticed).toBeNull();
    expect(example(false, true).noticed!.time).toBe(0);
    // The hall sensor starts once the 10 second front door is open.
    expect(example(true, false).noticed!.time).toBeCloseTo(10, 6);
  });
  it('charges the door time exactly', () => {
    const slower: Plan = { ...home, openings: home.openings.map((o) => (o.id === 'bedroom_door' ? { ...o, openSeconds: o.openSeconds + 5 } : o)) };
    expect(analyse(slower, [], front).routes[0]!.time - analyse(home, [], front).routes[0]!.time).toBeCloseTo(5, 6);
  });
});

describe('routes', () => {
  const walkable = (house: Plan, at: Point) =>
    house.rooms.some((r) => inside(at, r.polygon)) && !house.obstacles.some((o) => strictlyInside(at, o.polygon));

  it.each([[home, front], [big, everywhere]])('use real openings and stay off walls and furniture', (house, choices) => {
    const roomOf = (at: Point) => house.rooms.find((r) => strictlyInside(at, r.polygon))!.id;
    const { routes, unreachable } = analyse(house, [], choices);
    expect(unreachable).toEqual([]);
    for (const route of routes) {
      const rest = route.steps.slice(1);
      expect(rest.every((s) => walkable(house, s.at))).toBe(true);
      expect(house.openings.find((o) => o.id === route.entry)!.connects).toContain(roomOf(rest[0]!.at));
      const changes = rest.slice(1).filter((s, i) => roomOf(s.at) !== roomOf(rest[i]!.at));
      expect(route.openings.length).toBe(changes.length + 1);
      expect(roomOf(rest.at(-1)!.at)).toBe(route.room);
      expect(route.time).toBeCloseTo(route.steps.at(-1)!.time, 9);
      expect(route.cost).toBeCloseTo(route.steps.at(-1)!.cost, 9);
    }
  });

  it('takes the longer way when it is the least watched', () => {
    const open: Choices = { excluded: [], rooms: ['bedroom'] };
    const map = graph(home, ['front_door', 'bedroom_window']);
    const quiet = findRoutes(home, map, sensorsFrom(home, map.cells, []), ['bedroom'])[0]!;
    expect(quiet.entry).toBe('front_door'); // Quicker than the slow window.
    const watched = { rate: map.cells.map(() => 0), opening: new Map([['front_door', cost(0.9)]]) };
    const route = findRoutes(home, map, watched, open.rooms)[0]!;
    expect(route.entry).toBe('bedroom_window');
    expect(route.time).toBeGreaterThan(quiet.time);
  });

  it('says when there is no way in, no room, or no route', () => {
    expect(missing(home, { excluded: ['front_door', 'bedroom_window'], rooms: ['bedroom'] })).toMatch(/way in/);
    expect(missing(home, { excluded: [], rooms: [] })).toMatch(/room to protect/);
    expect(missing(home, front)).toBeNull();
    const shut = { ...home, openings: home.openings.filter((o) => o.id !== 'bedroom_door') };
    expect(analyse(shut, [], front)).toEqual({ routes: [], unreachable: ['bedroom'] });
  });

  it('finishes the five-room home well within 2 seconds here', () => {
    const started = performance.now();
    analyse(big, placed(fiveGood), everywhere);
    expect(performance.now() - started).toBeLessThan(2000);
  });

  it('never lowers the score when a sensor is added', () => {
    for (const [house, all, choices] of [[home, placed(twoGood), front], [big, placed(fiveGood), everywhere], [big, placed(fivePoor), everywhere]] as const) {
      let last = 0;
      for (let n = 0; n <= all.length; n++) {
        const now = analyse(house, all.slice(0, n), choices).routes[0]!.cost;
        expect(now).toBeGreaterThanOrEqual(last - 1e-9);
        last = now;
      }
    }
  });

  it('matches trying every route on small random maps', () => {
    let seed = 7;
    const random = () => (seed = (seed * 48271) % 2147483647) / 2147483647;
    const room = plan({ ...two, rooms: [{ id: 'hall', name: 'Hall', polygon: [[0, 0], [1, 0], [1, 0.75], [0, 0.75]] }], openings: [], obstacles: [] });
    for (let trial = 0; trial < 30; trial++) {
      const map: Graph = graph(room, []);
      map.starts = [0, 4].map((i) => ({ id: `in_${i}`, at: map.cells[i]!.centre, links: [{ to: i, seconds: 1, parts: [[i, 1]] }] }));
      const rate = map.cells.map(() => (random() < 0.3 ? 0 : random()));
      const target = findRoutes(room, map, { rate, opening: new Map() }, ['hall'])[0]!;
      const end = target.steps.at(-1)!.at;
      let least = Infinity;
      const walk = (i: number, so: number, been: Set<number>) => {
        if (so >= least) return;
        if (`${map.cells[i]!.centre}` === `${end}`) return void (least = so);
        for (const link of map.links[i]!) {
          if (been.has(link.to)) continue;
          been.add(link.to);
          walk(link.to, so + link.parts.reduce((sum, [c, s]) => sum + rate[c]! * s, 0), been);
          been.delete(link.to);
        }
      };
      for (const start of map.starts) walk(start.links[0]!.to, rate[start.links[0]!.to]!, new Set([start.links[0]!.to]));
      expect(target.cost).toBeCloseTo(least, 4);
    }
  });

  it('notices an offline camera only by its absence', () => {
    const cameras = placed(twoGood);
    const all = analyse(home, cameras, front).routes[0]!;
    const none = analyse(home, [], front).routes[0]!;
    expect(all.cost).toBeGreaterThan(none.cost);
    expect(none.unseen).toBeCloseTo(none.time, 9);
    expect(none.noticed).toBeNull();
    expect(all.noticed).not.toBeNull();
  });

  it('gives a near camera more chance than a far one', () => {
    expect(chanceAt(1, 8)).toBeCloseTo(0.6);
    expect(chanceAt(8, 8)).toBeCloseTo(0.1);
    expect(chanceAt(5, 8)).toBeCloseTo(0.35);
  });
});

describe('a better layout', () => {
  const all = (cameras: ReturnType<typeof placed>) => score(analyse(big, cameras, everywhere).routes[0]!.cost);
  it('raises the weakest result of all, or suggests nothing', () => {
    const cameras = placed(fiveGood);
    const found = betterLayout(big, cameras, everywhere)!;
    expect(found.before.score).toBe(all(cameras));
    expect(found.after.score).toBeGreaterThan(found.before.score);
    expect(all(cameras.map((p) => (p.deviceId === found.placement.deviceId ? found.placement : p)))).toBe(found.after.score);
  }, 60_000);
  it('rejects a move that helps one room but leaves another as weak', () => {
    // Three rooms here are not watched at all, and one move cannot reach all three.
    expect(betterLayout(big, placed(fivePoor), { ...everywhere, rooms: ['living'] })).not.toBeNull();
    expect(betterLayout(big, placed(fivePoor), everywhere)).toBeNull();
  }, 60_000);
  it('suggests nothing when there is no camera to move', () => {
    expect(betterLayout(home, [], front)).toBeNull();
  });
});
