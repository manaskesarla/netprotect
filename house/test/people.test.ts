import { describe, expect, it } from 'vitest';
import house from '../../sample-data/houses/two-room.json';
import walk from '../../sample-data/positions/walk.json';
import type { Point } from '../src/geometry';
import { figuresAt, homography, locate, outOfDate, testError, toFloor, Tracker, type Box, type Observation } from '../src/people';
import { parsePlacements, type Placement } from '../src/placement';
import { parsePlan } from '../src/plan';

const plan = parsePlan(JSON.stringify(house));

/** Made-up points with a known answer: a picture that is the floor, scaled and skewed. */
const known = (u: number, v: number): Point => [(4 * u) / (1 + v), 3 / (1 + v)];
const picture: Point[] = [[0.1, 0.4], [0.9, 0.4], [0.8, 0.9], [0.2, 0.9]];
const floor = picture.map(([u, v]) => known(u, v));

const camera: Placement = {
  version: 1, deviceId: 'dev_a1', position: [0.2, 0.2], height: 2, yaw: 35, pitch: -20, horizontalFov: 65,
  verticalFov: 50, rangeMetres: 8, openingId: null,
  calibration: { picture, floor, width: 640, height: 480, pose: { position: [0.2, 0.2], height: 2, yaw: 35, pitch: -20 }, at: 1_000 },
};
const size = { width: 640, height: 480 };
/** A box whose feet are at this point of the picture. */
const box = (u: number, v: number): Box => [u - 0.05, v - 0.4, u + 0.05, v, 0.8];

describe('calibration', () => {
  it('turns picture points into floor points', () => {
    const h = homography(picture, floor)!;
    const [x, y] = toFloor(h, [0.5, 0.6], picture)!;
    expect(x).toBeCloseTo(known(0.5, 0.6)[0], 2);
    expect(y).toBeCloseTo(known(0.5, 0.6)[1], 2);
    expect(testError(camera.calibration!, [0.5, 0.6], known(0.5, 0.6))).toBeLessThan(0.01);
    expect(testError(camera.calibration!, [0.5, 0.6], [0, 0])).toBeGreaterThan(0.5);
  });

  it('refuses points in one line', () => {
    expect(homography([[0, 0.5], [0.3, 0.5], [0.6, 0.5], [0.5, 0.9]], floor)).toBeNull();
    expect(homography(picture, [[0, 0], [1, 1], [2, 2], [3, 0]])).toBeNull();
  });

  it('goes out of date when the phone or its picture changes, but not when resized', () => {
    expect(outOfDate(camera, size)).toBeNull();
    expect(outOfDate(camera, { width: 320, height: 240 })).toBeNull();
    expect(outOfDate(camera, { width: 480, height: 640 })).toMatch('turned');
    expect(outOfDate({ ...camera, yaw: 60 }, size)).toMatch('changed');
    expect(outOfDate(camera, size, 2_000)).toMatch('moved');
    expect(outOfDate({ ...camera, calibration: undefined })).toBe('not calibrated');
    expect(parsePlacements(JSON.stringify([camera]))).toEqual([camera]);
  });
});

describe('a person in the picture', () => {
  const found = locate(plan, camera, box(0.5, 0.6), size, 0)!;
  it('is put where their feet are', () => {
    expect(found.roomId).toBe('hall');
    expect(found.position![0]).toBeCloseTo(known(0.5, 0.6)[0], 2);
  });

  it('is shown only in the room when the feet may be hidden or nothing can be trusted', () => {
    expect(locate(plan, camera, box(0.5, 0.99), size, 0)!.position).toBeNull();
    expect(locate(plan, { ...camera, calibration: undefined }, box(0.5, 0.6), size, 0)!.position).toBeNull();
    expect(locate(plan, camera, box(0.5, 0.6), size, 0, 2_000)!.position).toBeNull();
  });
});

const seen = (at: number, x: number, y: number, deviceId = 'dev_a1', roomId = 'hall'): Observation =>
  ({ at, deviceId, roomId, position: [x, y], confidence: 0.8 });

describe('following people', () => {
  it('keeps two people walking apart separate', () => {
    const tracker = new Tracker(plan);
    for (let t = 0; t < 4; t++) tracker.add([seen(t * 500, 2 - t * 0.4, 1), seen(t * 500, 2 + t * 0.4, 2)]);
    expect(tracker.at(1_500).map((f) => f.id)).toEqual(['person_1', 'person_2']);
    expect(tracker.at(1_500)[0]!.heading).toBeCloseTo(180, 0);
  });

  it('shows one person once when two cameras see them', () => {
    const tracker = new Tracker(plan);
    tracker.add([seen(0, 2, 1.5)]);
    tracker.add([seen(100, 2.3, 1.5, 'dev_a2')]);
    expect(tracker.at(100)).toHaveLength(1);
    tracker.add([seen(200, 3.5, 0.5, 'dev_a2')]);
    expect(tracker.at(200)).toHaveLength(2);
  });

  it('removes a figure three seconds after it was last seen', () => {
    const list = [seen(0, 1, 1)];
    expect(figuresAt(plan, list, 2_900)).toHaveLength(1);
    expect(figuresAt(plan, list, 3_000)).toHaveLength(0);
  });

  it('plays the sample walk the same way every time, as one person through the door', () => {
    const list = walk.map((w) => ({
      at: Date.parse(w.at), deviceId: w.deviceId, roomId: w.roomId, position: w.position as Point | null, confidence: w.confidence,
    }));
    const moments = Array.from({ length: 14 }, (_, i) => list[0]!.at + i * 500);
    const run = () => moments.map((t) => figuresAt(plan, list, t));
    expect(run()).toEqual(run());
    expect(new Set(run().flat().map((f) => f.id))).toEqual(new Set(['person_1']));
    expect(run().at(-1)![0]!.roomId).toBe('bedroom');
    expect(run().at(-1)![0]!.position).toBeNull();
  });
});
