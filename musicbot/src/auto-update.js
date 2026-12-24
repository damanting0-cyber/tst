// 켜 둔 채로 새 버전을 받는다. 화면(public/)은 받는 즉시 적용되고,
// 봇 코드가 바뀌면 노래가 안 나올 때 다시 시작한다.
import { execFile } from 'node:child_process';
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

const INTERVAL_MS = 5 * 60_000;

/** 다시 시작해야 적용되는 파일들의 지문 */
function fingerprint(dir) {
  const hash = crypto.createHash('sha256');
  const src = path.join(dir, 'src');
  for (const file of [...fs.readdirSync(src).sort().map((f) => path.join(src, f)), path.join(dir, 'package-lock.json')]) {
    hash.update(file).update(fs.readFileSync(file));
  }
  return hash.digest('hex');
}

const download = (dir) => new Promise((resolve) => {
  execFile('bash', [path.join(dir, 'start.sh'), 'update'], { timeout: 5 * 60_000 }, (err) => resolve(!err));
});

export function watchUpdates({ dir, isIdle, restart, intervalMs = INTERVAL_MS, update = download }) {
  const started = fingerprint(dir);
  let busy = false;
  let announced = false;
  const timer = setInterval(async () => {
    if (busy) return;
    busy = true;
    try {
      await update(dir);
      if (fingerprint(dir) === started) return;
      if (!announced) console.log('새 버전을 받았습니다. 노래가 안 나올 때 다시 시작합니다.');
      announced = true;
      if (isIdle()) restart();
    } catch (err) {
      console.warn('[업데이트 확인]', err.message); // 파일이 바뀌는 중이면 다음에 다시 본다
    } finally {
      busy = false;
    }
  }, intervalMs);
  timer.unref();
  return timer;
}
