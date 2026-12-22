import { describe, expect, it } from 'vitest';
import { requireRecentSignIn, requireUser, requireVerifiedUser } from '../src/auth.js';
import { householdName } from '../src/names.js';

const auth = (token: object) => ({ uid: 'u1', token }) as never;

describe('who may call', () => {
  it('refuses a signed-out caller', () => {
    expect(() => requireUser(undefined)).toThrowError('Sign in first.');
  });

  it('refuses an unverified email address', () => {
    expect(() => requireVerifiedUser(auth({ email_verified: false }))).toThrowError('Verify your email');
    expect(requireVerifiedUser(auth({ email_verified: true }))).toBe('u1');
  });

  it('refuses an old sign-in', () => {
    expect(() => requireRecentSignIn(auth({ auth_time: 1000 }), 300, 1_301_000)).toThrowError('Sign in again');
    expect(requireRecentSignIn(auth({ auth_time: 1000 }), 300, 1_299_000)).toBe('u1');
  });
});

describe('household name', () => {
  it('is trimmed', () => expect(householdName('  Home ')).toBe('Home'));
  it.each(['', '   ', 'x'.repeat(41), 42, undefined])('refuses %j', (value) => {
    expect(() => householdName(value)).toThrowError('Use a name');
  });
});
