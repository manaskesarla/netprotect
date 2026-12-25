import { describe, expect, it } from 'vitest';
import { movementTitle, REPEAT_WAIT_MS, shouldNotify, shouldNotifyMovement } from '../src/personAlertRules.js';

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

describe('a movement alert', () => {
  const quiet = { active: true, lastAlertMs: 1_000_000, lastRank: 0 };
  it('waits two minutes, unless something more serious happens', () => {
    expect(shouldNotifyMovement({ active: true }, 'knock', 1)).toBe(true);
    expect(shouldNotifyMovement(quiet, 'knock', 1_010_000)).toBe(false);
    expect(shouldNotifyMovement(quiet, 'forced_entry', 1_010_000)).toBe(true);
    expect(shouldNotifyMovement({ ...quiet, lastRank: 2 }, 'opened', 1_010_000)).toBe(false);
    expect(shouldNotifyMovement(quiet, 'knock', 1_000_000 + REPEAT_WAIT_MS)).toBe(true);
    expect(shouldNotifyMovement({ active: true, alertsOff: true }, 'forced_entry', 1)).toBe(false);
  });
  it('names what was felt and where, without claiming a burglary', () => {
    expect(movementTitle('forced_entry', 'Front door')).toBe('Strong impact on Front door');
  });
});
