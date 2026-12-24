import { describe, expect, it } from 'vitest';
import two from '../../sample-data/houses/two-room.json';
import twoGood from '../../sample-data/placements/two-room-good.json';
import { betterLayout } from '../src/better';
import { cellAt, floorCells, look, solids } from '../src/coverage';
import { exampleHome } from '../src/demo';
import { strictlyInside } from '../src/geometry';
import { parsePlacements } from '../src/placement';
import { parsePlan } from '../src/plan';
import { analyse, score, type Choices } from '../src/route';
import { ending, moment, timeline } from '../src/sim';

const home = parsePlan(JSON.stringify(two));
const phones = parsePlacements(JSON.stringify(twoGood));
const front: Choices = { excluded: ['bedroom_window'], rooms: ['bedroom'] };
const demo = exampleHome(null);
const cameras = phones.filter((p) => p.openingId === null);
const simulate = (plan = home, placements = phones, choices = front) =>
  timeline(plan, analyse(plan, placements, choices).routes[0]!, placements);

describe('the timeline', () => {
  const layouts = [['no sensors', home, [], front], ['with sensors', home, phones, front], ['the example', demo.plan, demo.placements, demo.choices]] as const;

  it.each(layouts)('ends where and when step 11 says, %s', (_, plan, placements, choices) => {
    const line = simulate(plan, [...placements], choices);
    const end = moment(line, line.duration);
    expect(line.duration).toBeCloseTo(line.route.time, 9);
    expect(end.action).toBe('finished');
    expect(end.at).toEqual(line.route.steps.at(-1)!.at);
    expect(end.cost).toBeCloseTo(line.route.cost, 9);
    expect(end.unseen).toBeCloseTo(line.route.unseen, 9);
    expect(line.noticedAt === null).toBe(line.route.noticed === null);
    if (line.noticedAt !== null) expect(line.noticedAt).toBeCloseTo(line.route.noticed!.time, 9);
  });

  it('starts outside the way in and stops at every opening', () => {
    const line = simulate(home, cameras);
    expect(moment(line, 0)).toMatchObject({ at: [0, 1.5], action: 'opening', score: 0, room: null });
    expect(moment(line, 5).doors.front_door).toBeCloseTo(0.5);
    for (const crossing of line.route.openings) {
      const middle = moment(line, crossing.at + crossing.seconds / 2);
      expect(middle.action).toBe('opening');
      const opening = home.openings.find((o) => o.id === crossing.id)!;
      expect(Math.abs(middle.at[0] - opening.from[0])).toBeLessThan(0.2);
    }
  });

  it('gives the same picture however the time is reached', () => {
    const line = simulate();
    const first = moment(line, 6);
    moment(line, line.duration);
    expect(moment(line, 6)).toEqual(first);
    expect(moment(line, 6).doors.bedroom_door).toBe(0);
  });

  it('never goes through a wall or back on its score', () => {
    const line = simulate(demo.plan, demo.placements, demo.choices);
    let last = 0;
    for (let t = 0; t <= line.duration; t += 0.05) {
      const now = moment(line, t);
      expect(now.cost).toBeGreaterThanOrEqual(last - 1e-9);
      last = now.cost;
      const walled = demo.plan.rooms.filter((r) => strictlyInside(now.at, r.polygon)).length;
      const doorway = demo.plan.openings.some((o) => Math.hypot(now.at[0] - (o.from[0] + o.to[0]) / 2, now.at[1] - (o.from[1] + o.to[1]) / 2) < 0.7);
      expect(walled === 1 || doorway).toBe(true);
    }
  });

  it('lets a camera react only in squares it covers', () => {
    const line = simulate();
    const cells = floorCells(home);
    for (const phase of line.phases.filter((p) => p.cameras.length && p.kind === 'walk')) {
      const ends = [phase.from, phase.to].map((at) => cellAt(cells, at));
      for (const id of phase.cameras) {
        const camera = phones.find((p) => p.deviceId === id)!;
        expect(ends.some((i) => look(home, solids(home, false), camera, cells[i]!.centre).reason === 'visible')).toBe(true);
      }
    }
  });

  it('marks when being noticed became more likely than not', () => {
    const line = simulate(home, cameras);
    expect(line.likelyAt).not.toBeNull();
    expect(moment(line, line.likelyAt!).score).toBe(50);
  });

  it('sets off a vibration phone as its opening is tried', () => {
    const line = simulate(home, phones.filter((p) => p.openingId !== null));
    expect(moment(line, 0)).toMatchObject({ score: 90, sensors: ['dev_a3'] });
    expect(line.noticedAt).toBe(0);
  });
});

describe('the ending', () => {
  it('suits no sensors, early and late detection', () => {
    expect(ending(home, simulate(home, []))).toBe('The figure reached Bedroom in 16 seconds. No sensor covered the route. The biggest gap is the front door.');
    expect(ending(home, simulate(home, phones.filter((p) => p.openingId !== null)))).toContain('noticed early, from second 0, at the front door');
    expect(ending(home, simulate(home, phones.filter((p) => p.openingId === null)))).toContain('only be noticed late');
  });
});

describe('the example home', () => {
  it('has a clear weakness and a fix that helps', () => {
    const before = simulate(demo.plan, demo.placements, demo.choices);
    expect(score(before.route.cost)).toBeLessThan(20);
    const fix = betterLayout(demo.plan, demo.placements, demo.choices)!;
    expect(fix.after.score).toBeGreaterThan(before.route.cost + 40);
  }, 60_000);
  it('has nowhere to go when no way in is left', () => {
    expect(analyse(demo.plan, demo.placements, { excluded: demo.plan.openings.map((o) => o.id), rooms: ['bedroom'] }).routes).toEqual([]);
  });
});
