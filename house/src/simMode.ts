/** The simulation screen: playback, live figures, the fix and the comparison. */
import type { Better } from './better';
import { cameraCoverage, combine, floorCells, solids } from './coverage';
import { openingName } from './names';
import { run, type Done, type Job } from './pathJob';
import PathWorker from './path.worker?worker&inline';
import type { Placement } from './placement';
import type { Plan } from './plan';
import { analyse, entriesFor, outsideOpenings, score, type Choices } from './route';
import { ending, moment, timeline, type Timeline } from './sim';
import { Stage, type ViewName } from './stage';

export type SimSetup = {
  plan: Plan;
  /** The phones that count. */
  placements: Placement[];
  choices: Choices;
  name(deviceId: string): string;
  /** Saves an accepted move. */
  use(placement: Placement): void;
  /** The example home: nothing is saved anywhere, and it can be reset. */
  example: boolean;
  /** Null when this is all the page shows. */
  close: (() => void) | null;
};

type Side = { placements: Placement[]; line: Timeline; stage: Stage | null; covered: number };

const LIMIT = 'The score estimates the chance of being noticed. It compares layouts and does not guarantee safety.';
const SPEEDS = [0.5, 1, 2, 4];
const MOVE_MS = 1500;

const element = <K extends keyof HTMLElementTagNameMap>(tag: K, className = '', text = '') =>
  Object.assign(document.createElement(tag), { className, textContent: text });

export class SimMode {
  private setup: SimSetup | null = null;
  private before: Side | null = null;
  private after: Side | null = null;
  private fix: Placement | null = null;
  private time = 0;
  private speed = 1;
  private playing = false;
  private view: ViewName = 'overhead';
  private frame = 0;
  private moving = 0;
  private worker: Worker | null = null;
  private note = '';
  /** 'weakest', or an entry and a room. */
  private picked: 'weakest' | { entry: string; room: string } = 'weakest';
  private live: (() => void) | null = null;

  constructor(private readonly root: HTMLElement) {
    root.addEventListener('keydown', (e) => this.key(e));
  }

  open(setup: SimSetup) {
    this.setup = setup;
    this.picked = 'weakest';
    this.note = '';
    this.root.hidden = false;
    this.load();
  }

  private close() {
    this.clear();
    this.root.hidden = true;
    this.root.replaceChildren();
    this.setup?.close?.();
  }

  private clear() {
    cancelAnimationFrame(this.frame);
    cancelAnimationFrame(this.moving);
    this.worker?.terminate();
    this.worker = null;
    for (const side of [this.before, this.after]) side?.stage?.dispose();
    this.before = this.after = null;
    this.fix = null;
    this.live = null;
    this.playing = false;
    this.time = 0;
  }

  private side(placements: Placement[], choices: Choices): Side | null {
    const { plan } = this.setup!;
    const route = analyse(plan, placements, choices).routes[0];
    if (!route) return null;
    const cells = floorCells(plan);
    const walls = solids(plan, false);
    const cameras = placements.filter((p) => p.openingId === null).map((p) => cameraCoverage(plan, cells, walls, p));
    return { placements, line: timeline(plan, route, placements), stage: null, covered: combine(plan, cells, cameras).percent ?? 0 };
  }

  private choicesPicked(): Choices {
    const { plan, choices } = this.setup!;
    const picked = this.picked;
    if (picked === 'weakest') return choices;
    return { excluded: outsideOpenings(plan).map((o) => o.id).filter((id) => id !== picked.entry), rooms: [picked.room] };
  }

  private load() {
    this.clear();
    this.before = this.side(this.setup!.placements, this.choicesPicked());
    if (!this.before) this.note = 'No route leads there. Choose another way in or room.';
    this.build();
  }

  private get duration() {
    return Math.max(this.before?.line.duration ?? 0, this.after?.line.duration ?? 0);
  }

  private seek(time: number) {
    // A slider can report its far end as a hair short of it.
    this.time = time > this.duration - 0.05 ? this.duration : Math.max(0, time);
    for (const side of [this.before, this.after]) side?.stage?.draw(this.time);
    this.live?.();
  }

  private play(on: boolean) {
    cancelAnimationFrame(this.frame);
    this.playing = on && this.duration > 0;
    if (this.playing) {
      if (this.time >= this.duration) this.time = 0;
      let last = performance.now();
      const step = (now: number) => {
        this.seek(this.time + (Math.max(0, now - last) / 1000) * this.speed);
        last = now;
        if (this.time >= this.duration) this.play(false);
        else this.frame = requestAnimationFrame(step);
      };
      this.frame = requestAnimationFrame(step);
    }
    this.live?.();
  }

  private skip() {
    const at = [this.before?.line.noticedAt, this.after?.line.noticedAt].filter((t) => typeof t === 'number');
    if (at.length) {
      this.play(false);
      this.seek(Math.min(...at) + 0.01);
    }
  }

  private key(e: KeyboardEvent) {
    const target = e.target as HTMLElement;
    if (target.tagName === 'SELECT') return;
    const act: Record<string, () => void> = {
      ' ': () => this.play(!this.playing),
      ArrowLeft: () => this.seek(this.time - 1),
      ArrowRight: () => this.seek(this.time + 1),
      Home: () => this.seek(0),
      End: () => this.seek(this.duration),
    };
    // Space on a button already presses it.
    if (e.key === ' ' && target.tagName === 'BUTTON') return;
    if (!act[e.key]) return;
    e.preventDefault();
    act[e.key]!();
  }

  private fixRoute() {
    const { plan, placements, choices } = this.setup!;
    this.play(false);
    this.picked = 'weakest';
    this.load();
    if (!this.before) return;
    const found = (better: Better | null) => {
      this.worker = null;
      this.note = better ? '' : 'No single phone move raises the weakest score.';
      if (!better) return this.build();
      const moved = placements.map((p) => (p.deviceId === better.placement.deviceId ? better.placement : p));
      this.after = this.side(moved, choices);
      this.fix = better.placement;
      this.build();
      this.animateMove(placements.find((p) => p.deviceId === better.placement.deviceId)!, better.placement);
    };
    const job: Job = { want: 'better', plan, placements, choices };
    this.note = 'Looking for a better place for one phone…';
    this.build();
    const done = (result: Done) => found(result.want === 'better' ? result.better : null);
    try {
      this.worker = new PathWorker();
      this.worker.onmessage = ({ data }) => done(data as Done);
      this.worker.onerror = () => done(run(job));
      this.worker.postMessage(job);
    } catch {
      done(run(job));
    }
  }

  /** Shows the phone travelling to its new place, then plays both routes. */
  private animateMove(from: Placement, to: Placement) {
    const stage = this.after?.stage;
    if (!stage || matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    stage.showViews(false);
    const start = performance.now();
    const turn = ((((to.yaw - from.yaw) % 360) + 540) % 360) - 180;
    const step = (now: number) => {
      const t = Math.min(1, Math.max(0, (now - start) / MOVE_MS));
      const mix = (a: number, b: number) => a + (b - a) * t;
      stage.aim({ ...to, position: [mix(from.position[0], to.position[0]), mix(from.position[1], to.position[1])], yaw: from.yaw + turn * t });
      stage.draw(this.time);
      if (t < 1) this.moving = requestAnimationFrame(step);
      else {
        stage.showViews(true);
        this.play(true);
      }
    };
    this.moving = requestAnimationFrame(step);
  }

  private accept() {
    const move = this.fix!;
    this.setup!.use(move);
    this.setup!.placements = this.setup!.placements.map((p) => (p.deviceId === move.deviceId ? move : p));
    this.note = this.setup!.example
      ? 'The example now uses the new layout. In your own home you would move the real phone and check its live view.'
      : 'Saved. Now move the real phone to match, and check its live view.';
    this.load();
  }

  private build() {
    const setup = this.setup!;
    const { plan } = setup;
    for (const side of [this.before, this.after]) {
      side?.stage?.dispose();
      if (side) side.stage = null;
    }
    this.live = null;

    const button = (text: string, act: () => void) => {
      const b = element('button', '', text);
      b.onclick = act;
      return b;
    };
    const row = (...items: (HTMLElement | string)[]) => {
      const div = element('div', 'row');
      div.append(...items);
      return div;
    };
    const select = (label: string, options: [string, string][], value: string, set: (value: string) => void) => {
      const box = element('select');
      box.setAttribute('aria-label', label);
      for (const [v, text] of options) box.add(new Option(text, v, false, v === value));
      box.onchange = () => set(box.value);
      return box;
    };

    const nav = element('nav');
    if (setup.close) nav.append(button('Close', () => this.close()));
    nav.append(element('b', 'title', setup.example ? 'Example home (made up)' : 'Simulation'));
    if (setup.example) nav.append(button('Reset', () => this.open({ ...setup, placements: this.original! })));

    const stages = element('div', 'stages');
    const sides: [Side | null, string][] = [[this.before, this.after ? 'Before' : ''], [this.after, 'After']];
    const holders = sides.flatMap(([side, title]) => {
      if (!side) return [];
      const holder = element('div', 'stage');
      if (title) holder.append(element('span', 'tag', title));
      stages.append(holder);
      return [[side, holder] as const];
    });

    const panel = element('div', 'panel');
    const play = button('Play', () => this.play(!this.playing));
    const slider = Object.assign(element('input'), { type: 'range', min: '0', max: String(this.duration), step: 'any' });
    slider.setAttribute('aria-label', 'Time');
    slider.oninput = () => {
      const wanted = Number(slider.value); // Pausing redraws the slider, so read it first.
      this.play(false);
      this.seek(wanted);
    };
    const figures = element('div', 'figures');
    const result = element('div', 'result');
    result.setAttribute('role', 'status');
    if (this.note) panel.append(element('div', 'banner', this.note));

    if (this.before) {
      panel.append(
        row(
          play,
          button('Restart', () => this.seek(0)),
          button('Skip to first detection', () => this.skip()),
          select('Speed', SPEEDS.map((s) => [String(s), `${s}×`]), String(this.speed), (v) => (this.speed = Number(v))),
          select('View', [['overhead', 'Overhead'], ['follow', 'Follow'], ['free', 'Free camera']], this.view, (v) => {
            this.view = v as ViewName;
            for (const [side] of holders) {
              side.stage?.look(this.view);
              side.stage?.draw(this.time);
            }
          }),
        ),
        slider,
      );
    }

    if (this.after) {
      const table = element('table');
      const cells = (tag: 'th' | 'td', values: string[]) => {
        const tr = element('tr');
        tr.append(...values.map((v) => element(tag, '', v)));
        return tr;
      };
      const [a, b] = [this.before!, this.after];
      table.append(
        cells('th', ['', 'Before', 'After']),
        cells('td', ['Weakest path score', `${score(a.line.route.cost)}`, `${score(b.line.route.cost)}`]),
        cells('td', ['Time out of view', `${Math.round(a.line.route.unseen)} s`, `${Math.round(b.line.route.unseen)} s`]),
        cells('td', ['Home coverage', `${a.covered}%`, `${b.covered}%`]),
      );
      panel.append(
        table,
        element('div', '', `The change: move ${setup.name(this.fix!.deviceId)} to the new spot, facing ${this.fix!.yaw}°.`),
        row(button('Use this layout', () => this.accept()), button('Keep the current one', () => this.load())),
      );
      // Read first, so that it isn't below the fold on a phone.
    } else if (!this.worker) {
      const entries = entriesFor(plan, setup.choices);
      const options: [string, string][] = [['weakest', 'Weakest route']];
      for (const entry of entries) {
        for (const room of plan.rooms) {
          options.push([`${entry} ${room.id}`, `${openingName(plan, plan.openings.find((o) => o.id === entry))} to ${room.name}`]);
        }
      }
      const picked = this.picked === 'weakest' ? 'weakest' : `${this.picked.entry} ${this.picked.room}`;
      panel.append(
        row(
          select('Route', options, picked, (v) => {
            const [entry, room] = v.split(' ');
            this.picked = v === 'weakest' ? 'weakest' : { entry: entry!, room: room! };
            this.note = '';
            this.load();
          }),
          button('Fix this route', () => this.fixRoute()),
        ),
      );
    }

    if (this.before) panel.append(figures, result);
    panel.append(element('div', 'limit', LIMIT));

    this.root.replaceChildren(nav, stages, panel);
    try {
      for (const [side, holder] of holders) {
        side.stage = new Stage(holder, plan, side.placements, side.line);
        side.stage.look(this.view);
      }
    } catch (error) {
      stages.textContent = `This device can't show 3D graphics. The figures below still work. ${String(error)}`;
    }

    const room = (id: string | null) => plan.rooms.find((r) => r.id === id)?.name ?? 'Outside';
    let shown = '';
    this.live = () => {
      play.textContent = this.playing ? 'Pause' : 'Play';
      slider.value = String(this.time);
      const lines = sides.flatMap(([side, title]) => {
        if (!side) return [];
        const now = moment(side.line, this.time);
        const next = !now.next ? 'nothing'
          : 'camera' in now.next ? setup.name(now.next.camera)
            : openingName(plan, plan.openings.find((o) => o.id === (now.next as { opening: string }).opening));
        const likely = side.line.likelyAt !== null && now.time >= side.line.likelyAt;
        return [
          `${title ? `${title}. ` : ''}Time ${Math.round(now.time)} s · out of view ${Math.round(now.unseen)} s · chance of detection ${now.score} out of 100`,
          `In: ${room(now.room)} · ${now.action} · next: ${next}${likely ? ' · More likely than not detected' : ''}`,
        ];
      });
      figures.replaceChildren(...lines.map((text) => element('div', '', text)));
      const ends = sides.flatMap(([side, title]) =>
        side && this.time >= side.line.duration ? [`${title ? `${title}: ` : ''}${ending(plan, side.line)}`] : []);
      // Only changed when there is something new, so a screen reader says it once.
      if (ends.join() !== shown) {
        shown = ends.join();
        result.replaceChildren(...ends.map((text) => element('div', '', text)));
      }
    };
    this.seek(this.time);
    play.focus({ preventScroll: true });
  }

  private original: Placement[] | null = null;

  /** Remembers how the example started, for Reset. */
  example(setup: Omit<SimSetup, 'example'>) {
    this.original = setup.placements;
    this.open({ ...setup, example: true });
  }

  resize() {
    for (const side of [this.before, this.after]) side?.stage?.resize();
  }
}
