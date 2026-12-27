// 규칙과 군중 시뮬레이션. 화면과 무관한 순수 로직이라 node에서도 돌아간다.
// AI 군중의 동선은 (시드, 사건 목록, 시각)만으로 정해진다.
// 그래서 온라인에서도 군중 위치를 보내지 않고 양쪽 화면이 똑같이 움직인다.

export const N = 20;            // 전체 인원 (AI 18 + 사람 2)
export const HALF = 14;         // 광장 반폭
export const WALK = 2.2;         // AI도 사람도 이 속도로만 걷는다
export const FREEZE = 2.8;      // 번개 때 AI가 멈추는 시간
export const GRACE = 0.6;       // 번개 뒤 사람이 멈출 여유
export const STAY = 6;
export const CENTER = 0.06; // AI가 가운데로 갈 확률. 이 값이면 구역 안에 평균 3명
export const LAST_BUS = 70;     // AI가 떠나기 시작하는 시각
export const END = 150;
export const REACH = 2.1, JAB = 0.35, COOL = 2.5;
export const WIND = 0.5, FLY = 12, RANGE = 11; // 던지기: 겨누는 시간, 날아가는 속도, 거리
export const SNEEZE = 25; // 이 간격마다 사람은 재채기를 한다
export const ZONE = { x: 0, z: 0, r: 5.4 }, TAKE = 5, BONUS = 20; // 가운데 구역: 차지하는 데 걸리는 초, 끝났을 때 주인이 받는 점수
export const UMB = 3;          // 우산 수 (AI를 찌르면 하나씩 부러진다)

export const PLACES = [
  { name: '분수',     x: 0,     z: 0,    or: 2.3, r: 4.2, c: '#2b8fd6' },
  { name: '어묵 트럭', x: -9.3,  z: -9,   or: 2.4, r: 4.4, c: '#e2553d' },
  { name: '자판기',   x: 11,    z: -7,   or: 1.2, r: 3.4, c: '#3f6fc4' },
  { name: '꽃집',     x: 9,     z: 8.5,  or: 1.9, r: 4.1, c: '#d6609a' },
  { name: '정류장',   x: -1,    z: 11.6, or: 1.3, r: 3.5, c: '#1f8a78' },
  { name: '벤치',     x: -10.3, z: 5.5,  or: 1.2, r: 3.4, c: '#9a6236' },
];
export const BUS_STOP = 4;
const LAMPS = [[-3.5, -6], [5, -5], [4, 5.5], [-5.5, 7], [-13, 13], [13.3, 2]];
export const TREES = [[1.5, -12], [6.5, -12.5], [-12.5, -1.5], [13, 13]];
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
    for (let t = 14 + R() * 6; t < END - 8; t += 16 + R() * 8) this.strikes.push(t);
    const ids = [...Array(N).keys()];
    for (let i = N - 1; i > 0; i--) { const j = Math.floor(R() * (i + 1)); [ids[i], ids[j]] = [ids[j], ids[i]]; }
    this.who = [ids[0], ids[1]];                 // 사람이 들어간 우비 번호
    this.leaveAt = Array(N).fill(Infinity);
    ids.slice(2 + STAY).forEach((id, k) => this.leaveAt[id] = LAST_BUS + k * 5); // STAY명은 끝까지 남아 숨을 곳이 된다
    this.lag = ids.map(() => 0.05 + R() * 0.3);
    this.start = ids.map(() => R() < 0.6 ? zonePoint(R, Math.floor(R() * PLACES.length)) : randPoint(R));
    // 두 사람은 멀리 떨어져 시작한다
    const [a, b] = this.who;
    for (let k = 0; k < 80 && hyp(this.start[a][0] - this.start[b][0], this.start[a][1] - this.start[b][1]) < 13; k++) this.start[b] = randPoint(R);
    this.caps = []; this.kills = [];                             // {t, by, target, x, z}
    this.H = this.who.map(id => ({
      id, x: this.start[id][0], z: this.start[id][1], yaw: R() * 6.28, mv: 0, umb: UMB, thr: null, beat: 1, noise: null, prog: 0,
      atk: null, dead: Infinity, pity: false,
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
    const go = (tx, tz) => { for (const [a, b] of route(cx, cz, tx, tz)) { queue.push({ x: a, z: b }); cx = a; cz = b; } };
    const wait = (d, look = -1) => queue.push({ d, look });
    const next = () => {
      cx = x; cz = z;
      if (leaving) { const p = zonePoint(R, BUS_STOP); go(p[0], p[1]); wait(0.4 + R()); go(p[0] * 0.3 + 4 * 0.7, HALF); queue.push({ gone: true }); return; }
      let tx, tz, pl = -1;
      if (R() < 0.74) { do pl = R() < CENTER ? 0 : 1 + Math.floor(R() * (PLACES.length - 1)); while (pl === last); last = pl; [tx, tz] = zonePoint(R, pl); }
      else [tx, tz] = randPoint(R);
      const q = R();
      if (q < 0.2) { const f = 0.3 + R() * 0.4; go(cx + (tx - cx) * f + R() - 0.5, cz + (tz - cz) * f + R() - 0.5); wait(0.5 + R() * 1.6); }
      if (q > 0.92) { const p = randPoint(R); go(cx + (p[0] - cx) * 0.4, cz + (p[1] - cz) * 0.4); wait(0.3 + R() * 0.6); }
      go(tx, tz);
      if (pl >= 0) {
        wait(2.5 + R() * 5.5, pl);
      } else wait(R() * 2.5);
    };
    let yaw = R() * 6.28;
    wait(R() * 5);
    while (tau < END + 10) {
      if (!queue.length) next();
      const q = queue.shift();
      if (q.gone) { out.push({ a: tau, b: Infinity, x0: x, z0: z, x1: x, z1: z, yaw, mv: 0, gone: true }); break; }
      let b, x1 = x, z1 = z, mv = 0;
      if (q.d !== undefined) { b = tau + q.d; if (q.look >= 0) yaw = Math.atan2(PLACES[q.look].x - x, PLACES[q.look].z - z); }
      else {
        const L = hyp(q.x - x, q.z - z); if (L < 0.01) continue;
        b = tau + L / WALK; x1 = q.x; z1 = q.z; mv = 1; yaw = Math.atan2(x1 - x, z1 - z);
      }
      const leg = { a: tau, b, x0: x, z0: z, x1, z1, yaw, mv };
      let cut = null;
      while (ints.length && ints[0].tau < b) {
        const it = ints.shift(), f = clamp((it.tau - tau) / (b - tau || 1), 0, 1), px = x + (x1 - x) * f, pz = z + (z1 - z) * f;
        if (it.leave) { leaving = true; cut = { it, px, pz }; break; }
        if (hyp(px - it.k.x, pz - it.k.z) < 7) { cut = { it, px, pz }; break; }
      }
      if (cut) { leg.b = Math.max(tau, cut.it.tau); leg.x1 = cut.px; leg.z1 = cut.pz; }
      if (dieTau <= leg.b) {
        const f = clamp((dieTau - tau) / (leg.b - tau || 1), 0, 1);
        leg.x1 = x + (leg.x1 - x) * f; leg.z1 = z + (leg.z1 - z) * f; leg.b = dieTau; out.push(leg);
        out.push({ a: dieTau, b: Infinity, x0: leg.x1, z0: leg.z1, x1: leg.x1, z1: leg.z1, yaw, mv: 0, dead: true });
        break;
      }
      out.push(leg); tau = leg.b; x = leg.x1; z = leg.z1;
      if (cut) {
        queue = []; cx = x; cz = z;
        if (cut.it.k) {                          // 비명을 듣고 흩어진다
          R = rng(mix(this.seed, 5000 + i, cut.it.n));
          wait(0.12 + R() * 0.3);
          const a = Math.atan2(x - cut.it.k.x, z - cut.it.k.z) + (R() - 0.5) * 1.6, d = 4 + R() * 6;
          go(clamp(x + Math.sin(a) * d, -HALF, HALF), clamp(z + Math.cos(a) * d, -HALF, HALF));
          wait(0.4 + R() * 1.5);
        }
      }
    }
    return out;
  }
  // i번 우비의 t초 때 상태
  actor(i, t) {
    const h = this.H[0].id === i ? this.H[0] : this.H[1].id === i ? this.H[1] : null;
    if (h) return { x: h.x, z: h.z, yaw: h.yaw, mv: h.mv, dead: t >= h.dead, gone: false };
    const tau = this.tau(i, t), L = this.legs[i];
    let lo = 0, hi = L.length - 1;
    while (lo < hi) { const m = (lo + hi + 1) >> 1; if (L[m].a <= tau) lo = m; else hi = m - 1; }
    const g = L[lo], f = g.b === Infinity || g.b <= g.a ? 0 : clamp((tau - g.a) / (g.b - g.a), 0, 1);
    const ice = this.frozen(t, this.lag[i]);
    return { x: g.x0 + (g.x1 - g.x0) * f, z: g.z0 + (g.z1 - g.z0) * f, yaw: g.yaw, mv: ice ? 0 : g.mv, dead: !!g.dead, gone: !!g.gone };
  }
  frozen(t, lag = 0) { return this.strikes.some(s => t >= s + lag && t < s + lag + FREEZE); }
  // 유예가 끝난 뒤의 번개 구간: 이때 움직이면 물보라가 튄다
  exposed(t) { return this.strikes.some(s => t >= s + GRACE && t < s + FREEZE); }
  crowd(t) { let n = 0; for (let i = 0; i < N; i++) if (!this.who.includes(i)) { const a = this.actor(i, t); if (!a.dead && !a.gone) n++; } return n; }

  move(k, dx, dz, dt, t) {
    const h = this.H[k]; if (t >= h.dead || t < 0) { h.mv = 0; return; }
    const L = hyp(dx, dz);
    if (L > 0.15 && !(h.atk && t < h.atk.t + 0.6) && !(h.thr && t < h.thr.t + WIND + .1)) {
      h.x += dx / L * WALK * dt; h.z += dz / L * WALK * dt; h.yaw = Math.atan2(dx, dz); h.mv = 1;
    } else h.mv = 0;
    for (const o of OBST) { const ex = h.x - o.x, ez = h.z - o.z, d = hyp(ex, ez) || 0.01, m = o.r + 0.35; if (d < m) { h.x = o.x + ex / d * m; h.z = o.z + ez / d * m; } }
    h.x = clamp(h.x, -HALF, HALF); h.z = clamp(h.z, -HALF, HALF);
    // 구역: 안에 있기만 하면 된다. 나가면 처음부터
    if (hyp(h.x - ZONE.x, h.z - ZONE.z) < ZONE.r && t < END && this.zone(t).owner !== k) { h.prog += dt; if (h.prog >= TAKE) { h.prog = 0; this.take(k, Math.round(t * 100) / 100); } } else h.prog = 0;
    // 재채기
    if (t >= h.beat * SNEEZE) { const f = v => Math.round(v * 100) / 100; h.noise = { t: f(t), x: f(h.x), z: f(h.z) }; h.beat = Math.floor(t / SNEEZE) + 1; }
    // 막판에는 빈손이어도 잠시 뒤 하나 생긴다
    if (t > 105 && h.umb < 1) { h.refill ??= t + 6; if (t >= h.refill) { h.umb = 1; h.refill = undefined; } }
  }
  take(by, t) { if (this.caps.some(c => c.by === by && c.t === t)) return; this.caps.push({ by, t }); this.caps.sort((a, b) => a.t - b.t || a.by - b.by); }
  // 구역의 주인과 점수. 주인인 동안 1초에 1점 (자리를 떠나도 뺏기기 전까지)
  zone(t) {
    const hold = [0, 0]; let owner = -1, from = 0; t = Math.min(t, END);
    for (const c of this.caps) { if (c.t > t) break; if (owner >= 0) hold[owner] += c.t - from; owner = c.by; from = c.t; }
    if (owner >= 0) hold[owner] += t - from; return { owner, hold };
  }
  total(t) { const { owner, hold } = this.zone(t); return hold.map((v, k) => Math.floor(v) + (t >= END && owner === k ? BONUS : 0)); }
  // 지금 찌르면 맞을 상대
  // 1인칭이라 몸이 아니라 바라보는 방향(look)을 기준으로 고른다
  aim(k, t, look = this.H[k].yaw) {
    const h = this.H[k]; let best = -1, bs = 9;
    for (let i = 0; i < N; i++) {
      if (i === h.id) continue;
      const a = this.actor(i, t); if (a.dead || a.gone) continue;
      const ex = a.x - h.x, ez = a.z - h.z, d = hyp(ex, ez); if (d > REACH) continue;
      const off = Math.abs(Math.atan2(Math.sin(Math.atan2(ex, ez) - look), Math.cos(Math.atan2(ex, ez) - look)));
      if (off > (d < 0.6 ? 1.1 : 0.6)) continue;
      const s = d + off * 0.9; if (s < bs) { bs = s; best = i; }
    }
    return best;
  }
  ready(k, t) { const h = this.H[k]; return t >= 0 && t < h.dead && h.umb > 0 && !(h.atk && t < h.atk.t + COOL) && !(h.thr && t < h.thr.t + COOL); }
  // 던지기: 바라보는 쪽으로 곧게 날아가고, 맞든 빗나가든 우산 하나를 쓴다
  toss(k, t, look) {
    if (!this.ready(k, t)) return false; const h = this.H[k], f = v => Math.round(v * 1000) / 1000;
    h.umb--; h.yaw = look; h.mv = 0; h.thr = { t: f(t), x: f(h.x), z: f(h.z), yaw: f(look), end: -1, d: 0 }; return true;
  }
  // 날아가는 우산의 충돌. 끝나면 'npc' | 'hit' | 'miss'
  fly(k, t) {
    const h = this.H[k], q = h.thr; if (!q || q.end >= 0 || t < q.t + WIND) return null;
    if (h.dead < q.t + WIND) { q.end = 0; return null; }
    const sx = Math.sin(q.yaw), sz = Math.cos(q.yaw), a = q.d, b = Math.min(RANGE, (t - q.t - WIND) * FLY); q.d = b;
    // [a, b] 구간에서 처음 스치는 거리
    const touch = (x, z, rad) => { const u = (x - q.x) * sx + (z - q.z) * sz, v = Math.abs((x - q.x) * sz - (z - q.z) * sx); if (v >= rad) return Infinity; const c = Math.sqrt(rad * rad - v * v); return u + c < a || u - c > b || u < 0 ? Infinity : Math.max(a, u - c); };
    let best = Infinity, who = -1;
    for (const o of OBST) best = Math.min(best, touch(o.x, o.z, o.r));
    for (let i = 0; i < N; i++) { if (i === h.id) continue; const p = this.actor(i, t); if (p.dead || p.gone) continue; const d = touch(p.x, p.z, .55); if (d < best) { best = d; who = i; } }
    if (best === Infinity) { if (b < RANGE) return null; best = RANGE; }
    q.end = Math.round(best * 100) / 100; if (who < 0) return 'miss';
    const p = this.actor(who, t), f = v => Math.round(v * 1000) / 1000; this.addKill({ t: f(t), by: k, target: who, x: f(p.x), z: f(p.z) });
    return this.who.includes(who) ? 'hit' : 'npc';
  }
  attack(k, t, look) {
    const h = this.H[k]; if (!this.ready(k, t)) return false;
    const target = this.aim(k, t, look); if (target < 0) return false;
    const a = this.actor(target, t);
    h.yaw = Math.atan2(a.x - h.x, a.z - h.z); h.atk = { t, target, hit: false };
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
  // 승패: {w: 0|1|-1, why, t} 또는 null
  outcome(t) {
    const c = [];
    for (const k of this.kills) if (k.target === this.who[1 - k.by]) c.push({ w: k.by, why: 'kill', t: k.t });
    if (c.length) return c.sort((a, b) => a.t - b.t || a.w - b.w)[0];
    if (t < END) return null;
    const [a, b] = this.total(END), { owner } = this.zone(END);
    return { w: a > b ? 0 : b > a ? 1 : owner, why: owner < 0 ? 'time' : 'zone', t: END };
  }
}
