/** The 2D drawing area: a grid in metres, with mouse and touch. */
import {
  addCorner, addFurniture, addOpening, addRoom, boxOf, kindOf, moveCorner, moveRoom, changeFurniture, rectangle,
  slideOpening, snapCorner, type Furniture,
} from './edit';
import { bounds, distance, edges, inside, interiorPoint, project, snap, tidy, toPlan, toScreen, zoomAt, type Point, type View } from './geometry';
import type { CameraLayer } from './cameraLayer';
import type { Plan } from './plan';

export type Tool = 'select' | 'room' | 'door' | 'window' | 'furniture';
export type Selection = { kind: 'room' | 'opening' | 'furniture'; id: string; corner?: number } | null;

export type Editing = {
  plan(): Plan;
  /** A finished change: recorded for undo and saved. */
  commit(plan: Plan): void;
  selected(selection: Selection): void;
  say(message: string): void;
};

type Drag =
  | { kind: 'pan'; view: View }
  | { kind: 'draw'; from: Point }
  | { kind: 'corner'; base: Plan; room: string; corner: number }
  | { kind: 'room'; base: Plan; id: string }
  | { kind: 'opening'; base: Plan; id: string }
  | { kind: 'furniture'; base: Plan; id: string };

const HANDLE_PX = 16;
const SLOP_PX = 6;

export class Editor {
  view: View = { scale: 60, offsetX: 40, offsetY: 40 };
  tool: Tool = 'select';
  furniture: Furniture = 'wardrobe';
  selection: Selection = null;
  /** Set while the camera map is shown. Rooms can't be changed then. */
  cameras: CameraLayer | null = null;
  /** Set while the weakest path is shown. It draws over the plan, which can't be changed then. */
  overlay: { draw(c: CanvasRenderingContext2D, view: View): void } | null = null;
  private holding: ReturnType<CameraLayer['press']> = null;
  /** Things with mistakes, drawn in red. */
  bad = new Set<string>();

  private readonly context: CanvasRenderingContext2D;
  private readonly pointers = new Map<number, { x: number; y: number }>();
  private drag: Drag | null = null;
  private start = { x: 0, y: 0 };
  private moved = false;
  /** What the plan will be if the finger lifts now. */
  private preview: Plan | null = null;
  private drawing: Point[] | null = null;
  private pinch: { distance: number; x: number; y: number } | null = null;

  constructor(private readonly canvas: HTMLCanvasElement, private readonly editing: Editing) {
    this.context = canvas.getContext('2d')!;
    canvas.addEventListener('pointerdown', (e) => this.down(e));
    canvas.addEventListener('pointermove', (e) => this.move(e));
    canvas.addEventListener('pointerup', (e) => this.up(e));
    canvas.addEventListener('pointercancel', (e) => this.up(e, true));
    canvas.addEventListener('wheel', (e) => {
      e.preventDefault();
      const at = this.local(e);
      this.view = zoomAt(this.view, at.x, at.y, Math.exp(-e.deltaY * 0.0015));
      this.draw();
    }, { passive: false });
  }

  private local(e: { clientX: number; clientY: number }) {
    const box = this.canvas.getBoundingClientRect();
    return { x: e.clientX - box.left, y: e.clientY - box.top };
  }

  private down(e: PointerEvent) {
    this.canvas.setPointerCapture(e.pointerId);
    const at = this.local(e);
    this.pointers.set(e.pointerId, at);
    if (this.pointers.size === 2) {
      // A second finger means pan and zoom, not drawing.
      this.drag = null;
      this.holding?.release(false, [0, 0]);
      this.holding = null;
      this.preview = this.drawing = null;
      this.pinch = this.fingers();
      return;
    }
    if (this.pointers.size > 2) return;
    this.start = at;
    this.moved = false;
    const p = toPlan(this.view, at.x, at.y);
    const plan = this.editing.plan();

    if (this.cameras) {
      this.holding = this.cameras.press(p, this.view, HANDLE_PX / this.view.scale);
      this.drag = { kind: 'pan', view: this.view };
    } else if (this.overlay) {
      this.drag = { kind: 'pan', view: this.view };
    } else if (this.tool === 'room') {
      this.drag = { kind: 'draw', from: snapCorner(plan, p) };
    } else if (this.tool === 'select') {
      this.drag = this.grab(plan, p);
    } else {
      this.drag = { kind: 'pan', view: this.view };
    }
    this.draw();
  }

  /** Finds what is under the finger, smallest things first, and selects it. */
  private grab(plan: Plan, p: Point): Drag {
    const reach = HANDLE_PX / this.view.scale;
    const chosen = this.selection?.kind === 'room' ? plan.rooms.find((r) => r.id === this.selection!.id) : undefined;
    if (chosen) {
      const corner = chosen.polygon.findIndex((c) => distance(c, p) <= reach);
      if (corner >= 0) {
        this.select({ kind: 'room', id: chosen.id, corner });
        return { kind: 'corner', base: plan, room: chosen.id, corner };
      }
      const middle = edges(chosen.polygon).findIndex(([a, b]) => distance([(a[0] + b[0]) / 2, (a[1] + b[1]) / 2], p) <= reach);
      if (middle >= 0) {
        const base = addCorner(plan, chosen.id, middle);
        this.select({ kind: 'room', id: chosen.id, corner: middle + 1 });
        return { kind: 'corner', base, room: chosen.id, corner: middle + 1 };
      }
    }
    const opening = plan.openings.find((o) => project(p, [o.from, o.to]).distance <= reach);
    if (opening) {
      this.select({ kind: 'opening', id: opening.id });
      return { kind: 'opening', base: plan, id: opening.id };
    }
    const item = [...plan.obstacles].reverse().find((o) => inside(p, o.polygon));
    if (item) {
      this.select({ kind: 'furniture', id: item.id });
      return { kind: 'furniture', base: plan, id: item.id };
    }
    const room = [...plan.rooms].reverse().find((r) => inside(p, r.polygon));
    if (room) {
      this.select({ kind: 'room', id: room.id });
      return { kind: 'room', base: plan, id: room.id };
    }
    this.select(null);
    return { kind: 'pan', view: this.view };
  }

  private fingers() {
    const [a, b] = [...this.pointers.values()] as [{ x: number; y: number }, { x: number; y: number }];
    return { distance: Math.hypot(a.x - b.x, a.y - b.y), x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 };
  }

  private move(e: PointerEvent) {
    if (!this.pointers.has(e.pointerId)) return;
    const at = this.local(e);
    this.pointers.set(e.pointerId, at);
    if (this.pinch && this.pointers.size === 2) {
      const now = this.fingers();
      const zoomed = zoomAt(this.view, this.pinch.x, this.pinch.y, now.distance / (this.pinch.distance || 1));
      this.view = { ...zoomed, offsetX: zoomed.offsetX + now.x - this.pinch.x, offsetY: zoomed.offsetY + now.y - this.pinch.y };
      this.pinch = now;
      this.draw();
      return;
    }
    const drag = this.drag;
    if (!drag) return;
    const [dx, dy] = [at.x - this.start.x, at.y - this.start.y];
    if (!this.moved && Math.hypot(dx, dy) < SLOP_PX) return;
    this.moved = true;
    const p = toPlan(this.view, at.x, at.y);
    const metres: Point = [dx / this.view.scale, dy / this.view.scale];

    if (this.holding) {
      this.holding.move(p);
    } else if (drag.kind === 'pan') {
      this.view = { ...drag.view, offsetX: drag.view.offsetX + dx, offsetY: drag.view.offsetY + dy };
    } else if (drag.kind === 'draw') {
      const to = snapCorner(this.editing.plan(), p);
      const [x, y] = [Math.min(drag.from[0], to[0]), Math.min(drag.from[1], to[1])];
      this.drawing = rectangle(x, y, tidy(Math.abs(to[0] - drag.from[0])), tidy(Math.abs(to[1] - drag.from[1])));
    } else if (drag.kind === 'corner') {
      this.preview = moveCorner(drag.base, drag.room, drag.corner, p);
    } else if (drag.kind === 'room') {
      this.preview = moveRoom(drag.base, drag.id, ...metres);
    } else if (drag.kind === 'opening') {
      this.preview = slideOpening(drag.base, drag.id, p);
    } else {
      const item = drag.base.obstacles.find((o) => o.id === drag.id)!;
      const box = boxOf(item.polygon);
      this.preview = changeFurniture(drag.base, drag.id, { x: snap(box.x + metres[0]), y: snap(box.y + metres[1]) });
    }
    this.draw();
  }

  private up(e: PointerEvent, cancelled = false) {
    if (!this.pointers.delete(e.pointerId)) return;
    if (this.pinch) {
      if (this.pointers.size === 0) this.pinch = null;
      return;
    }
    const drag = this.drag;
    this.drag = null;
    const preview = this.preview;
    const drawing = this.drawing;
    this.preview = this.drawing = null;
    if (!drag || cancelled) return this.draw();

    const at = this.local(e);
    const p = toPlan(this.view, at.x, at.y);
    const plan = this.editing.plan();
    if (this.cameras) {
      const holding = this.holding;
      this.holding = null;
      if (holding) holding.release(this.moved, p);
      else if (!this.moved) this.cameras.tap(p);
    } else if (drag.kind === 'draw') {
      const size = drawing && bounds(drawing);
      if (size && size.maxX - size.minX >= 0.2 && size.maxY - size.minY >= 0.2) {
        const added = addRoom(plan, drawing);
        this.tool = 'select';
        this.selection = { kind: 'room', id: added.id };
        this.editing.commit(added.plan);
      } else {
        this.editing.say('Drag from one corner of the room to the other.');
      }
    } else if (preview) {
      this.editing.commit(preview);
    } else if (drag.kind === 'corner' && drag.base !== plan) {
      this.editing.commit(drag.base); // A tapped middle point adds a corner.
    } else if (!this.moved && (this.tool === 'door' || this.tool === 'window')) {
      const added = addOpening(plan, this.tool, p, Math.max(0.3, HANDLE_PX / this.view.scale));
      if (added) {
        this.tool = 'select';
        this.selection = { kind: 'opening', id: added.id };
        this.editing.commit(added.plan);
      } else {
        this.editing.say('Tap on a wall.');
      }
    } else if (!this.moved && this.tool === 'furniture') {
      const added = addFurniture(plan, this.furniture, p);
      this.tool = 'select';
      this.selection = { kind: 'furniture', id: added.id };
      this.editing.commit(added.plan);
    }
    this.draw();
  }

  select(selection: Selection) {
    this.selection = selection;
    this.editing.selected(selection);
  }

  /** Shows the whole house. */
  fit() {
    const points = this.editing.plan().rooms.flatMap((r) => r.polygon);
    const { minX, minY, maxX, maxY } = points.length ? bounds(points) : { minX: 0, minY: 0, maxX: 8, maxY: 6 };
    const { clientWidth: width, clientHeight: height } = this.canvas;
    const scale = Math.min(150, Math.max(10, Math.min((width - 60) / (maxX - minX || 1), (height - 60) / (maxY - minY || 1))));
    this.view = {
      scale,
      offsetX: (width - (maxX - minX) * scale) / 2 - minX * scale,
      offsetY: (height - (maxY - minY) * scale) / 2 - minY * scale,
    };
    this.draw();
  }

  draw() {
    const { canvas, context: c, view } = this;
    const ratio = Math.min(devicePixelRatio, 2);
    const [width, height] = [canvas.clientWidth, canvas.clientHeight];
    if (canvas.width !== Math.round(width * ratio) || canvas.height !== Math.round(height * ratio)) {
      canvas.width = Math.round(width * ratio);
      canvas.height = Math.round(height * ratio);
    }
    c.setTransform(ratio, 0, 0, ratio, 0, 0);
    c.clearRect(0, 0, width, height);
    this.grid(width, height);

    const plan = this.preview ?? this.editing.plan();
    const path = (points: Point[]) => {
      c.beginPath();
      points.forEach((p, i) => (i ? c.lineTo(...toScreen(view, p)) : c.moveTo(...toScreen(view, p))));
      c.closePath();
    };
    const text = (value: string, p: Point, colour: string, size = 13) => {
      const [x, y] = toScreen(view, p);
      c.font = `${size}px sans-serif`;
      c.textAlign = 'center';
      c.textBaseline = 'middle';
      c.lineWidth = 3;
      c.strokeStyle = '#10151c';
      c.strokeText(value, x, y);
      c.fillStyle = colour;
      c.fillText(value, x, y);
    };
    const picked = (id: string) => this.selection?.id === id;
    const lengths = (polygon: Point[]) =>
      edges(polygon).forEach(([a, b]) => text(`${distance(a, b).toFixed(1)} m`, [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2], '#ffd166', 12));

    for (const room of plan.rooms) {
      path(room.polygon);
      if (this.cameras) {
        c.lineWidth = 4;
        c.strokeStyle = '#c9d6e8';
        c.stroke();
        continue;
      }
      c.fillStyle = this.bad.has(room.id) ? 'rgba(255,90,90,0.18)' : picked(room.id) ? 'rgba(61,139,253,0.3)' : 'rgba(61,139,253,0.12)';
      c.fill();
      c.lineWidth = 4;
      c.strokeStyle = this.bad.has(room.id) ? '#ff5a5a' : '#c9d6e8';
      c.stroke();
    }
    for (const item of plan.obstacles) {
      path(item.polygon);
      c.fillStyle = picked(item.id) ? '#8a6fd1' : '#56617a';
      c.fill();
      c.lineWidth = 2;
      c.strokeStyle = this.bad.has(item.id) ? '#ff5a5a' : '#aab4c8';
      c.stroke();
      text(kindOf(item), interiorPoint(item.polygon), '#fff', 11);
    }
    for (const opening of plan.openings) {
      c.beginPath();
      c.moveTo(...toScreen(view, opening.from));
      c.lineTo(...toScreen(view, opening.to));
      c.lineWidth = picked(opening.id) ? 11 : 7;
      const closed = this.cameras && !this.cameras.doorsOpen;
      c.strokeStyle = this.bad.has(opening.id) ? '#ff5a5a' : opening.type === 'door' ? (closed ? '#8a5a12' : '#e9a23b') : '#4fd1c5';
      c.stroke();
    }
    if (this.cameras) return this.cameras.draw(c, view, text);
    if (this.overlay) return this.overlay.draw(c, view);
    for (const room of plan.rooms) {
      const at = interiorPoint(room.polygon);
      text(room.name, at, '#fff', 14);
      if (picked(room.id)) lengths(room.polygon);
      else {
        const { minX, minY, maxX, maxY } = bounds(room.polygon);
        text(`${(maxX - minX).toFixed(1)} × ${(maxY - minY).toFixed(1)} m`, [at[0], at[1] + 18 / view.scale], '#9fb0c8', 11);
      }
    }
    const chosen = plan.rooms.find((r) => picked(r.id));
    if (chosen && this.tool === 'select') {
      const dot = (p: Point, radius: number, colour: string) => {
        c.beginPath();
        c.arc(...toScreen(view, p), radius, 0, Math.PI * 2);
        c.fillStyle = colour;
        c.fill();
      };
      edges(chosen.polygon).forEach(([a, b]) => dot([(a[0] + b[0]) / 2, (a[1] + b[1]) / 2], 4, 'rgba(255,255,255,0.5)'));
      chosen.polygon.forEach((p, i) => dot(p, 8, this.selection?.corner === i ? '#ffd166' : '#fff'));
    }
    if (this.drawing) {
      path(this.drawing);
      c.setLineDash([6, 4]);
      c.lineWidth = 2;
      c.strokeStyle = '#ffd166';
      c.stroke();
      c.setLineDash([]);
      lengths(this.drawing);
    }
  }

  private grid(width: number, height: number) {
    const { context: c, view } = this;
    const step = view.scale >= 120 ? 0.1 : view.scale >= 40 ? 0.5 : 1;
    const every = view.scale >= 30 ? 1 : 5;
    const [left, top] = toPlan(view, 0, 0);
    const [right, bottom] = toPlan(view, width, height);
    for (const [from, to, vertical] of [[left, right, true], [top, bottom, false]] as const) {
      for (let i = Math.ceil(from / step); i * step <= to; i++) {
        const metres = tidy(i * step);
        const at = metres * view.scale + (vertical ? view.offsetX : view.offsetY);
        c.beginPath();
        c.moveTo(vertical ? at : 0, vertical ? 0 : at);
        c.lineTo(vertical ? at : width, vertical ? height : at);
        c.lineWidth = 1;
        c.strokeStyle = Number.isInteger(metres) ? '#2b3646' : '#1a222e';
        c.stroke();
        if (Number.isInteger(metres) && metres % every === 0) {
          c.fillStyle = '#7a8aa3';
          c.font = '10px sans-serif';
          c.textAlign = vertical ? 'center' : 'left';
          c.textBaseline = vertical ? 'top' : 'middle';
          c.fillText(`${metres} m`, vertical ? at : 2, vertical ? 2 : at);
        }
      }
    }
  }
}
