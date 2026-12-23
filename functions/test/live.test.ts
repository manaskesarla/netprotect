import { createHmac } from 'node:crypto';
import { describe, expect, it } from 'vitest';
import { inUse, temporaryPassword, unavailable } from '../src/liveRules.js';
import { relayServers } from '../src/relay.js';

const now = 1_000_000_000_000;

describe('whether a camera can be watched', () => {
  const fine = { status: 'online', lastSeenMs: now, health: { recording: true, healthState: 'normal' } };
  it('explains why not', () => {
    expect(unavailable(fine, now)).toBeNull();
    expect(unavailable({ ...fine, lastSeenMs: now - 180_001 }, now)).toBe('That phone is offline.');
    expect(unavailable({ ...fine, status: 'offline' }, now)).toBe('That phone is offline.');
    expect(unavailable({ ...fine, health: { healthState: 'too_hot' } }, now)).toBe('That phone is too hot.');
    expect(unavailable({ ...fine, health: { recording: false } }, now)).toContain('Start recording');
  });
});

describe('a place on a camera', () => {
  it('is freed when a session ends or nobody uses it', () => {
    expect(inUse({ state: 'requested', expiresAtMs: now + 1 }, now)).toBe(true);
    expect(inUse({ state: 'ended', expiresAtMs: now + 1 }, now)).toBe(false);
    expect(inUse({ state: 'requested', expiresAtMs: now - 1 }, now)).toBe(false);
    expect(inUse({ state: 'live', expiresAtMs: now - 1, seenMs: now - 59_000 }, now)).toBe(true);
    expect(inUse({ state: 'live', expiresAtMs: now - 1, seenMs: now - 60_000 }, now)).toBe(false);
  });
});

describe('relay passwords', () => {
  it('expire and never contain the secret', async () => {
    const made = temporaryPassword('s3cret', 'abc', now);
    expect(made.username).toBe(`${now / 1000 + 21600}:abc`);
    expect(made.credential).toBe(createHmac('sha1', 's3cret').update(made.username).digest('base64'));
    const servers = await relayServers('abc', { TURN_URLS: 'turn:a:3478,turn:b:3478', TURN_SECRET: 's3cret' });
    expect(servers[0]!.urls).toEqual(['turn:a:3478', 'turn:b:3478']);
    expect(JSON.stringify(servers)).not.toContain('s3cret');
  });
  it('are not made up when no relay is configured', async () => {
    expect(await relayServers('abc', {})).toEqual([]);
  });
});
