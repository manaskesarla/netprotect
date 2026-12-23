import { describe, expect, it } from 'vitest';
import { DAILY_UPLOAD_BYTES, day, fits, isClipId, soundSizes } from '../src/clipRules.js';

describe('cloud clip limits', () => {
  it('stops at the daily allowance', () => {
    expect(fits(DAILY_UPLOAD_BYTES - 100, 100)).toBe(true);
    expect(fits(DAILY_UPLOAD_BYTES - 100, 101)).toBe(false);
  });
  it('refuses oversized, empty and odd sizes', () => {
    expect(soundSizes(8_000_000, 20_000)).toBe(true);
    for (const [video, thumb] of [[25_000_001, 1], [1, 200_001], [0, 1], [1.5, 1], [undefined, 1]]) {
      expect(soundSizes(video, thumb)).toBe(false);
    }
  });
  it('accepts only plain clip names, so a name can not reach another folder', () => {
    expect(isClipId('clip_ab12_0')).toBe(true);
    for (const bad of ['clip_../x', 'clip_a.mp4', 'evt_1', 5]) expect(isClipId(bad)).toBe(false);
  });
  it('counts days in UTC', () => {
    expect(day(Date.parse('2026-12-23T23:59:59Z'))).toBe('2026-12-23');
  });
});
