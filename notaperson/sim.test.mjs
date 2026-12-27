// node sim.test.mjs : 규칙 검사와 봇끼리 붙인 밸런스 통계
import assert from 'node:assert';
import { Round, N, END, OBST, HALF, STAND, NEED, zonePoint, rng, LAST_BUS } from './sim.js';
import { Bot } from './bot.mjs';

// 결정성: 사건이 다른 순서로 도착해도 군중 위치가 같다
{
  const ev = [{ t: 20, by: 0, x: 1, z: 4 }, { t: 41, by: 1, x: -8, z: 2 }];
  const a = new Round(77), b = new Round(77), npc = [...Array(N).keys()].filter(i => !a.who.includes(i));
  ev[0].target = npc[0]; ev[1].target = npc[1];
  a.addKill(ev[0]); a.addKill(ev[1]); b.addKill(ev[1]); b.addKill(ev[0]);
  for (let t = 0; t < 120; t += 3.7) for (const i of npc) assert.deepEqual(a.actor(i, t), b.actor(i, t));
}
// 군중: 순간이동 없음, 경계 안, 번개 때 정지, 막차 뒤 전원 퇴장
let stuck = 0, steps = 0;
for (let s = 1; s < 25; s++) {
  const r = new Round(s * 991);
  for (let i = 0; i < N; i++) {
    if (r.who.includes(i)) continue;
    let p = r.actor(i, 0);
    for (let t = 0.1; t < END; t += 0.1) {
      const q = r.actor(i, t), d = Math.hypot(q.x - p.x, q.z - p.z);
      assert(d < 0.3, `jump ${d}`); assert(Math.abs(q.x) <= HALF + .01 && Math.abs(q.z) <= HALF + .01);
      if (r.exposed(t)) assert.equal(q.mv, 0);
      steps++; if (OBST.some(o => Math.hypot(q.x - o.x, q.z - o.z) < o.r)) stuck++;
      p = q;
    }
  }
  assert(r.crowd(LAST_BUS - 1) === N - 2); assert.equal(r.crowd(END - 1), 0);
}
console.log('장애물 관통 비율', (stuck / steps * 100).toFixed(2) + '%');
assert(stuck / steps < 0.01);
// 볼일을 다 본 승리
{
  const r = new Round(5), R = rng(3); let t = 0;
  for (let p = 0; p < NEED; p++) { [r.H[0].x, r.H[0].z] = zonePoint(R, p); for (let k = 0; k < (STAND + .1) * 60; k++) r.move(0, 0, 0, 1 / 60, t += 1 / 60); }
  assert.deepEqual([r.outcome(t).w, r.outcome(t).why], [0, 'errand']); assert.equal(r.H[0].umb, 3);
}
// 봇 대결
export function play(seed, la, lb) {
  const r = new Round(seed), b = [new Bot(r, 0, la, seed + 1), new Bot(r, 1, lb, seed + 2)], dt = 1 / 30;
  for (let t = 0; ; t += dt) {
    for (const k of [0, 1]) { const i = b[k].update(dt, t); r.move(k, i.dx, i.dz, dt, t); if (i.attack) r.attack(k, t); r.resolve(k, t); }
    const o = r.outcome(t); if (o) return { ...o, wrong: r.kills.filter(k => !r.who.includes(k.target)).length };
  }
}
for (const [a, b] of [['easy', 'easy'], ['normal', 'normal'], ['hard', 'hard'], ['easy', 'hard'], ['normal', 'hard']]) {
  const g = []; for (let s = 1; s <= 60; s++) g.push(play(s * 7919, a, b));
  const c = k => g.filter(k).length;
  console.log(`${a} vs ${b}: 승 ${c(x => x.w === 0)}:${c(x => x.w === 1)} 무 ${c(x => x.w < 0)} | 처치 ${c(x => x.why === 'kill')} 볼일 ${c(x => x.why === 'errand')} 시간 ${c(x => x.why === 'time')} | 평균 ${(g.reduce((s, x) => s + x.t, 0) / 60).toFixed(0)}초, 오인 ${(g.reduce((s, x) => s + x.wrong, 0) / 60).toFixed(1)}`);
}
