/** Cloud clip limits, with no database code so they can be tested directly. */
export const MAX_VIDEO_BYTES = 25_000_000;
export const MAX_THUMBNAIL_BYTES = 200_000;
export const DAILY_UPLOAD_BYTES = 2_000_000_000;
export const KEEP_MS = 7 * 24 * 3600_000;

/** The day an upload counts against, in UTC. */
export const day = (ms: number) => new Date(ms).toISOString().slice(0, 10);

export const clipPath = (householdId: string, clipId: string, type: 'mp4' | 'jpg') =>
  `households/${householdId}/clips/${clipId}.${type}`;

export const isClipId = (value: unknown): value is string =>
  typeof value === 'string' && /^clip_[a-z0-9_]{1,60}$/.test(value);

export const soundSizes = (video: unknown, thumbnail: unknown) =>
  Number.isInteger(video) && Number.isInteger(thumbnail) &&
  (video as number) > 0 && (video as number) <= MAX_VIDEO_BYTES &&
  (thumbnail as number) > 0 && (thumbnail as number) <= MAX_THUMBNAIL_BYTES;

/** Whether an upload still fits in today's allowance. */
export const fits = (usedBytes: number, moreBytes: number) => usedBytes + moreBytes <= DAILY_UPLOAD_BYTES;
