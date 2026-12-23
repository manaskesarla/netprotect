import { describe, expect, it } from 'vitest';
import five from '../../sample-data/houses/five-room.json';
import two from '../../sample-data/houses/two-room.json';
import fiveGood from '../../sample-data/placements/five-room-good.json';
import twoGood from '../../sample-data/placements/two-room-good.json';
import twoPoor from '../../sample-data/placements/two-room-poor.json';
import { cameraCoverage, cellAt, CoverageCalculator, explain, floorCells, look, solids } from '../src/coverage';
import { area, type Point } from '../src/geometry';
import {
  bearing, fromBottomEdge, fromSideEdge, intoRoom, inHouse, newPlacement, parsePlacements, wrap180, type Placement,
} from '../src/placement';
import { parsePlan, type Plan } from '../src/plan';
import { addCoverage, buildHouse } from '../src/scene';
import { Vector3 } from 'three';

const plan = (data: unknown) => parsePlan(JSON.stringify(data));
const phones = (data: unknown) => parsePlacements(JSON.stringify(data)).filter((p) => p.openingId === null);
const home = plan(two);

/** The camera in the shared contracts. */
const camera: Placement = {
  version: 1, deviceId: 'dev_a1', position: [0.2, 0.2], height: 2, yaw: 35, pitch: -20,
  horizontalFov: 65, verticalFov: 50, rangeMetres: 8, openingId: null,
};
const seen = (p: Placement, target: Point, doorsOpen = true, of: Plan = home) =>
  look(of, solids(of, doorsOpen), p, target).reason;

describe('worked example', () => {
  it('sees the point in the middle of the view', () => {
    const found = look(home, solids(home, true), camera, [2.2, 1.6]);
    expect(found.reason).toBe('visible');
    expect(found.distance).toBeCloseTo(2.44, 2);
  });
  it('cannot see into the bedroom through a closed door', () => expect(seen(camera, [6, 1.5], false)).toBe('blocked'));
  it('sees through the same door when it is open', () => expect(seen(camera, [6, 1.5], true)).toBe('visible'));
});

describe('walls, openings and furniture', () => {
  const facing = (position: Point, yaw: number, height = 2, pitch = -20): Placement => ({ ...camera, position, yaw, height, pitch });

  it('never sees through a wall, however high the camera', () => {
    const high = { ...facing([1, 0.5], 0, 6, -45), verticalFov: 90 };
    expect(seen(high, [6, 0.4])).toBe('blocked');
  });
  it('treats a line through a corner as blocked', () => {
    // From the hall through the end of the doorway at [4, 1].
    expect(seen(facing([2, 0.5], 14), [6, 1.5])).toBe('blocked');
  });
  it('looks through a window only between its sill and top', () => {
    const outside: Plan = { ...home, rooms: [...home.rooms, { id: 'yard', name: 'Yard', polygon: [[8, 0], [11, 0], [11, 3], [8, 3]] }] };
    expect(seen(facing([6, 1.5], 0, 1.5, -10), [9.5, 1.5], false, outside)).toBe('visible');
    // Lower down the line meets the wall under the window.
    expect(seen(facing([6, 1.5], 0, 0.5, 8), [8.2, 1.5], false, { ...outside, openings: [] })).toBe('blocked');
  });
  it('is blocked by furniture taller than the line, and not by lower furniture', () => {
    const sofa = (height: number): Plan => ({
      ...home,
      obstacles: [{ id: 'box_1', polygon: [[1.5, 1], [2, 1], [2, 2], [1.5, 2]], height }],
    });
    const at = facing([0.5, 1.5], 0);
    expect(seen(at, [3, 1.5], true, sofa(1.8))).toBe('blocked');
    expect(seen(at, [3, 1.5], true, sofa(0.9))).toBe('visible');
  });
  it('lets a camera mounted on a wall see its own room only', () => {
    expect(seen(facing([4, 1.5], 0), [6, 1.5], false)).toBe('visible');
    expect(seen(facing([4, 1.5], 180), [6, 1.5], false)).toBe('outside-view');
    expect(seen(facing([4, 0.5], 180), [2, 0.5], false)).toBe('visible');
  });
});

describe('distance and direction', () => {
  const at = (yaw: number): Placement => ({ ...camera, position: [2, 1.5], yaw, horizontalFov: 40, pitch: -40, verticalFov: 60 });
  it.each([[0, [3.5, 1.5]], [90, [2, 2.8]], [180, [0.5, 1.5]], [270, [2, 0.2]]] as [number, Point][])('faces %d°', (yaw, ahead) => {
    expect(seen(at(yaw), ahead)).toBe('visible');
    expect(seen(at((yaw + 180) % 360), ahead)).toBe('outside-view');
  });
  it('handles the jump from 359° to 0°', () => {
    expect(wrap180(1 - 359)).toBe(2);
    expect(seen(at(355), [3.5, 1.6])).toBe('visible');
    expect(seen(at(5), [3.5, 1.4])).toBe('visible');
    expect(bearing([0, 0], [1, -0.001])).toBeGreaterThan(359);
  });
  it('says when something is out of range or above or below the view', () => {
    expect(seen({ ...camera, rangeMetres: 2 }, [2.2, 1.6])).toBe('too-far');
    expect(seen({ ...camera, pitch: 20 }, [2.2, 1.6])).toBe('outside-view');
  });
});

describe('floor squares', () => {
  it.each([['two rooms', two], ['five rooms', five]])('cover about the whole area of %s', (_, data) => {
    const of = plan(data);
    const total = of.rooms.reduce((sum, r) => sum + area(r.polygon), 0);
    expect(floorCells(of).length * 0.0625).toBeCloseTo(total, 0);
  });
  it('marks squares under furniture and leaves them out of the percentage', () => {
    const cells = floorCells(home);
    expect(cells.filter((c) => c.blocked)).toHaveLength(16); // The 1 m wardrobe.
    expect(cells[cellAt(cells, [7.5, 0.5])]!.blocked).toBe(true);
  });
});

describe('combined coverage', () => {
  const calculate = (of: Plan, placed: Placement[], doorsOpen = true) => new CoverageCalculator().update(of, placed, doorsOpen);

  it('never drops when a camera is added', () => {
    for (const [of, placed] of [[home, phones(twoGood)], [plan(five), phones(fiveGood)]] as const) {
      let before = calculate(of, []);
      expect(before.percent).toBe(0);
      placed.forEach((_, i) => {
        const after = calculate(of, placed.slice(0, i + 1));
        expect(after.seenBy.every((n, j) => n >= before.seenBy[j]!)).toBe(true);
        before = after;
      });
    }
  });
  it('covers more with good placements than poor ones', () => {
    expect(calculate(home, phones(twoGood)).percent).toBeGreaterThan(calculate(home, phones(twoPoor)).percent!);
  });
  it('recalculates only the camera that moved', () => {
    const calculator = new CoverageCalculator();
    const placed = phones(twoGood);
    calculator.update(home, placed, true);
    expect(calculator.calculations).toBe(2);
    calculator.update(home, [placed[0]!, { ...placed[1]!, yaw: 300 }], true);
    expect(calculator.calculations).toBe(3);
    calculator.update(home, placed, false);
    expect(calculator.calculations).toBe(5);
  });
  it('explains a square with the reason the calculation used', () => {
    const result = calculate(home, [camera], false);
    const i = cellAt(result.cells, [6, 1.5]);
    expect(result.cameras[0]!.reasons[i]).toBe(look(home, solids(home, false), camera, result.cells[i]!.centre).reason);
    expect(explain(result, i, () => 'Hall phone')[0]).toMatch(/^Hall phone: view is blocked \(5\.\d m\)$/);
    expect(cameraCoverage(home, result.cells, solids(home, false), camera).reasons).toEqual(result.cameras[0]!.reasons);
  });
  it('takes well under a second in the five-room house with five cameras', () => {
    const many = [0, 72, 144, 216, 288].map((yaw, i) => ({ ...camera, deviceId: `dev_${i}`, position: [5, 4.7] as Point, yaw }));
    const started = performance.now();
    calculate(plan(five), many);
    expect(performance.now() - started).toBeLessThan(1000);
  });
});

describe('placing', () => {
  it('keeps a phone inside a room and out of the walls', () => {
    for (const p of [[-2, 1], [4, 1.5], [0.01, 0.01], [20, 20], [3.99, 2.99]] as Point[]) {
      const q = intoRoom(home, p);
      expect(inHouse(home, q), `${p} -> ${q}`).toBe(true);
      expect(Math.min(q[0], 8 - q[0], Math.abs(q[0] - 4), q[1], 3 - q[1])).toBeGreaterThanOrEqual(0.099);
    }
    expect(intoRoom(home, [2, 2])).toEqual([2, 2]);
    expect(newPlacement(home, { id: 'dev_1', name: 'A', horizontalFov: 70 })).toMatchObject({ horizontalFov: 70, verticalFov: 50 });
  });
  it('sets the view from a marked edge', () => {
    const at: Placement = { ...camera, position: [0, 0], yaw: 0 };
    expect(fromSideEdge(at, [2, 1.1547]).horizontalFov).toBe(60);
    // 2 m up, the floor 2 m away is 45° down; tilted 20°, the picture is 50° tall.
    expect(fromBottomEdge(at, [2, 0]).verticalFov).toBe(50);
  });
  it('points the same way on the plan and in 3D', () => {
    for (const yaw of [0, 35, 90, 200]) {
      const house = buildHouse(home, { labels: false });
      addCoverage(house, null, [{ ...camera, yaw, pitch: 0 }]);
      const phone = house.scene.children.find((c) => c.userData.deviceId)!;
      const tip = new Vector3(0, 1, 0).applyQuaternion(phone.quaternion);
      expect(tip.x).toBeCloseTo(Math.cos((yaw * Math.PI) / 180), 5);
      expect(tip.z).toBeCloseTo(Math.sin((yaw * Math.PI) / 180), 5);
    }
  });
});
