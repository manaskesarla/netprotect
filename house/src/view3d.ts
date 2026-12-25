/** The 3D view. It draws a new frame only when something changes, to save battery. */
import {
  BufferGeometry, CapsuleGeometry, ConeGeometry, DoubleSide, Group, Line, LineBasicMaterial, Material, Mesh, MeshBasicMaterial,
  MeshStandardMaterial, PerspectiveCamera, Raycaster, Shape, ShapeGeometry, SphereGeometry, Vector2, Vector3, WebGLRenderer,
} from 'three';
import { OrbitControls } from 'three/addons/controls/OrbitControls.js';
import { centre, type Point } from './geometry';
import type { Cell, Coverage } from './coverage';
import type { Figure } from './people';
import type { Placement } from './placement';
import type { Plan } from './plan';
import { addCoverage, addFog, buildHouse, disposeHouse, fadeWalls, highlight, type House, type Shade } from './scene';

const FADE_MS = 600;

export class View3d {
  private readonly renderer = new WebGLRenderer({ antialias: true });
  private readonly camera = new PerspectiveCamera(50, 1, 0.1, 500);
  private readonly controls: OrbitControls;
  private house: House | null = null;
  private plan: Plan | null = null;
  private chosen: string | null = null;
  private fog: { paint: (shades: Shade[]) => void; shades: Shade[] } | null = null;
  private fading = 0;
  private sensors: { mesh: Mesh; pulseUntil: number }[] = [];
  private pulsing = 0;
  private people: Group | null = null;
  private picked: (id: string) => void = () => {};

  constructor(private readonly holder: HTMLElement, private tapped: (room: string | null, point: Point | null) => void) {
    this.renderer.setPixelRatio(Math.min(devicePixelRatio, 2));
    holder.append(this.renderer.domElement);
    this.controls = new OrbitControls(this.camera, this.renderer.domElement);
    this.controls.maxPolarAngle = Math.PI / 2 - 0.05; // Never below the floor.
    this.controls.addEventListener('change', () => this.draw());

    let from = { x: 0, y: 0 };
    this.renderer.domElement.addEventListener('pointerdown', (e) => (from = { x: e.clientX, y: e.clientY }));
    this.renderer.domElement.addEventListener('pointerup', (e) => {
      if (Math.hypot(e.clientX - from.x, e.clientY - from.y) < 6) this.tap(e.clientX, e.clientY);
    });
  }

  onTap(tapped: (room: string | null, point: Point | null) => void) {
    this.tapped = tapped;
  }

  show(plan: Plan, placements: Placement[] = [], coverage: Coverage | null = null, keepView = false) {
    cancelAnimationFrame(this.fading);
    this.fog = null;
    if (this.house) disposeHouse(this.house);
    else keepView = false;
    this.plan = plan;
    this.sensors = [];
    this.people = null;
    this.chosen = null;
    this.house = buildHouse(plan);
    addCoverage(this.house, coverage, placements);
    this.resize();
    if (!keepView) this.reset();
  }

  /** Draws the fog, changing smoothly unless the phone asks for less motion. */
  setFog(cells: Cell[], shades: Shade[]) {
    if (!this.house) return;
    cancelAnimationFrame(this.fading);
    const before = this.fog?.shades;
    this.fog ??= { paint: addFog(this.house, cells), shades };
    const { paint } = this.fog;
    this.fog.shades = shades;
    const still = !before || before.length !== shades.length || matchMedia('(prefers-reduced-motion: reduce)').matches;
    const start = performance.now();
    const step = () => {
      const t = still ? 1 : Math.min(1, (performance.now() - start) / FADE_MS);
      paint(shades.map((to, i) => {
        const from = before?.[i] ?? to;
        return { dark: from.dark + (to.dark - from.dark) * t, stripes: from.stripes + (to.stripes - from.stripes) * t };
      }));
      this.draw();
      if (t < 1) this.fading = requestAnimationFrame(step);
    };
    step();
  }

  /** A marker on each door or window that has a vibration phone. It pulses after something is felt. */
  setSensors(marks: { at: Point; pulseUntil: number }[]) {
    if (!this.house) return;
    cancelAnimationFrame(this.pulsing);
    for (const { mesh } of this.sensors) this.house.scene.remove(mesh);
    this.sensors = marks.map(({ at, pulseUntil }) => {
      const mesh = new Mesh(new SphereGeometry(0.14, 16, 12), new MeshBasicMaterial({ color: 0xff8c42, depthTest: false }));
      mesh.position.set(at[0], 1.1, at[1]);
      this.house!.scene.add(mesh);
      return { mesh, pulseUntil };
    });
    const still = matchMedia('(prefers-reduced-motion: reduce)').matches;
    const step = () => {
      const now = Date.now();
      for (const { mesh, pulseUntil } of this.sensors) {
        const on = now < pulseUntil;
        // Twice the size, steadily, for a phone set to show less motion.
        mesh.scale.setScalar(!on ? 1 : still ? 2 : 1.6 + 0.8 * Math.sin(now / 130));
      }
      this.draw();
      if (this.sensors.some((s) => now < s.pulseUntil + 100)) this.pulsing = requestAnimationFrame(step);
    };
    step();
  }

  onPick(picked: (id: string) => void) {
    this.picked = picked;
  }

  /** Simple figures with no face, with a short trail. A room is lit when the exact place is unknown. */
  setPeople(figures: Figure[], plan: Plan) {
    if (!this.house) return;
    if (this.people) {
      this.house.scene.remove(this.people);
      this.people.traverse((o) => {
        if (o instanceof Mesh || o instanceof Line) {
          o.geometry.dispose();
          (o.material as Material).dispose();
        }
      });
    }
    this.people = new Group();
    for (const f of figures) {
      // Less sure means fainter.
      const material = () => new MeshStandardMaterial({ color: 0xff7a45, transparent: true, opacity: 0.35 + 0.65 * f.confidence });
      if (!f.position) {
        const room = plan.rooms.find((r) => r.id === f.roomId);
        if (!room) continue;
        const floor = new Mesh(new ShapeGeometry(new Shape(room.polygon.map(([x, y]) => new Vector2(x, y)))),
          new MeshBasicMaterial({ color: 0xff7a45, transparent: true, opacity: 0.35, side: DoubleSide, depthWrite: false }));
        floor.rotation.x = Math.PI / 2;
        floor.position.y = 0.02;
        this.people.add(floor);
        continue;
      }
      const figure = new Group();
      const body = new Mesh(new CapsuleGeometry(0.18, 0.8, 4, 12), material());
      body.position.y = 0.6;
      const head = new Mesh(new SphereGeometry(0.16, 16, 12), material());
      head.position.y = 1.35;
      figure.add(body, head);
      if (f.heading !== null) {
        const nose = new Mesh(new ConeGeometry(0.07, 0.2, 8), material());
        nose.rotation.z = -Math.PI / 2;
        nose.position.set(0.22, 1.35, 0);
        figure.add(nose);
        figure.rotation.y = (-f.heading * Math.PI) / 180;
      }
      figure.position.set(f.position[0], 0, f.position[1]);
      figure.traverse((o) => (o.userData.figureId = f.id));
      const trail = new Line(new BufferGeometry().setFromPoints(f.trail.map(([x, y]) => new Vector3(x, 0.05, y))), new LineBasicMaterial({ color: 0xff7a45 }));
      this.people.add(figure, trail);
    }
    this.house.scene.add(this.people);
    this.draw();
  }

  private tap(x: number, y: number) {
    if (!this.house) return;
    const box = this.renderer.domElement.getBoundingClientRect();
    const at = new Vector2(((x - box.left) / box.width) * 2 - 1, -((y - box.top) / box.height) * 2 + 1);
    const ray = new Raycaster();
    ray.setFromCamera(at, this.camera);
    const person = this.people && ray.intersectObjects(this.people.children, true).find((h) => h.object.userData.figureId);
    if (person) return this.picked(person.object.userData.figureId as string);
    const hit = ray.intersectObjects(this.house.floors)[0];
    this.chosen = (hit?.object.userData.roomId as string) ?? null;
    if (!this.fog) highlight(this.house, this.chosen);
    this.tapped(this.chosen, hit ? [hit.point.x, hit.point.z] : null);
    this.draw();
  }

  reset() {
    this.look(0.9, 1);
  }

  topDown() {
    this.look(1.6, 0.001);
  }

  private look(up: number, back: number) {
    if (!this.house) return;
    const { centre: [x, y], size } = this.house;
    // Far enough for the whole house, also on a narrow phone screen.
    const away = size * Math.max(1, 1.1 / this.camera.aspect);
    this.controls.target.set(x, 0, y);
    this.camera.position.set(x, up * away, y + back * away);
    this.controls.update();
    this.draw();
  }

  resize() {
    const { clientWidth: width, clientHeight: height } = this.holder;
    if (!width || !height) return;
    this.camera.aspect = width / height;
    this.camera.updateProjectionMatrix();
    this.renderer.setSize(width, height);
    this.draw();
  }

  private draw() {
    if (!this.house) return;
    const room = this.plan?.rooms.find((r) => r.id === this.chosen);
    fadeWalls(this.house, this.camera.position, room ? centre(room.polygon) : this.house.centre);
    this.renderer.render(this.house.scene, this.camera);
  }
}
