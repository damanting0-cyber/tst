// 밸런스 검사용 봇. 게임에는 들어가지 않는다. 사람이 볼 수 있는 단서만 쓴다.
import { N, PLACES, REACH, STAND, FREEZE, BELL_DELAY, rng, route, zonePoint, randPoint } from './sim.js';
const hyp = Math.hypot;

export const LEVELS = {
  easy:   { skill: 0.45, bell: 0.8,  slip: 0.55, thr: 3.4, loiter: 9, see: 13 },
  normal: { skill: 0.8,  bell: 1.15, slip: 0.3,  thr: 3.0, loiter: 7, see: 16 },
  hard:   { skill: 1.1,  bell: 1.35, slip: 0.12, thr: 2.9, loiter: 5, see: 18 },
};
export class Bot {
  constructor(round, k, level = 'normal', seed = Math.random() * 1e9) {
    this.r = round; this.k = k; this.o = LEVELS[level]; this.R = rng(seed);
    this.sus = Array(N).fill(0); this.path = []; this.wait = 1 + this.R() * 3; this.goal = -1; this.slip = 0; this.sIdx = -1; this.heard = 0; this.seen = 0; this.hunt = -1; this.huntT = 0;
  }
  go(x, z) { const h = this.r.H[this.k]; this.path = route(h.x, h.z, x, z); }
  update(dt, t) {
    const { r, R, o } = this, h = r.H[this.k], foe = r.H[1 - this.k], out = { dx: 0, dz: 0, attack: false };
    if (t < 0) return out;
    const ice = r.exposed(t);
    const n = this.count = (this.count || 0) + 1;
    if (n % 6 === 0) {                           // 주변 관찰
      let alive = 0; const D = dt * 6;
      for (let i = 0; i < N; i++) {
        if (i === h.id) continue;
        const a = r.actor(i, t); if (a.dead || a.gone) { this.sus[i] = 0; continue; }
        alive++;
        const d = hyp(a.x - h.x, a.z - h.z);
        if (d < o.see) {
          if (a.mv && ice) this.sus[i] += 2.4 * o.skill * D;
        }
        this.sus[i] = Math.max(0, this.sus[i] - 0.025 * D);
      }
      if (alive < 7) for (let i = 0; i < N; i++) if (i !== h.id && this.sus[i] >= 0) { const a = r.actor(i, t); if (!a.dead && !a.gone && a.z < 10) this.sus[i] += 0.35 * D; }
      this.alive = alive;
    }
    const bells = foe.done.filter(d => t >= d.t + BELL_DELAY);
    if (bells.length > this.heard) {             // 종소리: 근처에 있는 모두가 용의자
      const P = PLACES[bells[bells.length - 1].p]; this.heard = bells.length;
      for (let i = 0; i < N; i++) if (i !== h.id) { const a = r.actor(i, t); if (!a.dead && !a.gone && hyp(a.x - P.x, a.z - P.z) < P.r + 6) this.sus[i] += o.bell * (0.3 + 1.4 * R()); }
    }
    const fk = r.kills.filter(k => k.by !== this.k);
    if (fk.length > this.seen) {                 // 찌르는 모습을 봤다
      this.seen = fk.length; const k = fk[fk.length - 1];
      if (hyp(k.x - h.x, k.z - h.z) < o.see) this.sus[foe.id] += 4.2 * o.skill;
    }
    const s = r.strikes.findIndex(v => t >= v && t < v + FREEZE);
    if (s >= 0) {
      if (s !== this.sIdx) { this.sIdx = s; this.slip = 0.15 + R() * 0.35 + (R() < o.slip ? 0.5 + R() * 0.5 : 0); }
      if (t > r.strikes[s] + this.slip) return out;
    }
    // 추적
    let best = -1; for (let i = 0; i < N; i++) if (this.sus[i] > o.thr && (best < 0 || this.sus[i] > this.sus[best])) best = i;
    if (best >= 0 && h.umb > 0) {
      const a = r.actor(best, t);
      if (this.hunt !== best) { this.hunt = best; this.huntT = 0; this.rep = 0; }
      this.huntT += dt; this.rep -= dt;
      const d = hyp(a.x - h.x, a.z - h.z);
      if (d < REACH - 0.25) {
        out.dx = a.x - h.x; out.dz = a.z - h.z;
        if (r.aim(this.k, t) === best) { out.attack = true; if (h.atk && h.atk.target === best && h.atk.hit) this.sus[best] *= 0.8; }
        return out;
      }
      if (this.rep <= 0) { this.go(a.x, a.z); this.rep = 0.6; }
      this.wait = 0; this.goal = -1;
    } else {
      if (this.hunt >= 0) { this.hunt = -1; this.path = []; }
      if (this.wait > 0) { this.wait -= dt; return out; }
      if (!this.path.length) {
        if (this.goal >= 0) { this.goal = -1; }
        const todo = PLACES.map((_, i) => i).filter(i => !h.done.some(d => d.p === i));
        if (!this.wander && R() < 0.35 + o.loiter * 0.05) { this.wander = true; const p = R() < 0.6 ? zonePoint(R, Math.floor(R() * PLACES.length)) : randPoint(R); this.go(...p); this.after = 1 + R() * o.loiter; }
        else {
          this.wander = false;
          todo.sort((a, b) => hyp(PLACES[a].x - h.x, PLACES[a].z - h.z) - hyp(PLACES[b].x - h.x, PLACES[b].z - h.z));
          this.goal = todo[Math.floor(R() * Math.min(3, todo.length))] ?? 0; this.go(...zonePoint(R, this.goal)); this.after = STAND + 0.2 + R() * o.loiter;
        }
      }
    }
    while (this.path.length && hyp(this.path[0][0] - h.x, this.path[0][1] - h.z) < 0.2) { this.path.shift(); if (!this.path.length && this.hunt < 0) this.wait = this.after; }
    if (this.path.length) { out.dx = this.path[0][0] - h.x; out.dz = this.path[0][1] - h.z; }
    return out;
  }
}
