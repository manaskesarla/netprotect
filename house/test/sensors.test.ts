import { describe, expect, it } from 'vitest';
import house from '../../sample-data/houses/two-room.json';
import { parsePlacements } from '../src/placement';
import { parsePlan } from '../src/plan';
import { onOpening, PULSE_MS, sensorMarks, sensorWorking, type Sensor } from '../src/sensors';

const plan = parsePlan(JSON.stringify(house));
const sensor: Sensor = { id: 'dev_9', name: 'Front door', listening: true, status: 'online', lastSeenAt: 1_000_000, lastEventAt: null };

describe('a vibration phone', () => {
  it('sits in the middle of its opening, as a valid placement', () => {
    const placed = onOpening(plan, 'dev_9', 'front_door')!;
    expect(placed.position).toEqual([0, 1.5]);
    expect(parsePlacements(JSON.stringify([placed]))).toEqual([placed]);
    expect(onOpening(plan, 'dev_9', 'no_such_door')).toBeNull();
  });

  it('counts only while it listens and reports', () => {
    expect(sensorWorking(sensor, 1_060_000)).toBe(true);
    expect(sensorWorking(sensor, 1_200_000)).toBe(false);
    expect(sensorWorking({ ...sensor, listening: false }, 1_000_000)).toBe(false);
    expect(sensorWorking({ ...sensor, status: 'offline' }, 1_000_000)).toBe(false);
    expect(sensorWorking(undefined, 0)).toBe(false);
  });

  it('pulses its opening for a short while after it feels something', () => {
    const placed = [onOpening(plan, 'dev_9', 'front_door')!];
    const mark = (lastEventAt: number | null) => sensorMarks(plan, placed, [{ ...sensor, lastEventAt }], 2_000_000)[0]!;
    expect(mark(null).pulseUntil).toBe(0);
    expect(mark(2_000_000 - 1_000).pulseUntil).toBe(2_000_000 + PULSE_MS - 1_000);
    expect(mark(2_000_000 - PULSE_MS).pulseUntil).toBe(0);
  });
});
