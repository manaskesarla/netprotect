/** The weakest path screen: the choices, the route on the floor plan and the explanation. */
import type { Better } from './better';
import { cellAt, floorCells } from './coverage';
import { stoppedReason, type PhoneStatus } from './fog';
import { toScreen, type Point, type View } from './geometry';
import type { Camera, Placement } from './placement';
import type { Opening, Plan } from './plan';
import { run, type Done, type Job } from './pathJob';
import PathWorker from './path.worker?worker&inline';
import { entriesFor, missing, outsideOpenings, score, type Choices, type Route } from './route';
import { basisOf, parseSaved, type Saved } from './saved';

export type PathDeps = {
  plan(): Plan;
  placements(): Placement[];
  cameras(): Camera[];
  /** Undefined in a browser, where there are no real phones. */
  phones(): PhoneStatus[] | null | undefined;
  save(result: string): void;
  move(placement: Placement): void;
  redraw(): void;
  panel: HTMLElement;
};

const LIMIT = 'The score estimates the chance of being noticed. It compares layouts and does not guarantee safety.';

export class PathMode {
  active = false;
  private saved: Saved | null;
  private choices: Choices;
  private current = false;
  private better: Better | null = null;
  private worker: Worker | null = null;
  private note = '';

  constructor(private readonly deps: PathDeps, stored: string | null) {
    this.saved = parseSaved(stored);
    this.choices = { excluded: this.saved?.excluded ?? [], rooms: this.saved?.rooms ?? [] };
    this.current = this.saved?.current ?? false;
  }

  start() {
    this.active = true;
    this.cancel();
    this.render();
  }

  stop() {
    this.active = false;
    this.cancel();
  }

  private cancel() {
    this.worker?.terminate();
    this.worker = null;
    this.better = null;
    this.note = '';
  }

  /** The house or a placement changed while this screen was open. */
  changed() {
    if (!this.active) return;
    this.cancel();
    this.render();
  }

  private get upToDate() {
    return this.saved?.basis === basisOf(this.deps.plan(), this.deps.placements());
  }

  private counted(current: boolean): Placement[] {
    const phones = this.deps.phones();
    if (!current || !phones) return this.deps.placements();
    const now = Date.now();
    return this.deps.placements().filter((p) => stoppedReason(phones.find((x) => x.id === p.deviceId), now) === null);
  }

  private work(want: Job['want'], then = '') {
    this.cancel();
    const plan = this.deps.plan();
    const why = missing(plan, this.choices);
    if (why) return this.render();
    if (this.current && this.deps.phones() === null) {
      this.note = "Waiting for the phones' status. Try again in a moment.";
      return this.render();
    }
    const job: Job = { want, plan, placements: this.counted(this.current), choices: this.choices };
    const basis = basisOf(plan, this.deps.placements());
    const current = this.current;
    const found = (done: Done) => {
      this.worker = null;
      this.note = then;
      if (done.want === 'routes') {
        this.saved = { ...job.choices, ...done.result, version: 1, calculatedAt: Date.now(), basis, current, sensors: done.sensors };
        this.deps.save(JSON.stringify(this.saved));
      } else {
        this.better = done.better;
        if (!done.better) this.note = 'No single phone move raises the weakest score.';
      }
      this.render();
    };
    this.note = want === 'better' ? 'Trying other places. This can take a while…' : 'Calculating…';
    try {
      this.worker = new PathWorker();
      this.worker.onmessage = ({ data }) => found(data as Done);
      this.worker.onerror = () => found(run(job));
      this.worker.postMessage(job);
    } catch {
      found(run(job));
    }
    this.render();
  }

  private roomName(id: string | undefined) {
    return this.deps.plan().rooms.find((r) => r.id === id)?.name ?? 'a removed room';
  }

  /** "Front door", or "Window into Bedroom" for a way in that was never named. */
  private entryName(opening: Opening | undefined) {
    if (!opening) return 'A removed way in';
    if (!/^(door|window)_\d+$/.test(opening.id)) {
      const words = opening.id.replaceAll('_', ' ');
      return words[0]!.toUpperCase() + words.slice(1);
    }
    const room = opening.connects.find((c) => c !== 'outside')!;
    const same = outsideOpenings(this.deps.plan()).filter((o) => o.type === opening.type && o.connects.includes(room));
    const number = same.length > 1 ? ` ${same.findIndex((o) => o.id === opening.id) + 1}` : '';
    return `${opening.type === 'door' ? 'Door' : 'Window'}${number} into ${this.roomName(room)}`;
  }

  private cameraName(id: string) {
    return this.deps.cameras().find((c) => c.id === id)?.name ?? 'A sensor';
  }

  private explain(saved: Saved): [string, string][] {
    const plan = this.deps.plan();
    const route = saved.routes[0];
    const lines: [string, string][] = [];
    const entry = (r: Route) => this.entryName(plan.openings.find((o) => o.id === r.entry));
    if (!this.upToDate) {
      lines.push(['banner', 'Out of date: the house or a phone position has changed. Calculate again.']);
      if (route) lines.push(['note', `Before the change the weakest path scored ${score(route.cost)} out of 100.`]);
      return lines;
    }
    if (route) {
      lines.push(['score', `Weakest path: ${score(route.cost)} out of 100`]);
      const names = saved.sensors.map((id) => this.cameraName(id));
      lines.push(['fact', `${entry(route)} to ${this.roomName(route.room)}. About ${Math.round(route.time)} seconds, ${names.length ? `past ${names.join(' and ')}` : 'with no sensor on the route'}.`]);
      lines.push(['fact', `Out of every camera's view for ${Math.round(route.unseen)} of those seconds.`]);
      const first = route.noticed;
      const cells = floorCells(plan);
      lines.push(['fact', first
        ? `First place it could be noticed: ${this.roomName(cells[cellAt(cells, first.at)]?.room)}, after ${Math.round(first.time)} seconds.`
        : 'Nowhere on this route can it be noticed.']);
      for (const other of saved.routes.slice(1)) {
        lines.push(['fact', `${this.roomName(other.room)}: ${score(other.cost)} out of 100, from ${entry(other)}.`]);
      }
    }
    for (const id of saved.unreachable) lines.push(['fact', `No way in leads to ${this.roomName(id)}.`]);
    const when = new Date(saved.calculatedAt).toLocaleString();
    lines.push(['key', saved.current ? `Only phones working at ${when} were counted.` : `All placed phones were counted. Calculated ${when}.`]);
    return lines;
  }

  private render() {
    if (!this.active) return;
    const plan = this.deps.plan();
    const element = (tag: string, className: string, text = '') => Object.assign(document.createElement(tag), { className, textContent: text });
    const row = (...items: (HTMLElement | string)[]) => {
      const div = element('div', 'row');
      div.append(...items);
      return div;
    };
    const button = (text: string, act: () => void) => {
      const b = element('button', '', text) as HTMLButtonElement;
      b.onclick = act;
      return b;
    };
    const tick = (name: string, checked: boolean, set: (on: boolean) => void, disabled = false) => {
      const label = element('label', '');
      const box = Object.assign(document.createElement('input'), { type: 'checkbox', checked, disabled });
      box.onchange = () => {
        set(box.checked);
        this.work('routes');
      };
      label.append(box, name);
      return label;
    };
    const toggle = (list: string[], id: string, on: boolean) => (on ? [...list, id] : list.filter((x) => x !== id));

    const ways = outsideOpenings(plan);
    const chosen = this.choices.rooms.filter((id) => plan.rooms.some((r) => r.id === id));
    const open = new Set(entriesFor(plan, this.choices));
    const parts: HTMLElement[] = [];
    const why = missing(plan, this.choices);
    if (why) parts.push(element('div', 'banner', why));
    if (this.better) {
      const { placement, before, after } = this.better;
      const cells = floorCells(plan);
      const room = this.roomName(cells[cellAt(cells, placement.position)]?.room);
      parts.push(element('div', 'banner', `Suggested fix: move ${this.cameraName(placement.deviceId)} to the marked spot in ${room}, facing ${placement.yaw}°. Weakest score ${before.score} → ${after.score}. Floor seen ${before.covered}% → ${after.covered}%.`));
      parts.push(row(
        button('Save this move', () => {
          this.cancel();
          this.deps.move(placement);
          this.work('routes', 'Saved. Now move the real phone to match.');
        }),
        button('Cancel', () => {
          this.cancel();
          this.render();
        }),
      ));
    }
    if (this.note) parts.push(element('div', 'note', this.note));
    if (this.saved && !why) parts.push(...this.explain(this.saved).map(([kind, text]) => element('div', kind, text)));
    parts.push(element('div', 'limit', LIMIT));

    if (!why && !this.better) {
      parts.push(row(button(this.saved ? 'Calculate again' : 'Find weakest path', () => this.work('routes')), button('Suggest a better layout', () => this.work('better'))));
    }
    parts.push(row(element('b', '', 'Ways in'), ...ways.map((o) => tick(this.entryName(o), open.has(o.id), (on) => {
      this.choices = { ...this.choices, excluded: toggle(this.choices.excluded, o.id, !on) };
    }))));
    parts.push(row(element('b', '', 'Protect (up to 3)'), ...plan.rooms.map((r) => tick(r.name, chosen.includes(r.id), (on) => {
      this.choices = { ...this.choices, rooms: toggle(chosen, r.id, on) };
    }, !chosen.includes(r.id) && chosen.length >= 3))));
    if (this.deps.phones() !== undefined) {
      parts.push(row(tick('Current status: leave out phones that are not working', this.current, (on) => (this.current = on))));
    }
    this.deps.panel.replaceChildren(...parts);
    this.deps.redraw();
  }

  /** Drawn over the floor plan. */
  draw(c: CanvasRenderingContext2D, view: View) {
    const plan = this.deps.plan();
    const dot = (at: Point, radius: number, colour: string, filled = true) => {
      c.beginPath();
      c.arc(...toScreen(view, at), radius, 0, Math.PI * 2);
      c.fillStyle = c.strokeStyle = colour;
      c.lineWidth = 3;
      if (filled) c.fill();
      else c.stroke();
    };
    const label = (at: Point, text: string, below = false) => {
      const [middle, top] = toScreen(view, at);
      c.font = '12px sans-serif';
      // Kept on the screen, even for a spot by the edge.
      const half = c.measureText(text).width / 2 + 3;
      const x = Math.min(c.canvas.clientWidth - half, Math.max(half, middle));
      const y = below ? top + 32 : top;
      c.textAlign = 'center';
      c.lineWidth = 3;
      c.strokeStyle = '#10151c';
      c.strokeText(text, x, y - 10);
      c.fillStyle = '#e6edf7';
      c.fillText(text, x, y - 10);
    };
    for (const p of this.deps.placements()) {
      dot(p.position, 5, '#3d8bfd');
      label(p.position, this.cameraName(p.deviceId));
    }
    const route = this.upToDate && !missing(plan, this.choices) ? this.saved?.routes[0] : undefined;
    if (route) {
      c.beginPath();
      route.steps.forEach((s, i) => (i ? c.lineTo(...toScreen(view, s.at)) : c.moveTo(...toScreen(view, s.at))));
      c.strokeStyle = '#ff7a45';
      c.lineWidth = 4;
      c.setLineDash([10, 6]);
      c.stroke();
      c.setLineDash([]);
      dot(route.steps[0]!.at, 7, '#ff7a45');
      label(route.steps[0]!.at, 'Way in');
      dot(route.steps.at(-1)!.at, 9, '#ff7a45', false);
      label(route.steps.at(-1)!.at, 'Target');
      const first = route.noticed;
      if (first) {
        dot(first.at, 6, '#ffd166', false);
        label(first.at, 'Could be noticed', true);
      }
    }
    if (this.better) {
      dot(this.better.placement.position, 8, '#5ee08a', false);
      label(this.better.placement.position, 'Move here');
    }
  }
}
