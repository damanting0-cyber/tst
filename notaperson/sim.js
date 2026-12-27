// 규칙과 군중 시뮬레이션. 화면과 무관한 순수 로직이라 node에서도 돌아간다.
// AI 군중의 동선은 (시드, 사건 목록, 시각)만으로 정해진다.
// 그래서 온라인에서도 군중 위치를 보내지 않고 양쪽 화면이 똑같이 움직인다.

export const N = 38;            // 전체 인원 (AI 36 + 사람 2)
export const HALF = 22.5;       // 광장 반폭
export const WALK = 2.2, RUN = 4.8;
export const NEED = 6;          // 볼일을 봐야 하는 장소 수
export const STAND = 5;         // 볼일에 필요한 정지 시간
export const BELL_DELAY = 3;    // 볼일 뒤 종이 울리기까지
export const FREEZE = 2.8;      // 번개 때 AI가 멈추는 시간
export const GRACE = 0.6;       // 번개 뒤 사람이 멈출 여유
export const LAST_BUS = 100;    // AI가 떠나기 시작하는 시각
export const END = 220;
export const REACH = 2.1, JAB = 0.35, COOL = 2.5;
export const MAX_UMB = 3;

export const PLACES = [
  { name: '분수',     x: 0,     z: -1,    or: 2.9, r: 5.2, c: '#2b8fd6' },
  { name: '어묵 트럭', x: -14.5, z: -13,   or: 2.5, r: 4.8, c: '#e2553d' },
  { name: '전화박스', x: 13.5,  z: -15,   or: 1.1, r: 3.6, c: '#b5304f' },
  { name: '자판기',   x: 18.5,  z: 1,     or: 1.2, r: 3.6, c: '#3f6fc4' },
  { name: '꽃집',     x: 12.5,  z: 13.5,  or: 1.9, r: 4.3, c: '#d6609a' },
  { name: '정류장',   x: -1,    z: 19.5,  or: 1.3, r: 4.0, c: '#1f8a78' },
  { name: '벤치',     x: -11.5, z: 9,     or: 1.2, r: 3.7, c: '#9a6236' },
  { name: '게시판',   x: -19,   z: -1.5,  or: 1.1, r: 3.5, c: '#6a55b8' },
];
const LAMPS = [[-7, -8], [8, -8], [7, 7], [-5, 14], [-20, 16], [20, -9], [20, 19], [-21, -20]];
export const TREES = [[4, -18], [-4, -20], [-17, 18], [19, 9], [6, 20.5], [-21, -8]];
export const LAMP_POS = LAMPS;
export const OBST = [
  ...PLACES.map(p => ({ x: p.x, z: p.z, r: p.or })),
  ...LAMPS.map(([x, z]) => ({ x, z, r: 0.35 })),
  ...TREES.map(([x, z]) => ({ x, z, r: 0.7 })),
];

export function rng(a) {
  a >>>= 0;
  return () => {
    a = (a + 0x6D2B79F5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
const mix = (a, b, c = 0) => (Math.imul(a ^ 0x9E3779B9, 2654435761) ^ Math.imul(b + 11, 1597334677) ^ Math.imul(c + 7, 3812015801)) >>> 0;
const clamp = (v, a, b) => v < a ? a : v > b ? b : v;
const hyp = Math.hypot;
export const inZone = (p, x, z) => hyp(x - PLACES[p].x, z - PLACES[p].z) <= PLACES[p].r;

function free(x, z, pad = 0.55) {
  if (Math.abs(x) > HALF || Math.abs(z) > HALF) return false;
  return OBST.every(o => hyp(x - o.x, z - o.z) > o.r + pad);
}
export function randPoint(R) {
  for (let k = 0; k < 40; k++) {
    const x = (R() * 2 - 1) * (HALF - 1), z = (R() * 2 - 1) * (HALF - 1);
    if (free(x, z)) return [x, z];
  }
  return [5, 10];
}
export function zonePoint(R, p) {
  const P = PLACES[p];
  for (let k = 0; k < 40; k++) {
    const a = R() * 6.2832, d = P.or + 0.6 + R() * (P.r - P.or - 0.9);
    const x = P.x + Math.sin(a) * d, z = P.z + Math.cos(a) * d;
    if (free(x, z)) return [x, z];
  }
  return [P.x, P.z + P.or + 0.7];
}
// 장애물을 돌아가는 경유점 목록
export function route(x0, z0, x1, z1, depth = 0) {
  if (depth < 5) {
    const dx = x1 - x0, dz = z1 - z0, L = hyp(dx, dz) || 1;
    let best = null, bt = 9;
    for (const o of OBST) {
      const t = ((o.x - x0) * dx + (o.z - z0) * dz) / (L * L);
      if (t <= 0.01 || t >= 0.99) continue;
      const d = hyp(x0 + dx * t - o.x, z0 + dz * t - o.z);
      if (d < o.r + 0.4 && t < bt) { bt = t; best = o; }
    }
    if (best) {
      const s = ((best.x - x0) * dz - (best.z - z0) * dx) > 0 ? -1 : 1;
      const R = best.r + 0.95;
      const mx = clamp(best.x + s * dz / L * R, -HALF, HALF), mz = clamp(best.z - s * dx / L * R, -HALF, HALF);
      if (hyp(mx - x0, mz - z0) > 0.3 && hyp(mx - x1, mz - z1) > 0.3)
        return [...route(x0, z0, mx, mz, depth + 1), ...route(mx, mz, x1, z1, depth + 1)];
    }
  }
  return [[x1, z1]];
}

export class Round {
  constructor(seed) {
    this.seed = seed;
    const R = rng(mix(seed, 1));
    this.strikes = [];
    for (let t = 22 + R() * 8; t < END - 8; t += 25 + R() * 10) this.strikes.push(t);
    const ids = [...Array(N).keys()];
    for (let i = N - 1; i > 0; i--) { const j = Math.floor(R() * (i + 1)); [ids[i], ids[j]] = [ids[j], ids[i]]; }
    this.who = [ids[0], ids[1]];                 // 사람이 들어간 우비 번호
    this.leaveAt = Array(N).fill(Infinity);
    ids.slice(2).forEach((id, k) => this.leaveAt[id] = LAST_BUS + k * 2.4);
    this.lag = ids.map(() => 0.05 + R() * 0.3);
    this.start = ids.map(() => R() < 0.6 ? zonePoint(R, Math.floor(R() * 8)) : randPoint(R));
    // 두 사람은 멀리 떨어져 시작한다
    const [a, b] = this.who;
    for (let k = 0; k < 60 && hyp(this.start[a][0] - this.start[b][0], this.start[a][1] - this.start[b][1]) < 18; k++) this.start[b] = randPoint(R);
    this.kills = [];                             // {t, by, target, x, z}
    this.H = this.who.map(id => ({
      id, x: this.start[id][0], z: this.start[id][1], yaw: R() * 6.28, mv: 0, umb: 2,
      done: [], prog: 0, zone: -1, still: 0, atk: null, act: 0, actT: -9, dead: Infinity, pity: false,
    }));
    this.build();
  }
  tau(i, t) {
    let v = t;
    for (const s of this.strikes) { const d = t - s - this.lag[i]; if (d <= 0) break; v -= Math.min(d, FREEZE); }
    return v;
  }
  build() {
    this.legs = [];
    for (let i = 0; i < N; i++) this.legs.push(this.who.includes(i) ? null : this.plan(i));
  }
  plan(i) {
    let R = rng(mix(this.seed, 100 + i)), [x, z] = this.start[i], tau = 0, last = -1, leaving = false, queue = [];
    const out = [], die = this.kills.find(k => k.target === i);
    const ints = this.kills.filter(k => k.target !== i).map((k) => ({ tau: this.tau(i, k.t), k, n: Math.round(k.t * 1000) }));
    ints.push({ tau: this.tau(i, this.leaveAt[i]), leave: true });
    ints.sort((a, b) => a.tau - b.tau);
    const dieTau = die ? this.tau(i, die.t) : Infinity;
    let cx = x, cz = z;                          // 대기열 끝 위치
    const go = (tx, tz, sp) => { for (const [a, b] of route(cx, cz, tx, tz)) { queue.push({ x: a, z: b, sp }); cx = a; cz = b; } };
    const wait = (d, act = 0, look = -1) => queue.push({ d, act, look });
    const next = () => {
      cx = x; cz = z;
      if (leaving) { const p = zonePoint(R, 5); go(p[0], p[1], WALK); wait(0.4 + R()); go(p[0] * 0.3 + 5 * 0.7, HALF, WALK); queue.push({ gone: true }); return; }
      let tx, tz, pl = -1;
      if (R() < 0.74) { do pl = Math.floor(R() * 8); while (pl === last); last = pl; [tx, tz] = zonePoint(R, pl); }
      else [tx, tz] = randPoint(R);
      const q = R();
      if (q < 0.2) { const f = 0.3 + R() * 0.4; go(cx + (tx - cx) * f + R() - 0.5, cz + (tz - cz) * f + R() - 0.5, WALK); wait(0.5 + R() * 1.6); }
      if (q > 0.92) { const p = randPoint(R); go(cx + (p[0] - cx) * 0.4, cz + (p[1] - cz) * 0.4, WALK); wait(0.3 + R() * 0.6); }
      go(tx, tz, WALK);
      if (pl >= 0) {
        wait(1.5 + R() * 3, 0, pl);
        if (R() < 0.4) wait(1.8, 1 + Math.floor(R() * 3), pl);
        wait(1 + R() * 3, 0, pl);
      } else wait(R() * 2.5, R() < 0.3 ? 1 + Math.floor(R() * 3) : 0);
    };
    let yaw = R() * 6.28;
    wait(R() * 5);
    while (tau < END + 10) {
      if (!queue.length) next();
      const q = queue.shift();
      if (q.gone) { out.push({ a: tau, b: Infinity, x0: x, z0: z, x1: x, z1: z, yaw, mv: 0, act: 0, gone: true }); break; }
      let b, x1 = x, z1 = z, mv = 0;
      if (q.d !== undefined) { b = tau + q.d; if (q.look >= 0) yaw = Math.atan2(PLACES[q.look].x - x, PLACES[q.look].z - z); }
      else {
        const L = hyp(q.x - x, q.z - z); if (L < 0.01) continue;
        b = tau + L / q.sp; x1 = q.x; z1 = q.z; mv = q.sp > WALK ? 2 : 1; yaw = Math.atan2(x1 - x, z1 - z);
      }
      const leg = { a: tau, b, x0: x, z0: z, x1, z1, yaw, mv, act: q.act || 0 };
      let cut = null;
      while (ints.length && ints[0].tau < b) {
        const it = ints.shift(), f = clamp((it.tau - tau) / (b - tau || 1), 0, 1), px = x + (x1 - x) * f, pz = z + (z1 - z) * f;
        if (it.leave) { leaving = true; cut = { it, px, pz }; break; }
        if (hyp(px - it.k.x, pz - it.k.z) < 9) { cut = { it, px, pz }; break; }
      }
      if (cut) { leg.b = Math.max(tau, cut.it.tau); leg.x1 = cut.px; leg.z1 = cut.pz; }
      if (dieTau <= leg.b) {
        const f = clamp((dieTau - tau) / (leg.b - tau || 1), 0, 1);
        leg.x1 = x + (leg.x1 - x) * f; leg.z1 = z + (leg.z1 - z) * f; leg.b = dieTau; out.push(leg);
        out.push({ a: dieTau, b: Infinity, x0: leg.x1, z0: leg.z1, x1: leg.x1, z1: leg.z1, yaw, mv: 0, act: 0, dead: true });
        break;
      }
      out.push(leg); tau = leg.b; x = leg.x1; z = leg.z1;
      if (cut) {
        queue = []; cx = x; cz = z;
        if (cut.it.k) {                          // 비명을 듣고 흩어진다
          R = rng(mix(this.seed, 5000 + i, cut.it.n));
          wait(0.12 + R() * 0.3);
          const a = Math.atan2(x - cut.it.k.x, z - cut.it.k.z) + (R() - 0.5) * 1.6, d = 7 + R() * 9;
          go(clamp(x + Math.sin(a) * d, -HALF, HALF), clamp(z + Math.cos(a) * d, -HALF, HALF), RUN);
          wait(0.4 + R() * 1.5);
        }
      }
    }
    return out;
  }
  // i번 우비의 t초 때 상태
  actor(i, t) {
    const h = this.H[0].id === i ? this.H[0] : this.H[1].id === i ? this.H[1] : null;
    if (h) return { x: h.x, z: h.z, yaw: h.yaw, mv: h.mv, act: t - h.actT < 1.8 ? h.act : 0, dead: t >= h.dead, gone: false };
    const tau = this.tau(i, t), L = this.legs[i];
    let lo = 0, hi = L.length - 1;
    while (lo < hi) { const m = (lo + hi + 1) >> 1; if (L[m].a <= tau) lo = m; else hi = m - 1; }
    const g = L[lo], f = g.b === Infinity || g.b <= g.a ? 0 : clamp((tau - g.a) / (g.b - g.a), 0, 1);
    const ice = this.frozen(t, this.lag[i]);
    return { x: g.x0 + (g.x1 - g.x0) * f, z: g.z0 + (g.z1 - g.z0) * f, yaw: g.yaw, mv: ice ? 0 : g.mv, act: ice ? 0 : g.act, dead: !!g.dead, gone: !!g.gone };
  }
  frozen(t, lag = 0) { return this.strikes.some(s => t >= s + lag && t < s + lag + FREEZE); }
  // 유예가 끝난 뒤의 번개 구간: 이때 움직이면 물보라가 튄다
  exposed(t) { return this.strikes.some(s => t >= s + GRACE && t < s + FREEZE); }
  crowd(t) { let n = 0; for (let i = 0; i < N; i++) if (!this.who.includes(i)) { const a = this.actor(i, t); if (!a.dead && !a.gone) n++; } return n; }

  move(k, dx, dz, run, dt, t) {
    const h = this.H[k]; if (t >= h.dead || t < 0) { h.mv = 0; return; }
    const L = hyp(dx, dz);
    if (L > 0.15 && !(h.atk && t < h.atk.t + 0.6)) {
      const sp = run ? RUN : WALK;
      h.x += dx / L * sp * dt; h.z += dz / L * sp * dt; h.yaw = Math.atan2(dx, dz); h.mv = run ? 2 : 1; h.actT = -9;
    } else h.mv = 0;
    for (const o of OBST) { const ex = h.x - o.x, ez = h.z - o.z, d = hyp(ex, ez) || 0.01, m = o.r + 0.35; if (d < m) { h.x = o.x + ex / d * m; h.z = o.z + ez / d * m; } }
    h.x = clamp(h.x, -HALF, HALF); h.z = clamp(h.z, -HALF, HALF);
    // 볼일
    let p = -1; for (let q = 0; q < 8; q++) if (inZone(q, h.x, h.z)) p = q;
    h.zone = p;
    if (p >= 0 && !h.mv && !h.done.some(d => d.p === p)) {
      h.prog += dt;
      if (h.prog >= STAND) { h.done.push({ p, t }); h.umb = Math.min(MAX_UMB, h.umb + 1); h.prog = 0; }
    } else h.prog = 0;
    if (t > 192 && !h.pity) { h.pity = true; h.umb = Math.max(1, h.umb); }
  }
  // 지금 찌르면 맞을 상대
  aim(k, t) {
    const h = this.H[k]; let best = -1, bs = 9;
    for (let i = 0; i < N; i++) {
      if (i === h.id) continue;
      const a = this.actor(i, t); if (a.dead || a.gone) continue;
      const ex = a.x - h.x, ez = a.z - h.z, d = hyp(ex, ez); if (d > REACH) continue;
      const off = Math.abs(Math.atan2(Math.sin(Math.atan2(ex, ez) - h.yaw), Math.cos(Math.atan2(ex, ez) - h.yaw)));
      if (d > 0.6 && off > 1.15) continue;
      const s = d + off * 0.9; if (s < bs) { bs = s; best = i; }
    }
    return best;
  }
  attack(k, t) {
    const h = this.H[k];
    if (t < 0 || t >= h.dead || h.umb < 1 || (h.atk && t < h.atk.t + COOL)) return false;
    const target = this.aim(k, t); if (target < 0) return false;
    const a = this.actor(target, t);
    h.yaw = Math.atan2(a.x - h.x, a.z - h.z); h.atk = { t, target, hit: false }; h.actT = -9;
    return true;
  }
  // 찌르기 판정. 맞으면 사건을 돌려준다
  resolve(k, t) {
    const h = this.H[k], q = h.atk;
    if (!q || q.hit || t < q.t + JAB) return null;
    q.hit = true;
    if (h.dead <= t) return null;
    const a = this.actor(q.target, t);
    if (a.dead || a.gone || hyp(a.x - h.x, a.z - h.z) > REACH + 0.7) return null;
    // 온라인 상대와 똑같은 값으로 군중을 계산하도록 여기서 반올림한다
    const f = v => Math.round(v * 1000) / 1000, ev = { t: f(t), by: k, target: q.target, x: f(a.x), z: f(a.z) };
    if (!this.who.includes(q.target)) h.umb--;
    this.addKill(ev); return ev;
  }
  addKill(ev) {
    this.kills.push(ev); this.kills.sort((a, b) => a.t - b.t || a.by - b.by);
    const v = this.who.indexOf(ev.target);
    if (v >= 0) this.H[v].dead = Math.min(this.H[v].dead, ev.t);
    this.build();
  }
  gesture(k, t) { const h = this.H[k]; if (t < 0 || h.mv || t - h.actT < 1.8) return; h.act = h.act % 3 + 1; h.actT = t; }
  // 승패: {w: 0|1|-1, why, t} 또는 null
  outcome(t) {
    const c = [];
    for (const k of this.kills) if (k.target === this.who[1 - k.by]) c.push({ w: k.by, why: 'kill', t: k.t });
    this.H.forEach((h, k) => { if (h.done.length >= NEED) c.push({ w: k, why: 'errand', t: h.done[NEED - 1].t }); });
    if (c.length) return c.sort((a, b) => a.t - b.t || a.w - b.w)[0];
    if (t < END) return null;
    const d = this.H[0].done.length - this.H[1].done.length;
    return { w: d > 0 ? 0 : d < 0 ? 1 : -1, why: 'time', t: END };
  }
}

// 혼자 할 때의 상대. 사람이 볼 수 있는 단서만 쓴다 (정답 번호를 보지 않는다).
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
    const { r, R, o } = this, h = r.H[this.k], foe = r.H[1 - this.k], out = { dx: 0, dz: 0, run: false, attack: false, gesture: false };
    if (t < 0) return out;
    const calm = !r.kills.some(k => t - k.t < 5.5), ice = r.exposed(t);
    const n = this.count = (this.count || 0) + 1;
    if (n % 6 === 0) {                           // 주변 관찰
      let alive = 0; const D = dt * 6;
      for (let i = 0; i < N; i++) {
        if (i === h.id) continue;
        const a = r.actor(i, t); if (a.dead || a.gone) { this.sus[i] = 0; continue; }
        alive++;
        const d = hyp(a.x - h.x, a.z - h.z);
        if (d < o.see) {
          if (a.mv === 2 && calm) this.sus[i] += 1.3 * o.skill * D;
          if (a.mv && ice) this.sus[i] += 2.4 * o.skill * D;
        }
        this.sus[i] = Math.max(0, this.sus[i] - 0.025 * D);
      }
      if (alive < 7) for (let i = 0; i < N; i++) if (i !== h.id && this.sus[i] >= 0) { const a = r.actor(i, t); if (!a.dead && !a.gone && a.z < 16) this.sus[i] += 0.35 * D; }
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
      out.run = (this.huntT > 9 && d < 9) || this.alive < 3 || !calm;
      this.wait = 0; this.goal = -1;
    } else {
      if (this.hunt >= 0) { this.hunt = -1; this.path = []; }
      if (this.wait > 0) { this.wait -= dt; if (this.goal < 0 && R() < 0.12 * dt) out.gesture = true; return out; }
      if (!this.path.length) {
        if (this.goal >= 0) { this.goal = -1; }
        const todo = PLACES.map((_, i) => i).filter(i => !h.done.some(d => d.p === i));
        if (!this.wander && R() < 0.35 + o.loiter * 0.05) { this.wander = true; const p = R() < 0.6 ? zonePoint(R, Math.floor(R() * 8)) : randPoint(R); this.go(...p); this.after = 1 + R() * o.loiter; }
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
