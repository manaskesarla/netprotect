/**
 * Replays recorded or invented health reports. What it shows at a moment depends only on the
 * reports, so the same file always gives the same result.
 */
import { emptyMemory, remember, type Memory, type PhoneStatus, type Views } from './fog';

export type Report = {
  deviceId: string;
  at: string;
  recording: boolean;
  healthState?: string;
  stoppedForHeat?: boolean;
};

export const replayStart = (reports: Report[]) => Math.min(...reports.map((r) => Date.parse(r.at)));

/** Each phone as its latest report up to this moment describes it. */
export function phonesAt(reports: Report[], names: Record<string, string>, now: number): PhoneStatus[] {
  return Object.entries(names).map(([id, name]) => {
    const latest = reports.filter((r) => r.deviceId === id && Date.parse(r.at) <= now).at(-1);
    return {
      id,
      name,
      status: latest ? 'online' : null,
      lastSeenAt: latest ? Date.parse(latest.at) : null,
      health: latest
        ? { recording: latest.recording, healthState: latest.healthState ?? 'unknown', stoppedForHeat: latest.stoppedForHeat === true }
        : null,
    };
  });
}

/** What would have been remembered by this moment. */
export function memoryAt(seen: Views, reports: Report[], names: Record<string, string>, now: number): Memory {
  const memory = emptyMemory();
  const times = [...new Set(reports.map((r) => Date.parse(r.at)).filter((t) => t <= now))].sort((a, b) => a - b);
  for (const time of [...times, now]) remember(memory, seen, phonesAt(reports, names, time), time);
  return memory;
}
