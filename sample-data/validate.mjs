import { readdirSync, readFileSync, existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import Ajv from 'ajv/dist/2020.js';
import addFormats from 'ajv-formats';

const root = fileURLToPath(new URL('.', import.meta.url));
const read = (path) => JSON.parse(readFileSync(root + path, 'utf8'));

/** Which schema each folder of samples follows. A file holds one record or a list of records. */
export const folders = {
  houses: 'house-plan',
  devices: 'device',
  placements: 'device-placement',
  health: 'health-report',
  events: 'event',
  clips: 'clip',
  positions: 'person-position',
  vibrations: 'vibration-recording',
};

const ajv = addFormats(new Ajv({ allErrors: true, strict: false }));
const validators = Object.fromEntries(
  Object.values(folders).map((name) => [name, ajv.compile(read(`schemas/${name}.schema.json`))]),
);

/** Returns a list of readable problems. An empty list means the data matches its format. */
export function check(schema, data, label) {
  const records = Array.isArray(data) ? data : [data];
  return records.flatMap((record, i) => {
    const validate = validators[schema];
    if (validate(record)) return [];
    const at = Array.isArray(data) ? `${label}[${i}]` : label;
    return validate.errors.map((e) => `${at}${e.instancePath} ${e.message}`);
  });
}

const onSegment = ([px, py], [ax, ay], [bx, by]) =>
  Math.abs((bx - ax) * (py - ay) - (by - ay) * (px - ax)) < 1e-6 &&
  px >= Math.min(ax, bx) - 1e-6 && px <= Math.max(ax, bx) + 1e-6 &&
  py >= Math.min(ay, by) - 1e-6 && py <= Math.max(ay, by) + 1e-6;

const edges = (polygon) => polygon.map((p, i) => [p, polygon[(i + 1) % polygon.length]]);

const inside = (point, polygon) =>
  edges(polygon).some(([a, b]) => onSegment(point, a, b)) ||
  edges(polygon).filter(([[ax, ay], [bx, by]]) =>
    (ay > point[1]) !== (by > point[1]) && point[0] < ax + ((point[1] - ay) / (by - ay)) * (bx - ax),
  ).length % 2 === 1;

/** Problems a schema can't see: IDs that point nowhere and shapes that don't fit the house. */
export function checkReferences({ houses, devices, placements, health, events, clips, positions }) {
  const problems = [];
  const byDevice = new Map(devices.map((d) => [d.deviceId, d]));
  if (byDevice.size !== devices.length) problems.push('devices: duplicate deviceId');
  const houseOf = new Map(houses.map((h) => [h.householdId, h]));

  for (const house of houses) {
    const rooms = new Map(house.rooms.map((r) => [r.id, r]));
    for (const opening of house.openings) {
      for (const side of opening.connects.filter((s) => s !== 'outside')) {
        const room = rooms.get(side);
        const onWall = room && edges(room.polygon).some(([a, b]) => onSegment(opening.from, a, b) && onSegment(opening.to, a, b));
        if (!onWall) problems.push(`${house.householdId}: ${opening.id} is not on a wall of "${side}"`);
      }
    }
  }

  const needsDevice = [...placements, ...health, ...events, ...clips, ...positions];
  for (const record of needsDevice) {
    if (!byDevice.has(record.deviceId)) problems.push(`unknown deviceId "${record.deviceId}"`);
  }
  for (const p of placements) {
    const house = houseOf.get(byDevice.get(p.deviceId)?.householdId);
    if (!house) continue;
    if (!house.rooms.some((r) => inside(p.position, r.polygon))) problems.push(`${p.deviceId}: placed outside every room`);
    if (p.openingId && !house.openings.some((o) => o.id === p.openingId)) {
      problems.push(`${p.deviceId}: unknown openingId "${p.openingId}"`);
    }
  }
  for (const p of positions) {
    const room = houseOf.get(byDevice.get(p.deviceId)?.householdId)?.rooms.find((r) => r.id === p.roomId);
    if (!room) problems.push(`${p.trackId}: unknown roomId "${p.roomId}"`);
    else if (p.position && !inside(p.position, room.polygon)) problems.push(`${p.trackId}: position is not in "${p.roomId}"`);
  }
  const clipIds = new Set(clips.map((c) => c.clipId));
  for (const e of events) {
    if (e.clipId && !clipIds.has(e.clipId)) problems.push(`${e.eventId}: unknown clipId "${e.clipId}"`);
  }
  return problems;
}

export function validateAll() {
  const problems = [];
  const all = {};
  for (const [folder, schema] of Object.entries(folders)) {
    all[folder] = [];
    const files = readdirSync(root + folder).filter((f) => f.endsWith('.json'));
    if (files.length === 0) problems.push(`${folder}: no samples`);
    for (const file of files) {
      const data = read(`${folder}/${file}`);
      problems.push(...check(schema, data, `${folder}/${file}`));
      all[folder].push(...[data].flat());
    }
  }
  if (problems.length === 0) problems.push(...checkReferences(all));
  if (!existsSync(`${root}videos/no-person.mp4`)) problems.push('videos/no-person.mp4 is missing');
  return { problems, all };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const { problems } = validateAll();
  if (!existsSync(`${root}videos/person.mp4`)) console.warn('Warning: videos/person.mp4 has not been filmed yet.');
  if (problems.length) {
    console.error(problems.join('\n'));
    process.exit(1);
  }
  console.log('All samples are valid.');
}
