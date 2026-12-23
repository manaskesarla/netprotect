/** When a person event deserves a notification. No database code, so it can be tested directly. */

/** After one notification, the same camera stays quiet for this long. Events are still saved. */
export const REPEAT_WAIT_MS = 2 * 60_000;

type Camera = { active?: boolean; alertsOff?: boolean; lastAlertMs?: number };

export function shouldNotify(camera: Camera, startedAtMs: number): boolean {
  if (!camera.active || camera.alertsOff) return false;
  // By when the visits happened, so events sent late after an outage are spaced correctly too.
  return camera.lastAlertMs === undefined || Math.abs(startedAtMs - camera.lastAlertMs) >= REPEAT_WAIT_MS;
}
