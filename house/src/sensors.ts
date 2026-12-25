/** Vibration phones: which door or window each is on, and whether it can be counted on. */
import { tidy, type Point } from './geometry';
import type { Placement } from './placement';
import type { Plan } from './plan';

export type Sensor = {
  id: string;
  name: string;
  listening: boolean;
  status: string | null;
  lastSeenAt: number | null;
  /** When it last felt a knock, an opening or a strong impact. */
  lastEventAt: number | null;
};

/** As for cameras: a phone silent this long is offline. */
const SILENT_MS = 180_000;
/** How long an opening pulses. The two phones' clocks may differ by a little. */
export const PULSE_MS = 15_000;
const CLOCK_SKEW_MS = 30_000;

export const sensorWorking = (s: Sensor | undefined, now: number) =>
  !!s && s.listening && s.status !== 'offline' && s.lastSeenAt !== null && now - s.lastSeenAt <= SILENT_MS;

const middle = (from: Point, to: Point): Point => [tidy((from[0] + to[0]) / 2), tidy((from[1] + to[1]) / 2)];

/** A placement for a phone fixed to an opening, or null if the plan has no such opening. */
export function onOpening(plan: Plan, deviceId: string, openingId: string): Placement | null {
  const opening = plan.openings.find((o) => o.id === openingId);
  return opening
    ? {
        version: 1, deviceId, openingId, position: middle(opening.from, opening.to), height: 1.1,
        yaw: 0, pitch: 0, horizontalFov: 65, verticalFov: 50, rangeMetres: 8,
      }
    : null;
}

/** Where the 3D view should mark each placed sensor, and until when it should pulse. */
export function sensorMarks(plan: Plan, placements: Placement[], sensors: Sensor[], now: number) {
  return placements.flatMap((p) => {
    const opening = plan.openings.find((o) => o.id === p.openingId);
    if (!opening) return [];
    const at = sensors.find((s) => s.id === p.deviceId)?.lastEventAt ?? null;
    const recent = at !== null && now - at < PULSE_MS && at - now < CLOCK_SKEW_MS;
    return [{ at: middle(opening.from, opening.to), pulseUntil: recent ? now + PULSE_MS - Math.max(0, now - at) : 0 }];
  });
}
