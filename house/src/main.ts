import { WebGLRenderer } from 'three';
import { OrbitControls } from 'three/addons/controls/OrbitControls.js';
import { createScene } from './scene';

function start() {
  const { scene, camera } = createScene(innerWidth / innerHeight);
  const renderer = new WebGLRenderer({ antialias: true });
  renderer.setPixelRatio(Math.min(devicePixelRatio, 2));
  document.body.append(renderer.domElement);

  const controls = new OrbitControls(camera, renderer.domElement);
  const draw = () => renderer.render(scene, camera);
  // Draw only when something changes, to save battery on old phones.
  controls.addEventListener('change', draw);

  const resize = () => {
    camera.aspect = innerWidth / innerHeight;
    camera.updateProjectionMatrix();
    renderer.setSize(innerWidth, innerHeight);
    draw();
  };
  addEventListener('resize', resize);
  resize();
}

try {
  start();
} catch (error) {
  const message = document.createElement('p');
  message.id = 'error';
  message.textContent = `This device can't show 3D graphics: ${String(error)}`;
  document.body.append(message);
}
