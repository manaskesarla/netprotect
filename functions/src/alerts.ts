/** The alert decisions, with no database code so they can be tested directly. */

export const LOW_BATTERY = 20;
export const EMPTY_BATTERY = 5;
export const OFFLINE_AFTER_MS = 180_000;

/**
 * Which low-battery levels have already been reported. Each is reported once, and can be
 * reported again only after the battery has been charged above it.
 */
export function lowBattery(alerted: number[], percent: unknown, charging: unknown) {
  if (typeof percent !== 'number') return { alert: null, alerted };
  const still = alerted.filter((level) => percent <= level);
  if (charging !== false) return { alert: null, alerted: still };
  const reached = [LOW_BATTERY, EMPTY_BATTERY].filter((level) => percent <= level && !still.includes(level));
  // A battery that drops past both at once gets one alert, for the worse level.
  return { alert: reached.length ? Math.min(...reached) : null, alerted: [...still, ...reached] };
}

type Health = { healthState?: string; stoppedForHeat?: boolean } | undefined;

const tooHot = (health: Health) => health?.healthState === 'too_hot' || health?.stoppedForHeat === true;

/** True when a phone has just become too hot. */
export const startedOverheating = (before: Health, after: Health) => tooHot(after) && !tooHot(before);
