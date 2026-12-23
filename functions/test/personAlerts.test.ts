import { describe, expect, it } from 'vitest';
import { REPEAT_WAIT_MS, shouldNotify } from '../src/personAlertRules.js';

describe('a person alert', () => {
  const camera = { active: true };
  it('is sent once per camera in two minutes', () => {
    expect(shouldNotify(camera, 1_000_000)).toBe(true);
    const alerted = { active: true, lastAlertMs: 1_000_000 };
    expect(shouldNotify(alerted, 1_000_000 + REPEAT_WAIT_MS - 1)).toBe(false);
    expect(shouldNotify(alerted, 1_000_000 + REPEAT_WAIT_MS)).toBe(true);
    // A visit from before the last alert that only arrived now is just as old news.
    expect(shouldNotify(alerted, 999_000)).toBe(false);
  });
  it('is not sent for a camera with alerts off, or one that was removed', () => {
    expect(shouldNotify({ active: true, alertsOff: true }, 1)).toBe(false);
    expect(shouldNotify({ active: false }, 1)).toBe(false);
  });
});
