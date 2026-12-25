/** People in the 3D house: live from the cameras, from a saved event, or the sample walk. */
import walk from '../../sample-data/positions/walk.json';
import sampleHouse from '../../sample-data/houses/two-room.json';
import type { Point } from './geometry';
import { figuresAt, FORGET_MS, locate, Tracker, type Box, type Figure, type Observation } from './people';
import type { Placement } from './placement';
import { parsePlan, type Plan } from './plan';
import type { View3d } from './view3d';

/** Positions older than this are not called live. */
const DELAYED_MS = 2_000;

export type Sighting = { deviceId: string; at: number; width: number; height: number; boxes: Box[] };
export type Recording = { deviceId: string; width: number; height: number; samples: [at: number, boxes: Box[]][] };

export type LivingDeps = {
  plan(): Plan;
  placements(): Placement[];
  /** When a camera phone last felt itself being moved. */
  movedAt(deviceId: string): number | null;
  name(deviceId: string): string;
  view(): View3d | null;
  banner: HTMLElement;
  openCamera(deviceId: string): void;
};

export class Living {
  private mode: 'off' | 'live' | 'sample' | 'recording' = 'off';
  private tracker: Tracker | null = null;
  private timer = 0;
  private figures: Figure[] = [];
  /** The smallest gap seen between a camera's clock and this one, which allows for clocks that differ. */
  private offsets = new Map<string, number>();
  private heardAt = 0;
  private lag = 0;
  private sampleFrom = 0;
  private recorded: Observation[] = [];
  private clock = 0;

  constructor(private readonly deps: LivingDeps) {}

  get active() {
    return this.mode !== 'off';
  }

  get live() {
    return this.mode === 'live';
  }

  stop() {
    this.mode = 'off';
    clearInterval(this.timer);
    this.tracker = null;
    this.figures = [];
    this.deps.banner.hidden = true;
    this.deps.view()?.setPeople([], this.deps.plan());
  }

  startLive() {
    this.stop();
    this.mode = 'live';
    this.tracker = new Tracker(this.deps.plan());
    this.heardAt = 0;
    this.offsets.clear();
    this.timer = window.setInterval(() => this.draw(), 250);
    this.draw();
  }

  /** Boxes from a camera, as it sees them now. */
  sighting(s: Sighting, now = Date.now()) {
    if (this.mode !== 'live') return;
    const offset = Math.min(this.offsets.get(s.deviceId) ?? Infinity, now - s.at);
    this.offsets.set(s.deviceId, offset);
    this.lag = now - s.at - offset;
    this.heardAt = now;
    const placement = this.deps.placements().find((p) => p.deviceId === s.deviceId && p.openingId === null);
    if (!placement) return;
    const at = s.at + offset;
    this.tracker!.add(s.boxes.flatMap((box) => locate(this.deps.plan(), placement, box, s, at, this.deps.movedAt(s.deviceId)) ?? []));
    this.draw();
  }

  /** The sample walk through the two-room sample house, repeating. */
  startSample() {
    this.stop();
    this.mode = 'sample';
    const plan = parsePlan(JSON.stringify(sampleHouse));
    this.recorded = walk.map((w) => ({
      at: Date.parse(w.at), deviceId: w.deviceId, roomId: w.roomId, position: w.position as Point | null, confidence: w.confidence,
    }));
    this.sampleFrom = performance.now();
    this.deps.view()?.show(plan);
    const length = this.recorded.at(-1)!.at - this.recorded[0]!.at + FORGET_MS;
    this.timer = window.setInterval(() => {
      this.clock = this.recorded[0]!.at + ((performance.now() - this.sampleFrom) % length);
      this.draw(plan);
    }, 100);
  }

  /** A saved event, placed with the plan and calibration as they are now. */
  startRecording(recording: Recording) {
    this.stop();
    this.mode = 'recording';
    const placement = this.deps.placements().find((p) => p.deviceId === recording.deviceId && p.openingId === null);
    this.recorded = !placement ? [] : recording.samples.flatMap(([at, boxes]) =>
      boxes.flatMap((box) => locate(this.deps.plan(), placement, box, recording, at, this.deps.movedAt(recording.deviceId)) ?? []));
    this.clock = recording.samples[0]?.[0] ?? 0;
    this.draw();
  }

  /** The moment the video beside this is showing. */
  seek(at: number) {
    if (this.mode !== 'recording') return;
    this.clock = at;
    this.draw();
  }

  /** Opens the camera that saw a tapped figure. */
  tap(id: string) {
    const figure = this.figures.find((f) => f.id === id);
    if (figure && this.mode === 'live') this.deps.openCamera(figure.deviceId);
  }

  private draw(plan = this.deps.plan(), now = Date.now()) {
    this.figures = this.mode === 'live' ? [...this.tracker!.at(now)] : figuresAt(plan, this.recorded, this.clock);
    this.deps.view()?.setPeople(this.figures, plan);
    const roomOnly = this.figures.filter((f) => !f.position).map((f) =>
      `Someone in ${plan.rooms.find((r) => r.id === f.roomId)?.name ?? 'a room'}, exact place unknown (${this.deps.name(f.deviceId)}).`);
    const title = this.mode === 'sample' ? 'Replay: a made-up walk in the sample house, not your home.'
      : this.mode === 'recording' ? 'Replay of a saved event.'
        : !this.heardAt ? 'Waiting for the cameras. Nobody is shown until one reports.'
          : now - this.heardAt > DELAYED_MS || this.lag > DELAYED_MS ? 'Delayed: these positions may be old.' : 'Live';
    this.deps.banner.hidden = false;
    this.deps.banner.textContent = [title, ...roomOnly].join(' ');
  }
}
