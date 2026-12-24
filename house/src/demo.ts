/** The made-up example home. It is built into the page, so it needs no account and no internet. */
import devices from '../../sample-data/devices/devices.json';
import house from '../../sample-data/houses/five-room.json';
import placements from '../../sample-data/placements/five-room-good.json';
import { parsePlacements } from './placement';
import { parsePlan } from './plan';
import type { SimSetup } from './simMode';

export function exampleHome(close: SimSetup['close']): Omit<SimSetup, 'example'> {
  return {
    plan: parsePlan(JSON.stringify(house)),
    placements: parsePlacements(JSON.stringify(placements.filter((p) => p.openingId === null))),
    // Its weakness: nothing watches the way in through the bedroom window.
    choices: { excluded: [], rooms: ['bedroom'] },
    name: (id) => devices.find((d) => d.deviceId === id)?.name ?? 'A sensor',
    use: () => {},
    close,
  };
}
