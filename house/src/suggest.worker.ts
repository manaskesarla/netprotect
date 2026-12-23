/** Trying every place takes seconds, so it is done away from the screen's thread. */
import type { Placement } from './placement';
import type { Plan } from './plan';
import { suggestMove } from './suggest';

self.onmessage = ({ data }: MessageEvent<{ plan: Plan; working: Placement[] }>) =>
  (self as unknown as { postMessage(message: unknown): void }).postMessage(suggestMove(data.plan, data.working));
