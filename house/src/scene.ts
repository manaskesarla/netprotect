import { BoxGeometry, Color, DirectionalLight, HemisphereLight, Mesh, MeshStandardMaterial, PerspectiveCamera, Scene } from 'three';

/** The scene without a renderer, so it can be tested without a screen. */
export function createScene(aspect: number) {
  const scene = new Scene();
  scene.background = new Color(0x10151c);

  const box = new Mesh(new BoxGeometry(1, 1, 1), new MeshStandardMaterial({ color: 0x3d8bfd }));
  box.name = 'box';

  const sun = new DirectionalLight(0xffffff, 2);
  sun.position.set(3, 5, 2);
  scene.add(box, sun, new HemisphereLight(0xffffff, 0x223044, 1));

  const camera = new PerspectiveCamera(50, aspect, 0.1, 100);
  camera.position.set(2, 1.6, 2.6);
  camera.lookAt(0, 0, 0);

  return { scene, camera, box };
}
