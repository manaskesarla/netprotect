import { describe, expect, it } from 'vitest';
import devices from '../../sample-data/devices/devices.json';
import reports from '../../sample-data/health/replay.json';
import five from '../../sample-data/houses/five-room.json';
import two from '../../sample-data/houses/two-room.json';
import fiveGood from '../../sample-data/placements/five-room-good.json';
import fivePoor from '../../sample-data/placements/five-room-poor.json';
import twoGood from '../../sample-data/placements/two-room-good.json';
import { cellAt, CoverageCalculator } from '../src/coverage';
import {
  ago, describeSquare, emptyMemory, fogOf, fogStrength, parseMemory, remember, stoppedReason, summarise, views,
  type Memory, type PhoneStatus,
} from '../src/fog';
import { inHouse, parsePlacements, type Placement } from '../src/placement';
import { parsePlan } from '../src/plan';
import { memoryAt, phonesAt, replayStart, type Report } from '../src/replay';
import { shadeOf } from '../src/scene';
import { suggestMove, wallSpots, WORTHWHILE_PERCENT } from '../src/suggest';

const plan = (data: unknown) => parsePlan(JSON.stringify(data));
const phonesOf = (data: unknown) => parsePlacements(JSON.stringify(data)).filter((p) => p.openingId === null);
const home = plan(two);
const MINUTE = 60_000;
const NOW = Date.parse('2026-12-22T10:00:00Z');

const phone = (id: string, over: Partial<PhoneStatus> = {}, health: object = {}): PhoneStatus => ({
  id,
  name: id === 'dev_a1' ? 'Hallway phone' : 'Bedroom phone',
  status: 'online',
  lastSeenAt: NOW,
  health: { recording: true, healthState: 'normal', stoppedForHeat: false, ...health },
  ...over,
});
const later = (p: PhoneStatus, minutes: number) => ({ ...p, lastSeenAt: NOW + minutes * MINUTE });

describe('whether a camera is working', () => {
  const cases = ['online', 'offline'].flatMap((status) =>
    [true, false].flatMap((recording) => [true, false].map((hot) => [status, recording, hot] as const)),
  );
  it.each(cases)('%s, recording %s, overheated %s', (status, recording, hot) => {
    const reason = stoppedReason(phone('dev_a1', { status }, { recording, healthState: hot ? 'too_hot' : 'normal' }), NOW);
    expect(reason === null).toBe(status === 'online' && recording && !hot);
  });
  it('treats anything missing as not working', () => {
    expect(stoppedReason(undefined, NOW)).toBe('no longer paired');
    expect(stoppedReason(phone('dev_a1', { health: null }), NOW)).toBe('no health report');
    expect(stoppedReason(phone('dev_a1', { lastSeenAt: null }), NOW)).toBe('offline');
    expect(stoppedReason(phone('dev_a1'), NOW + 3 * MINUTE + 1)).toBe('offline');
    expect(stoppedReason(phone('dev_a1', { status: 'overheated' }), NOW)).toBe('too hot');
    expect(stoppedReason(phone('dev_a1', {}, { stoppedForHeat: true }), NOW)).toBe('too hot');
  });
});

describe('fog', () => {
  const placements = phonesOf(twoGood);
  const seen = views(home, placements);
  const both = [phone('dev_a1'), phone('dev_a2')];
  const remembered = (phones = both, at = NOW): Memory => {
    const memory = emptyMemory();
    remember(memory, seen, phones, at);
    return memory;
  };
  const count = (fog: ReturnType<typeof fogOf>, state: string) => fog.filter((f) => f?.state === state).length;

  it('thickens over ten minutes', () => {
    expect([0, 5, 10, 20].map((m) => fogStrength(m * MINUTE))).toEqual([0, 0.5, 1, 1]);
    const memory = remembered();
    for (const [minutes, strength] of [[5, 0.5], [10, 1], [20, 1]] as const) {
      const fog = fogOf(seen, both, memory, NOW + minutes * MINUTE);
      const past = fog.filter((f) => f?.state === 'past');
      expect(past.length).toBeGreaterThan(0);
      expect(past.every((f) => f!.strength === strength)).toBe(true);
    }
    expect(count(fogOf(seen, both, memory, NOW), 'past')).toBe(0);
  });

  it('starts where a stopped camera was looking, and leaves what others see clear', () => {
    const memory = remembered();
    const before = fogOf(seen, both, memory, NOW);
    const after = fogOf(seen, [both[0]!, phone('dev_a2', {}, { recording: false })], memory, NOW);
    before.forEach((f, i) => {
      if (f?.state !== 'seen') return;
      expect(after[i]!.state).toBe(f.by.includes('dev_a1') ? 'seen' : 'past');
    });
    expect(count(after, 'never')).toBe(count(before, 'never'));
  });

  it('keeps a square clear while either of two cameras sees it', () => {
    const twice = views(home, [placements[0]!, { ...placements[0]!, deviceId: 'dev_a2' }]);
    const fog = fogOf(twice, [phone('dev_a1', {}, { recording: false }), phone('dev_a2')], emptyMemory(), NOW);
    expect(count(fog, 'seen')).toBe(twice.cameras[0]!.sees.filter((s, i) => s && !twice.cells[i]!.blocked).length);
  });

  it('does not change old fog when a stopped phone is moved on the map', () => {
    const memory = remembered();
    const offline = [both[0]!, phone('dev_a2', { status: 'offline' })];
    const at = NOW + 5 * MINUTE;
    const awake = [later(both[0]!, 5), offline[1]!];
    remember(memory, seen, awake, at);
    const before = structuredClone(memory);
    const moved = views(home, [placements[0]!, { ...placements[1]!, yaw: 45, position: [4.2, 0.2] }]);
    remember(memory, moved, awake, at);
    expect(memory).toEqual(before);
    // Nothing the camera would see from its new place is claimed to have been seen earlier.
    fogOf(moved, awake, memory, at).forEach((f, i) => {
      if (f && f.state !== 'seen' && !before.seen[`${Math.floor(moved.cells[i]!.centre[0] / 0.25)},${Math.floor(moved.cells[i]!.centre[1] / 0.25)}`]) {
        expect(f.state).toBe('never');
      }
    });
  });

  it('does not date a moved, working camera back to before the move', () => {
    // Only the hallway camera has a history.
    const memory = remembered([both[0]!]);
    const moved = views(home, [{ ...placements[0]!, yaw: 100 }]);
    const old = Object.keys(memory.seen).length;
    // The last report is from before the move was noticed.
    remember(memory, moved, [both[0]!], NOW + MINUTE);
    expect(Object.keys(memory.seen)).toHaveLength(old);
    remember(memory, moved, [later(both[0]!, 2)], NOW + 2 * MINUTE);
    expect(Object.keys(memory.seen).length).toBeGreaterThan(old);
  });

  it('credits a phone that fell silent up to its last report', () => {
    const memory = remembered();
    // The page was closed; the phone kept reporting for half an hour and then died.
    remember(memory, seen, [later(both[0]!, 30)], NOW + 40 * MINUTE);
    expect(Math.max(...Object.values(memory.seen).map(([at]) => at))).toBe(NOW + 30 * MINUTE);
    // Without ever having seen it work, nothing is claimed.
    const fresh = emptyMemory();
    remember(fresh, seen, both, NOW + 40 * MINUTE);
    expect(fresh.seen).toEqual({});
  });

  it('keeps its history through saving and reopening', () => {
    const memory = remembered();
    expect(parseMemory(JSON.stringify(memory))).toEqual(memory);
    for (const bad of [null, '', '{', '{"seen":{"0,0":[1]},"aimed":{}}', '[]']) expect(parseMemory(bad)).toEqual(emptyMemory());
  });

  it('says the same in the squares, the list and the drawing', () => {
    const phones = [later(both[0]!, 6), later(phone('dev_a2', {}, { recording: false }), 6)];
    const fog = fogOf(seen, phones, remembered(), NOW + 6 * MINUTE);
    const i = fog.findIndex((f) => f?.state === 'past');
    expect(describeSquare(home, seen, fog, i, phones, NOW + 6 * MINUTE)).toEqual([
      'Bedroom: Last seen 6 minutes ago by Bedroom phone.',
      'Bedroom phone has stopped: not recording.',
    ]);
    const never = fog.findIndex((f) => f?.state === 'never');
    expect(describeSquare(home, seen, fog, never, phones, NOW + 6 * MINUTE)[0]).toMatch(/No camera covers this area\.$/);
    const clear = fog.findIndex((f) => f?.state === 'seen');
    expect(describeSquare(home, seen, fog, clear, phones, NOW + 6 * MINUTE)).toEqual(['Hall: Seen by Hallway phone.']);

    const bedroom = summarise(home, seen, fog, NOW + 6 * MINUTE)[1]!.text;
    const squares = fog.filter((f, n) => f && seen.cells[n]!.room === 'bedroom');
    const share = (state: string) => Math.round((100 * squares.filter((f) => f!.state === state).length) / squares.length);
    expect(bedroom).toBe(`Bedroom: ${share('never')}% has no camera view, ${share('past')}% last seen 6 minutes ago`);
    expect(shadeOf(fog[never]!)).toEqual({ dark: 0.85, stripes: 1 });
    expect(shadeOf(fog[i]!).stripes).toBe(0);
    expect(shadeOf(fog[clear]!)).toEqual({ dark: 0, stripes: 0 });
    expect([ago(0), ago(MINUTE), ago(75 * MINUTE)]).toEqual(['less than a minute ago', '1 minute ago', 'over an hour ago']);
  });
});

describe('replay', () => {
  const house = plan(five);
  const placements = phonesOf(fiveGood);
  const seen = views(house, placements);
  const names = Object.fromEntries(placements.map((p) => [p.deviceId, devices.find((d) => d.deviceId === p.deviceId)!.name]));
  const list = reports as Report[];
  const start = replayStart(list);
  const at = (minutes: number) => {
    const now = start + minutes * MINUTE;
    const phones = phonesAt(list, names, now);
    const memory = memoryAt(seen, list, names, now);
    return { phones, memory, fog: fogOf(seen, phones, memory, now), reasons: phones.map((p) => stoppedReason(p, now)) };
  };

  it('stops and restarts the cameras the reports describe', () => {
    expect(at(0).reasons).toEqual([null, null, null]);
    expect(at(8).reasons).toEqual([null, null, 'offline']);
    expect(at(10).reasons).toEqual([null, 'too hot', 'offline']);
    expect(at(18).reasons).toEqual([null, 'too hot', null]);
  });
  it('fogs what the silent phone saw, counting from its last report', () => {
    const { fog } = at(8);
    const past = fog.filter((f) => f?.state === 'past');
    expect(past.length).toBeGreaterThan(0);
    expect(past.every((f) => f!.strength === 0.5)).toBe(true);
  });
  it('always gives the same result', () => expect(at(13)).toEqual(at(13)));
});

describe('suggesting a move', () => {
  const house = plan(five);
  const poor = phonesOf(fivePoor);
  const percent = (placements: Placement[]) => new CoverageCalculator().update(house, placements, false).percent!;

  it('improves coverage by the amount it says', () => {
    const found = suggestMove(house, poor)!;
    const moved = poor.map((p) => (p.deviceId === found.placement.deviceId ? found.placement : p));
    expect(percent(moved)).toBe(found.after);
    expect(percent(poor)).toBe(found.before);
    expect(found.after - found.before).toBeGreaterThanOrEqual(WORTHWHILE_PERCENT);
    expect(inHouse(house, found.placement.position)).toBe(true);
    expect(found.placement.yaw % 15).toBe(0);
  }, 30_000);
  it('says nothing when there is nothing to gain', () => {
    expect(suggestMove(house, [])).toBeNull();
    const everywhere = [0, 1, 2, 3].map((i) => ({ ...poor[0]!, deviceId: `dev_${i}` }));
    const open = { ...house, rooms: [house.rooms[0]!], openings: [], obstacles: [] };
    const all = [[0.2, 0.2, 45], [4.8, 0.2, 135], [4.8, 3.8, 225], [0.2, 3.8, 315]].map(([x, y, yaw], i) => ({
      ...everywhere[i]!, position: [x!, y!] as [number, number], yaw: yaw!, horizontalFov: 120, pitch: -40, verticalFov: 80,
    }));
    expect(suggestMove(open, all)).toBeNull();
  }, 30_000);
  it('only tries places inside the house', () => {
    expect(wallSpots(house).every((s) => inHouse(house, s.at))).toBe(true);
    expect(cellAt(views(house, []).cells, [99, 99])).toBe(-1);
  });
});
