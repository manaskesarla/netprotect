import { describe, expect, it } from 'vitest';
import { requireUser } from '../src/auth.js';

describe('requireUser', () => {
  it('refuses a signed-out caller', () => {
    expect(() => requireUser(undefined)).toThrowError('Sign in first.');
  });

  it('returns the user ID', () => {
    expect(requireUser({ uid: 'u1' })).toBe('u1');
  });
});
