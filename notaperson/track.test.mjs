// node track.test.mjs : 통신이 들쭉날쭉해도 상대가 끊기거나 튀지 않는지
import assert from 'node:assert';
import { Track } from './track.js';
import { rng, WALK, GRACE, FREEZE } from './sim.js';
function run(seed, net, stopAt) { // stopAt: 번개 뒤 멈추는 데 걸린 시간
  const R = rng(seed), S = [20], T = new Track(S, 14), out = [], q = []; let x = -10, z = 0, a = 1.5, hist = [], sent = 0, arrive = 0, wait = 0, walk = 3;
  const h = { x, z, yaw: 0, mv: 0 }; let caught = false;
  for (let t = 0; t < 40; t += 1 / 60) {
    if (walk > 0) walk -= 1 / 60; else if (wait > 0) wait -= 1 / 60; else if (R() < .5) { wait = 1 + R() * 3; walk = 0; if (R() < .6) walk = 2 + R() * 3; a = Math.atan2(-x, -z) + R() - .5; }
    let mv = walk > 0 ? 1 : 0; if (t > 18 && t < 20 + stopAt) mv = 1; else if (t >= 20 + stopAt && t < 23.2) mv = 0;
    if (mv) { x += Math.sin(a) * WALK / 60; z += Math.cos(a) * WALK / 60; if (Math.hypot(x, z) > 12) a = Math.atan2(-x, -z); }
    if (t - sent > .075) { sent = t; hist = [...hist, [t, x, z, mv]].slice(-14); if (R() > net.loss) { arrive = Math.max(arrive, t + net.base + R() * net.jit + (R() < .04 ? net.spike : 0)); q.push([arrive, hist]); } }
    while (q.length && q[0][0] <= t) T.push(q.shift()[1], t);
    const px = h.x, pz = h.z; T.step(h, t, 1 / 60); caught ||= T.caught; out.push({ t, v: Math.hypot(h.x - px, h.z - pz) * 60, mv: h.mv, err: Math.hypot(h.x - x, h.z - z) });
  }
  return { out, caught };
}
for (const [name, net] of Object.entries({ 좋음: { base: .05, jit: .03, spike: .1, loss: 0 }, 보통: { base: .2, jit: .12, spike: .3, loss: .05 }, 나쁨: { base: .35, jit: .25, spike: .5, loss: .15 } })) {
  let blips = 0, max = 0, slow = 0, n = 0;
  for (let s = 1; s <= 40; s++) {
    const { out, caught } = run(s, net, .4); assert(!caught, '제때 멈췄는데 들킴');
    assert(out.filter(o => o.t > 20.25 && o.t < 22.9).every(o => o.v < .01), '번개 중에 움직여 보임');
    assert(run(s, net, 1.6).caught, '움직였는데 안 들킴');
    let still = 9; for (const o of out) if (o.t > 4) { max = Math.max(max, o.v); if (o.mv) { n++; if (o.v < WALK * .8) slow++; if (still > 0 && still < .25) blips++; still = 0; } else still += 1 / 60; }
  }
  console.log(`${name}: 최고 속도 ${(max / WALK).toFixed(2)}배, 느려진 순간 ${(slow / n * 100).toFixed(1)}%, 뚝 끊김 ${(blips / 40).toFixed(2)}회/40초`);
  assert(max < WALK * 1.13); assert(slow / n < .04); assert(blips / 40 < .5);
}
