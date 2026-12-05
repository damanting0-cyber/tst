//! 두뇌: 게임 상태 추적 + 지도(카메라 추적·칸 기억) + 목표 고르기 + 경로 계획.
//! 내 캐릭터는 항상 게임 영역 가운데. 맵은 반 타일 칸(가로 0.0665H/2, 세로 0.055H/2)으로 나눔.

use crate::detect::{self, Palette, State, Terrain, TH, TW};
use crate::frame::Frame;
use std::cmp::Ordering;
use std::collections::{BinaryHeap, HashMap};

#[derive(Default, Clone, Copy)]
struct Cell { bush: f32, wall: f32, seen: i16, gas: bool }

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Mode { Idle = 0, Wait = 1, ToBush = 2, InBush = 3, Wiggle = 4, Flee = 5, Keep = 6, Gas = 7, Search = 8 }

#[derive(Clone, Copy, PartialEq, Eq)]
enum Goal { None, Bush, Flee, Safe, Wiggle, Explore }

pub struct Output {
    pub state: State,
    pub in_bush: bool,
    pub dir: Option<f32>,
    pub self_xy: (f32, f32),
    pub keep: f32,
    pub mode: Mode,
    pub play: Option<(f32, f32)>,
    pub enemies: Vec<(f32, f32)>,
    pub path: Vec<(f32, f32)>,
    pub bush_cells: Vec<[f32; 4]>,
    pub gas_cells: Vec<[f32; 4]>,
    /// 부쉬 덩어리 바깥 테두리 선 (x1, y1, x2, y2) — 붙어 있는 칸 사이에는 선이 없음
    pub bush_edges: Vec<[f32; 4]>,
}

pub struct Brain {
    pub palette: Palette,
    // 상태 (흔들림 방지: 같은 판정이 연속으로 나와야 바뀜)
    state: State,
    cand: State,
    cand_n: u32,
    bush_hist: Vec<bool>,
    gas_streak: u32,
    // 지도
    cam: (f32, f32),
    cw: f32,
    ch: f32,
    cells: HashMap<(i32, i32), Cell>,
    grid_off: Option<(f32, f32)>,
    prev_thumb: Option<Vec<i8>>,
    last_shift: (i32, i32),
    // 계획
    goal: Option<(i32, i32)>,
    goal_kind: Goal,
    path: Vec<(i32, i32)>,
    last_plan: u64,
    wait_since: u64,
    wiggle: usize,
    /// 도착했는데 부쉬 안이 아니었던 칸 (잠시 목표에서 뺌)
    reject: Vec<((i32, i32), u64)>,
    arrived_at: u64,
    now: u64,
    move_check: (u64, (f32, f32)),
    /// 막혀서 못 지나간 칸 (잠깐만 피함 — 영구 벽으로 적으면 조이스틱이 늦게 눌린 것만으로 사방이 막힘)
    blocked: Vec<((i32, i32), u64)>,
    track_ok: bool,
    prev_enemy: Option<(f32, f32, u64)>,
    enemy_v: (f32, f32),
}

#[derive(PartialEq)]
struct Node(f32, (i32, i32));
impl Eq for Node {}
impl Ord for Node { fn cmp(&self, o: &Self) -> Ordering { o.0.partial_cmp(&self.0).unwrap_or(Ordering::Equal) } }
impl PartialOrd for Node { fn partial_cmp(&self, o: &Self) -> Option<Ordering> { Some(self.cmp(o)) } }

impl Brain {
    pub fn new() -> Self {
        Brain {
            palette: Palette { bush: vec![], wall: vec![] },
            state: State::Unknown, cand: State::Unknown, cand_n: 0, bush_hist: vec![], gas_streak: 0,
            cam: (0.0, 0.0), cw: 0.0, ch: 0.0, cells: HashMap::new(), grid_off: None, prev_thumb: None, last_shift: (0, 0),
            goal: None, goal_kind: Goal::None, path: vec![], last_plan: 0, wait_since: 0, wiggle: 0, reject: vec![], arrived_at: 0, now: 0,
            move_check: (0, (0.0, 0.0)), blocked: vec![], track_ok: false, prev_enemy: None, enemy_v: (0.0, 0.0),
        }
    }

    pub fn reset_map(&mut self) {
        self.cam = (0.0, 0.0); self.cells.clear(); self.grid_off = None; self.prev_thumb = None; self.last_shift = (0, 0); self.blocked.clear(); self.move_check = (0, (0.0, 0.0));
        self.goal = None; self.goal_kind = Goal::None; self.path.clear(); self.wait_since = 0;
        self.prev_enemy = None; self.enemy_v = (0.0, 0.0); self.bush_hist.clear();
    }

    pub fn state(&self) -> State { self.state }
    /// 카메라(=내 캐릭터) 맵 위치 (시험용)
    pub fn cam(&self) -> (f32, f32) { self.cam }

    /// 상태 판정: 게임 중 진입은 2번, 그 밖은 3번 연속 같아야 바뀜 (애매한 Unknown은 상태를 바꾸지 않음)
    fn track_state(&mut self, raw: State) {
        if raw == self.state { self.cand_n = 0; return; }
        // 게임 중에서 벗어나는 건 애매한 화면(Unknown)이어도 3장 연속이면 바로 벗어남
        let raw = if raw == State::Unknown && self.state == State::Battle { State::Over } else { raw };
        if raw == State::Unknown { self.cand_n = 0; return; }
        if raw == self.cand { self.cand_n += 1; } else { self.cand = raw; self.cand_n = 1; }
        let need = if raw == State::Battle { 2 } else { 3 };
        if self.cand_n >= need {
            if self.state == State::Battle || raw == State::Battle { self.reset_map(); }
            self.state = raw; self.cand_n = 0;
        }
    }

    // ───── 칸 ─────
    fn cell(&self, i: i32, j: i32) -> Option<&Cell> { self.cells.get(&(i, j)) }
    fn is_bush(&self, i: i32, j: i32) -> bool { self.cell(i, j).map_or(false, |c| c.seen >= 1 && c.bush >= 0.5) }
    fn is_wall(&self, i: i32, j: i32) -> bool { self.cell(i, j).map_or(false, |c| c.seen >= 1 && c.wall >= 0.5) }
    fn is_gas(&self, i: i32, j: i32) -> bool { self.cell(i, j).map_or(false, |c| c.gas) }
    fn danger(&self, i: i32, j: i32) -> bool {
        for a in -1..=1 { for b in -1..=1 { if self.is_gas(i + a, j + b) { return true; } } }
        false
    }
    fn off(&self) -> (f32, f32) { self.grid_off.unwrap_or((0.0, 0.0)) }
    fn to_cell(&self, x: f32, y: f32) -> (i32, i32) {
        let o = self.off();
        (((x + self.cam.0 - o.0) / self.cw).floor() as i32, ((y + self.cam.1 - o.1) / self.ch).floor() as i32)
    }
    /// 칸의 화면 위 왼쪽 위 모서리
    fn cell_tl(&self, c: (i32, i32)) -> (f32, f32) {
        let o = self.off();
        (c.0 as f32 * self.cw + o.0 - self.cam.0, c.1 as f32 * self.ch + o.1 - self.cam.1)
    }
    fn cell_center(&self, c: (i32, i32)) -> (f32, f32) {
        let (l, t) = self.cell_tl(c); (l + self.cw * 0.5, t + self.ch * 0.5)
    }

    // ───── 한 화면 ─────

    pub fn update(&mut self, f: &Frame, now: u64, keep_ratio: f32) -> Output {
        self.now = now;
        let c = detect::cues(f);
        self.track_state(detect::raw_state(&c));
        let play = if self.state == State::Lobby || self.state == State::Result { detect::play_button(f) } else { None };
        let mut out = Output {
            state: self.state, in_bush: false, dir: None, self_xy: (0.0, 0.0), keep: 0.0, mode: Mode::Idle,
            play, enemies: vec![], path: vec![], bush_cells: vec![], gas_cells: vec![], bush_edges: vec![],
        };
        if self.state != State::Battle { return out; }

        let h = f.h as f32;
        let (vl, vr) = detect::viewport(f);
        self.cw = h * 0.0667; self.ch = h * 0.057;   // 실제 타일 한 칸
        let (sx, sy) = ((vl + vr) as f32 / 2.0, h * 0.5);
        out.self_xy = (sx, sy);

        // 부쉬 안: 캐릭터 명암 (최근 5장 중 다수결)
        let inb = detect::self_contrast(f, sx as usize, sy as usize) < detect::IN_BUSH_CONTRAST;
        self.bush_hist.push(inb); if self.bush_hist.len() > 5 { self.bush_hist.remove(0); }
        let in_bush = self.bush_hist.iter().filter(|&&b| b).count() * 2 > self.bush_hist.len();
        out.in_bush = in_bush;

        // 지도: 카메라 추적 → 지도와 맞춰 보정 → 칸 투표
        let th = detect::thumb(f, vl, vr, &self.palette);
        self.track_camera(th, (vr - vl) as f32 / TW as f32, h * 0.92 / TH as f32);
        // 실제 타일 줄에 칸을 맞춤: 처음엔 그대로, 이후엔 조금씩만 따라감 (지도가 흔들리지 않게)
        if let Some((px, py)) = detect::tile_phase(f, vl, vr, &self.palette, self.cw, self.ch) {
            let wo = ((px + self.cam.0).rem_euclid(self.cw), (py + self.cam.1).rem_euclid(self.ch));
            self.grid_off = Some(match self.grid_off {
                None => wo,
                Some(o) => {
                    let blend = |cur: f32, new: f32, p: f32| { let mut d = new - cur; if d > p / 2.0 { d -= p } if d < -p / 2.0 { d += p } (cur + d * 0.1).rem_euclid(p) };
                    (blend(o.0, wo.0, self.cw), blend(o.1, wo.1, self.ch))
                }
            });
        }
        let mut ter = detect::terrain(f, vl, vr, &self.palette);
        // 독구름은 3장 연속 보여야 인정 (잠깐 터지는 효과 무시)
        self.gas_streak = if ter.gas.is_empty() { 0 } else { self.gas_streak + 1 };
        if self.gas_streak < 3 { ter.gas.clear(); }
        self.correct_with_map(vl, vr, f.h, &ter);
        self.remember(vl, vr, f.h, sx, sy, &ter);
        let me = self.to_cell(sx, sy);
        // 내 자리(화면에서 캐릭터에 가려 직접 못 보는 칸): 부쉬 안이면 부쉬, 밖이면 부쉬 아님으로 바로 고침
        for a in -1..=1 { for bb in -1..=1 {
            let c = self.cells.entry((me.0 + a, me.1 + bb)).or_default();
            c.gas = false;
            if in_bush { c.bush = 1.0; c.seen = c.seen.max(1); } else if a == 0 && bb == 0 { c.bush = 0.0; }
        } }

        let keep = h * keep_ratio * if in_bush { 0.6 } else { 1.0 };
        out.keep = keep;
        let enemies = detect::enemies(f, vl, vr);
        let foe = enemies.iter().cloned().min_by(|a, b| {
            ((a.0 - sx).hypot(a.1 - sy)).partial_cmp(&(b.0 - sx).hypot(b.1 - sy)).unwrap_or(Ordering::Equal)
        });
        let mut foe_cell = None;
        let foe_dist = if let Some((fx, fy)) = foe {
            let (mx, my) = (fx + self.cam.0, fy + self.cam.1);
            if let Some((px, py, pt)) = self.prev_enemy {
                let dt = ((now - pt) as f32 / 1000.0).clamp(0.01, 0.5);
                self.enemy_v = (self.enemy_v.0 * 0.6 + (mx - px) / dt * 0.4, self.enemy_v.1 * 0.6 + (my - py) / dt * 0.4);
            }
            self.prev_enemy = Some((mx, my, now));
            // 상대가 0.5초 뒤 있을 자리 기준으로 피함
            foe_cell = Some((((mx + self.enemy_v.0 * 0.5) / self.cw).floor() as i32, ((my + self.enemy_v.1 * 0.5) / self.ch).floor() as i32));
            (fx - sx).hypot(fy - sy)
        } else { self.prev_enemy = None; self.enemy_v = (0.0, 0.0); f32::MAX };
        out.enemies = enemies;

        // ── 목표: 확실한 이유가 있을 때만 바꿈
        let in_danger = self.danger(me.0, me.1);
        let goal_bad = match self.goal {
            None => true,
            Some(g) => self.danger(g.0, g.1) || self.is_wall(g.0, g.1) || (self.goal_kind == Goal::Bush && !self.is_bush(g.0, g.1)),
        };
        // 내가 경로에서 2칸 넘게 벗어나면(직접 움직였을 때) 즉시 다시 계획
        let off_path = self.path.first().map_or(false, |&p| ((p.0 - me.0).abs().max((p.1 - me.1).abs())) > 3);
        let mut mode;
        if in_danger && self.goal_kind != Goal::Safe {
            self.pick_goal(me, Goal::Safe, foe_cell, now); mode = Mode::Gas;
        } else if foe_dist < keep && self.goal_kind != Goal::Flee && !in_danger {
            self.pick_goal(me, Goal::Flee, foe_cell, now); mode = Mode::Flee;
        } else if (self.goal_kind == Goal::Flee && foe_dist > keep * 1.3) || (self.goal_kind == Goal::Safe && !in_danger) {
            // 다 피했으면 바로 다음 목표(부쉬, 없으면 돌아다니기) — 한 장이라도 멈추면 조이스틱이 덜컥거림
            self.clear_goal();
            if !in_bush { self.pick_goal(me, Goal::Bush, foe_cell, now); }
            mode = if self.goal.is_some() { Mode::ToBush } else { Mode::Search };
            if self.goal.is_none() && !in_bush { self.pick_goal(me, Goal::Explore, foe_cell, now); }
        } else if goal_bad && !in_bush && !matches!(self.goal_kind, Goal::Wiggle | Goal::Explore) {
            self.pick_goal(me, Goal::Bush, foe_cell, now); mode = Mode::ToBush;
            // 아는 부쉬가 없으면 그냥 서 있지 않고 아직 못 본 쪽으로 돌아다니며 찾음
            if self.goal.is_none() { self.pick_goal(me, Goal::Explore, foe_cell, now); mode = Mode::Search; }
        } else if self.goal_kind == Goal::Explore && !in_bush && now - self.last_plan > 1000 {
            // 돌아다니는 중에도 1초마다 부쉬가 새로 보였는지 확인
            let keep_goal = (self.goal, self.path.clone());
            self.pick_goal(me, Goal::Bush, foe_cell, now);
            if self.goal.is_some() { mode = Mode::ToBush; } else {
                self.goal = keep_goal.0; self.path = keep_goal.1; self.goal_kind = Goal::Explore;
                if let Some(g) = self.goal { self.plan_to(me, g, foe_cell, now); }
                if self.goal.is_none() { self.pick_goal(me, Goal::Explore, foe_cell, now); }
                mode = Mode::Search;
            }
        } else {
            if let Some(g) = self.goal { if off_path || now - self.last_plan > 700 { self.plan_to(me, g, foe_cell, now); } }
            mode = match self.goal_kind { Goal::Safe => Mode::Gas, Goal::Flee => Mode::Flee, Goal::Bush => Mode::ToBush, Goal::Wiggle => Mode::Wiggle, Goal::Explore | Goal::None => Mode::Search };
        }
        if foe_dist < keep * 1.25 && foe_dist >= keep && self.goal_kind != Goal::Safe { mode = Mode::Keep; }

        // ── 부쉬 안: 기다리되 3.5초마다 옆 부쉬 칸으로 살짝 (잠수 경고 방지)
        if in_bush && !in_danger && foe_dist >= keep {
            if self.wait_since == 0 { self.wait_since = now; }
            if matches!(self.goal_kind, Goal::Bush | Goal::Explore) { self.clear_goal(); }
            if now - self.wait_since > 3500 && self.goal.is_none() {
                let opts: Vec<(i32, i32)> = [(2, 0), (-2, 0), (0, 2), (0, -2)].iter().map(|(a, b)| (me.0 + a, me.1 + b))
                    .filter(|&(i, j)| self.is_bush(i, j) && !self.danger(i, j) && !self.is_wall(i, j)).collect();
                let pick = if opts.is_empty() { [(me.0 + 2, me.1), (me.0 - 2, me.1)][self.wiggle % 2] } else { opts[self.wiggle % opts.len()] };
                self.wiggle += 1;
                self.goal = Some(pick); self.goal_kind = Goal::Wiggle; self.path = vec![pick];
                self.wait_since = now;
            }
            mode = if self.goal.is_none() { Mode::InBush } else { Mode::Wiggle };
        } else { self.wait_since = 0; }

        // ── 경로 따라가기: 지나간 칸은 지우고 2~3칸 앞을 향함
        while let Some(&p) = self.path.first() {
            let (px, py) = self.cell_center(p);
            if (px - sx).hypot(py - sy) < self.cw * 0.8 { self.path.remove(0); } else { break; }
        }
        let dir = if let Some(&look) = self.path.get(2.min(self.path.len().saturating_sub(1))) {
            let (lx, ly) = self.cell_center(look);
            Some((ly - sy).atan2(lx - sx))
        } else {
            if self.goal_kind == Goal::Bush && !in_bush {
                // 부쉬 칸에 도착했는데 부쉬 안이 아님: 1초 기다려 보고, 그래도 아니면 그 칸은 6초간 목표에서 빼고 다른 부쉬로
                if self.arrived_at == 0 { self.arrived_at = now; }
                if now - self.arrived_at > 1000 {
                    if let Some(g) = self.goal { self.reject.push((g, now + 6000)); }
                    self.reject.retain(|&(_, t)| t > now);
                    self.clear_goal(); self.arrived_at = 0;
                }
            } else {
                self.arrived_at = 0;
                if matches!(self.goal_kind, Goal::Wiggle | Goal::Bush | Goal::Explore) { self.clear_goal(); }
            }
            if !in_bush && mode == Mode::ToBush && self.goal.is_none() { mode = Mode::Search; }
            None
        };
        // 막힘: 1.5초 동안 같은 쪽으로 가려는데 화면이 거의 안 움직이면 다음 칸을 3초만 피하고 다시 계획
        //  (카메라 추적이 안 되는 화면에서는 판단하지 않음)
        self.blocked.retain(|&(_, t)| t > now);
        if dir.is_some() && self.track_ok {
            if self.move_check.0 == 0 { self.move_check = (now, self.cam); }
            else if now - self.move_check.0 > 1500 {
                let moved = (self.cam.0 - self.move_check.1 .0).hypot(self.cam.1 - self.move_check.1 .1);
                if moved < self.cw * 0.3 {
                    if let Some(&p) = self.path.first() { self.blocked.push((p, now + 3000)); self.last_plan = 0; }
                }
                self.move_check = (now, self.cam);
            }
        } else { self.move_check.0 = 0; }

        // 독구름을 피해야 하는데 갈 칸을 못 찾으면: 지금 보이는 독구름 덩어리 반대쪽으로 그냥 감
        let dir = if dir.is_none() && mode == Mode::Gas && !ter.gas.is_empty() {
            let n = ter.gas.len() as f32;
            let gx = ter.gas.iter().map(|p| p.0 as f32).sum::<f32>() / n;
            let gy = ter.gas.iter().map(|p| p.1 as f32).sum::<f32>() / n;
            Some((sy - gy).atan2(sx - gx))
        } else if dir.is_none() && matches!(mode, Mode::Flee | Mode::Keep) && foe_dist < keep * 1.25 {
            // 피할 칸을 못 찾았으면 상대 반대쪽으로 바로
            foe.map(|(fx, fy)| (sy - fy).atan2(sx - fx))
        } else { dir };
        out.dir = dir;
        out.mode = mode;
        out.path = if self.path.is_empty() { vec![] } else {
            std::iter::once((sx, sy)).chain(self.path.iter().map(|&p| self.cell_center(p))).collect()
        };
        out.bush_cells = self.visible(vl, vr, f.h, true);
        out.gas_cells = self.visible(vl, vr, f.h, false);
        out.bush_edges = self.bush_outline(vl, vr, f.h);
        out
    }

    /// 시험용 요약
    pub fn debug(&self) -> String { format!("cam=({:.0},{:.0}) goal={:?} walls={} rej={}", self.cam.0, self.cam.1, self.goal, self.cells.values().filter(|c| c.wall > 0.5).count(), self.reject.len()) }

    fn is_blocked(&self, c: (i32, i32)) -> bool { self.blocked.iter().any(|&(k, t)| k == c && self.now < t) }

    fn rejected(&self, c: (i32, i32)) -> bool { self.reject.iter().any(|&(k, t)| k == c && self.now < t) }

    fn clear_goal(&mut self) { self.goal = None; self.goal_kind = Goal::None; self.path.clear(); }

    fn visible(&self, vl: usize, vr: usize, h: usize, bush: bool) -> Vec<[f32; 4]> {
        let mut out = vec![];
        let (i0, j0) = self.to_cell(vl as f32, 0.0); let (i1, j1) = self.to_cell(vr as f32, h as f32);
        for i in i0..=i1 { for j in j0..=j1 {
            let hit = if bush { self.is_bush(i, j) } else { self.is_gas(i, j) };
            if !hit { continue; }
            let (l, t) = self.cell_tl((i, j));
            if l >= vl as f32 && l + self.cw <= vr as f32 { out.push([l, t, l + self.cw, t + self.ch]); }
        } }
        out
    }

    fn bush_outline(&self, vl: usize, vr: usize, h: usize) -> Vec<[f32; 4]> {
        let mut out = vec![];
        let (i0, j0) = self.to_cell(vl as f32, 0.0); let (i1, j1) = self.to_cell(vr as f32, h as f32);
        for i in i0..=i1 { for j in j0..=j1 {
            if !self.is_bush(i, j) { continue; }
            let (l, t) = self.cell_tl((i, j)); let (r, b) = (l + self.cw, t + self.ch);
            if l < vl as f32 || r > vr as f32 { continue; }   // 게임 영역 밖(검은 띠)은 그리지 않음
            if !self.is_bush(i, j - 1) { out.push([l, t, r, t]); }
            if !self.is_bush(i, j + 1) { out.push([l, b, r, b]); }
            if !self.is_bush(i - 1, j) { out.push([l, t, l, b]); }
            if !self.is_bush(i + 1, j) { out.push([r, t, r, b]); }
        } }
        out
    }

    // ───── 길 찾기 ─────

    fn step_cost(&self, c: (i32, i32), foe: Option<(i32, i32)>, allow_danger: bool) -> Option<f32> {
        if self.is_wall(c.0, c.1) || self.is_blocked(c) { return None; }
        if !allow_danger && self.danger(c.0, c.1) { return None; }
        let mut cost = if self.cell(c.0, c.1).is_none() { 1.4 } else { 1.0 };
        if self.is_bush(c.0, c.1) { cost *= 0.8; }
        if let Some(f) = foe {
            let d = ((c.0 - f.0) as f32).hypot((c.1 - f.1) as f32);
            if d < 10.0 { cost += (10.0 - d) * 0.6; }
        }
        Some(cost)
    }

    /// 다익스트라. score가 Some(점수)를 주는 칸 중 가장 좋은 칸까지의 길. stop이 true면 그 즉시 끝냄
    fn search(&self, start: (i32, i32), foe: Option<(i32, i32)>, allow_danger: bool,
              mut score: impl FnMut(&Self, (i32, i32), f32) -> Option<(f32, bool)>) -> Option<((i32, i32), Vec<(i32, i32)>)> {
        let mut dist: HashMap<(i32, i32), f32> = HashMap::new();
        let mut prev: HashMap<(i32, i32), (i32, i32)> = HashMap::new();
        let mut pq = BinaryHeap::new();
        dist.insert(start, 0.0); pq.push(Node(0.0, start));
        let (mut best, mut best_s) = (None, f32::MIN);
        let mut n = 0;
        while let Some(Node(d, c)) = pq.pop() {
            if d > *dist.get(&c).unwrap_or(&f32::MAX) { continue; }
            n += 1; if n > 5000 { break; }
            if let Some((s, stop)) = score(self, c, d) {
                if s > best_s { best_s = s; best = Some(c); }
                if stop { break; }
            }
            for a in -1..=1 { for b in -1..=1 {
                if a == 0 && b == 0 { continue; }
                if a != 0 && b != 0 && (self.is_wall(c.0 + a, c.1) || self.is_wall(c.0, c.1 + b)) { continue; }
                let nc = (c.0 + a, c.1 + b);
                if let Some(k) = self.step_cost(nc, foe, allow_danger) {
                    let nd = d + k * if a != 0 && b != 0 { 1.414 } else { 1.0 };
                    if nd < *dist.get(&nc).unwrap_or(&f32::MAX) { dist.insert(nc, nd); prev.insert(nc, c); pq.push(Node(nd, nc)); }
                }
            } }
        }
        let end = best?;
        if end == start { return None; }
        let mut path = vec![]; let mut k = end;
        while k != start { path.push(k); match prev.get(&k) { Some(&p) => k = p, None => break } }
        path.reverse();
        Some((end, path))
    }

    fn pick_goal(&mut self, me: (i32, i32), kind: Goal, foe: Option<(i32, i32)>, now: u64) {
        let res = match kind {
            Goal::Safe => self.search(me, foe, true, |s, c, d| if !s.danger(c.0, c.1) {
                Some((-d + if s.is_bush(c.0, c.1) { 3.0 } else { 0.0 }, d > 6.0)) } else { None }),
            Goal::Flee => self.search(me, foe, false, |s, c, d| match foe {
                Some(f) if d > 3.0 => Some((((c.0 - f.0) as f32).hypot((c.1 - f.1) as f32) - d * 0.5 + if s.is_bush(c.0, c.1) { 3.0 } else { 0.0 }, d > 18.0)),
                _ => None }),
            // 부쉬 가장자리가 아니라 사방이 부쉬인 깊숙한 칸, 그리고 최소 2칸은 떨어진 곳 (바로 옆 칸만 왔다갔다 방지)
            Goal::Bush => self.search(me, foe, false, |s, c, d| if s.is_bush(c.0, c.1) && d >= 1.9 && !s.rejected(c) {
                let deep = [(1, 0), (-1, 0), (0, 1), (0, -1)].iter().filter(|(a, b)| s.is_bush(c.0 + a, c.1 + b)).count() >= 3;
                Some((-d - if deep { 0.0 } else { 3.0 }, deep)) } else { None }),
            // 아직 못 본 칸 중 3칸 이상 떨어진 가장 가까운 곳 (없으면 6칸쯤 떨어진 아무 곳)
            Goal::Explore => {
                let turn = self.wiggle;
                self.search(me, foe, false, |s, c, d| {
                    let unseen = s.cell(c.0, c.1).map_or(true, |k| k.seen == 0);
                    if d < 3.0 { return None; }
                    // 같은 거리면 매번 조금 다른 쪽을 고르도록 살짝 섞음
                    let jitter = (((c.0 * 31 + c.1 * 17 + turn as i32 * 7).rem_euclid(13)) as f32) * 0.03;
                    if unseen { Some((20.0 - d + jitter, d > 7.0)) } else { Some((d.min(7.0) * 0.5 + jitter, false)) }
                })
            }
            _ => None,
        };
        if kind == Goal::Explore { self.wiggle += 1; }
        self.last_plan = now;
        match res {
            Some((g, p)) => { self.goal = Some(g); self.goal_kind = kind; self.path = p; }
            None => self.clear_goal(),
        }
    }

    fn plan_to(&mut self, me: (i32, i32), g: (i32, i32), foe: Option<(i32, i32)>, now: u64) {
        let allow = self.goal_kind == Goal::Safe;
        let res = self.search(me, foe, allow, |_, c, _| if c == g { Some((0.0, true)) } else { None });
        self.last_plan = now;
        match res { Some((_, p)) => self.path = p, None => self.clear_goal() }
    }

    // ───── 카메라 추적·지도 ─────

    /// 지형 지도(부쉬·벽)끼리 겹쳐 보며 어긋난 칸이 가장 적은 밀림 = 카메라 이동.
    /// 앱이 그린 선·원은 부쉬·벽 색이 아니고, 내 주변·패널 자리는 빼서 영향 없음.
    fn track_camera(&mut self, cur: Vec<i8>, cw: f32, ch: f32) {
        let prev = match self.prev_thumb.take() { Some(p) => p, None => { self.prev_thumb = Some(cur); return; } };
        let cost = |sx: i32, sy: i32| -> i32 {
            let (mut bad, mut n, mut feat) = (0, 0, 0);
            for j in 0..TH as i32 { let pj = j + sy; if pj < 0 || pj >= TH as i32 { continue; }
                for i in 0..TW as i32 { let pi = i + sx; if pi < 0 || pi >= TW as i32 { continue; }
                    let p = prev[(pj as usize) * TW + pi as usize]; let c = cur[(j as usize) * TW + i as usize];
                    if p < 0 || c < 0 { continue; }
                    n += 1; if p != c { bad += 1; } if c > 0 { feat += 1; }
                } }
            if n < (TW * TH / 4) as i32 || feat < 15 { i32::MAX } else { bad * 1000 / n }
        };
        let (mut best, mut best_c) = (self.last_shift, i32::MAX);
        for sy in self.last_shift.1 - 8..=self.last_shift.1 + 8 { for sx in self.last_shift.0 - 8..=self.last_shift.0 + 8 {
            let c = cost(sx, sy); if c < best_c { best_c = c; best = (sx, sy); } } }
        if best_c == i32::MAX { self.last_shift = (0, 0); self.prev_thumb = Some(cur); self.track_ok = false; return; }
        self.track_ok = true;
        if best_c > 60 { for sy in (-16..=16).step_by(2) { for sx in (-16..=16).step_by(2) {
            let c = cost(sx, sy); if c < best_c { best_c = c; best = (sx, sy); } } } }
        self.last_shift = best;
        self.cam.0 -= best.0 as f32 * cw; self.cam.1 -= best.1 as f32 * ch;
        self.prev_thumb = Some(cur);
    }

    /// 기억한 확실한 부쉬·벽 칸이 지금 화면과 가장 잘 겹치도록 반 칸 단위(±1칸)로 위치 보정
    fn correct_with_map(&mut self, vl: usize, vr: usize, h: usize, t: &Terrain) {
        let step = t.step;
        let gw = vr / step + 2; let gh = h / step + 2;
        let grid_sum = |pts: &[(u16, u16)]| {
            let mut g = vec![0i32; gw * gh];
            for &(x, y) in pts { g[(y as usize / step).min(gh - 1) * gw + (x as usize / step).min(gw - 1)] += 1; }
            let mut s = vec![0i32; (gw + 1) * (gh + 1)];
            for y in 0..gh { for x in 0..gw {
                s[(y + 1) * (gw + 1) + x + 1] = g[y * gw + x] + s[y * (gw + 1) + x + 1] + s[(y + 1) * (gw + 1) + x] - s[y * (gw + 1) + x];
            } }
            s
        };
        let (bs, ws) = (grid_sum(&t.bush), grid_sum(&t.wall));
        let rect = |s: &Vec<i32>, l: f32, tp: f32, r: f32, b: f32| -> i32 {
            let x0 = ((l / step as f32) as usize).min(gw); let x1 = ((r / step as f32) as usize).min(gw);
            let y0 = ((tp / step as f32) as usize).min(gh); let y1 = ((b / step as f32) as usize).min(gh);
            if x1 <= x0 || y1 <= y0 { return 0; }
            s[y1 * (gw + 1) + x1] - s[y0 * (gw + 1) + x1] - s[y1 * (gw + 1) + x0] + s[y0 * (gw + 1) + x0]
        };
        let sure: Vec<((i32, i32), bool)> = self.cells.iter()
            .filter(|(_, c)| c.seen >= 4 && (c.bush >= 0.8 || c.wall >= 0.8))
            .map(|(&k, c)| (k, c.bush >= 0.8)).collect();
        let expected = (self.cw / step as f32) * (self.ch / step as f32);
        let score = |ox: f32, oy: f32| -> (f32, i32) {
            let (mut s, mut n) = (0.0, 0);
            for &((i, j), bush) in &sure {
                let (l0, t0) = self.cell_tl((i, j)); let l = l0 - ox; let tp = t0 - oy;
                if l < vl as f32 || l + self.cw > vr as f32 || tp < h as f32 * 0.10 || tp + self.ch > h as f32 { continue; }
                s += (rect(if bush { &bs } else { &ws }, l, tp, l + self.cw, tp + self.ch) as f32 / expected).min(1.0); n += 1;
            }
            (if n == 0 { 0.0 } else { s / n as f32 }, n)
        };
        let (base, n0) = score(0.0, 0.0);
        if n0 < 12 { return; }
        let (mut best, mut best_s) = ((0.0, 0.0), base);
        for a in -2..=2 { for b in -2..=2 {
            if a == 0 && b == 0 { continue; }
            let o = (a as f32 * self.cw / 2.0, b as f32 * self.ch / 2.0);
            let (s, n) = score(o.0, o.1);
            if n >= 12 && s > best_s { best_s = s; best = o; }
        } }
        if best_s - base >= 0.06 { self.cam.0 += best.0; self.cam.1 += best.1; }
    }

    /// 화면 안에 온전히 보이는 칸마다 부쉬·벽 투표, 독구름은 한 번 보이면 끝까지 위험
    fn remember(&mut self, vl: usize, vr: usize, h: usize, sx: f32, sy: f32, t: &Terrain) {
        let count = |pts: &[(u16, u16)], s: &Self| {
            let mut m: HashMap<(i32, i32), i32> = HashMap::new();
            for &(x, y) in pts { *m.entry(s.to_cell(x as f32, y as f32)).or_insert(0) += 1; }
            m
        };
        let (b, w, g) = (count(&t.bush, self), count(&t.wall, self), count(&t.gas, self));
        let expected = (self.cw / t.step as f32) * (self.ch / t.step as f32);
        let (i0, j0) = self.to_cell(vl as f32, h as f32 * 0.08);
        let (i1, j1) = self.to_cell(vr as f32, h as f32);
        let ex = h as f32 * 0.06 + self.cw;
        for i in i0 + 1..i1 { for j in j0 + 1..j1 {
            let (cx, cy) = self.cell_center((i, j));
            if (cx - sx).hypot(cy - sy) < ex { continue; }
            let c = self.cells.entry((i, j)).or_default();
            // 지금 보이는 칸은 지금 화면이 빨리 이김 (최근 판정 비중 50%) → 옛 위치가 남지 않음
            let nb = (*b.get(&(i, j)).unwrap_or(&0) as f32 / expected).min(1.0);
            let nw = (*w.get(&(i, j)).unwrap_or(&0) as f32 / expected).min(1.0);
            let first = c.seen == 0;
            c.seen = (c.seen + 1).min(100);
            let k = if first { 1.0 } else { 0.5 };
            c.bush += (if nb >= 0.45 { 1.0 } else { 0.0 } - c.bush) * k;
            c.wall += (if nw >= 0.35 { 1.0 } else { 0.0 } - c.wall) * k;
            // 독구름은 지금 보이는 대로만 (옛 기록이 남아 화면 전체가 '독'이 되는 일 방지)
            c.gas = *g.get(&(i, j)).unwrap_or(&0) as f32 >= expected * 0.25;
        } }
        if self.cells.len() > 30000 { self.cells.retain(|_, c| c.bush > 0.1 || c.wall > 0.1 || c.gas); }
    }
}
