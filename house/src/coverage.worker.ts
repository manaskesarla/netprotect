/** Keeps long calculations off the screen's thread. */
import { CoverageCalculator } from './coverage';
import type { Placement } from './placement';
import type { Plan } from './plan';

export type Request = { id: number; plan: Plan; placements: Placement[]; doorsOpen: boolean };

const calculator = new CoverageCalculator();

onmessage = ({ data }: MessageEvent<Request>) => {
  postMessage({ id: data.id, coverage: calculator.update(data.plan, data.placements, data.doorsOpen) });
};
