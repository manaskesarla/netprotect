import { openingName } from './names';
import { onOpening, sensorMarks, type Sensor } from './sensors';
import example from '../../sample-data/houses/two-room.json';
import examplePlacements from '../../sample-data/placements/two-room-good.json';
import { CameraLayer } from './cameraLayer';
import {
  boxOf, changeFurniture, deleteFurniture, deleteOpening, deleteRoom, duplicateRoom, FURNITURE, isRectangle, kindOf,
  removeCorner, renameRoom, resizeRoom, setOpeningType, setOpeningWidth, setOpenSeconds, type Furniture,
} from './edit';
import { Editor, type Tool } from './editor';
import { bounds, distance } from './geometry';
import { History } from './history';
import { parseMemory, type PhoneStatus } from './fog';
import { FogMode } from './fogMode';
import { PathMode } from './pathMode';
import { exampleHome } from './demo';
import { SimMode } from './simMode';
import { createHost, type Loaded } from './host';
import { calibrate, pretendStill, type Still } from './calibrate';
import { Living } from './living';
import { outOfDate } from './people';
import { inHouse, newPlacement, parsePlacements, tidyPlacement, type Camera, type Placement } from './placement';
import { emptyPlan, parsePlan, type Plan } from './plan';
import { findProblems, isReady } from './problems';
import { View3d } from './view3d';

const $ = <T extends HTMLElement = HTMLElement>(id: string) => document.getElementById(id) as T;

async function start() {
  const sim = new SimMode($('sim'));
  // The example home on its own: no account, nothing loaded or saved.
  if (location.hash === '#demo') {
    for (const id of ['tools2d']) $(id).hidden = true;
    sim.example(exampleHome(null));
    addEventListener('resize', () => sim.resize());
    document.body.dataset.ready = 'true';
    return;
  }
  const host = createHost();
  let loaded: Loaded;
  let broken = '';
  try {
    loaded = await host.load();
  } catch (error) {
    loaded = { plan: emptyPlan(), placements: [], cameras: null, fog: null, weakest: null };
    broken = `The saved plan couldn't be opened. ${(error as Error).message}`;
  }
  // Rooms and camera positions are undone together.
  const history = new History({ plan: loaded.plan, placements: loaded.placements });
  const plan = () => history.current.plan;
  const placements = () => history.current.placements;
  /** In a browser there are no real phones, so they are numbered. */
  const cameras = (): Camera[] =>
    loaded.cameras ?? placements().filter((p) => p.openingId === null).map((p) => ({ id: p.deviceId, name: `Camera ${p.deviceId.split('_').pop()}` }));

  const say = (message: string) => ($('message').textContent = message);

  // What the fog view knows. In a browser the phones are pretend ones.
  let memory = parseMemory(loaded.fog);
  let phones: PhoneStatus[] | null | undefined = loaded.cameras === null ? undefined : null;
  let offline = false;
  let sensors: Sensor[] = loaded.sensors ?? [];
  /** A camera's name or a paired sensor's. */
  const phoneName = (id: string) => [...cameras(), ...sensors].find((p) => p.id === id)?.name;

  const editor = new Editor($<HTMLCanvasElement>('plan'), {
    plan,
    commit(next) {
      if (history.push({ plan: next, placements: placements() })) save();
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
    host.save(plan(), isReady(plan()), placements());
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

  function change(next: Plan, placed: Placement[] = placements()) {
    if (history.push({ plan: next, placements: placed })) save();
    refresh();
    if (editor.cameras) camera.refresh();
  }

  const camera = new CameraLayer({
    plan,
    placements,
    cameras,
    commit: (next) => change(plan(), next),
    changed: () => showCameras(),
    redraw: () => editor.draw(),
    say,
  });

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

  /** Which door or window each vibration phone is fixed to. In a browser they are pretend ones. */
  function showSensors(panel: HTMLElement) {
    const placed = placements().filter((p) => p.openingId !== null);
    const known = loaded.cameras
      ? sensors
      : placed.map((p) => ({ id: p.deviceId, name: `Sensor ${p.deviceId.split('_').pop()}` }));
    const put = (id: string, opening: string) => {
      const others = placements().filter((p) => p.deviceId !== id);
      const next = onOpening(plan(), id, opening);
      change(plan(), next ? [...others, next] : others);
    };
    for (const sensor of known) {
      const select = document.createElement('select');
      select.append(new Option('Not on a door or window', ''), ...plan().openings.map((o) => new Option(openingName(plan(), o), o.id)));
      select.value = placed.find((p) => p.deviceId === sensor.id)?.openingId ?? '';
      select.onchange = () => put(sensor.id, select.value);
      const label = document.createElement('label');
      label.className = 'sensor';
      label.append(`${sensor.name} is on`, select);
      panel.append(row(label));
    }
    const first = plan().openings[0];
    if (!loaded.cameras && first) {
      let n = 1;
      while (placements().some((p) => p.deviceId === `dev_${n}`)) n++;
      panel.append(row(button('Add sensor', () => put(`dev_${n}`, first.id))));
    }
  }

  /** When a camera phone last felt itself being moved. */
  const movedAt = (id: string) => loaded.cameras?.find((c) => c.id === id)?.movedAt ?? null;

  /** The camera whose picture was asked for, until it arrives. */
  let calibrating: string | null = null;
  function startCalibration(id: string) {
    calibrating = id;
    say('Asking the camera for a picture. This can take a few seconds.');
    if (loaded.cameras) host.still(id);
    else gotStill(id, pretendStill());
  }
  function gotStill(id: string, still: Still | null) {
    if (id !== calibrating) return;
    calibrating = null;
    const placed = placements().find((p) => p.deviceId === id && p.openingId === null);
    if (!still || !placed) return say("The camera didn't send a picture. Check that it is on and recording, then try again.");
    say('');
    calibrate($('calibrate'), plan(), placed, camera.name(id), still, (next) => {
      change(plan(), placements().map((p) => (p.deviceId === id ? next : p)));
      showCameras();
    });
  }

  /** Marks the sensors in the 3D view and pulses the ones that just felt something. */
  const markSensors = () => view3d?.setSensors(sensorMarks(plan(), placements(), sensors, Date.now()));

  /** The panel under the camera map. It is redrawn after each calculation, so not while typing. */
  function showCameras() {
    const panel = $('cameraPanel');
    if (!editor.cameras || panel.contains(document.activeElement)) return;
    panel.replaceChildren();
    const show = $<HTMLSelectElement>('layer');
    const placed = camera.placements();
    show.replaceChildren(new Option('All cameras', ''), ...placed.map((p) => new Option(`Only ${camera.name(p.deviceId)}`, p.deviceId)));
    show.value = camera.only ? (camera.selected ?? '') : '';
    $('doors').textContent = camera.doorsOpen ? 'Doors: open' : 'Doors: closed';

    const percent = camera.coverage?.percent;
    const summary = document.createElement('div');
    summary.id = 'covered';
    summary.textContent = !placed.length
      ? 'Place a phone to see what it covers.'
      : `${percent ?? 0}% of the open floor is seen. Lines: seen. Crosses: seen twice. Dots: not seen. This is an estimate.`;
    panel.append(summary);

    const unplaced = cameras().filter((c) => !placements().some((p) => p.deviceId === c.id));
    const add = (c: Camera) => () => {
      camera.selected = c.id;
      change(plan(), [...placements(), newPlacement(plan(), c)]);
    };
    const places = unplaced.map((c) => button(`Place ${c.name}`, add(c)));
    if (!loaded.cameras && placed.length < 5) {
      let n = 1;
      while (placements().some((p) => p.deviceId === `dev_${n}`)) n++;
      places.push(button('Add camera', add({ id: `dev_${n}`, name: `Camera ${n}` })));
    } else if (loaded.cameras && !loaded.cameras.length) {
      panel.append('Pair a camera phone first.');
    }
    if (places.length) panel.append(row(...places));
    showSensors(panel);

    const chosen = placed.find((p) => p.deviceId === camera.selected);
    if (chosen) {
      const set = (key: 'height' | 'yaw' | 'pitch' | 'horizontalFov' | 'verticalFov' | 'rangeMetres') => (v: number) =>
        change(plan(), placements().map((p) => (p.deviceId === chosen.deviceId ? tidyPlacement({ ...p, [key]: v }) : p)));
      const number = (name: string, key: Parameters<typeof set>[0], step: number) => {
        const label = field(name, chosen[key], (v) => set(key)(Number(v)), step);
        const input = label.querySelector('input')!;
        // Tilt is negative when the camera looks down.
        if (key === 'pitch') input.onchange = () => set(key)(Number(input.value) || 0);
        return label;
      };
      const title = document.createElement('b');
      title.textContent = camera.name(chosen.deviceId) + (inHouse(plan(), chosen.position) ? '' : ' is outside the house: drag it back in.');
      const mark = (side: 'side' | 'bottom', name: string, words: string) =>
        button(name, () => {
          camera.marking = side;
          say(words);
        });
      panel.append(
        row(title),
        row(number('Height (m)', 'height', 0.1), number('Direction (°)', 'yaw', 5), number('Tilt (°)', 'pitch', 5)),
        row(number('View across (°)', 'horizontalFov', 1), number('View up-down (°)', 'verticalFov', 1), number('Range (m)', 'rangeMetres', 0.5)),
        row(
          mark('side', 'Mark side edge', 'Tap where the left or right edge of the camera picture meets the floor.'),
          mark('bottom', 'Mark bottom edge', 'Tap where the bottom edge of the camera picture meets the floor.'),
          button('Remove', () => change(plan(), placements().filter((p) => p.deviceId !== chosen.deviceId))),
        ),
      );
      const stale = outOfDate(chosen, undefined, movedAt(chosen.deviceId) ?? undefined);
      panel.append(
        row(button(chosen.calibration ? 'Calibrate picture again' : 'Calibrate picture', () => startCalibration(chosen.deviceId))),
        stale
          ? `Live view shows only the room for people this camera sees: ${stale}.`
          : 'Picture calibrated. Live view can show where people stand.',
      );
    }
    const why = camera.why();
    if (why.length) {
      const list = document.createElement('div');
      list.id = 'why';
      list.append(...why.map((line) => Object.assign(document.createElement('div'), { textContent: line })));
      panel.prepend(list);
    }
  }

  /** Switches between drawing the house and looking at what the cameras see. */
  function cameraMode(on: boolean) {
    editor.cameras = on ? camera : null;
    editor.tool = 'select';
    editor.selection = null;
    camera.marking = null;
    camera.tapped = null;
    $('tools2d').hidden = on;
    $('toolsCameras').hidden = !on;
    $('properties').hidden = on;
    $('problems').hidden = on;
    $('cameraPanel').hidden = !on;
    document.querySelector('footer')!.classList.toggle('map', on);
    say('');
    refresh();
    editor.fit();
    if (on) {
      showCameras();
      camera.refresh();
    }
  }
  $('cameras').onclick = () => {
    if (!plan().rooms.length) return say('Draw a room first.');
    cameraMode(true);
  };
  $('leaveCameras').onclick = () => cameraMode(false);
  $('doors').onclick = () => {
    camera.doorsOpen = !camera.doorsOpen;
    camera.refresh();
    showCameras();
  };
  $<HTMLSelectElement>('layer').onchange = (e) => {
    const id = (e.target as HTMLSelectElement).value;
    camera.only = id !== '';
    if (id) camera.selected = id;
    (e.target as HTMLSelectElement).blur();
    camera.refresh();
    showCameras();
  };

  const fog = new FogMode({
    plan,
    placements,
    memory: () => memory,
    phones: () => phones,
    offline: () => offline,
    saveMemory: () => host.saveFog(JSON.stringify(memory)),
    move: (next) => change(plan(), placements().map((p) => (p.deviceId === next.deviceId ? next : p))),
    view: () => view3d,
    panel: $('fogPanel'),
  });
  /** Calculations must not use a plan that still has mistakes. */
  const record = () => {
    if (isReady(plan())) fog.record();
  };

  function fogMode(on: boolean) {
    if (on) {
      $('house').hidden = false;
      $('plan').hidden = true;
      try {
        view3d ??= new View3d($('house'), () => {});
      } catch {
        say("This device can't show 3D graphics. The list below says the same.");
      }
    }
    for (const id of ['tools2d', 'properties', 'problems']) $(id).hidden = on;
    $('toolsFog').hidden = !on;
    $('fogPanel').hidden = !on;
    document.querySelector('footer')!.classList.toggle('map', on);
    if (on) {
      editor.select(null);
      fog.start();
    } else {
      fog.stop();
      view3d?.onTap(nameRoom);
      $('house').hidden = true;
      $('plan').hidden = false;
      say('');
      refresh();
    }
  }
  $('fog').onclick = () => {
    if (!plan().rooms.length) return say('Draw a room first.');
    if (!isReady(plan())) return say('Fix the things listed below first.');
    say('');
    fogMode(true);
  };
  $('leaveFog').onclick = () => fogMode(false);
  $('resetFog').onclick = () => view3d?.reset();
  $('topFog').onclick = () => view3d?.topDown();

  const path = new PathMode(
    {
      plan,
      placements,
      cameras,
      phones: () => phones,
      sensors: () => sensors,
      name: phoneName,
      save: (result) => host.saveWeakest(result),
      move: (next) => change(plan(), placements().map((p) => (p.deviceId === next.deviceId ? next : p))),
      simulate: (counted, choices) =>
        sim.open({
          plan: plan(),
          placements: counted,
          choices,
          name: (id) => phoneName(id) ?? 'A sensor',
          use: (next) => {
            change(plan(), placements().map((p) => (p.deviceId === next.deviceId ? next : p)));
            path.changed();
          },
          example: false,
          close: () => editor.draw(),
        }),
      redraw: () => editor.draw(),
      panel: $('pathPanel'),
    },
    loaded.weakest,
  );
  function pathMode(on: boolean) {
    for (const id of ['tools2d', 'properties', 'problems']) $(id).hidden = on;
    $('toolsPath').hidden = !on;
    $('pathPanel').hidden = !on;
    document.querySelector('footer')!.classList.toggle('map', on);
    editor.select(null);
    editor.overlay = on ? path : null;
    say('');
    if (on) path.start();
    else {
      path.stop();
      refresh();
    }
    editor.fit();
  }
  $('weakest').onclick = () => {
    if (!plan().rooms.length) return say('Draw a room first.');
    if (!isReady(plan())) return say('Fix the things listed below first.');
    pathMode(true);
  };
  $('leavePath').onclick = () => pathMode(false);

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
    if (editor.cameras) {
      showCameras();
      camera.refresh();
    }
  };
  $('undo').onclick = $('undoCameras').onclick = step(() => history.undo());
  $('redo').onclick = $('redoCameras').onclick = step(() => history.redo());

  // The 3D view is made when first asked for, so a phone without 3D can still draw.
  let view3d: View3d | null = null;
  const nameRoom = (id: string | null) => say(plan().rooms.find((r) => r.id === id)?.name ?? '');
  const living = new Living({
    plan,
    placements,
    movedAt,
    name: (id) => phoneName(id) ?? camera.name(id),
    view: () => view3d,
    banner: $('peopleNote'),
    openCamera: (id) => host.openCamera(id),
  });
  /** Ends whatever is showing people, and puts the owner's own house back. */
  function noPeople() {
    if (living.live) host.positions(false);
    living.stop();
    for (const id of ['livePeople', 'replaySample']) $(id).setAttribute('aria-pressed', 'false');
  }
  const showHouse = () => {
    view3d?.show(plan(), editor.cameras ? camera.placements() : [], editor.cameras ? camera.coverage : null);
    markSensors();
  };
  const peopleButton = (id: string, begin: () => void) => {
    $(id).onclick = () => {
      const on = $(id).getAttribute('aria-pressed') !== 'true';
      noPeople();
      say('');
      showHouse();
      if (!on) return;
      $(id).setAttribute('aria-pressed', 'true');
      begin();
    };
  };
  peopleButton('livePeople', () => {
    living.startLive();
    if (loaded.cameras) host.positions(true);
    else say('A browser has no cameras. Replay sample shows how it looks.');
  });
  peopleButton('replaySample', () => living.startSample());

  const show = (three: boolean) => {
    if (!three) noPeople();
    const map = editor.cameras !== null;
    $('tools2d').hidden = three || map;
    $('toolsCameras').hidden = three || !map;
    $('cameraPanel').hidden = three || !map;
    $('tools3d').hidden = !three;
    $('plan').hidden = three;
    $('house').hidden = !three;
    $('properties').hidden = three || map;
    $('problems').hidden = three || map;
    say('');
    if (!three) editor.draw();
  };
  $('show3d').onclick = $('show3dCameras').onclick = () => {
    if (!plan().rooms.length) return say('Draw a room first.');
    show(true);
    try {
      view3d ??= new View3d($('house'), nameRoom);
      view3d.onTap(nameRoom);
      view3d.onPick((id) => living.tap(id));
      showHouse();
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
  function replace(next: Plan, placed: Placement[] = []) {
    editor.selection = null;
    camera.selected = null;
    memory = parseMemory(null); // What was seen belongs to the old house.
    host.saveFog(JSON.stringify(memory));
    change({ ...next, householdId: plan().householdId }, placed);
    editor.fit();
  }
  // In a browser the example comes with cameras. In the app only real phones can be placed.
  const sampleCameras = () =>
    loaded.cameras ? [] : parsePlacements(JSON.stringify(examplePlacements.filter((p) => p.openingId === null)));
  const useExample = () =>
    confirmReplace('Replace your house with the example?', () => replace(parsePlan(JSON.stringify(example)), sampleCameras()));
  $('new').onclick = () => confirmReplace('Delete this house and start again?', () => replace(emptyPlan()));
  $('example').onclick = useExample;
  $('helpExample').onclick = () => {
    open('helpBox', false);
    useExample();
  };
  $('simExample').onclick = () => {
    open('menuBox', false);
    sim.example(exampleHome(() => editor.draw()));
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
    sim.resize();
  };
  addEventListener('resize', resize);
  if ('ResizeObserver' in window) new ResizeObserver(resize).observe(document.querySelector('main')!);
  host.watch((update) => {
    if (update.type === 'health') {
      phones = update.phones;
      offline = update.offline;
      loaded.cameras = update.phones;
      sensors = update.sensors;
      if (!$('house').hidden) markSensors();
      record();
      fog.update();
      if (editor.cameras) showCameras();
    } else if (update.type === 'still') {
      gotStill(update.deviceId, update.still);
    } else if (update.type === 'boxes') {
      living.sighting(update);
    } else if (update.type === 'replay') {
      // The app shows this page under a video of the event.
      document.body.classList.add('replay');
      try {
        if ($('house').hidden) $('show3d').click();
        living.startRecording(update);
      } catch {
        say("This device can't show 3D graphics.");
      }
    } else if (update.type === 'clock') {
      living.seek(update.at);
    } else if (history.push({ plan: update.plan, placements: update.placements })) {
      // Saved on another phone of the owner's.
      refresh();
      if (editor.cameras) camera.refresh();
      fog.update();
      path.changed();
    }
  });
  setInterval(record, 10_000);
  record();
  refresh();
  editor.fit();
  say(broken);
  if (!plan().rooms.length && !broken) open('helpBox', true);
  document.body.dataset.ready = 'true';
}

start().catch((error) => {
  $('message').textContent = `The house plan couldn't start: ${String(error)}`;
});
