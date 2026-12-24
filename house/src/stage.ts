/** The 3D picture of the simulation. It shows the moment it is given and decides nothing. */
import {
  BoxGeometry, BufferGeometry, CanvasTexture, CapsuleGeometry, ConeGeometry, DoubleSide, Group, Line, LineBasicMaterial, Mesh,
  MeshBasicMaterial, MeshStandardMaterial, PerspectiveCamera, PlaneGeometry, SphereGeometry, Sprite, SpriteMaterial, Vector3, WebGLRenderer,
} from 'three';
import { OrbitControls } from 'three/addons/controls/OrbitControls.js';
import { cameraCoverage, CELL, floorCells, solids } from './coverage';
import { distance, type Point } from './geometry';
import { radians, type Placement } from './placement';
import type { Plan } from './plan';
import { buildHouse, disposeHouse, fadeWalls, type House } from './scene';
import { moment, type Timeline } from './sim';
import { DOOR_HEIGHT, WINDOW_BOTTOM, WINDOW_TOP } from './walls';

export type ViewName = 'overhead' | 'follow' | 'free';

const SEEN = 0x3d8bfd;
const NOTICING = 0xffd166;

function sign(text: string, colour: string) {
  const canvas = document.createElement('canvas');
  [canvas.width, canvas.height] = [512, 64];
  const c = canvas.getContext('2d')!;
  c.font = 'bold 32px sans-serif';
  c.textAlign = 'center';
  c.textBaseline = 'middle';
  c.lineWidth = 7;
  c.strokeStyle = '#10151c';
  c.strokeText(text, 256, 32, 500);
  c.fillStyle = colour;
  c.fillText(text, 256, 32, 500);
  const sprite = new Sprite(new SpriteMaterial({ map: new CanvasTexture(canvas), depthTest: false }));
  sprite.scale.set(2, 0.25, 1);
  return sprite;
}

export class Stage {
  private readonly renderer = new WebGLRenderer({ antialias: true });
  private readonly camera = new PerspectiveCamera(50, 1, 0.1, 500);
  private readonly controls: OrbitControls;
  private readonly house: House;
  private readonly figure = new Group();
  private readonly trail = new Line(new BufferGeometry(), new LineBasicMaterial({ color: 0xff7a45 }));
  private readonly views = new Map<string, Mesh<BufferGeometry, MeshBasicMaterial>[]>();
  private readonly phones = new Map<string, Mesh<BufferGeometry, MeshStandardMaterial>>();
  private readonly doors = new Map<string, { panel: Mesh; bottom: number; height: number }>();
  private readonly seen = sign('Could be seen here', '#ffd166');
  private readonly likely = sign('More likely than not detected', '#ff7a45');
  private view: ViewName = 'overhead';

  constructor(private readonly holder: HTMLElement, private readonly plan: Plan, placements: Placement[], private line: Timeline) {
    this.renderer.setPixelRatio(Math.min(devicePixelRatio, 2));
    holder.append(this.renderer.domElement);
    this.controls = new OrbitControls(this.camera, this.renderer.domElement);
    this.controls.maxPolarAngle = Math.PI / 2 - 0.05;
    this.controls.addEventListener('change', () => this.paint());
    this.house = buildHouse(plan);

    const body = new Mesh(new CapsuleGeometry(0.18, 0.8, 4, 12), new MeshStandardMaterial({ color: 0xff7a45 }));
    body.position.y = 0.6;
    const head = new Mesh(new SphereGeometry(0.16, 16, 12), new MeshStandardMaterial({ color: 0xff9a6e }));
    head.position.y = 1.35;
    const nose = new Mesh(new ConeGeometry(0.07, 0.2, 8), new MeshStandardMaterial({ color: 0xffffff }));
    nose.rotation.z = -Math.PI / 2; // Points where the figure faces, along +x.
    nose.position.set(0.22, 1.35, 0);
    this.figure.add(body, head, nose);
    this.house.scene.add(this.figure, this.trail, this.seen, this.likely);

    for (const opening of plan.openings) {
      const window = opening.type === 'window';
      const bottom = window ? WINDOW_BOTTOM : 0;
      const height = Math.min(window ? WINDOW_TOP : DOOR_HEIGHT, plan.wallHeight) - bottom;
      const panel = new Mesh(
        new BoxGeometry(distance(opening.from, opening.to), 1, 0.06),
        new MeshStandardMaterial({ color: window ? 0x5ec8e0 : 0xc98a4b, transparent: true, opacity: 0.85 }),
      );
      panel.position.set((opening.from[0] + opening.to[0]) / 2, 0, (opening.from[1] + opening.to[1]) / 2);
      panel.rotation.y = -Math.atan2(opening.to[1] - opening.from[1], opening.to[0] - opening.from[0]);
      this.doors.set(opening.id, { panel, bottom, height });
      this.house.scene.add(panel);
    }
    this.place(placements);
    this.resize();
    this.look('overhead');
  }

  /** Each camera's covered squares and its phone. */
  private place(placements: Placement[]) {
    const cells = floorCells(this.plan);
    const walls = solids(this.plan, false);
    placements.forEach((p, n) => {
      const vibration = p.openingId !== null;
      const phone = new Mesh<BufferGeometry, MeshStandardMaterial>(
        vibration ? new SphereGeometry(0.12, 12, 10) : new ConeGeometry(0.14, 0.4, 12),
        new MeshStandardMaterial({ color: 0xffffff }),
      );
      this.phones.set(p.deviceId, phone);
      this.house.scene.add(phone);
      this.aim(p);
      if (vibration) return;
      const { reasons } = cameraCoverage(this.plan, cells, walls, p);
      const tiles = cells.flatMap((cell, i) => {
        if (cell.blocked || reasons[i] !== 'visible') return [];
        const tile = new Mesh<BufferGeometry, MeshBasicMaterial>(
          new PlaneGeometry(CELL * 0.9, CELL * 0.9),
          new MeshBasicMaterial({ color: SEEN, side: DoubleSide, transparent: true, opacity: 0.3, depthWrite: false }),
        );
        tile.rotation.x = Math.PI / 2;
        tile.position.set(cell.centre[0], 0.01 + n * 0.002, cell.centre[1]);
        this.house.scene.add(tile);
        return [tile];
      });
      this.views.set(p.deviceId, tiles);
    });
  }

  /** Puts a phone where the placement says, pointing the way it was aimed. */
  aim(p: Placement) {
    const phone = this.phones.get(p.deviceId);
    if (!phone) return;
    const height = p.openingId === null ? p.height : 1.1;
    phone.position.set(p.position[0], height, p.position[1]);
    if (p.openingId !== null) return;
    const [yaw, pitch] = [radians(p.yaw), radians(p.pitch)];
    phone.lookAt(p.position[0] + Math.cos(yaw) * Math.cos(pitch), height + Math.sin(pitch), p.position[1] + Math.sin(yaw) * Math.cos(pitch));
    phone.rotateX(Math.PI / 2);
  }

  /** Hides the camera views while a phone is on the move. */
  showViews(on: boolean) {
    for (const tiles of this.views.values()) for (const tile of tiles) tile.visible = on;
    this.paint();
  }

  draw(time: number) {
    const now = moment(this.line, time);
    this.figure.position.set(now.at[0], 0, now.at[1]);
    this.figure.rotation.y = -now.heading;

    const walked: Point[] = this.line.phases.filter((p) => p.start < now.time).flatMap((p) => [p.from, p.end <= now.time ? p.to : now.at]);
    this.trail.geometry.dispose();
    this.trail.geometry = new BufferGeometry().setFromPoints([...walked, now.at].map(([x, y]) => new Vector3(x, 0.05, y)));

    for (const [id, tiles] of this.views) {
      const reacting = now.cameras.includes(id);
      for (const tile of tiles) {
        tile.material.color.set(reacting ? NOTICING : SEEN);
        tile.material.opacity = reacting ? 0.65 : 0.3;
      }
    }
    for (const [id, phone] of this.phones) {
      const reacting = now.cameras.includes(id) || now.sensors.includes(id);
      phone.material.color.set(reacting ? NOTICING : 0xffffff);
      // A vibration phone pulses twice a second while its opening is used.
      phone.scale.setScalar(now.sensors.includes(id) ? 1.4 + 0.4 * Math.sin(now.time * Math.PI * 4) : 1);
    }
    for (const [id, door] of this.doors) {
      // It sinks away as it opens, and comes back if time is moved back.
      const left = Math.max(0.04, 1 - (now.doors[id] ?? 0));
      door.panel.scale.y = door.height * left;
      door.panel.position.y = door.bottom + (door.height * left) / 2;
    }
    const mark = (sprite: Sprite, at: number | null, height: number) => {
      sprite.visible = at !== null && now.time >= at;
      if (at === null) return;
      const [x, y] = moment(this.line, at).at;
      sprite.position.set(x, height, y);
    };
    mark(this.seen, this.line.noticedAt, 1.9);
    mark(this.likely, this.line.likelyAt, 2.4);

    if (this.view === 'follow') {
      const back = 3;
      this.controls.target.set(now.at[0], 0.8, now.at[1]);
      this.camera.position.set(now.at[0] - Math.cos(now.heading) * back, 4, now.at[1] - Math.sin(now.heading) * back);
      this.controls.update();
    }
    this.paint();
  }

  look(view: ViewName) {
    this.view = view;
    this.controls.enabled = view !== 'follow';
    if (view !== 'follow') {
      const { centre: [x, y], size } = this.house;
      const away = size * Math.max(1, 1.1 / this.camera.aspect);
      this.controls.target.set(x, 0, y);
      this.camera.position.set(x, (view === 'overhead' ? 1.6 : 0.9) * away, y + (view === 'overhead' ? 0.001 : away));
      this.controls.update();
    }
    this.paint();
  }

  resize() {
    const { clientWidth: width, clientHeight: height } = this.holder;
    if (!width || !height) return;
    this.camera.aspect = width / height;
    this.camera.updateProjectionMatrix();
    this.renderer.setSize(width, height);
    this.paint();
  }

  private paint() {
    const focus: Point = this.view === 'follow' ? [this.figure.position.x, this.figure.position.z] : this.house.centre;
    fadeWalls(this.house, this.camera.position, focus);
    this.renderer.render(this.house.scene, this.camera);
  }

  dispose() {
    this.controls.dispose();
    disposeHouse(this.house);
    this.renderer.dispose();
    this.renderer.forceContextLoss();
    this.renderer.domElement.remove();
  }
}
