/**
 * Fog of war: which parts of the floor a working camera sees now, and how long ago the rest was
 * last seen. "Seen" means a working camera points there. It does not mean the area is safe.
 */
import { cameraCoverage, CELL, floorCells, solids, type Cell } from './coverage';
import type { Placement } from './placement';
import type { Plan } from './plan';

/** A phone that hasn't reported for this long is offline, the same as in the app and the server. */
export const OFFLINE_AFTER_MS = 180_000;
/** An area is completely fogged this long after it was last seen. */
export const FULL_FOG_MS = 600_000;

export type PhoneStatus = {
  id: string;
  name: string;
  status: string | null;
  lastSeenAt: number | null;
  health: { recording: boolean; healthState: string; stoppedForHeat: boolean } | null;
};

const overheated = (phone: PhoneStatus) =>
  phone.status === 'overheated' || phone.health?.healthState === 'too_hot' || phone.health?.stoppedForHeat === true;

/** Why a camera can't be counted on, or null if it is working. */
export function stoppedReason(phone: PhoneStatus | undefined, now: number): string | null {
  if (!phone) return 'no longer paired';
  if (overheated(phone)) return 'too hot';
  if (phone.status !== 'online' || phone.lastSeenAt === null || now - phone.lastSeenAt > OFFLINE_AFTER_MS) return 'offline';
  if (!phone.health) return 'no health report';
  return phone.health.recording ? null : 'not recording';
}

/**
 * What was seen, and when. `seen` is kept by square, so moving a phone never changes what was
 * seen before. `aimed` is where each phone pointed when it was last known to be working.
 */
export type Memory = {
  seen: Record<string, [at: number, deviceId: string]>;
  /** `since` is when a move was noticed: reports from before it say nothing about the new aim. */
  aimed: Record<string, { aim: string; since: number }>;
};

export const emptyMemory = (): Memory => ({ seen: {}, aimed: {} });

/** A damaged history is thrown away: that shows more fog, never less. */
export function parseMemory(source: string | null): Memory {
  try {
    const { seen, aimed } = JSON.parse(source ?? '') as Memory;
    const sound = Object.values(seen).every((v) => Array.isArray(v) && Number.isFinite(v[0]) && typeof v[1] === 'string');
    return sound && typeof aimed === 'object' && aimed !== null ? { seen, aimed } : emptyMemory();
  } catch {
    return emptyMemory();
  }
}

/** Squares are named by a fixed grid, so the name survives changes to the plan. */
export const squareKey = (cell: Cell) => `${Math.floor(cell.centre[0] / CELL)},${Math.floor(cell.centre[1] / CELL)}`;

/** What each placed camera can see. Doors count as closed, since nobody knows whether they are. */
export type Views = { cells: Cell[]; cameras: { placement: Placement; sees: boolean[] }[] };

export function views(plan: Plan, placements: Placement[]): Views {
  const cells = floorCells(plan);
  const walls = solids(plan, false);
  return {
    cells,
    cameras: placements
      .filter((p) => p.openingId === null)
      .map((placement) => ({ placement, sees: cameraCoverage(plan, cells, walls, placement).reasons.map((r) => r === 'visible') })),
  };
}

/** Records what working cameras see. Returns whether anything changed. */
export function remember(memory: Memory, { cells, cameras }: Views, phones: PhoneStatus[], now: number): boolean {
  let changed = false;
  for (const { placement, sees } of cameras) {
    const phone = phones.find((p) => p.id === placement.deviceId);
    if (!phone?.health || phone.lastSeenAt === null) continue;
    const aim = JSON.stringify(placement);
    const working = stoppedReason(phone, now) === null;
    // A phone that fell silent while recording was working until its last report, provided it
    // hasn't been moved on the map since it was last seen working.
    const known = memory.aimed[phone.id];
    if (!working && !(phone.health.recording && !overheated(phone) && known?.aim === aim)) continue;
    if (working && known?.aim !== aim) {
      memory.aimed[phone.id] = { aim, since: known ? now : 0 };
      changed = true;
    }
    const at = Math.min(phone.lastSeenAt, now);
    if (at < memory.aimed[phone.id]!.since) continue;
    cells.forEach((cell, i) => {
      const key = squareKey(cell);
      if (sees[i] && !cell.blocked && !(memory.seen[key]?.[0]! >= at)) {
        memory.seen[key] = [at, phone.id];
        changed = true;
      }
    });
  }
  return changed;
}

export const fogStrength = (sinceMs: number) => Math.min(1, Math.max(0, sinceMs) / FULL_FOG_MS);

export type Fog =
  | { state: 'seen'; strength: 0; by: string[] }
  | { state: 'past'; strength: number; at: number; by: string[] }
  | { state: 'never'; strength: 1; by: string[] };

/** One entry for each square, or null where furniture stands. */
export function fogOf({ cells, cameras }: Views, phones: PhoneStatus[], memory: Memory, now: number): (Fog | null)[] {
  const working = cameras.filter(({ placement }) => stoppedReason(phones.find((p) => p.id === placement.deviceId), now) === null);
  return cells.map((cell, i) => {
    if (cell.blocked) return null;
    const by = working.filter((c) => c.sees[i]).map((c) => c.placement.deviceId);
    if (by.length) return { state: 'seen', strength: 0, by };
    const last = memory.seen[squareKey(cell)];
    if (!last) return { state: 'never', strength: 1, by: [] };
    return { state: 'past', strength: fogStrength(now - last[0]), at: last[0], by: [last[1]] };
  });
}

export function ago(sinceMs: number): string {
  const minutes = Math.floor(Math.max(0, sinceMs) / 60_000);
  if (minutes < 1) return 'less than a minute ago';
  if (minutes < 60) return minutes === 1 ? '1 minute ago' : `${minutes} minutes ago`;
  const hours = Math.floor(minutes / 60);
  return hours === 1 ? 'over an hour ago' : `over ${hours} hours ago`;
}

/** The words for one square: its room, its state and any stopped camera that would see it. */
export function describeSquare(
  plan: Plan, { cells, cameras }: Views, fog: (Fog | null)[], index: number, phones: PhoneStatus[], now: number,
): string[] {
  const cell = cells[index]!;
  const room = plan.rooms.find((r) => r.id === cell.room)?.name ?? '';
  const here = fog[index];
  if (!here) return [`${room}: furniture stands here.`];
  const name = (id: string) => phones.find((p) => p.id === id)?.name ?? 'a removed phone';
  const first =
    here.state === 'seen' ? `Seen by ${here.by.map(name).join(' and ')}`
      : here.state === 'past' ? `Last seen ${ago(now - here.at)} by ${name(here.by[0]!)}`
        : 'No camera covers this area';
  const stopped = cameras.flatMap(({ placement, sees }) => {
    const reason = stoppedReason(phones.find((p) => p.id === placement.deviceId), now);
    return sees[index] && reason ? [`${name(placement.deviceId)} has stopped: ${reason}.`] : [];
  });
  return [`${room}: ${first}.`, ...(here.state === 'seen' ? [] : stopped)];
}

export type RoomSummary = { id: string; name: string; text: string };

/** A line for each room. The list and the 3D view are both made from the same squares. */
export function summarise(plan: Plan, { cells }: Views, fog: (Fog | null)[], now: number): RoomSummary[] {
  return plan.rooms.map((room) => {
    const here = fog.filter((f, i): f is Fog => f !== null && cells[i]!.room === room.id);
    const percent = (n: number) => Math.round((100 * n) / (here.length || 1));
    const never = here.filter((f) => f.state === 'never').length;
    const past = here.filter((f): f is Extract<Fog, { state: 'past' }> => f.state === 'past');
    const parts = [
      never ? `${percent(never)}% has no camera view` : '',
      past.length ? `${percent(past.length)}% last seen ${ago(now - Math.min(...past.map((f) => f.at)))}` : '',
    ].filter(Boolean);
    return { id: room.id, name: room.name, text: `${room.name}: ${parts.join(', ') || 'all seen now'}` };
  });
}
