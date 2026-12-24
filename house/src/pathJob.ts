import { betterLayout, type Better } from './better';
import type { Placement } from './placement';
import type { Plan } from './plan';
import { analyse, sensorsAlong, type Choices, type Result } from './route';

export type Job = { want: 'routes' | 'better'; plan: Plan; placements: Placement[]; choices: Choices };
export type Done = { want: 'routes'; result: Result; sensors: string[] } | { want: 'better'; better: Better | null };

export function run({ want, plan, placements, choices }: Job): Done {
  if (want === 'better') return { want, better: betterLayout(plan, placements, choices) };
  const result = analyse(plan, placements, choices);
  const weakest = result.routes[0];
  return { want, result, sensors: weakest ? sensorsAlong(plan, weakest, placements) : [] };
}
