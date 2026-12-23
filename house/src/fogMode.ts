/** The fog of war screen: the 3D house with its blind spots, and the same facts as a list. */
import devices from '../../sample-data/devices/devices.json';
import replayReports from '../../sample-data/health/replay.json';
import replayHouse from '../../sample-data/houses/five-room.json';
import replayPlacements from '../../sample-data/placements/five-room-good.json';
import { cellAt } from './coverage';
import {
  describeSquare, fogOf, remember, stoppedReason, summarise, views, type Memory, type PhoneStatus, type Views,
} from './fog';
import type { Point } from './geometry';
import { parsePlacements, type Placement } from './placement';
import { parsePlan, type Plan } from './plan';
import { memoryAt, phonesAt, replayStart, type Report } from './replay';
import { shadeOf } from './scene';
import type { Suggestion } from './suggest';
import SuggestWorker from './suggest.worker?worker&inline';
import { suggestMove } from './suggest';
import type { View3d } from './view3d';

const SPEEDS = [30, 60, 120];
const OFF_KEY = 'netprotect.off';

export type FogDeps = {
  plan(): Plan;
  placements(): Placement[];
  memory(): Memory;
  /** The household's phones as last reported. Null until the app has said. Undefined in a browser. */
  phones(): PhoneStatus[] | null | undefined;
  offline(): boolean;
  saveMemory(): void;
  move(placement: Placement): void;
  view(): View3d | null;
  panel: HTMLElement;
};

type Replay = { plan: Plan; placements: Placement[]; reports: Report[]; names: Record<string, string>; views: Views; at: number; speed: number; playing: boolean };

export class FogMode {
  active = false;
  private replay: Replay | null = null;
  private selected: Point | null = null;
  private suggestion: Suggestion | null = null;
  private searching: Worker | null = null;
  private note = '';
  private drawn = '';
  private shown = '';
  private cached: { key: string; views: Views } | null = null;
  private timer = 0;
  /** Browser only: phones switched off by hand, with the moment they stopped. */
  private off: Record<string, number>;

  constructor(private readonly deps: FogDeps) {
    // The app's web view has no storage of its own, and has no pretend phones either.
    this.off = deps.phones() === undefined ? (JSON.parse(localStorage.getItem(OFF_KEY) ?? '{}') as Record<string, number>) : {};
  }

  private viewsFor(plan: Plan, placements: Placement[]): Views {
    const key = JSON.stringify([plan, placements]);
    if (this.cached?.key !== key) this.cached = { key, views: views(plan, placements) };
    return this.cached.views;
  }

  /** The phones as they are now. In a browser every placed camera is a pretend one. */
  private phones(now: number): PhoneStatus[] | null {
    const real = this.deps.phones();
    if (real !== undefined) return real;
    return this.deps.placements().map((p) => {
      const stopped = this.off[p.deviceId];
      return {
        id: p.deviceId,
        name: `Camera ${p.deviceId.split('_').pop()}`,
        status: stopped ? 'offline' : 'online',
        lastSeenAt: stopped ?? Math.floor(now / 10_000) * 10_000,
        health: { recording: true, healthState: 'normal', stoppedForHeat: false },
      };
    });
  }

  /** Keeps the history up to date, whether or not the fog is on screen. */
  record(now = Date.now()) {
    const phones = this.phones(now);
    if (phones && remember(this.deps.memory(), this.viewsFor(this.deps.plan(), this.deps.placements()), phones, now)) {
      this.deps.saveMemory();
    }
  }

  start() {
    this.active = true;
    this.selected = null;
    this.note = '';
    this.shown = this.drawn = '';
    let last = performance.now();
    this.timer = window.setInterval(() => {
      const replay = this.replay;
      const passed = performance.now() - last;
      last = performance.now();
      if (replay?.playing) {
        const end = Date.parse(replay.reports.at(-1)!.at);
        replay.at = Math.min(end, replay.at + passed * replay.speed);
        if (replay.at === end) replay.playing = false;
      }
      this.update();
    }, 500);
    this.deps.view()?.onTap((_, point) => {
      this.selected = point;
      this.update();
    });
    this.update();
  }

  stop() {
    this.active = false;
    clearInterval(this.timer);
    this.replay = null;
    this.cancelSuggestion();
  }

  private cancelSuggestion() {
    this.searching?.terminate();
    this.searching = null;
    this.suggestion = null;
    this.note = '';
  }

  private startReplay() {
    this.cancelSuggestion();
    const plan = parsePlan(JSON.stringify(replayHouse));
    const placements = parsePlacements(JSON.stringify(replayPlacements.filter((p) => p.openingId === null)));
    const reports = replayReports as Report[];
    const names = Object.fromEntries(
      placements.map((p) => [p.deviceId, devices.find((d) => d.deviceId === p.deviceId)!.name]),
    );
    this.replay = { plan, placements, reports, names, views: views(plan, placements), at: replayStart(reports), speed: 60, playing: true };
    this.selected = null;
    this.drawn = this.shown = '';
    this.update();
  }

  private suggest() {
    const now = Date.now();
    const phones = this.phones(now) ?? [];
    const working = this.deps.placements().filter(
      (p) => p.openingId === null && stoppedReason(phones.find((x) => x.id === p.deviceId), now) === null,
    );
    this.cancelSuggestion();
    if (!working.length) {
      this.note = 'No camera is working, so there is nothing to move.';
      return this.update();
    }
    const found = (suggestion: Suggestion | null) => {
      this.searching = null;
      this.suggestion = suggestion;
      this.note = suggestion ? '' : 'No single move would show at least 5% more of the floor.';
      this.update();
    };
    this.note = 'Looking for a better place…';
    const plan = this.deps.plan();
    try {
      this.searching = new SuggestWorker();
      this.searching.onmessage = ({ data }) => found(data as Suggestion | null);
      this.searching.onerror = () => found(suggestMove(plan, working));
      this.searching.postMessage({ plan, working });
    } catch {
      found(suggestMove(plan, working));
    }
    this.update();
  }

  /** Draws the house and the list from the same squares. */
  update() {
    if (!this.active) return;
    const replay = this.replay;
    const now = replay ? replay.at : Date.now();
    if (!replay) this.record(now);
    const plan = replay?.plan ?? this.deps.plan();
    const preview = this.suggestion?.placement;
    const placements = (replay?.placements ?? this.deps.placements()).map((p) => (p.deviceId === preview?.deviceId ? preview : p));
    const phones = replay ? phonesAt(replay.reports, replay.names, now) : this.phones(now);
    const seen = replay ? replay.views : this.viewsFor(plan, placements);
    const memory = replay ? memoryAt(seen, replay.reports, replay.names, now) : this.deps.memory();
    const fog = fogOf(seen, phones ?? [], memory, now);

    const view = this.deps.view();
    if (view) {
      const scene = JSON.stringify([plan, placements]);
      if (scene !== this.drawn) {
        view.show(plan, placements, null, this.drawn !== '');
        this.drawn = scene;
        this.shown = '';
      }
      const shades = fog.map(shadeOf);
      // Redraw only for a change that can be noticed.
      const signature = shades.map((s) => `${s.dark.toFixed(2)}${s.stripes}`).join();
      if (signature !== this.shown) {
        view.setFog(seen.cells, shades);
        this.shown = signature;
      }
    }

    const name = (id: string) => phones?.find((p) => p.id === id)?.name ?? 'A removed phone';
    const lines: [className: string, text: string][] = [];
    if (replay) {
      const minute = Math.floor((now - replayStart(replay.reports)) / 60_000);
      lines.push(['banner', `SIMULATION: sample house and made-up reports, not your home. Minute ${minute} of 20.`]);
    } else if (this.deps.offline()) {
      lines.push(['banner', 'Status may be old: this phone is offline.']);
    }
    if (!phones) lines.push(['banner', "Waiting for the phones' status…"]);
    if (preview && this.suggestion) {
      const room = plan.rooms.find((r) => r.id === seen.cells[cellAt(seen.cells, preview.position)]?.room)?.name ?? 'the house';
      lines.push(['banner', `Preview: move ${name(preview.deviceId)} to the marked spot in ${room}, facing ${preview.yaw}°. Floor seen would go from ${this.suggestion.before}% to ${this.suggestion.after}%.`]);
    }
    if (this.note) lines.push(['note', this.note]);
    const index = this.selected ? cellAt(seen.cells, this.selected) : -1;
    if (index >= 0) for (const text of describeSquare(plan, seen, fog, index, phones ?? [], now)) lines.push(['square', text]);
    for (const room of summarise(plan, seen, fog, now)) lines.push(['room', room.text]);
    for (const p of seen.cameras) {
      const reason = stoppedReason(phones?.find((x) => x.id === p.placement.deviceId), now);
      lines.push(['phone', `${name(p.placement.deviceId)}: ${reason ? `stopped, ${reason}` : 'working'}`]);
    }
    if (!seen.cameras.length) lines.push(['phone', 'No camera is placed yet. Place one under Cameras.']);
    lines.push(['key', 'Clear: seen now. Darker: longer since it was seen. Striped: no camera has covered it. Seen does not mean safe. Doors count as closed.']);
    this.render(lines);
  }

  private render(lines: [string, string][]) {
    const { panel } = this.deps;
    const replay = this.replay;
    const signature = JSON.stringify([lines, replay?.playing, replay?.speed, !!this.suggestion, this.off]);
    if (panel.dataset.shows === signature) return;
    panel.dataset.shows = signature;

    const button = (text: string, act: () => void) => {
      const b = document.createElement('button');
      b.textContent = text;
      b.onclick = act;
      return b;
    };
    const row = (...items: HTMLElement[]) => {
      const div = document.createElement('div');
      div.className = 'row';
      div.append(...items);
      return div;
    };

    const controls: HTMLElement[] = [];
    if (replay) {
      controls.push(
        button(replay.playing ? 'Pause' : 'Play', () => {
          if (!replay.playing && replay.at >= Date.parse(replay.reports.at(-1)!.at)) replay.at = replayStart(replay.reports);
          replay.playing = !replay.playing;
          this.update();
        }),
        button(`Speed ${replay.speed}×`, () => {
          replay.speed = SPEEDS[(SPEEDS.indexOf(replay.speed) + 1) % SPEEDS.length]!;
          this.update();
        }),
        button('Restart', () => {
          replay.at = replayStart(replay.reports);
          this.update();
        }),
        button('Leave replay', () => {
          this.replay = null;
          this.selected = null;
          this.drawn = '';
          this.update();
        }),
      );
    } else if (this.suggestion) {
      controls.push(
        button('Save this move', () => {
          const move = this.suggestion!.placement;
          this.cancelSuggestion();
          this.deps.move(move);
          this.note = 'Saved. Now move the real phone to match.';
          this.update();
        }),
        button('Cancel', () => {
          this.cancelSuggestion();
          this.update();
        }),
      );
    } else {
      controls.push(button('Suggest a phone move', () => this.suggest()), button('Sample replay', () => this.startReplay()));
      if (this.deps.phones() === undefined) {
        for (const p of this.deps.placements()) {
          const id = p.deviceId;
          controls.push(button(`${this.off[id] ? 'Turn on' : 'Turn off'} camera ${id.split('_').pop()}`, () => {
            if (this.off[id]) delete this.off[id];
            else {
              this.record();
              this.off[id] = Date.now();
            }
            localStorage.setItem(OFF_KEY, JSON.stringify(this.off));
            this.update();
          }));
        }
      }
    }

    panel.replaceChildren(
      ...lines.filter(([kind]) => kind === 'banner').map(([kind, text]) => Object.assign(document.createElement('div'), { className: kind, textContent: text })),
      row(...controls),
      ...lines.filter(([kind]) => kind !== 'banner').map(([kind, text]) => Object.assign(document.createElement('div'), { className: kind, textContent: text })),
    );
  }
}
