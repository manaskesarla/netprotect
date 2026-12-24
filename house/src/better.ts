/** Looks for the one phone move that most improves the home's weakest route. */
import { cameraCoverage, combine, floorCells, look, solids } from './coverage';
import type { Placement } from './placement';
import type { Plan } from './plan';
import { analyse, cameraRates, entriesFor, findRoutes, graph, score, type Choices, type Route, type Sensors, sensorsFrom } from './route';
import { wallSpots } from './suggest';

export type Better = {
  placement: Placement;
  before: { score: number; covered: number };
  after: { score: number; covered: number };
};

const covered = (plan: Plan, placements: Placement[]) => {
  const cells = floorCells(plan);
  const walls = solids(plan, false);
  return combine(plan, cells, placements.filter((p) => p.openingId === null).map((p) => cameraCoverage(plan, cells, walls, p))).percent ?? 0;
};

export function betterLayout(plan: Plan, working: Placement[], choices: Choices): Better | null {
  const now = analyse(plan, working, choices).routes[0];
  if (!now) return null;
  const map = graph(plan, entriesFor(plan, choices));
  const rooms = choices.rooms.filter((id) => plan.rooms.some((r) => r.id === id));
  const walls = solids(plan, false);
  const spots = wallSpots(plan);
  let best = { route: now as Route, placement: null as Placement | null };

  for (const camera of working.filter((p) => p.openingId === null)) {
    const others = sensorsFrom(plan, map.cells, working.filter((p) => p !== camera));
    // A move can't do better than what it adds to the best route found so far, so most places
    // are ruled out by looking only along that route.
    const bound = (placement: Placement) => {
      const rate = others.rate.slice();
      const along = new Set(best.route.steps.slice(1).map((s) => `${s.at}`));
      map.cells.forEach((cell, i) => {
        if (!along.has(`${cell.centre}`) || look(plan, walls, placement, cell.centre).reason !== 'visible') return;
        rate[i] = others.rate[i]! + cameraRates(plan, [cell], placement)[0]!;
      });
      return costAlong(map, { rate, opening: others.opening }, best.route);
    };
    for (const { at, inward } of spots) {
      for (let turn = -60; turn <= 60; turn += 15) {
        const placement = { ...camera, position: at, yaw: (((Math.round((inward + turn) / 15) * 15) % 360) + 360) % 360 };
        if (score(bound(placement)) <= score(best.route.cost)) continue;
        const rates = cameraRates(plan, map.cells, placement);
        const sensors: Sensors = { rate: others.rate.map((r, i) => r + rates[i]!), opening: others.opening };
        const route = findRoutes(plan, map, sensors, rooms)[0]!;
        // The weakest route of all must improve, not just one of them.
        if (score(route.cost) > score(best.route.cost)) best = { route, placement };
      }
    }
  }
  const { placement, route } = best;
  if (!placement) return null;
  const moved = working.map((p) => (p.deviceId === placement.deviceId ? placement : p));
  return {
    placement,
    before: { score: score(now.cost), covered: covered(plan, working) },
    after: { score: score(route.cost), covered: covered(plan, moved) },
  };
}

/** What a route would cost with other sensors. */
function costAlong(map: ReturnType<typeof graph>, sensors: Sensors, route: Route) {
  const index = new Map(map.cells.map((c, i) => [`${c.centre}`, i]));
  let links = map.starts.find((s) => s.id === route.entry)!.links;
  let total = 0;
  for (const step of route.steps.slice(1)) {
    const link = links.find((l) => l.to === index.get(`${step.at}`))!;
    total += link.parts.reduce((sum, [cell, s]) => sum + sensors.rate[cell]! * s, 0) + (link.opening ? (sensors.opening.get(link.opening.id) ?? 0) : 0);
    links = map.links[link.to]!;
  }
  return total;
}
