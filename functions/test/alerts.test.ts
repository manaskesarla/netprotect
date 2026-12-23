import { describe, expect, it } from 'vitest';
import { lowBattery, startedOverheating } from '../src/alerts.js';

/** Feeds readings through and collects the alerts raised. */
function alerts(readings: [number, boolean][]) {
  let alerted: number[] = [];
  return readings.flatMap(([percent, charging]) => {
    const result = lowBattery(alerted, percent, charging);
    alerted = result.alerted;
    return result.alert === null ? [] : [result.alert];
  });
}

const falling = (from: number, to: number): [number, boolean][] =>
  Array.from({ length: from - to + 1 }, (_, i) => [from - i, false]);

describe('low battery', () => {
  it('raises two alerts for a fall from 21% to 4%', () => {
    expect(alerts(falling(21, 4))).toEqual([20, 5]);
  });

  it('is quiet while charging', () => {
    expect(alerts([[10, true], [4, true]])).toEqual([]);
  });

  it('does not repeat until charged above the level', () => {
    expect(alerts([[20, false], [19, true], [18, false]])).toEqual([20]);
    expect(alerts([[20, false], [21, true], [20, false]])).toEqual([20, 20]);
    expect(alerts([[5, false], [6, true], [5, false]])).toEqual([5, 5]);
  });

  it('gives one alert when both levels pass at once', () => {
    expect(alerts([[3, false], [3, false]])).toEqual([5]);
  });

  it('ignores an unknown reading', () => {
    expect(lowBattery([20], null, false)).toEqual({ alert: null, alerted: [20] });
  });
});

describe('overheating', () => {
  it('alerts once, when it starts', () => {
    expect(startedOverheating({ healthState: 'hot' }, { healthState: 'too_hot' })).toBe(true);
    expect(startedOverheating({ healthState: 'too_hot' }, { healthState: 'too_hot' })).toBe(false);
    expect(startedOverheating({ stoppedForHeat: true }, { stoppedForHeat: true, healthState: 'warm' })).toBe(false);
    expect(startedOverheating(undefined, { healthState: 'warm' })).toBe(false);
  });
});
