import { describe, expect, it } from 'vitest';
import { createScene } from '../src/scene';

describe('scene', () => {
  it('contains one box in front of the camera', () => {
    const { scene, camera, box } = createScene(1);
    expect(scene.getObjectByName('box')).toBe(box);
    expect(camera.position.distanceTo(box.position)).toBeGreaterThan(1);
  });
});
