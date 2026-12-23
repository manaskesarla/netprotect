/** The camera mode of the drawing area: the coverage map, and placing and aiming phones. */
import { CELL, cellAt, explain, type Coverage } from './coverage';
import { CoverageRunner } from './coverageRunner';
import { distance, interiorPoint, snap, toScreen, type Point, type View } from './geometry';
import { bearing, fromBottomEdge, fromSideEdge, inHouse, intoRoom, radians, type Camera, type Placement } from './placement';
import type { Plan } from './plan';

export type CameraState = {
  plan(): Plan;
  placements(): Placement[];
  cameras(): Camera[];
  commit(placements: Placement[]): void;
  /** Something shown under the map changed. */
  changed(): void;
  redraw(): void;
  say(message: string): void;
};

export type Mark = 'side' | 'bottom' | null;

export class CameraLayer {
  selected: string | null = null;
  /** Show only the selected camera's view. */
  only = false;
  doorsOpen = true;
  marking: Mark = null;
  coverage: Coverage | null = null;
  tapped: number | null = null;
  private dragged: Placement | null = null;
  private readonly runner: CoverageRunner;

  constructor(private readonly state: CameraState) {
    this.runner = new CoverageRunner((coverage) => {
      this.coverage = coverage;
      state.redraw();
      state.changed();
    });
  }

  /** The placements to show, with the one being dragged where the finger is. */
  placements(): Placement[] {
    const known = new Set(this.state.cameras().map((c) => c.id));
    return this.state
      .placements()
      .filter((p) => known.has(p.deviceId))
      .map((p) => (p.deviceId === this.dragged?.deviceId ? this.dragged : p));
  }

  name = (id: string) => this.state.cameras().find((c) => c.id === id)?.name ?? 'Removed phone';

  refresh() {
    const plan = this.state.plan();
    const shown = this.placements().filter((p) => inHouse(plan, p.position) && (!this.only || p.deviceId === this.selected));
    this.runner.ask({ plan, placements: shown, doorsOpen: this.doorsOpen });
  }

  private save(placement: Placement) {
    this.state.commit(this.state.placements().map((p) => (p.deviceId === placement.deviceId ? placement : p)));
  }

  private tip(p: Placement, view: View): Point {
    const length = 60 / view.scale;
    return [p.position[0] + Math.cos(radians(p.yaw)) * length, p.position[1] + Math.sin(radians(p.yaw)) * length];
  }

  /**
   * A press on the map. Returns what a drag from here does, or null to let the map move.
   * `release` is called when the finger lifts, with whether it moved.
   */
  press(p: Point, view: View, reach: number): { move(to: Point): void; release(moved: boolean, at: Point): void } | null {
    const all = this.placements();
    const chosen = all.find((c) => c.deviceId === this.selected);
    if (this.marking) return null;
    const aiming = chosen && distance(this.tip(chosen, view), p) <= reach;
    const moving = aiming ? chosen : all.find((c) => distance(c.position, p) <= reach);
    if (!moving) return null;
    if (this.selected !== moving.deviceId) {
      this.selected = moving.deviceId;
      this.state.changed();
      if (this.only) this.refresh();
    }
    return {
      move: (to) => {
        this.dragged = aiming
          ? { ...moving, yaw: (Math.round(bearing(moving.position, to) / 5) * 5) % 360 }
          : { ...moving, position: intoRoom(this.state.plan(), [snap(to[0]), snap(to[1])]) };
        this.refresh();
        this.state.redraw();
      },
      release: (moved) => {
        const result = this.dragged;
        this.dragged = null;
        if (moved && result) this.save(result);
        this.state.redraw();
      },
    };
  }

  /** A tap that wasn't on a phone. */
  tap(p: Point) {
    const chosen = this.placements().find((c) => c.deviceId === this.selected);
    if (this.marking && chosen) {
      const result = this.marking === 'side' ? fromSideEdge(chosen, p) : fromBottomEdge(chosen, p);
      this.marking = null;
      this.state.say(`View set to ${result.horizontalFov}° across and ${result.verticalFov}° up and down.`);
      this.save(result);
      return;
    }
    const index = this.coverage ? cellAt(this.coverage.cells, p) : -1;
    this.tapped = index >= 0 ? index : null;
    this.state.changed();
    this.state.redraw();
  }

  why(): string[] {
    return this.coverage && this.tapped !== null && this.coverage.cells[this.tapped]
      ? explain(this.coverage, this.tapped, this.name)
      : [];
  }

  draw(c: CanvasRenderingContext2D, view: View, text: (value: string, at: Point, colour: string, size?: number) => void) {
    const coverage = this.coverage;
    const side = CELL * view.scale;
    coverage?.cells.forEach((cell, i) => {
      const [x, y] = toScreen(view, [cell.centre[0] - CELL / 2, cell.centre[1] - CELL / 2]);
      const count = coverage.seenBy[i]!;
      if (cell.blocked) return;
      c.fillStyle = count === 0 ? 'rgba(255,90,90,0.16)' : count === 1 ? 'rgba(80,200,120,0.38)' : 'rgba(61,139,253,0.45)';
      c.fillRect(x, y, side - 0.5, side - 0.5);
      // Patterns as well as colour: nothing for one camera, a cross for more, a dot for none.
      c.strokeStyle = c.fillStyle = 'rgba(255,255,255,0.55)';
      c.lineWidth = 1;
      c.beginPath();
      if (count === 0) c.fillRect(x + side / 2 - 1, y + side / 2 - 1, 2, 2);
      else {
        c.moveTo(x, y + side);
        c.lineTo(x + side, y);
        if (count > 1) {
          c.moveTo(x, y);
          c.lineTo(x + side, y + side);
        }
        c.stroke();
      }
    });
    if (coverage && this.tapped !== null && coverage.cells[this.tapped]) {
      const [x, y] = toScreen(view, coverage.cells[this.tapped]!.centre);
      c.strokeStyle = '#ffd166';
      c.lineWidth = 3;
      c.strokeRect(x - side / 2, y - side / 2, side, side);
    }
    for (const room of this.state.plan().rooms) {
      const at = interiorPoint(room.polygon);
      const percent = coverage?.rooms.find((r) => r.id === room.id)?.percent;
      text(room.name, at, '#fff', 14);
      if (percent !== undefined && percent !== null) text(`${percent}% seen`, [at[0], at[1] + 18 / view.scale], '#fff', 12);
    }
    for (const p of this.placements()) {
      const picked = p.deviceId === this.selected;
      const [x, y] = toScreen(view, p.position);
      // The field of view, drawn as far as the camera reaches.
      const reach = (picked ? p.rangeMetres : Math.min(p.rangeMetres, 1.2)) * view.scale;
      c.beginPath();
      c.moveTo(x, y);
      c.arc(x, y, reach, radians(p.yaw - p.horizontalFov / 2), radians(p.yaw + p.horizontalFov / 2));
      c.closePath();
      c.strokeStyle = picked ? '#ffd166' : 'rgba(255,255,255,0.7)';
      c.lineWidth = 1.5;
      c.setLineDash([5, 4]);
      c.stroke();
      c.setLineDash([]);
      const dot = (at: Point, radius: number, colour: string) => {
        c.beginPath();
        c.arc(...toScreen(view, at), radius, 0, Math.PI * 2);
        c.fillStyle = colour;
        c.fill();
      };
      c.beginPath();
      c.moveTo(x, y);
      c.lineTo(...toScreen(view, this.tip(p, view)));
      c.stroke();
      dot(p.position, 9, picked ? '#ffd166' : '#fff');
      if (picked) dot(this.tip(p, view), 7, '#ffd166');
      text(this.name(p.deviceId), [p.position[0], p.position[1] + 20 / view.scale], '#ffd166', 12);
    }
  }
}
