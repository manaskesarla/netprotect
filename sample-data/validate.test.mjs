import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { check, checkReferences, validateAll } from './validate.mjs';

test('every good sample passes', () => {
  assert.deepEqual(validateAll().problems, []);
});

test('a broken sample fails with a clear message', () => {
  const broken = JSON.parse(readFileSync(new URL('./broken/device.json', import.meta.url), 'utf8'));
  const problems = check('device', broken, 'broken/device.json').join('\n');
  assert.match(problems, /broken\/device\.json\/role must be equal to one of the allowed values/);
  assert.match(problems, /broken\/device\.json\/deviceId must match pattern/);
});

test('a reference to something that does not exist fails', () => {
  const { all } = validateAll();
  const placement = { ...all.placements[0], deviceId: 'dev_nope' };
  assert.deepEqual(checkReferences({ ...all, placements: [placement] }), ['unknown deviceId "dev_nope"']);
});
