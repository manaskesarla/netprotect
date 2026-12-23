/** The live view decisions, with no database code so they can be tested directly. */
import { createHmac } from 'node:crypto';
import { OFFLINE_AFTER_MS } from './alerts.js';

export const VIEWERS_PER_CAMERA = 2;
/** A session nobody connects to is over after this long. */
export const UNUSED_SESSION_MS = 60_000;
export const RELAY_PASSWORD_SECONDS = 6 * 3600;

type Device = {
  status?: string;
  lastSeenMs?: number;
  health?: { healthState?: string; stoppedForHeat?: boolean; recording?: boolean };
};

/** Why this camera can't be watched now, or null if it can. */
export function unavailable(device: Device, now: number): string | null {
  if (device.health?.stoppedForHeat || device.health?.healthState === 'too_hot') return 'That phone is too hot.';
  if (device.status === 'offline' || now - (device.lastSeenMs ?? 0) > OFFLINE_AFTER_MS) return 'That phone is offline.';
  if (device.health?.recording === false) return 'Start recording on that phone to watch it.';
  return null;
}

type Session = { state: string; expiresAtMs: number; seenMs?: number };

/** True while a session takes up one of the camera's places. */
export function inUse(session: Session, now: number): boolean {
  if (session.state === 'ended' || session.state === 'failed') return false;
  // The camera marks a session it is serving as seen; an untouched one simply expires.
  return session.expiresAtMs > now || now - (session.seenMs ?? 0) < UNUSED_SESSION_MS;
}

/** A temporary password in the form coturn checks with its shared secret. */
export function temporaryPassword(secret: string, user: string, now: number) {
  const username = `${Math.floor(now / 1000) + RELAY_PASSWORD_SECONDS}:${user}`;
  return { username, credential: createHmac('sha1', secret).update(username).digest('base64') };
}
