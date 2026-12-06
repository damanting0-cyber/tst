//! 맵 격자 기반 내비게이션 (새로 짠 부분).
//!
//! 순서
//!  1. 맵 알아내기: 화면 한 장을 칸으로 나눠 부쉬(색 종류별)·물·벽을 보고 쇼다운 맵 251개와 맞춤.
//!     같은 맵이 연속으로 2번 1등이면 그 맵과 "이번 판 부쉬 색"을 확정.
//!  2. 위치: 매 화면, 예상 위치(지난 위치 + 조이스틱 방향×속도×시간) 주변에서
//!     칸 줄(¼칸 단위)과 자리(±3칸)를 맞춰서 내 캐릭터의 맵 좌표(소수)를 바로 구함 → 쌓이는 오차 없음.
//!  3. 맵 요소(부쉬·벽·물)는 전부 맵 격자에서, 독구름은 시간+관측으로 예상, 상대는 화면 → 맵 좌표.
//!  4. 경로: 맵 격자 위 A*로 가장 가까운 안전한 부쉬까지 한 번 짜고, 도착·위험·막힘일 때만 다시 짬.
//!     조이스틱은 매 화면 '지금 위치 → 다음 칸' 방향 (위치가 정확하니 그대로 따라감).

use crate::detect::{self, Terrain};
use crate::frame::Frame;
use crate::mapdb::{self, MapInfo, BUSH, GROUND, WALL, WATER};
use std::collections::{BinaryHeap, HashMap};
use std::cmp::{Ordering, Reverse};

/// 화면에서 본 칸 하나: 칸 번호(화면 기준), 부쉬 색 종류별 비율(청록·초록·배운 색), 물, 벽
#[derive(Clone, Copy)]
pub struct ScreenCell { pub i: i32, pub j: i32, pub teal: f32, pub green: f32, pub other: f32, pub water: f32, pub wall: f32, pub gas: f32, pub ground: f32, pub solid: f32 }

impl ScreenCell {
    /// 이번 판 부쉬 색(mask)으로 본 종류. 애매하면 None
    pub fn class(&self, mask: u8) -> Option<u8> {
        let bush = (if mask & 1 != 0 { self.teal } else { 0.0 }) + (if mask & 2 != 0 { self.green } else { 0.0 }) + (if mask & 4 != 0 { self.other } else { 0.0 });
        let not_bush = (if mask & 1 == 0 { self.teal } else { 0.0 }) + (if mask & 2 == 0 { self.green } else { 0.0 });
        if self.gas > 0.15 { return None; }
        if bush >= 0.5 { Some(BUSH) }
        else if self.water >= 0.5 { Some(WATER) }
        else if self.wall >= 0.4 { Some(WALL) }
        // 땅 색이 대부분이면 땅, 땅도 부쉬도 아닌 것(상자·블록·파이프 등)이 대부분이면 벽
        else if self.ground >= 0.65 && bush < 0.1 { Some(GROUND) }
        else if self.solid + not_bush >= 0.6 && bush < 0.1 && self.ground < 0.25 { Some(WALL) }
        else { None }
    }
}

/// 화면을 칸으로 나눔. (px, py): 칸 줄이 시작하는 화면 위치(0 ≤ px < cw)
/// 이번 화면의 땅 색: 나머지 점들 중 가장 흔한 색 두 가지 (체크무늬 바닥)
pub fn ground_colors(t: &Terrain) -> Vec<(i32, i32, i32)> {
    let mut hist: HashMap<u32, u32> = HashMap::new();
    for &(_, _, c) in t.rest.iter().step_by(2) { *hist.entry(((c >> 20) & 0xf) << 8 | ((c >> 12) & 0xf) << 4 | ((c >> 4) & 0xf)).or_insert(0) += 1; }
    let mut v: Vec<(u32, u32)> = hist.into_iter().collect();
    v.sort_by(|a, b| b.1.cmp(&a.1));
    let total: u32 = v.iter().map(|x| x.1).sum();
    let mut out = vec![];
    for (k, n) in v.into_iter().take(3) {
        if (n as f32) < total as f32 * 0.08 { break; }
        out.push((((k >> 8) & 0xf) as i32 * 16 + 8, ((k >> 4) & 0xf) as i32 * 16 + 8, (k & 0xf) as i32 * 16 + 8));
    }
    out
}

pub fn screen_cells(t: &Terrain, vl: usize, h: usize, cw: f32, ch: f32, px: f32, py: f32) -> Vec<ScreenCell> {
    let gcol = ground_colors(t);
    screen_cells_g(t, vl, h, cw, ch, px, py, &gcol)
}

#[allow(clippy::too_many_arguments)]
pub fn screen_cells_g(t: &Terrain, vl: usize, h: usize, cw: f32, ch: f32, px: f32, py: f32, gcol: &[(i32, i32, i32)]) -> Vec<ScreenCell> {
    let mut m: HashMap<(i32, i32), [u32; 8]> = HashMap::new();
    let cell = |x: u16, y: u16| (((x as f32 - vl as f32 - px) / cw).floor() as i32, ((y as f32 - py) / ch).floor() as i32);
    for &(x, y, k) in &t.bush_kinds { m.entry(cell(x, y)).or_insert([0; 8])[match k { 1 => 0, 2 => 1, _ => 2 }] += 1; }
    for &(x, y) in &t.water { m.entry(cell(x, y)).or_insert([0; 8])[3] += 1; }
    for &(x, y) in &t.wall { m.entry(cell(x, y)).or_insert([0; 8])[4] += 1; }
    for &(x, y) in &t.gas { m.entry(cell(x, y)).or_insert([0; 8])[5] += 1; }
    for &(x, y, c) in &t.rest {
        let (r, g, b) = (((c >> 16) & 0xff) as i32, ((c >> 8) & 0xff) as i32, (c & 0xff) as i32);
        let is_g = gcol.iter().any(|q| (q.0 - r).abs() + (q.1 - g).abs() + (q.2 - b).abs() < 48);
        m.entry(cell(x, y)).or_insert([0; 8])[if is_g { 6 } else { 7 }] += 1;
    }
    let expected = (cw / t.step as f32) * (ch / t.step as f32);
    let jmin = ((h as f32 * 0.09 - py) / ch).ceil() as i32;
    let jmax = ((h as f32 - py) / ch).floor() as i32 - 1;
    let imax = ((t.vr as f32 - vl as f32 - px) / cw).floor() as i32 - 1;
    let mut out = vec![];
    for j in jmin.max(0)..=jmax { for i in 0..=imax {
        let c = m.get(&(i, j)).copied().unwrap_or([0; 8]);
        let f = |k: usize| (c[k] as f32 / expected).min(1.0);
        out.push(ScreenCell { i, j, teal: f(0), green: f(1), other: f(2), water: f(3), wall: f(4), gas: f(5), ground: f(6), solid: f(7) });
    } }
    out
}

pub struct Nav {
    pub map: Option<usize>,
    pub mask: u8,
    votes: Vec<(usize, u8)>,
    last_try: u64,
    /// 내 캐릭터의 맵 좌표 (칸 단위 소수, 칸 (i, j)의 가운데 = i+0.5)
    pub pos: Option<(f32, f32)>,
    pos_t: u64,
    /// 이번 화면의 칸 줄: 화면 (vl+px, py)가 맵 칸 (ox, oy)의 왼쪽 위
    pub frame_tf: Option<(f32, f32, i32, i32)>,
    pub path: Vec<(i32, i32)>,
    pub goal: Option<(i32, i32)>,
    pub goal_kind: u8,   // 1 부쉬 2 피하기 3 독 4 부쉬 안 이동
    pub speed: f32,
    last_dir: Option<(f32, u64)>,
    prog: (u64, (f32, f32)),
    blocked: Vec<((i32, i32), u64)>,
    rejected: Vec<((i32, i32), u64)>,
    arrive_t: u64,
    pub trail: Vec<(f32, f32)>,
    trail_t: u64,
    pub wait_since: u64,
    pub afk_until: u64,
    wig: usize,
}

impl Nav {
    pub fn new() -> Self {
        Nav { map: None, mask: 0b111, votes: vec![], last_try: 0, pos: None, pos_t: 0, frame_tf: None, path: vec![], goal: None, goal_kind: 0,
              speed: 2.4, last_dir: None, prog: (0, (0.0, 0.0)), blocked: vec![], rejected: vec![], arrive_t: 0, trail: vec![], trail_t: 0,
              wait_since: 0, afk_until: 0, wig: 0 }
    }
    pub fn reset(&mut self) { *self = Nav::new(); }

    /// 1. 맵 알아내기 (1초에 한 번). 칸 줄 위치는 ½칸 단위 4가지, 부쉬 색은 청록/초록/둘 다
    pub fn identify(&mut self, maps: &[MapInfo], t: &Terrain, vl: usize, h: usize, cw: f32, ch: f32, now: u64) {
        if self.map.is_some() || maps.is_empty() || now.saturating_sub(self.last_try) < 1000 { return; }
        self.last_try = now;
        // 부쉬 색 후보: 화면의 청록·초록 양으로 먼저 좁힘
        let (tl, gr) = t.bush_kinds.iter().fold((0, 0), |a, q| if q.2 == 1 { (a.0 + 1, a.1) } else if q.2 == 2 { (a.0, a.1 + 1) } else { a });
        let masks: Vec<u8> = if tl > gr * 2 { vec![0b101] } else if gr > tl * 20 { vec![0b110] } else { vec![0b101, 0b110, 0b111] };
        let mut best: Option<(f32, usize, u8)> = None;
        let gcol = ground_colors(t);
        for &(px, py) in &[(0.0, 0.0), (0.5, 0.0), (0.0, 0.5), (0.5, 0.5)] {
            let cells = screen_cells_g(t, vl, h, cw, ch, px * cw, py * ch, &gcol);
            for &mask in &masks {
                let obs: Vec<((i32, i32), u8)> = cells.iter().filter_map(|c| c.class(mask).map(|k| ((c.i, c.j), k))).collect();
                let rare = obs.iter().filter(|o| o.1 != GROUND).count();
                if rare < 15 { continue; }
                if let Some((k, _, _, sc, second)) = mapdb::identify(maps, &obs, false) {
                    if sc >= rare as f32 * 0.6 && sc >= second * 1.2 + 4.0 {
                        let q = sc / rare as f32 + (sc - second) / sc.max(1.0);
                        if best.map_or(true, |b| q > b.0) { best = Some((q, k, mask)); }
                    }
                }
            }
        }
        if let Some((_, k, mask)) = best {
            self.votes.push((k, mask));
            if self.votes.len() > 3 { self.votes.remove(0); }
            let n = self.votes.iter().filter(|v| v.0 == k).count();
            if n >= 2 { self.map = Some(k); self.mask = mask; self.pos = None; }
        }
    }

    /// 2. 위치 맞추기. 성공하면 이번 화면의 칸 줄과 내 맵 좌표를 정함
    pub fn localize(&mut self, m: &MapInfo, t: &Terrain, vl: usize, h: usize, cw: f32, ch: f32, sx: f32, sy: f32, now: u64) {
        // 예상 위치
        let dt = if self.pos_t == 0 { 0.0 } else { (now.saturating_sub(self.pos_t) as f32 / 1000.0).min(0.6) };
        let pred = self.pos.map(|p| match self.last_dir { Some((a, tt)) if now - tt < 800 => (p.0 + a.cos() * self.speed * dt, p.1 + a.sin() * self.speed * dt), _ => p });
        let mut best: Option<(f32, f32, f32, i32, i32)> = None;   // 점수, px, py, ox, oy
        let gcol = ground_colors(t);
        for qx in 0..4 { for qy in 0..4 {
            let (px, py) = (qx as f32 * 0.25 * cw, qy as f32 * 0.25 * ch);
            let cells = screen_cells_g(t, vl, h, cw, ch, px, py, &gcol);
            let obs: Vec<((i32, i32), u8)> = cells.iter().filter_map(|c| c.class(self.mask).map(|k| ((c.i, c.j), k))).collect();
            if obs.iter().filter(|o| o.1 != GROUND).count() < 6 { continue; }
            // 내 캐릭터가 있는 화면 칸 (소수)
            let (si, sj) = ((sx - vl as f32 - px) / cw, (sy - py) / ch);
            let (cand_o, win): ((i32, i32), i32) = match pred {
                Some(p) => (((p.0 - si).round() as i32, (p.1 - sj).round() as i32), 3),
                None => ((0, 0), -1),
            };
            let mut try_at = |ox: i32, oy: i32, best: &mut Option<(f32, f32, f32, i32, i32)>| {
                let s = mapdb::score_at(m, &obs, ox, oy);
                // 예상 위치에서 멀수록 조금 깎음 (비슷하면 예상에 가까운 쪽)
                // 조이스틱으로 예상한 자리에서 멀수록 크게 깎음 (모양이 비슷한 옆자리로 튀지 않게)
                let pen = match pred { Some(_) => ((ox - cand_o.0).abs() + (oy - cand_o.1).abs()) as f32 * 1.5, None => 0.0 };
                if best.map_or(true, |b| s - pen > b.0) { *best = Some((s - pen, px, py, ox, oy)); }
            };
            if win < 0 {
                for ox in -40..m.n { for oy in -30..m.n { try_at(ox, oy, &mut best); } }
            } else {
                for dx in -win..=win { for dy in -win..=win { try_at(cand_o.0 + dx, cand_o.1 + dy, &mut best); } }
            }
        } }
        match best {
            Some((s, px, py, ox, oy)) if s > 4.0 && {
                let p = (ox as f32 + (sx - vl as f32 - px) / cw, oy as f32 + (sy - py) / ch);
                p.0 >= 0.0 && p.1 >= 0.0 && p.0 < m.n as f32 && p.1 < m.n as f32   // 맵 밖이면 틀린 것
            } => {
                let p = (ox as f32 + (sx - vl as f32 - px) / cw, oy as f32 + (sy - py) / ch);
                // 실제 속도 보정 (조이스틱을 민 상태에서 0.3초 이상 지난 두 위치)
                if let (Some(old), Some((_, tt))) = (self.pos, self.last_dir) {
                    if now - tt < 300 && dt > 0.25 {
                        let v = (p.0 - old.0).hypot(p.1 - old.1) / dt;
                        if (1.2..4.5).contains(&v) { self.speed = self.speed * 0.85 + v * 0.15; }
                    }
                }
                self.pos = Some(p);
                self.frame_tf = Some((vl as f32 + px, py, ox, oy));
            }
            _ => {
                // 못 맞추면 예상 위치로 (칸 줄은 지난 화면 것을 예상만큼 옮김)
                if let (Some(p), Some(old)) = (pred, self.pos) {
                    if let Some((x0, y0, ox, oy)) = self.frame_tf {
                        self.frame_tf = Some((x0 - (p.0 - old.0) * cw, y0 - (p.1 - old.1) * ch, ox, oy));
                    }
                    self.pos = Some(p);
                }
            }
        }
        self.pos_t = now;
        if let Some(p) = self.pos {
            if now - self.trail_t >= 120 {
                self.trail_t = now;
                if self.trail.last().map_or(true, |l| (l.0 - p.0).hypot(l.1 - p.1) > 0.05) { self.trail.push(p); }
                if self.trail.len() > 250 { self.trail.remove(0); }
            }
        }
    }

    /// 맵 좌표 → 화면 좌표
    pub fn to_screen(&self, mx: f32, my: f32, cw: f32, ch: f32) -> Option<(f32, f32)> {
        self.frame_tf.map(|(x0, y0, ox, oy)| (x0 + (mx - ox as f32) * cw, y0 + (my - oy as f32) * ch))
    }
    /// 화면 좌표 → 맵 좌표
    pub fn to_map(&self, x: f32, y: f32, cw: f32, ch: f32) -> Option<(f32, f32)> {
        self.frame_tf.map(|(x0, y0, ox, oy)| (ox as f32 + (x - x0) / cw, oy as f32 + (y - y0) / ch))
    }

    fn blocked(&self, c: (i32, i32), now: u64) -> bool { self.blocked.iter().any(|b| b.0 == c && b.1 > now) }

    /// 3·4. 목표 정하고 경로 짜기 (A*). danger: 독구름(예상 포함)·상대 근처
    fn plan(&mut self, m: &MapInfo, from: (i32, i32), now: u64, is_goal: &dyn Fn((i32, i32)) -> Option<f32>, danger: &dyn Fn((i32, i32)) -> bool) -> bool {
        // 다익스트라로 가장 가까운(비용) 목표 칸
        let mut dist: HashMap<(i32, i32), f32> = HashMap::new();
        let mut prev: HashMap<(i32, i32), (i32, i32)> = HashMap::new();
        let mut pq = BinaryHeap::new();
        dist.insert(from, 0.0);
        pq.push(Reverse((0u32, from)));
        let mut found: Option<((i32, i32), f32)> = None;
        let mut n = 0;
        while let Some(Reverse((dq, c))) = pq.pop() {
            let d = dq as f32 / 100.0;
            if d > *dist.get(&c).unwrap_or(&f32::MAX) + 0.001 { continue; }
            n += 1; if n > 4000 { break; }
            if let Some(extra) = is_goal(c) {
                let total = d + extra;
                if found.map_or(true, |f| total < f.1) { found = Some((c, total)); }
                if d > found.unwrap().1 { break; }
            }
            for (a, b, w) in [(1, 0, 1.0), (-1, 0, 1.0), (0, 1, 1.0), (0, -1, 1.0), (1, 1, 1.42), (1, -1, 1.42), (-1, 1, 1.42), (-1, -1, 1.42)] {
                let nc = (c.0 + a, c.1 + b);
                let t = m.at(nc.0, nc.1);
                if t == WALL || t == WATER || self.blocked(nc, now) { continue; }
                // 대각선은 양옆이 벽이면 못 지나감
                if a != 0 && b != 0 { let (t1, t2) = (m.at(c.0 + a, c.1), m.at(c.0, c.1 + b)); if t1 == WALL || t1 == WATER || t2 == WALL || t2 == WATER { continue; } }
                let mut cost = w;
                if danger(nc) { cost += 8.0; }
                if t == BUSH { cost *= 0.9; }
                let nd = d + cost;
                if nd < *dist.get(&nc).unwrap_or(&f32::MAX) {
                    dist.insert(nc, nd); prev.insert(nc, c);
                    pq.push(Reverse(((nd * 100.0) as u32, nc)));
                }
            }
        }
        match found {
            Some((g, _)) => {
                let mut p = vec![g]; let mut c = g;
                while let Some(&q) = prev.get(&c) { if q == from { break; } p.push(q); c = q; }
                p.reverse();
                self.path = p; self.goal = Some(g);
                true
            }
            None => { self.path.clear(); self.goal = None; false }
        }
    }

    /// 한 화면의 결정. 돌려주는 값: (조이스틱 각도, 모드)
    #[allow(clippy::too_many_arguments)]
    pub fn decide(&mut self, m: &MapInfo, now: u64, in_bush: bool, afk: bool, enemies: &[(f32, f32)], keep_tiles: f32,
                  gas_depth: f32) -> (Option<f32>, u8) {
        let p = match self.pos { Some(p) => p, None => return (None, 8) };
        let me = (p.0.floor() as i32, p.1.floor() as i32);
        let edge = |c: (i32, i32)| m.edge(c.0, c.1) as f32;
        let gas = |c: (i32, i32)| gas_depth > 0.0 && edge(c) < gas_depth + 1.0;
        let foe = enemies.iter().cloned().min_by(|a, b| ((a.0 - p.0).hypot(a.1 - p.1)).partial_cmp(&(b.0 - p.0).hypot(b.1 - p.1)).unwrap_or(Ordering::Equal));
        let foe_d = foe.map_or(f32::MAX, |f| (f.0 - p.0).hypot(f.1 - p.1));
        let keep = if in_bush { keep_tiles * 0.6 } else { keep_tiles };
        let near_foe = |c: (i32, i32)| foe.map_or(false, |f| ((c.0 as f32 + 0.5 - f.0).hypot(c.1 as f32 + 0.5 - f.1)) < keep);
        let danger = |c: (i32, i32)| gas(c) || near_foe(c);
        self.blocked.retain(|b| b.1 > now);
        self.rejected.retain(|b| b.1 > now);
        let in_gas = gas(me);

        // ── 목표 바꾸기: 위험할 때·도착했을 때·경로가 없을 때만
        let mut mode;
        if in_gas {
            if self.goal_kind != 3 || self.path.is_empty() {
                self.goal_kind = 3;
                // 독구름 밖, 되도록 부쉬
                self.plan(m, me, now, &|c| if !gas(c) { Some(if m.at(c.0, c.1) == BUSH { 0.0 } else { 1.5 }) } else { None }, &danger);
            }
            mode = 7;
        } else if foe_d < keep {
            if self.goal_kind != 2 || self.path.is_empty() || now - self.arrive_t > 2000 {
                self.goal_kind = 2; self.arrive_t = now;
                let f = foe.unwrap();
                // 상대에게서 keep 이상 떨어진 칸 중 가까운 곳 (부쉬면 더 좋음)
                self.plan(m, me, now, &|c| {
                    let d = (c.0 as f32 + 0.5 - f.0).hypot(c.1 as f32 + 0.5 - f.1);
                    if d >= keep * 1.2 && !gas(c) { Some(if m.at(c.0, c.1) == BUSH { 0.0 } else { 1.0 }) } else { None }
                }, &|c| gas(c));
            }
            mode = 5;
        } else if in_bush && self.goal_kind != 4 {
            // 부쉬 안: 기다림. 잠수 경고("어서 움직이세요!")가 뜨면(또는 20초) 부쉬 칸으로만 1~2칸 이동
            if self.wait_since == 0 { self.wait_since = now; }
            if afk { self.afk_until = now + 1500; }
            self.path.clear(); self.goal = None; self.goal_kind = 0;
            mode = 3;
            if now < self.afk_until || now - self.wait_since > 20000 {
                let dirs = [(1, 0), (-1, 0), (0, 1), (0, -1)];
                let k = self.wig; self.wig += 1;
                for q in 0..4 {
                    let (a, b) = dirs[(k + q) % 4];
                    let c1 = (me.0 + a, me.1 + b); let c2 = (me.0 + 2 * a, me.1 + 2 * b);
                    if m.at(c1.0, c1.1) == BUSH && !gas(c1) {
                        let tgt = if m.at(c2.0, c2.1) == BUSH && !gas(c2) { c2 } else { c1 };
                        self.path = if tgt == c2 { vec![c1, c2] } else { vec![c1] };
                        self.goal = Some(tgt); self.goal_kind = 4; self.wait_since = now;
                        break;
                    }
                }
                mode = 4;
            }
        } else {
            self.wait_since = 0;
            let need = self.path.is_empty() || self.goal.map_or(true, |g| gas(g)) || (self.goal_kind != 1 && self.goal_kind != 4);
            if need {
                self.goal_kind = 1;
                // 가장 가까운 부쉬: 독구름·곧 독 올 가장자리(예상+3칸) 빼고, 사방이 부쉬인 칸이면 조금 더 좋게
                let rejected = self.rejected.clone();
                let ok = self.plan(m, me, now, &|c| {
                    if m.at(c.0, c.1) != BUSH || (gas_depth > 0.0 && edge(c) < gas_depth + 3.0) || rejected.iter().any(|r| r.0 == c) { return None; }
                    if c == me { return None; }
                    let deep = [(1, 0), (-1, 0), (0, 1), (0, -1)].iter().filter(|(a, b)| m.at(c.0 + a, c.1 + b) == BUSH).count();
                    Some(if deep >= 3 { 0.0 } else { 0.8 })
                }, &danger);
                if !ok { self.goal_kind = 0; }
            }
            mode = if self.goal_kind == 4 { 4 } else if self.path.is_empty() { 8 } else { 2 };
        }

        // ── 경로 따라가기: 지나간 칸은 지우고, 다음 칸 가운데를 향함
        while let Some(&c) = self.path.first() {
            let (cx, cy) = (c.0 as f32 + 0.5, c.1 as f32 + 0.5);
            if (cx - p.0).abs() < 0.45 && (cy - p.1).abs() < 0.45 { self.path.remove(0); } else { break; }
        }
        // 경로에서 1.5칸 넘게 벗어나면 그 자리에서 같은 목표로 다시 짬
        if let Some(&c) = self.path.first() {
            if ((c.0 as f32 + 0.5 - p.0).abs()).max((c.1 as f32 + 0.5 - p.1).abs()) > 2.0 {
                if let Some(g) = self.goal { self.plan(m, me, now, &|c| if c == g { Some(0.0) } else { None }, &danger); }
            }
        }
        let dir = self.path.first().map(|&c| {
            // 두 칸 앞까지 보이면 그쪽을 섞어서 부드럽게 돎
            let (tx, ty) = match self.path.get(1) {
                Some(&n) => ((c.0 as f32 + 0.5) * 0.6 + (n.0 as f32 + 0.5) * 0.4, (c.1 as f32 + 0.5) * 0.6 + (n.1 as f32 + 0.5) * 0.4),
                None => (c.0 as f32 + 0.5, c.1 as f32 + 0.5),
            };
            (ty - p.1).atan2(tx - p.0)
        });
        // 도착했는데 부쉬가 아니면(맵과 실제가 다름) 그 칸은 잠깐 빼고 다른 부쉬로
        if dir.is_none() && self.goal_kind == 1 && !in_bush {
            if self.arrive_t == 0 { self.arrive_t = now; }
            if now - self.arrive_t > 1000 { if let Some(g) = self.goal { self.rejected.push((g, now + 8000)); } self.goal = None; self.arrive_t = 0; }
        } else if self.goal_kind == 1 { self.arrive_t = 0; }
        if dir.is_none() && self.goal_kind == 4 { self.goal_kind = 0; }
        // 막힘: 1.2초 동안 0.3칸도 못 가면 다음 칸을 4초 막고 다시 짬
        if dir.is_some() {
            if self.prog.0 == 0 { self.prog = (now, p); }
            else if now - self.prog.0 > 1200 {
                if (p.0 - self.prog.1 .0).hypot(p.1 - self.prog.1 .1) < 0.3 {
                    if let Some(&c) = self.path.first() { self.blocked.push((c, now + 4000)); }
                    self.path.clear();
                }
                self.prog = (now, p);
            }
        } else { self.prog.0 = 0; }
        self.last_dir = dir.map(|a| (a, now));
        (dir, mode)
    }
}
