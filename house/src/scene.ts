/** Builds the 3D house without a renderer, so it can be tested without a screen. */
import {
  BoxGeometry, CanvasTexture, Color, ConeGeometry, MeshBasicMaterial, PlaneGeometry, DirectionalLight, DoubleSide, ExtrudeGeometry, HemisphereLight, Mesh,
  MeshStandardMaterial, Scene, Shape, ShapeGeometry, Sprite, SpriteMaterial, Vector2,
} from 'three';
import { CELL, type Coverage } from './coverage';
import { kindOf } from './edit';
import { radians, type Placement } from './placement';
import { bounds, interiorPoint, type Point } from './geometry';
import type { Plan } from './plan';
import { pieces, WALL_THICKNESS, type Piece } from './walls';

const WALL = 0xd8dee9;
const FLOOR = 0x2b3d57;
const FLOOR_CHOSEN = 0x3d8bfd;
const FURNITURE_COLOUR: Record<string, number> = { wardrobe: 0x8c6a4f, bed: 0x7f93c9, sofa: 0x6f9c7a, table: 0xb08d57, box: 0x8a8f99 };

export type House = {
  scene: Scene;
  floors: Mesh<ShapeGeometry, MeshStandardMaterial>[];
  walls: Mesh<BoxGeometry, MeshStandardMaterial>[];
  centre: Point;
  size: number;
};

/** Plan x and y become 3D x and z. Height is 3D y. */
const shape = (polygon: Point[]) => new Shape(polygon.map(([x, y]) => new Vector2(x, y)));

function wallMesh(piece: Piece) {
  const [dx, dy] = [piece.to[0] - piece.from[0], piece.to[1] - piece.from[1]];
  const length = Math.hypot(dx, dy);
  const mesh = new Mesh(
    // A little longer than the wall, so that corners close.
    new BoxGeometry(length + WALL_THICKNESS, piece.top - piece.bottom, WALL_THICKNESS),
    new MeshStandardMaterial({ color: WALL, transparent: true }),
  );
  mesh.position.set((piece.from[0] + piece.to[0]) / 2, (piece.bottom + piece.top) / 2, (piece.from[1] + piece.to[1]) / 2);
  mesh.rotation.y = -Math.atan2(dy, dx);
  mesh.userData = piece;
  return mesh;
}

function label(name: string) {
  const canvas = document.createElement('canvas');
  canvas.width = 256;
  canvas.height = 64;
  const c = canvas.getContext('2d')!;
  c.font = 'bold 34px sans-serif';
  c.textAlign = 'center';
  c.textBaseline = 'middle';
  c.lineWidth = 6;
  c.strokeStyle = '#10151c';
  c.strokeText(name, 128, 32, 248);
  c.fillStyle = '#fff';
  c.fillText(name, 128, 32, 248);
  const sprite = new Sprite(new SpriteMaterial({ map: new CanvasTexture(canvas), depthTest: false }));
  sprite.scale.set(1.6, 0.4, 1);
  return sprite;
}

export function buildHouse(plan: Plan, { labels = true } = {}): House {
  const scene = new Scene();
  scene.background = new Color(0x10151c);
  const sun = new DirectionalLight(0xffffff, 1.6);
  sun.position.set(3, 8, 2);
  scene.add(sun, new HemisphereLight(0xffffff, 0x223044, 1.1));

  const floors = plan.rooms.map((room) => {
    const mesh = new Mesh(new ShapeGeometry(shape(room.polygon)), new MeshStandardMaterial({ color: FLOOR, side: DoubleSide }));
    mesh.rotation.x = Math.PI / 2;
    mesh.userData = { roomId: room.id };
    scene.add(mesh);
    if (labels) {
      const name = label(room.name);
      const [x, y] = interiorPoint(room.polygon);
      name.position.set(x, 0.25, y);
      scene.add(name);
    }
    return mesh;
  });

  const walls = pieces(plan).map(wallMesh);
  if (walls.length) scene.add(...walls);

  for (const item of plan.obstacles) {
    const mesh = new Mesh(
      new ExtrudeGeometry(shape(item.polygon), { depth: item.height, bevelEnabled: false }),
      new MeshStandardMaterial({ color: FURNITURE_COLOUR[kindOf(item)] }),
    );
    // Extruding runs downwards after the turn, so the item is lifted to stand on the floor.
    mesh.rotation.x = Math.PI / 2;
    mesh.position.y = item.height;
    mesh.userData = { obstacleId: item.id };
    scene.add(mesh);
  }

  const points = plan.rooms.flatMap((r) => r.polygon);
  const { minX, minY, maxX, maxY } = points.length ? bounds(points) : { minX: 0, minY: 0, maxX: 4, maxY: 4 };
  return { scene, floors, walls, centre: [(minX + maxX) / 2, (minY + maxY) / 2], size: Math.max(maxX - minX, maxY - minY, 3) };
}

/** The squares each camera sees, and the phones pointing the way they were aimed. */
export function addCoverage(house: House, coverage: Coverage | null, placements: Placement[]) {
  coverage?.cells.forEach((cell, i) => {
    if (cell.blocked || !coverage.seenBy[i]) return;
    const tile = new Mesh(
      new PlaneGeometry(CELL * 0.9, CELL * 0.9),
      new MeshBasicMaterial({ color: coverage.seenBy[i] > 1 ? 0x3d8bfd : 0x50c878, side: DoubleSide }),
    );
    tile.rotation.x = Math.PI / 2;
    tile.position.set(cell.centre[0], 0.01, cell.centre[1]);
    tile.userData = { covered: true };
    house.scene.add(tile);
  });
  for (const p of placements) {
    const phone = new Mesh(new ConeGeometry(0.12, 0.35, 12), new MeshStandardMaterial({ color: 0xffd166 }));
    phone.position.set(p.position[0], p.height, p.position[1]);
    // A cone points up: tip it over to the camera's yaw and pitch.
    const [yaw, pitch] = [radians(p.yaw), radians(p.pitch)];
    phone.lookAt(
      p.position[0] + Math.cos(yaw) * Math.cos(pitch),
      p.height + Math.sin(pitch),
      p.position[1] + Math.sin(yaw) * Math.cos(pitch),
    );
    phone.rotateX(Math.PI / 2);
    phone.userData = { deviceId: p.deviceId };
    house.scene.add(phone);
  }
}

export function highlight(house: House, roomId: string | null) {
  for (const floor of house.floors) floor.material.color.set(floor.userData.roomId === roomId ? FLOOR_CHOSEN : FLOOR);
}

/**
 * Fades the walls that stand between the camera and what is being looked at. From nearly
 * straight above nothing is in the way.
 */
export function fadeWalls(house: House, camera: { x: number; y: number; z: number }, focus: Point) {
  const fromAbove = camera.y > 2.5 * Math.hypot(camera.x - focus[0], camera.z - focus[1]);
  for (const wall of house.walls) {
    const { from, to } = wall.userData as Piece;
    const side = (x: number, y: number) => (to[0] - from[0]) * (y - from[1]) - (to[1] - from[1]) * (x - from[0]);
    const inTheWay = !fromAbove && side(camera.x, camera.z) * side(...focus) < -1e-9;
    wall.material.opacity = inTheWay ? 0.18 : 1;
    wall.material.depthWrite = !inTheWay;
  }
}

/** Frees the graphics memory of a house that is being replaced. */
export function disposeHouse(house: House) {
  house.scene.traverse((object) => {
    const { geometry, material } = object as Partial<Mesh>;
    geometry?.dispose();
    for (const each of [material].flat()) {
      (each as SpriteMaterial | undefined)?.map?.dispose();
      each?.dispose();
    }
  });
}
