/** When a person event deserves a notification. No database code, so it can be tested directly. */

/** After one notification, the same camera stays quiet for this long. Events are still saved. */
export const REPEAT_WAIT_MS = 2 * 60_000;

type Camera = { active?: boolean; alertsOff?: boolean; lastAlertMs?: number };

export function shouldNotify(camera: Camera, startedAtMs: number): boolean {
  if (!camera.active || camera.alertsOff) return false;
  // By when the visits happened, so events sent late after an outage are spaced correctly too.
  return camera.lastAlertMs === undefined || Math.abs(startedAtMs - camera.lastAlertMs) >= REPEAT_WAIT_MS;
}

/** Movement events from a vibration phone, least serious first. */
export const MOVEMENT = ['knock', 'opened', 'forced_entry', 'tamper'] as const;

export function movementTitle(type: string, name: string, camera = false): string {
  // About a camera, from the black box.
  if (camera) return `${name} was moved or disconnected`;
  if (type === 'knock') return `Knock on ${name}`;
  if (type === 'opened') return `${name} was opened or moved`;
  if (type === 'forced_entry') return `Strong impact on ${name}`;
  return `The sensor on ${name} has moved`;
}

type SensorPhone = Camera & { lastRank?: number };

/** A strong impact is told at once, even just after a knock from the same phone. */
export function shouldNotifyMovement(phone: SensorPhone, type: string, startedAtMs: number): boolean {
  const rank = MOVEMENT.indexOf(type as (typeof MOVEMENT)[number]);
  if (rank < 0 || !phone.active || phone.alertsOff) return false;
  return rank > (phone.lastRank ?? -1) || shouldNotify(phone, startedAtMs);
}
