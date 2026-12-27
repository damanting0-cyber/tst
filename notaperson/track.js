// 상대(사람)의 움직임을 AI와 구별되지 않게 되살린다.
// 위치는 통신으로 들쭉날쭉 도착하므로 (1) 매번 최근 기록을 겹쳐 받아 빠진 것을 메우고,
// (2) 조금 늦춰 재생해 늦은 신호를 흡수하고, (3) 걷는 속도를 넘겨 따라잡지 않아 순간이동이 없다.
import { FREEZE, GRACE } from './sim.js';
const SPEED = [2.2, 2.2, 4.8], num = v => typeof v === 'number' && Number.isFinite(v);

export class Track {
  constructor(strikes, half, lag = 0.2) { this.S = strikes; this.half = half; this.lag = lag; this.b = []; this.delay = this.want = 0.6; this.going = 0; this.caught = false; }
  // list: [[t, x, z, mv], ...] 오래된 것부터. now: 받은 시각
  push(list, now) {
    let last = this.b.length ? this.b[this.b.length - 1][0] : -Infinity, fresh = false;
    const c = v => Math.max(-this.half, Math.min(this.half, v));
    for (const s of list.slice(-20)) if (Array.isArray(s) && s.length === 4 && s.every(num) && s[0] > last && s[0] < now + 3) { this.b.push([last = s[0], c(s[1]), c(s[2]), s[3] === 2 ? 2 : s[3] ? 1 : 0]); fresh = true; }
    if (fresh) this.want = Math.max(.5, Math.min(1.4, Math.max(now - last + .16, this.want - .0006))); // 가장 늦었던 신호에 맞춘다
    while (this.b.length > 120) this.b.shift();
  }
  at(t) {
    const b = this.b; let i = b.length - 1; while (i > 0 && b[i][0] > t) i--;
    const u = b[i], v = b[i + 1];
    if (v && t >= u[0]) { const f = (t - u[0]) / (v[0] - u[0]); return [u[1] + (v[1] - u[1]) * f, u[2] + (v[2] - u[2]) * f, v[3]]; }
    if (!v && u[3] && i > 0 && t > u[0]) { // 신호가 늦으면 가던 방향으로 잠깐 더 걷는다
      const p = b[i - 1], dx = u[1] - p[1], dz = u[2] - p[2], d = Math.hypot(dx, dz), k = d > .01 ? Math.min(.8, t - u[0]) * SPEED[u[3]] / d : 0; return [u[1] + dx * k, u[2] + dz * k, u[3]];
    }
    return [u[1], u[2], u[3]];
  }
  // h: 화면에 보일 상대. x, z, yaw, mv를 고친다
  step(h, t, dt) {
    if (!this.b.length) return;
    this.delay += Math.max(-.03 * dt, Math.min(.12 * dt, this.want - this.delay)); // 재생 속도가 티 나지 않을 만큼만 천천히 바꾼다
    let d = t - this.delay; this.caught = false;
    const p = this.at(d);
    // 번개: 제때 멈춘 사람은 AI처럼 바로 멈춰 보이고, 정말 움직인 사람만 (늦게라도) 들킨다
    for (const s of this.S) {
      if (d < s + FREEZE && this.moved(s, d)) this.caught = p[2] > 0;
      if (t >= s + this.lag && t < s + FREEZE + this.lag && !this.moved(s, d)) { h.mv = 0; this.going = 0; return; }
    }
    const ex = p[0] - h.x, ez = p[1] - h.z, e = Math.hypot(ex, ez), sp = SPEED[p[2]];
    if (e > 7) { h.x = p[0]; h.z = p[1]; return; }
    const v = e > .35 ? sp * 1.1 : p[2] ? sp * (1 + Math.max(-.12, Math.min(.12, (e - .12) * .8))) : sp;
    const step = Math.min(e, v * dt);
    if (e > (this.going ? .015 : .1)) { this.going = 1; h.x += ex / e * step; h.z += ez / e * step; h.yaw = Math.atan2(ex, ez); h.mv = p[2] || 1; }
    else { this.going = 0; h.mv = 0; }
  }
  // 번개 s의 유예가 끝난 뒤 (d까지의 기록에서) 움직였는가
  moved(s, d) { return this.b.some(q => q[0] > s + GRACE + .1 && q[0] < s + FREEZE - .05 && q[0] <= d && q[3]); }
}
