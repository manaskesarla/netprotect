import { describe, expect, it } from 'vitest';
import five from '../../sample-data/houses/five-room.json';
import two from '../../sample-data/houses/two-room.json';
import {
  addCorner, addFurniture, addOpening, addRoom, boxOf, changeFurniture, deleteRoom, duplicateRoom, isRectangle,
  moveCorner, moveRoom, rectangle, resizeRoom, setOpeningWidth, snapCorner,
} from '../src/edit';
import { area, distance, toPlan, toScreen, zoomAt, type View } from '../src/geometry';
import { History } from '../src/history';
import { readLoadMessage } from '../src/host';
import { emptyPlan, parsePlan, serialize, type Plan } from '../src/plan';
import { findProblems, isReady, type ProblemKind } from '../src/problems';
import { buildHouse, fadeWalls, highlight } from '../src/scene';
import { pieces, walls } from '../src/walls';

const sample = (data: unknown) => parsePlan(JSON.stringify(data));

/** Two 4 × 3 m rooms side by side, with a way in. */
function home() {
  let plan = addRoom(emptyPlan(), rectangle(0, 0, 4, 3), 'Hall').plan;
  plan = addRoom(plan, rectangle(4, 0, 4, 3), 'Bedroom').plan;
  plan = addOpening(plan, 'door', [0, 1.5])!.plan;
  return addOpening(plan, 'door', [4, 1.5])!.plan;
}
const room = (plan: Plan, i: number) => plan.rooms[i]!;
const kinds = (plan: Plan) => findProblems(plan).map((p) => p.kind);

describe('files', () => {
  it.each([['two rooms', two], ['five rooms', five]])('saves and reopens %s without losing anything', (_, data) => {
    const plan = sample(data);
    expect(JSON.parse(serialize(plan))).toEqual(data);
    expect(parsePlan(serialize(plan))).toEqual(plan);
    expect(findProblems(plan)).toEqual([]);
  });

  it.each([
    'not json',
    '{}',
    JSON.stringify({ ...two, version: 2 }),
    JSON.stringify({ ...two, extra: 1 }),
    JSON.stringify({ ...two, rooms: [{ id: 'a', name: 'A', polygon: [[0, 0]] }] }),
    JSON.stringify({ ...two, rooms: [two.rooms[0], two.rooms[0]] }),
    `"${'x'.repeat(300_000)}"`,
  ])('refuses a file that is not a plan', (text) => {
    expect(() => parsePlan(text)).toThrow();
  });

  it('accepts only the app message it expects', () => {
    const message = { type: 'load', householdId: 'home_ab', plan: serialize(home()), placements: null, cameras: [], fog: null, weakest: null };
    const read = (change: object) => readLoadMessage(JSON.stringify({ ...message, ...change }));
    expect(read({}).plan.householdId).toBe('home_ab');
    expect(read({ plan: null }).plan.rooms).toEqual([]);
    expect(read({ cameras: [{ id: 'dev_1', name: 'Hall', horizontalFov: 60 }] }).cameras).toHaveLength(1);
    for (const bad of [{ type: 'run' }, { householdId: 'x' }, { plan: 1 }, { placements: '[{}]' }, { cameras: [{ id: 'x' }] }]) {
      expect(() => read(bad)).toThrow();
    }
  });
});

describe('drawing', () => {
  it('keeps exact sizes at every zoom level', () => {
    let view: View = { scale: 60, offsetX: 13, offsetY: 7 };
    for (const factor of [1, 0.31, 2.7, 0.5, 3.3]) {
      view = zoomAt(view, 100, 200, factor);
      const from = snapCorner(emptyPlan(), toPlan(view, ...toScreen(view, [1, 2])));
      const to = snapCorner(emptyPlan(), toPlan(view, ...toScreen(view, [5, 5])));
      expect([to[0] - from[0], to[1] - from[1]]).toEqual([4, 3]);
    }
  });

  it('keeps the point under the finger still while zooming', () => {
    const view = { scale: 50, offsetX: 0, offsetY: 0 };
    expect(toPlan(zoomAt(view, 100, 150, 2), 100, 150)).toEqual(toPlan(view, 100, 150));
  });

  it('snaps a neighbour onto the shared wall, without gap or overlap', () => {
    let plan = addRoom(emptyPlan(), rectangle(0, 0, 4, 3)).plan;
    plan = addRoom(plan, rectangle(6, 0.1, 4, 3)).plan;
    plan = moveRoom(plan, 'room_2', -1.83, 0);
    expect(room(plan, 1).polygon).toEqual(rectangle(4, 0, 4, 3));
    expect(walls(plan).filter((w) => w.rooms.length === 2)).toHaveLength(1);
    expect(snapCorner(plan, [8.2, 2.9])).toEqual([8, 3]);
  });

  it('resizes, duplicates and deletes rooms', () => {
    let plan = resizeRoom(home(), 'room_2', 5, 3);
    expect(room(plan, 1).polygon).toEqual(rectangle(4, 0, 5, 3));
    const copy = duplicateRoom(plan, 'room_2');
    expect(area(room(copy.plan, 2).polygon)).toBe(15);
    expect(findProblems(copy.plan).map((p) => p.kind)).toEqual(['no-way-in']);
    plan = deleteRoom(plan, 'room_2');
    expect(plan.rooms).toHaveLength(1);
    expect(plan.openings.map((o) => o.connects)).toEqual([['outside', 'room_1'], ['outside', 'room_1']]);
  });

  it('makes an L-shaped room by adding and moving corners', () => {
    let plan = addRoom(emptyPlan(), rectangle(0, 0, 4, 4)).plan;
    plan = addCorner(plan, 'room_1', 0); // [2, 0] on the top wall
    plan = addCorner(plan, 'room_1', 1); // [3, 0]
    plan = moveCorner(plan, 'room_1', 2, [2, 2]);
    plan = moveCorner(plan, 'room_1', 3, [4, 2]);
    expect(room(plan, 0).polygon).toEqual([[0, 0], [2, 0], [2, 2], [4, 2], [4, 4], [0, 4]]);
    expect(area(room(plan, 0).polygon)).toBe(12);
    expect(isRectangle(room(plan, 0).polygon)).toBe(false);
  });
});

describe('openings', () => {
  it('lie on a wall and connect two spaces', () => {
    const plan = home();
    expect(plan.openings.map((o) => o.connects)).toEqual([['outside', 'room_1'], ['room_1', 'room_2']]);
    expect(plan.openings.map((o) => o.openSeconds)).toEqual([10, 2]);
    expect(addOpening(plan, 'window', [2, 1.5])).toBeNull();
    const window = addOpening(plan, 'window', [7.5, 0.1])!.plan.openings.at(-1)!;
    expect(distance(window.from, window.to)).toBeCloseTo(1.2);
    expect(window.from[1]).toBe(window.to[1]);
  });

  it('move with their wall when a room moves or changes size', () => {
    let plan = moveRoom(home(), 'room_1', 0, 2);
    expect(plan.openings[0]!.from[0]).toBe(0);
    expect(plan.openings[0]!.from[1]).toBeGreaterThan(2.9);
    plan = resizeRoom(home(), 'room_1', 4, 2);
    for (const opening of plan.openings) expect(Math.max(opening.from[1], opening.to[1])).toBeLessThanOrEqual(2);
    expect(kinds(plan)).toEqual([]);
  });

  it('widen about their middle', () => {
    const [door] = setOpeningWidth(home(), 'door_1', 1.5).openings;
    expect(distance(door!.from, door!.to)).toBeCloseTo(1.5);
    expect((door!.from[1] + door!.to[1]) / 2).toBeCloseTo(1.5, 1);
  });
});

describe('furniture', () => {
  it('keeps its position, size and turn after reopening', () => {
    let { plan, id } = addFurniture(home(), 'bed', [2, 1.5]);
    plan = changeFurniture(plan, id, { degrees: 30, width: 1.4 });
    const again = parsePlan(serialize(plan)).obstacles[0]!;
    expect(again.id).toBe('bed_1');
    expect(boxOf(again.polygon)).toEqual({ x: 2, y: 1.5, width: 1.4, depth: 2, degrees: 30 });
  });
});

describe('mistakes', () => {
  const polygon = (i: number, points: [number, number][]) => (plan: Plan) => ({
    ...plan,
    rooms: plan.rooms.map((r, j) => (j === i ? { ...r, polygon: points } : r)),
  });
  const cases: [ProblemKind, (plan: Plan) => Plan][] = [
    ['empty', () => emptyPlan()],
    ['overlap', polygon(1, rectangle(3, 0, 5, 3))],
    ['overlap', (p) => addRoom(p, rectangle(0, 0, 4, 3)).plan],
    ['crossing', polygon(0, [[0, 0], [4, 3], [4, 0], [0, 3]])],
    ['off-wall', (p) => ({ ...p, openings: [...p.openings, { ...p.openings[0]!, id: 'x', from: [1, 1], to: [2, 1] }] })],
    ['openings-overlap', (p) => ({ ...p, openings: [...p.openings, { ...p.openings[0]!, id: 'x' }] })],
    ['no-way-in', (p) => ({ ...p, openings: [p.openings[0]!] })],
    ['no-way-in', (p) => ({ ...p, openings: p.openings.map((o) => ({ ...o, type: 'window' as const })) })],
    ['furniture-outside', (p) => addFurniture(p, 'box', [4, 1.5]).plan],
    ['size', (p) => ({ ...p, wallHeight: 0.5 })],
    ['size', (p) => setOpeningWidth(p, 'door_1', 0.2)],
    ['size', (p) => changeFurniture(addFurniture(p, 'wardrobe', [2, 1]).plan, 'wardrobe_1', { height: 3 })],
    ['size', (p) => addRoom(p, rectangle(9, 0, 0.5, 0.5)).plan],
  ];
  it.each(cases)('finds %s and says how to fix it', (kind, spoil) => {
    const plan = spoil(home());
    const found = findProblems(plan).find((p) => p.kind === kind)!;
    expect(found, kinds(plan).join()).toBeDefined();
    expect(found.message.length).toBeGreaterThan(20);
    expect(isReady(plan)).toBe(false);
    // An unfinished draft can still be saved and opened again.
    expect(parsePlan(serialize(plan))).toEqual(plan);
  });
  it('finds none in a sound home', () => expect(findProblems(home())).toEqual([]));
});

describe('walls', () => {
  it('has one shared wall in the two-room sample, not two on top of each other', () => {
    const all = walls(sample(two));
    expect(all.filter((w) => w.rooms.length === 2)).toEqual([{ from: [4, 0], to: [4, 3], rooms: ['hall', 'bedroom'] }]);
    expect(all).toHaveLength(7);
  });

  it('splits a long wall where a neighbour ends', () => {
    const shared = walls(sample(five)).filter((w) => w.rooms.length === 2);
    expect(shared.map((w) => w.rooms.join('+')).sort()).toEqual(
      ['hall+bathroom', 'hall+bedroom', 'kitchen+hall', 'living+hall', 'living+kitchen', 'bedroom+bathroom'].sort(),
    );
  });

  it('leaves holes for openings, with wall above doors and around windows', () => {
    const made = pieces(sample(two));
    const at = (x: number, y: number) =>
      made.filter((p) => p.from[0] === x && p.to[0] === x && p.from[1] < y && p.to[1] > y).map((p) => [p.bottom, p.top]);
    expect(at(0, 1.5)).toEqual([[2, 2.5]]);
    expect(at(8, 1.5)).toEqual([[0, 0.9], [2.1, 2.5]]);
    expect(at(0, 0.5)).toEqual([[0, 2.5]]);
  });
});

describe('3D', () => {
  it('builds floors and walls, and fades only what is in the way', () => {
    const house = buildHouse(sample(two), { labels: false });
    expect(house.floors).toHaveLength(2);
    expect(house.centre).toEqual([4, 1.5]);
    fadeWalls(house, { x: 4, y: 3, z: 12 }, house.centre);
    const faded = house.walls.filter((w) => w.material.opacity < 1).map((w) => w.userData);
    expect(faded.length).toBeGreaterThan(0);
    expect(faded.every((w) => w.from[1] === 3 && w.to[1] === 3)).toBe(true);
    fadeWalls(house, { x: 4, y: 20, z: 1.6 }, house.centre);
    expect(house.walls.every((w) => w.material.opacity === 1)).toBe(true);
    highlight(house, 'bedroom');
    expect(house.floors[0]!.material.color.getHex()).not.toBe(house.floors[1]!.material.color.getHex());
  });
});

describe('undo', () => {
  it('steps back and forward, and forgets redo after a new change', () => {
    const history = new History(1);
    expect(history.push(1)).toBe(false);
    history.push(2);
    history.push(3);
    history.undo();
    expect(history.current).toBe(2);
    history.redo();
    expect(history.current).toBe(3);
    history.undo();
    history.push(4);
    expect(history.canRedo).toBe(false);
  });
});
