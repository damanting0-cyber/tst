import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { test } from 'node:test';
import { setTimeout as wait } from 'node:timers/promises';
import { watchUpdates } from '../src/auto-update.js';
import { tmp } from './helpers.js';

test('봇 코드가 바뀌면 쉬고 있을 때만 다시 시작한다', async (t) => {
  const dir = tmp();
  fs.mkdirSync(path.join(dir, 'src'));
  fs.mkdirSync(path.join(dir, 'public'));
  fs.writeFileSync(path.join(dir, 'src/a.js'), '1');
  fs.writeFileSync(path.join(dir, 'package-lock.json'), '{}');
  let idle = false;
  let restarts = 0;
  let next = () => fs.writeFileSync(path.join(dir, 'public/app.js'), 'new'); // 화면만 바뀜
  const timer = watchUpdates({ dir, isIdle: () => idle, restart: () => restarts++, intervalMs: 30, update: async () => next() });
  t.after(() => { clearInterval(timer); fs.rmSync(dir, { recursive: true }); });
  idle = true;
  await wait(100);
  assert.equal(restarts, 0);
  idle = false;
  next = () => fs.writeFileSync(path.join(dir, 'src/a.js'), '2');
  await wait(100);
  assert.equal(restarts, 0, '재생 중에는 기다린다');
  idle = true;
  await wait(100);
  assert.ok(restarts > 0);
});
