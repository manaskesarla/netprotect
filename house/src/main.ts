import example from '../../sample-data/houses/two-room.json';
import {
  boxOf, changeFurniture, deleteFurniture, deleteOpening, deleteRoom, duplicateRoom, FURNITURE, isRectangle, kindOf,
  removeCorner, renameRoom, resizeRoom, setOpeningType, setOpeningWidth, setOpenSeconds, type Furniture,
} from './edit';
import { Editor, type Tool } from './editor';
import { bounds, distance } from './geometry';
import { History } from './history';
import { createHost } from './host';
import { emptyPlan, parsePlan, type Plan } from './plan';
import { findProblems, isReady } from './problems';
import { View3d } from './view3d';

const $ = <T extends HTMLElement = HTMLElement>(id: string) => document.getElementById(id) as T;

async function start() {
  const host = createHost();
  let loaded: Plan;
  let broken = '';
  try {
    loaded = await host.load();
  } catch (error) {
    loaded = emptyPlan();
    broken = `The saved plan couldn't be opened. ${(error as Error).message}`;
  }
  const history = new History<Plan>(loaded);
  const plan = () => history.current;

  const say = (message: string) => ($('message').textContent = message);

  const editor = new Editor($<HTMLCanvasElement>('plan'), {
    plan,
    commit(next) {
      if (history.push(next)) save();
      say('');
      refresh();
    },
    selected: () => {
      say('');
      showProperties();
      showTools();
    },
    say,
  });

  /** Saved after every finished action, so closing the app loses nothing but the one in hand. */
  function save() {
    host.save(plan(), isReady(plan()));
  }

  function refresh() {
    showProperties();
    showProblems();
    showTools();
    editor.draw();
  }

  function showTools() {
    for (const button of document.querySelectorAll<HTMLButtonElement>('[data-tool]')) {
      button.setAttribute('aria-pressed', String(button.dataset.tool === editor.tool));
    }
    $('furniture').hidden = editor.tool !== 'furniture';
    $<HTMLButtonElement>('undo').disabled = !history.canUndo;
    $<HTMLButtonElement>('redo').disabled = !history.canRedo;
  }

  function change(next: Plan) {
    if (history.push(next)) save();
    refresh();
  }

  function showProblems() {
    const problems = findProblems(plan());
    editor.bad = new Set(problems.flatMap((p) => p.ids));
    const list = $('problems');
    list.replaceChildren();
    if (!problems.length) return;
    const title = document.createElement('div');
    title.textContent = problems.length === 1 ? '1 thing to fix (saved as a draft):' : `${problems.length} things to fix (saved as a draft):`;
    list.append(title);
    for (const problem of problems) {
      const button = document.createElement('button');
      button.textContent = problem.message;
      button.onclick = () => {
        const id = problem.ids[0];
        const kind = plan().rooms.some((r) => r.id === id) ? 'room' : plan().openings.some((o) => o.id === id) ? 'opening' : 'furniture';
        if (id) editor.select({ kind, id });
        editor.draw();
      };
      list.append(button);
    }
  }

  // Small builders for the panel under the drawing.
  const row = (...items: (HTMLElement | string)[]) => {
    const div = document.createElement('div');
    div.className = 'row';
    div.append(...items);
    return div;
  };
  const field = (name: string, value: string | number, set: (value: string) => void, step?: number) => {
    const label = document.createElement('label');
    const input = document.createElement('input');
    input.type = step ? 'number' : 'text';
    if (step) input.step = String(step);
    else input.maxLength = 80;
    input.value = String(value);
    input.onchange = () => {
      const number = Number(input.value);
      if (step && (input.value === '' || !Number.isFinite(number) || number < 0 || number > 1000)) input.value = String(value);
      else set(input.value);
    };
    label.append(name, input);
    return label;
  };
  const button = (name: string, act: () => void) => {
    const b = document.createElement('button');
    b.textContent = name;
    b.onclick = act;
    return b;
  };
  const metres = (n: number) => Math.round(n * 100) / 100;

  function showProperties() {
    const panel = $('properties');
    panel.replaceChildren();
    const chosen = editor.selection;
    if (!chosen) return;

    const room = chosen.kind === 'room' && plan().rooms.find((r) => r.id === chosen.id);
    const opening = chosen.kind === 'opening' && plan().openings.find((o) => o.id === chosen.id);
    const item = chosen.kind === 'furniture' && plan().obstacles.find((o) => o.id === chosen.id);
    const remove = (next: Plan) => {
      editor.selection = null;
      change(next);
    };

    if (room) {
      const size = bounds(room.polygon);
      const [width, length] = [metres(size.maxX - size.minX), metres(size.maxY - size.minY)];
      const sizes = isRectangle(room.polygon)
        ? [
            field('Width (m)', width, (v) => change(resizeRoom(plan(), room.id, Number(v), length)), 0.1),
            field('Length (m)', length, (v) => change(resizeRoom(plan(), room.id, width, Number(v))), 0.1),
          ]
        : [];
      panel.append(
        row(field('Name', room.name, (v) => change(renameRoom(plan(), room.id, v))), ...sizes),
        row(
          button('Duplicate', () => {
            const copy = duplicateRoom(plan(), room.id);
            editor.selection = { kind: 'room', id: copy.id };
            change(copy.plan);
          }),
          ...(chosen.corner !== undefined && room.polygon.length > 3
            ? [button('Remove corner', () => {
                editor.selection = { kind: 'room', id: room.id };
                change(removeCorner(plan(), room.id, chosen.corner!));
              })]
            : []),
          button('Delete room', () => remove(deleteRoom(plan(), room.id))),
        ),
      );
    } else if (opening) {
      const type = document.createElement('select');
      type.setAttribute('aria-label', 'Door or window');
      for (const [value, name] of [['door', 'Door'], ['window', 'Window']] as const) type.add(new Option(name, value, false, opening.type === value));
      type.onchange = () => change(setOpeningType(plan(), opening.id, type.value as 'door' | 'window'));
      panel.append(
        row(
          type,
          field('Width (m)', metres(distance(opening.from, opening.to)), (v) => change(setOpeningWidth(plan(), opening.id, Number(v))), 0.1),
          field('Seconds to open', opening.openSeconds, (v) => change(setOpenSeconds(plan(), opening.id, Number(v))), 1),
        ),
        row(button('Delete', () => remove(deleteOpening(plan(), opening.id)))),
      );
    } else if (item) {
      const box = boxOf(item.polygon);
      const set = (key: 'width' | 'depth' | 'degrees' | 'height') => (v: string) =>
        change(changeFurniture(plan(), item.id, { [key]: Number(v) }));
      panel.append(
        row(
          kindOf(item)[0]!.toUpperCase() + kindOf(item).slice(1),
          field('Width (m)', box.width, set('width'), 0.1),
          field('Depth (m)', box.depth, set('depth'), 0.1),
          field('Height (m)', item.height, set('height'), 0.1),
          field('Turn (°)', box.degrees, set('degrees'), 15),
        ),
        row(button('Delete', () => remove(deleteFurniture(plan(), item.id)))),
      );
    }
  }

  // The toolbar.
  for (const tool of document.querySelectorAll<HTMLButtonElement>('[data-tool]')) {
    tool.onclick = () => {
      editor.tool = tool.dataset.tool as Tool;
      editor.select(null);
      say({ select: '', room: 'Drag from one corner to the other.', door: 'Tap a wall.', window: 'Tap a wall.', furniture: 'Tap where it stands.' }[editor.tool]);
      editor.draw();
    };
  }
  $<HTMLSelectElement>('furniture').onchange = (e) => {
    const value = (e.target as HTMLSelectElement).value;
    if (value in FURNITURE) editor.furniture = value as Furniture;
  };
  const step = (move: () => boolean) => () => {
    if (!move()) return;
    editor.selection = null;
    save();
    refresh();
  };
  $('undo').onclick = step(() => history.undo());
  $('redo').onclick = step(() => history.redo());

  // The 3D view is made when first asked for, so a phone without 3D can still draw.
  let view3d: View3d | null = null;
  const show = (three: boolean) => {
    $('tools2d').hidden = three;
    $('tools3d').hidden = !three;
    $('plan').hidden = three;
    $('house').hidden = !three;
    $('properties').hidden = three;
    $('problems').hidden = three;
    say('');
    if (!three) editor.draw();
  };
  $('show3d').onclick = () => {
    if (!plan().rooms.length) return say('Draw a room first.');
    show(true);
    try {
      view3d ??= new View3d($('house'), (id) => say(plan().rooms.find((r) => r.id === id)?.name ?? ''));
      view3d.show(plan());
      if (!isReady(plan())) say('This plan still has things to fix.');
    } catch (error) {
      show(false);
      say(`This device can't show 3D graphics: ${String(error)}`);
    }
  };
  $('back2d').onclick = () => show(false);
  $('reset').onclick = () => view3d?.reset();
  $('top').onclick = () => view3d?.topDown();

  // The menu.
  const open = (id: string, shown: boolean) => ($(id).hidden = !shown);
  $('menu').onclick = () => {
    $<HTMLInputElement>('wallHeight').value = String(plan().wallHeight);
    open('menuBox', true);
  };
  $('closeMenu').onclick = () => open('menuBox', false);
  $<HTMLInputElement>('wallHeight').onchange = (e) => {
    const height = Number((e.target as HTMLInputElement).value);
    if (height > 0 && height <= 100) change({ ...plan(), wallHeight: height });
  };

  /** Asks before throwing away a house. */
  function confirmReplace(question: string, act: () => void) {
    open('menuBox', false);
    open('helpBox', false);
    if (!plan().rooms.length) return act();
    $('question').textContent = question;
    open('confirmBox', true);
    $('yes').onclick = () => {
      open('confirmBox', false);
      act();
    };
    $('no').onclick = () => open('confirmBox', false);
  }
  /** Opening another house can still be undone. */
  function replace(next: Plan) {
    editor.selection = null;
    change({ ...next, householdId: plan().householdId });
    editor.fit();
  }
  const useExample = () => confirmReplace('Replace your house with the example?', () => replace(parsePlan(JSON.stringify(example))));
  $('new').onclick = () => confirmReplace('Delete this house and start again?', () => replace(emptyPlan()));
  $('example').onclick = useExample;
  $('helpExample').onclick = () => {
    open('helpBox', false);
    useExample();
  };
  $('help').onclick = () => {
    open('menuBox', false);
    open('helpBox', true);
  };
  $('closeHelp').onclick = () => open('helpBox', false);
  $('fit').onclick = () => {
    open('menuBox', false);
    editor.fit();
  };
  $('export').onclick = () => {
    open('menuBox', false);
    host.exportFile(plan());
  };
  $('import').onclick = () => $('file').click();
  $<HTMLInputElement>('file').onchange = async (e) => {
    const input = e.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    open('menuBox', false);
    if (!file) return;
    try {
      const next = parsePlan(file.size > 1_000_000 ? '' : await file.text());
      confirmReplace('Replace your house with this file?', () => replace(next));
    } catch (error) {
      say((error as Error).message);
    }
  };

  // The drawing area changes size when the panel under it does, not only with the window.
  const resize = () => {
    editor.draw();
    view3d?.resize();
  };
  addEventListener('resize', resize);
  if ('ResizeObserver' in window) new ResizeObserver(resize).observe(document.querySelector('main')!);
  refresh();
  editor.fit();
  say(broken);
  if (!plan().rooms.length && !broken) open('helpBox', true);
  document.body.dataset.ready = 'true';
}

start().catch((error) => {
  $('message').textContent = `The house plan couldn't start: ${String(error)}`;
});
