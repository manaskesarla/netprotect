/** How ways in and openings are called on screen. */
import type { Opening, Plan } from './plan';

/** "Front door", or "Window into Bedroom" for an opening that was never named. */
export function openingName(plan: Plan, opening: Opening | undefined): string {
  if (!opening) return 'A removed way in';
  if (!/^(door|window)_\d+$/.test(opening.id)) {
    const words = opening.id.replaceAll('_', ' ');
    return words[0]!.toUpperCase() + words.slice(1);
  }
  const room = opening.connects.find((c) => c !== 'outside')!;
  const same = plan.openings.filter(
    (o) => o.type === opening.type && o.connects.includes(room) && o.connects.includes('outside') === opening.connects.includes('outside'),
  );
  const number = same.length > 1 ? ` ${same.findIndex((o) => o.id === opening.id) + 1}` : '';
  return `${opening.type === 'door' ? 'Door' : 'Window'}${number} into ${plan.rooms.find((r) => r.id === room)?.name ?? 'a removed room'}`;
}
