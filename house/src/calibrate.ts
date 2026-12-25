/** The calibration screen: four floor points marked in the picture and on the plan, and a fifth to test them. */
import { tidy, type Point } from './geometry';
import { homography, MAX_ERROR_METRES, testError } from './people';
import type { Placement } from './placement';
import type { Plan } from './plan';

export type Still = { image: string; width: number; height: number };

const SVG = 'http://www.w3.org/2000/svg';
const COLOURS = ['#ff7a45', '#ffd166', '#50c878', '#5ec8e0', '#fff'];

const el = <K extends keyof HTMLElementTagNameMap>(tag: K, text = '') => Object.assign(document.createElement(tag), { textContent: text });
function shape(tag: string, values: Record<string, string | number>) {
  const made = document.createElementNS(SVG, tag);
  for (const [key, value] of Object.entries(values)) made.setAttribute(key, String(value));
  return made;
}

export function calibrate(
  holder: HTMLElement, plan: Plan, camera: Placement, name: string, still: Still, save: (p: Placement) => void,
) {
  let picture: Point[] = [];
  let floor: Point[] = [];
  let next: Point | null = null;

  const close = () => {
    holder.hidden = true;
    holder.replaceChildren();
  };

  function draw() {
    const words = el('div');
    const five = floor.length === 5;
    const error = five ? testError({ picture: picture.slice(0, 4), floor: floor.slice(0, 4) }, picture[4]!, floor[4]!) : 0;
    const badFour = floor.length >= 4 && !homography(picture.slice(0, 4), floor.slice(0, 4));
    words.textContent = badFour
      ? 'Those points are too close to one line. Start again with four that are far apart.'
      : five
        ? error <= MAX_ERROR_METRES
          ? `The test point is out by ${error.toFixed(2)} m. That is good enough.`
          : `The test point is out by ${error === Infinity ? 'a lot' : `${error.toFixed(2)} m`}. Start again, and mark points where the floor is clear.`
        : `${floor.length === 4 ? 'Test point' : `Point ${floor.length + 1} of 4`}: ${next
          ? 'now tap the same spot on the plan.'
          : `tap a spot on the floor in the picture.${floor.length ? '' : ' Choose four far apart, not all in one line.'}`}`;

    const view = shape('svg', { viewBox: `0 0 1 ${still.height / still.width}`, id: 'still' });
    view.append(shape('image', { href: still.image, width: 1, height: still.height / still.width }));
    [...picture, ...(next ? [next] : [])].forEach(([u, v], i) =>
      view.append(shape('circle', { cx: u, cy: (v * still.height) / still.width, r: 0.015, fill: COLOURS[i]! })));
    view.addEventListener('click', (e) => {
      if (next || five || badFour) return;
      const box = view.getBoundingClientRect();
      next = [tidy((e.clientX - box.left) / box.width), tidy((e.clientY - box.top) / box.height)];
      draw();
    });

    const points = plan.rooms.flatMap((r) => r.polygon);
    const [minX, minY] = [Math.min(...points.map((p) => p[0])) - 0.3, Math.min(...points.map((p) => p[1])) - 0.3];
    const [width, height] = [Math.max(...points.map((p) => p[0])) - minX + 0.3, Math.max(...points.map((p) => p[1])) - minY + 0.3];
    const map = shape('svg', { viewBox: `${minX} ${minY} ${width} ${height}`, id: 'calibrationPlan' }) as SVGSVGElement;
    for (const room of plan.rooms) map.append(shape('polygon', { points: room.polygon.join(' '), fill: '#2b3648', stroke: '#cdd', 'stroke-width': 0.06 }));
    for (const o of plan.openings) map.append(shape('line', { x1: o.from[0], y1: o.from[1], x2: o.to[0], y2: o.to[1], stroke: '#c98a4b', 'stroke-width': 0.14 }));
    for (const o of plan.obstacles) map.append(shape('polygon', { points: o.polygon.join(' '), fill: '#667' }));
    map.append(shape('circle', { cx: camera.position[0], cy: camera.position[1], r: 0.15, fill: '#fff' }));
    floor.forEach(([x, y], i) => map.append(shape('circle', { cx: x, cy: y, r: 0.1, fill: COLOURS[i]! })));
    map.addEventListener('click', (e) => {
      if (!next) return;
      const matrix = map.getScreenCTM();
      if (!matrix) return;
      const at = new DOMPoint(e.clientX, e.clientY).matrixTransform(matrix.inverse());
      picture = [...picture, next];
      floor = [...floor, [tidy(at.x), tidy(at.y)]];
      next = null;
      draw();
    });

    const row = el('div');
    row.className = 'row';
    const button = (text: string, act: () => void) => {
      const b = el('button', text);
      b.onclick = act;
      row.append(b);
    };
    if (five && error <= MAX_ERROR_METRES) {
      button('Save calibration', () => {
        const { position, height, yaw, pitch } = camera;
        save({
          ...camera,
          calibration: {
            picture: picture.slice(0, 4), floor: floor.slice(0, 4), width: still.width, height: still.height,
            pose: { position, height, yaw, pitch }, at: Date.now(),
          },
        });
        close();
      });
    }
    button('Start again', () => {
      picture = [];
      floor = [];
      next = null;
      draw();
    });
    button('Cancel', close);
    holder.replaceChildren(el('b', `Calibrate ${name}`), words, view, map, row);
    holder.hidden = false;
  }
  draw();
}

/** A made-up picture of a floor for trying this in a browser, where there is no camera. */
export function pretendStill(): Still {
  const canvas = document.createElement('canvas');
  [canvas.width, canvas.height] = [640, 480];
  const c = canvas.getContext('2d')!;
  c.fillStyle = '#556';
  c.fillRect(0, 0, 640, 480);
  c.fillStyle = '#865';
  c.fillRect(0, 160, 640, 320);
  c.strokeStyle = '#a98';
  for (let i = -8; i <= 8; i++) {
    c.beginPath();
    c.moveTo(320 + i * 20, 160);
    c.lineTo(320 + i * 140, 480);
    c.stroke();
  }
  c.fillStyle = '#fff';
  c.font = '20px sans-serif';
  c.fillText('A made-up picture, not a camera', 170, 80);
  return { image: canvas.toDataURL(), width: 640, height: 480 };
}
