// node sim.test.mjs : 규칙 검사와 봇끼리 붙인 밸런스 통계
import assert from 'node:assert';
import { Round, N, END, OBST, HALF, LAST_BUS } from './sim.js';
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
  assert(r.crowd(LAST_BUS - 1) === N - 2); assert.equal(r.crowd(END - 1), 6);
}
console.log('장애물 관통 비율', (stuck / steps * 100).toFixed(2) + '%');
assert(stuck / steps < 0.01);
// 돌아다니거나 서 있기만 해서는 이기지 못하고, 찌르면 이긴다
{
  const r = new Round(5); for (let t = 0; t < END; t += 1 / 30) r.move(0, 0, 0, 1 / 30, t);
  assert.equal(r.outcome(END - 1), null); assert(r.outcome(END).why !== 'kill');
  r.addKill({ t: 30, by: 1, target: r.who[0], x: 0, z: 0 }); assert.deepEqual([r.outcome(31).w, r.outcome(31).why], [1, 'kill']);
}
// 구역: 5초 있으면 차지, 주인인 시간 + 마지막 주인 점수로 승부
{
  const r = new Round(5), [a, b] = r.H, out = () => Object.assign(b, { x: 12, z: 12 }); let t = 0;
  const stay = (h, sec) => { for (const e = t + sec; t < e; t += 1 / 60) { h.x = 3.5; h.z = 0; r.move(h === a ? 0 : 1, 0, 0, 1 / 60, t); } };
  Object.assign(a, { x: 12, z: 0 }); r.move(0, 0, 0, 4, 1); assert.equal(r.caps.length, 0);
  stay(a, 5.1); assert.equal(r.zone(t).owner, 0); t = 80; stay(b, 5.1); assert.equal(r.zone(t).owner, 1);
  { const [x, y] = r.total(END); assert(Math.abs(x - 80) <= 1 && Math.abs(y - 85) <= 1, x + ' ' + y); } assert.equal(r.outcome(END).w, 1); assert.equal(r.outcome(END).why, 'zone'); // 20점이 뒤집는다
  const q = new Round(5); q.take(1, 85); q.take(0, 5); assert.deepEqual(q.total(END), [80, 85]); // 늦게 도착해도 같다
}
// 던지기: 멀리서 맞고, 가로막히면 앞사람이 맞고, 우산을 쓴다. 재채기: 25초마다
{
  const r = new Round(5), a = r.H[0], b = r.H[1], go = t0 => { let o = null; for (let t = t0; t < t0 + 2 && !o; t += 1 / 60) o = r.fly(0, t); return o; };
  r.actorOld = r.actor; r.actor = (i, t) => i === b.id ? { x: b.x, z: b.z, mv: 0 } : { x: 60, z: 60, mv: 0 };
  Object.assign(a, { x: -12, z: 10 }); Object.assign(b, { x: -4, z: 10 });
  assert(r.toss(0, 10, 0)); assert.equal(go(10), 'miss'); assert.equal(a.umb, 2); assert(!r.toss(0, 11, 0));
  assert(r.toss(0, 14, Math.PI / 2)); assert.equal(go(14), 'hit'); assert.equal(r.outcome(16).w, 0);
}
{
  const r = new Round(5), h = r.H[0], at = []; let last = null;
  for (let t = 0; t < 60; t += 1 / 60) { r.move(0, t > 21 ? Math.sin(t) : 0, t > 21 ? Math.cos(t) : 0, 1 / 60, t); if (h.noise !== last) { last = h.noise; at.push(Math.round(last.t)); } }
  assert.deepEqual(at, [25, 50]);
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
  console.log(`${a} vs ${b}: 승 ${c(x => x.w === 0)}:${c(x => x.w === 1)} 무 ${c(x => x.w < 0)} | 처치 ${c(x => x.why === 'kill')} 구역 ${c(x => x.why === 'zone')} 시간 ${c(x => x.why === 'time')} | 평균 ${(g.reduce((s, x) => s + x.t, 0) / 60).toFixed(0)}초, 오인 ${(g.reduce((s, x) => s + x.wrong, 0) / 60).toFixed(1)}`);
}
