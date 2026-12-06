//! 두뇌: 게임 상태 추적 + 지도(카메라 추적·칸 기억) + 목표 고르기 + 경로 계획.
//! 내 캐릭터는 항상 게임 영역 가운데. 맵은 반 타일 칸(가로 0.0665H/2, 세로 0.055H/2)으로 나눔.

use crate::detect::{self, Palette, State, Terrain, TH, TW};
use crate::frame::Frame;
use crate::mapdb;
use crate::nav::Nav;
use std::cmp::Ordering;
use std::collections::{BinaryHeap, HashMap};

#[derive(Default, Clone, Copy)]
struct Cell { bush: f32, wall: f32, seen: i16, gas: bool }

/// 인식 모델 종류 번호 (model/get_data.py 의 NAMES 순서)
pub const DET_BUSH: u8 = 0; pub const DET_WALL: u8 = 1; pub const DET_WATER: u8 = 2; pub const DET_POISON: u8 = 3;
pub const DET_ENEMY: u8 = 4; pub const DET_PLAYER: u8 = 5; pub const DET_TEAMMATE: u8 = 6; pub const DET_BOX: u8 = 7;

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
    /// 미리 짠 조이스틱 순서: (각도 라디안, 초)
    pub plan: Vec<(f32, f32)>,
    pub plan_idx: usize,
    pub plan_left: f32,
    pub afk: bool,
    /// 지나온 길 (화면 좌표, 오래된 것부터)
    pub trail: Vec<(f32, f32)>,
    /// 독구름 예상 깊이 (칸, 맵 모르면 -1)
    pub gas_depth: f32,
}

pub struct Brain {
    pub palette: Palette,
    // 상태 (흔들림 방지: 같은 판정이 연속으로 나와야 바뀜)
    state: State,
    cand: State,
    cand_n: u32,
    bush_hist: Vec<bool>,
    in_bush_state: bool,
    bush_times: Vec<(u64, bool)>,
    /// 전투 시작 시각, 독구름 관측 (시각, 가장자리에서 들어온 칸 수), 독구름 속도(칸/초)
    battle_t0: u64,
    gas_obs: Option<(u64, f32)>,
    gas_v: f32,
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
    // 미리 짠 조이스틱 순서 (각도, ms)
    plan: Vec<(f32, u64)>,
    plan_t0: u64,
    plan_cam0: (f32, f32),
    plan_dirty: bool,
    /// 이동 속도 (초당 타일) — 실제 움직인 거리로 계속 보정
    speed: f32,
    speed_meas: (u64, (f32, f32)),
    afk_until: u64,
    // 맵 칸 지도
    pub maps: Vec<mapdb::MapInfo>,
    /// (맵 번호, ox, oy): 맵 칸 = 내 칸 + (ox, oy)
    pub map: Option<(usize, i32, i32)>,
    obs_acc: HashMap<(i32, i32), [u16; 7]>,
    cur_obs: Vec<((i32, i32), u8)>,
    last_ident: u64,
    map_bad: u32,
    /// 맵 격자 기반 내비게이션 (맵을 확정하면 이걸로 움직임)
    pub nav: Nav,
    /// 앱 패널이 떠 있는 곳 (프레임 좌표) — 그 아래는 안 봄
    pub skip: Option<[f32; 4]>,
    /// 인식 모델 결과 (종류, [x0,y0,x1,y1] 프레임 좌표, 확신도) + 받은 시각
    dets: Vec<(u8, [f32; 4], f32)>,
    dets_at: u64,
    prev_enemy: Option<(f32, f32, u64)>,
    /// 내 캐릭터 화면 위치 (체력바+탄약 칸으로 찾음), 마지막으로 찾은 시각
    self_pos: Option<(f32, f32, u64)>,
    /// 상대 추적: (월드 x, y, 속도 x, y, 마지막 본 시각, 본 횟수)
    tracks: Vec<(f32, f32, f32, f32, u64, u32)>,
    /// 지나온 길 (월드 좌표)
    trail: Vec<(f32, f32)>,
    trail_at: u64,
    /// 마지막으로 내보낸 조이스틱 방향과 그 시각 (화면 추적이 안 될 때 이걸로 위치를 미리 계산)
    last_dir: Option<(f32, u64)>,
    last_frame: u64,
    /// 이번 판에서 본 청록·초록 부쉬색 점 수 (어느 색이 부쉬인지 정하는 데 씀)
    kind_sum: (u64, u64, u32),
    /// 맵 가장자리에서 독구름이 들어온 깊이 (칸). 이보다 안쪽 2칸까지의 부쉬는 목표로 안 고름
    gas_depth: i32,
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
            palette: Palette::new(),
            state: State::Unknown, cand: State::Unknown, cand_n: 0, bush_hist: vec![], in_bush_state: false, bush_times: vec![], battle_t0: 0, gas_obs: None, gas_v: 0.0,  gas_streak: 0,
            cam: (0.0, 0.0), cw: 0.0, ch: 0.0, cells: HashMap::new(), grid_off: None, prev_thumb: None, last_shift: (0, 0),
            goal: None, goal_kind: Goal::None, path: vec![], last_plan: 0, wait_since: 0, wiggle: 0, reject: vec![], arrived_at: 0, now: 0,
            move_check: (0, (0.0, 0.0)), blocked: vec![], track_ok: false, plan: vec![], plan_t0: 0, plan_cam0: (0.0, 0.0), plan_dirty: false, speed: 2.4, speed_meas: (0, (0.0, 0.0)), afk_until: 0,
            maps: vec![], map: None, obs_acc: HashMap::new(), cur_obs: vec![], last_ident: 0, map_bad: 0, nav: Nav::new(), skip: None, dets: vec![], dets_at: 0, self_pos: None, tracks: vec![], trail: vec![], trail_at: 0, last_dir: None, last_frame: 0, kind_sum: (0, 0, 0), gas_depth: 0, prev_enemy: None, enemy_v: (0.0, 0.0),
        }
    }

    pub fn reset_map(&mut self) {
        self.cam = (0.0, 0.0); self.cells.clear(); self.grid_off = None; self.prev_thumb = None; self.last_shift = (0, 0); self.blocked.clear(); self.move_check = (0, (0.0, 0.0)); self.map = None; self.obs_acc.clear(); self.cur_obs.clear(); self.map_bad = 0; self.nav.reset();
        self.goal = None; self.goal_kind = Goal::None; self.path.clear(); self.wait_since = 0;
        self.palette.bush_mask = 0b111; self.last_dir = None; self.kind_sum = (0, 0, 0); self.last_frame = 0; self.gas_depth = 0;
        self.prev_enemy = None; self.enemy_v = (0.0, 0.0); self.bush_hist.clear(); self.bush_times.clear(); self.in_bush_state = false; self.battle_t0 = 0; self.gas_obs = None; self.gas_v = 0.0; self.self_pos = None; self.tracks.clear(); self.trail.clear();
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
    fn map_at(&self, i: i32, j: i32) -> Option<u8> { self.map.map(|(k, ox, oy)| self.maps[k].at(i + ox, j + oy)) }
    fn is_bush(&self, i: i32, j: i32) -> bool {
        // 맵을 찾았으면 맵 격자만 믿음 (화면 추론은 위치 맞추기에만 씀). 못 찾았으면 화면에서 본 부쉬
        if let Some(m) = self.map_at(i, j) { return m == mapdb::BUSH; }
        self.cell(i, j).map_or(false, |c| c.seen >= 1 && c.bush >= 0.5)
    }
    fn is_wall(&self, i: i32, j: i32) -> bool {
        if let Some(m) = self.map_at(i, j) { return m == mapdb::WALL || m == mapdb::WATER; }
        self.cell(i, j).map_or(false, |c| c.seen >= 1 && c.wall >= 0.5)
    }
    pub fn map_name(&self) -> Option<String> { self.nav.map.or(self.map.map(|m| m.0)).map(|k| self.maps[k].name.clone()) }
    fn is_gas(&self, i: i32, j: i32) -> bool { self.cell(i, j).map_or(false, |c| c.gas) }
    fn danger(&self, i: i32, j: i32) -> bool {
        for a in -1..=1 { for b in -1..=1 { if self.is_gas(i + a, j + b) { return true; } } }
        // 맵을 알면 '예상 독구름'(가장자리에서 들어온 깊이) 안쪽 1칸까지도 위험
        if let Some((_, ox, oy)) = self.map {
            let d = self.gas_est();
            if d > 0.0 {
                let (mx, my) = (i + ox, j + oy);
                if (self.maps[self.map.unwrap().0].edge(mx, my) as f32) < d + 1.0 { return true; }
            }
        }
        false
    }

    /// 지금 독구름이 맵 가장자리에서 몇 칸 들어왔는지 (예상).
    ///  - 본 적 있으면: 마지막으로 본 깊이 + 속도×지난 시간 (속도는 두 번 이상 보면 실제로 잼, 처음엔 초당 0.2칸)
    ///  - 못 봤으면: 전투 시작 30초 뒤부터 초당 0.15칸 (보수적으로 일찍 피함)
    pub fn gas_est(&self) -> f32 {
        let now = self.now;
        match self.gas_obs {
            Some((t, d)) => d + (if self.gas_v > 0.0 { self.gas_v } else { 0.2 }) * (now.saturating_sub(t) as f32 / 1000.0),
            None if self.battle_t0 > 0 => ((now.saturating_sub(self.battle_t0) as f32 / 1000.0 - 30.0) * 0.15).max(0.0),
            None => 0.0,
        }.min(mapdb::N as f32 / 2.0)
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
            plan: vec![], plan_idx: 0, plan_left: 0.0, afk: false, trail: vec![], gas_depth: -1.0,
        };
        if self.state != State::Battle { return out; }

        let h = f.h as f32;
        let (vl, vr) = detect::viewport(f);
        self.cw = h * 0.0722; self.ch = h * 0.0625;   // 실제 타일 한 칸
        // 내 캐릭터: 보통 화면 가운데지만 맵 가장자리에서는 카메라가 멈춰 가운데가 아님 → 체력바+탄약 칸으로 찾음
        let center = ((vl + vr) as f32 / 2.0, h * 0.5);
        let model_self = if now.saturating_sub(self.dets_at) < 400 {
            self.dets.iter().filter(|d| d.0 == DET_PLAYER).map(|d| ((d.1[0] + d.1[2]) / 2.0, (d.1[1] + d.1[3]) / 2.0))
                .min_by(|a, b| ((a.0 - center.0).hypot(a.1 - center.1)).partial_cmp(&(b.0 - center.0).hypot(b.1 - center.1)).unwrap_or(Ordering::Equal))
        } else { None };
        match detect::self_bar(f, vl, vr).or(model_self) {
            Some(p) => {
                let q = match self.self_pos { Some((x, y, _)) if (x - p.0).hypot(y - p.1) < h * 0.15 => (x * 0.4 + p.0 * 0.6, y * 0.4 + p.1 * 0.6), _ => p };
                self.self_pos = Some((q.0, q.1, now));
            }
            // 체력바가 잠깐 가려져도(패널 등) 캐릭터 화면 위치는 거의 안 바뀜 → 6초 동안 마지막 위치 유지
            None => if self.self_pos.map_or(false, |s| now - s.2 > 6000) { self.self_pos = None; },
        }
        let (sx, sy) = self.self_pos.map_or(center, |s| (s.0, s.1));
        out.self_xy = (sx, sy);

        // 부쉬 안: 캐릭터 명암 (최근 5장 중 다수결)
        let inb = detect::self_contrast(f, sx as usize, sy as usize) < detect::IN_BUSH_CONTRAST;
        // 부쉬 안/밖이 경계에서 깜빡이지 않게: 최근 6장 중 4장 이상이면 '안', 1장 이하면 '밖', 그 사이면 그대로
        //  (시간 기준: 최근 0.4초 동안 본 것들 중 2/3 이상이면 안, 1/4 이하면 밖)
        self.bush_times.push((now, inb)); self.bush_times.retain(|q| now - q.0 <= 400);
        let nin = self.bush_times.iter().filter(|q| q.1).count() as f32 / self.bush_times.len() as f32;
        if nin >= 0.66 { self.in_bush_state = true; } else if nin <= 0.25 { self.in_bush_state = false; }
        let in_bush = self.in_bush_state;
        out.in_bush = in_bush;

        // 지도: 카메라 추적 → 지도와 맞춰 보정 → 칸 투표
        let th = detect::thumb(f, vl, vr, &self.palette);
        let (tcw, tch) = ((vr - vl) as f32 / TW as f32, h * 0.92 / TH as f32);
        // 가상 격자: 화면 추적(카메라)이 기본, 안 되면 조이스틱 방향×속도×시간으로 미리 계산해서 이어 감 (1초 3장이어도 안 끊기게)
        let dt = if self.last_frame == 0 { 0.0 } else { ((now - self.last_frame) as f32 / 1000.0).min(0.6) };
        self.last_frame = now;
        let pred = match self.last_dir { Some((a, t)) if now - t < 800 => (a.cos() * self.speed * self.cw * dt, a.sin() * self.speed * self.ch * dt), _ => (0.0, 0.0) };
        if pred.0 != 0.0 || pred.1 != 0.0 { self.last_shift = ((-pred.0 / tcw).round() as i32, (-pred.1 / tch).round() as i32); }
        let cam0 = self.cam;
        self.track_camera(th, tcw, tch);
        if !self.track_ok { self.cam = (cam0.0 + pred.0, cam0.1 + pred.1); }
        else if self.map.is_some() && (pred.0 != 0.0 || pred.1 != 0.0) {
            // 맵을 안 뒤에는 격자 위에서 '방향×속도×시간'으로 움직인 거리를 기본으로 하고 화면 추적은 절반만 반영
            self.cam = (cam0.0 + pred.0 + (self.cam.0 - cam0.0 - pred.0) * 0.5, cam0.1 + pred.1 + (self.cam.1 - cam0.1 - pred.1) * 0.5);
        }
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
        let mut ter = detect::terrain_skip(f, vl, vr, &self.palette, sx as usize, sy as usize, self.skip);
        let model = now.saturating_sub(self.dets_at) < 400 && self.dets_at > 0;
        if model {
            // 모델이 찾은 독구름 상자 안의 점은 독 (부쉬·벽 점은 빼고). 색 판단과 합침
            let st = ter.step.max(2);
            for &(k, b, _) in &self.dets {
                if k != DET_POISON { continue; }
                let (x0, y0) = (b[0].max(vl as f32) as usize, b[1].max(0.0) as usize);
                let (x1, y1) = (b[2].min(vr as f32) as usize, b[3].min(f.h as f32) as usize);
                let mut y = y0; while y < y1 { let mut x = x0; while x < x1 {
                    let (r, g, bb) = f.rgb(x, y);
                    if !detect::is_bush(r, g, bb, &self.palette) && !detect::is_wall(r, g, bb, &self.palette) { ter.gas.push((x as u16, y as u16)); }
                    x += st * 2; } y += st * 2; }
            }
        }
        // 독구름 깊이 관측: 맵을 알면 보이는 독구름 칸들이 가장자리에서 몇 칸 들어왔는지 (가운데값 — 튀는 칸 무시)
        if self.battle_t0 == 0 { self.battle_t0 = now; }
        if let Some((_, ox, oy)) = self.map {
            if ter.gas.len() > 20 {
                let mut ds: Vec<i32> = ter.gas.iter().step_by(4).map(|&(x, y)| {
                    let c = self.to_cell(x as f32, y as f32);
                    let (mx, my) = (c.0 + ox, c.1 + oy);
                    self.maps[self.map.unwrap().0].edge(mx, my)
                }).filter(|&d| d >= 0 && d < mapdb::N / 2).collect();
                if ds.len() > 5 {
                    ds.sort();
                    let d = ds[ds.len() * 7 / 10] as f32 + 1.0;
                    match self.gas_obs {
                        Some((t, d0)) if now - t > 3000 && d > d0 => {
                            let v = ((d - d0) / ((now - t) as f32 / 1000.0)).clamp(0.05, 0.6);
                            self.gas_v = if self.gas_v > 0.0 { self.gas_v * 0.6 + v * 0.4 } else { v };
                            self.gas_obs = Some((now, d));
                        }
                        None => self.gas_obs = Some((now, d)),
                        _ => {}
                    }
                    self.gas_depth = self.gas_est().round() as i32;
                }
            }
        }
        self.gas_depth = self.gas_depth.max(self.gas_est().round() as i32);
        // 이 판의 부쉬 색 정하기 (맵을 찾기 전까지): 청록 풀이 많이 보이면 초록은 바닥·파이프 → 청록만,
        // 청록이 거의 없으면 초록만 (녹화 영상: 초록 맵은 청록 1% 미만, 청록 맵은 청록이 초록의 2배 이상)
        if self.map.is_none() {
            let (mut tl, mut gr) = (0u64, 0u64);
            for q in &ter.bush_kinds { if q.2 == 1 { tl += 1 } else if q.2 == 2 { gr += 1 } }
            self.kind_sum = (self.kind_sum.0 + tl, self.kind_sum.1 + gr, self.kind_sum.2 + 1);
            let (tl, gr, n) = self.kind_sum;
            if n >= 6 && tl + gr > 3000 {
                let ratio = tl as f32 / (tl + gr) as f32;
                let mask = if ratio > 0.25 { 0b101 } else if ratio < 0.06 { 0b110 } else { 0b111 };
                if mask != self.palette.bush_mask {
                    self.palette.bush_mask = mask;
                    for c in self.cells.values_mut() { c.bush = 0.0; }
                    ter.bush = ter.bush_kinds.iter().filter(|q| mask & q.2 != 0).map(|q| (q.0, q.1)).collect();
                }
            }
        }
        // 독구름은 3장 연속 보여야 인정 (잠깐 터지는 효과 무시)
        self.gas_streak = if ter.gas.is_empty() { 0 } else { self.gas_streak + 1 };
        if self.gas_streak < 3 { ter.gas.clear(); }
        // ── 새 방식: 맵을 확정했으면 맵 격자 위에서 위치·경로·조이스틱을 전부 계산
        if !self.maps.is_empty() {
            let (cw, ch) = (self.cw, self.ch);
            self.nav.identify(&self.maps, &ter, vl, f.h, cw, ch, now);
            if let Some(k) = self.nav.map {
                return self.update_on_map(f, k, &ter, vl, vr, sx, sy, in_bush, keep_ratio, now, out);
            }
        }
        self.correct_with_map(vl, vr, f.h, &ter);
        self.remember(vl, vr, f.h, sx, sy, &ter);
        let me = self.to_cell(sx, sy);
        self.locate_on_map(now);
        // 지나온 길: 0.12초마다 월드 위치를 남김 (최근 200개)
        let wpos = (sx + self.cam.0, sy + self.cam.1);
        if now - self.trail_at >= 120 {
            self.trail_at = now;
            if self.trail.last().map_or(true, |l| (l.0 - wpos.0).hypot(l.1 - wpos.1) > h * 0.004) { self.trail.push(wpos); }
            if self.trail.len() > 200 { self.trail.remove(0); }
        }
        out.trail = self.trail.iter().map(|&(x, y)| (x - self.cam.0, y - self.cam.1)).collect();
        // 내 자리(화면에서 캐릭터에 가려 직접 못 보는 칸): 부쉬 안이면 부쉬, 밖이면 부쉬 아님으로 바로 고침
        for a in -1..=1 { for bb in -1..=1 {
            let c = self.cells.entry((me.0 + a, me.1 + bb)).or_default();
            c.gas = false;
            if in_bush { c.bush = 1.0; c.seen = c.seen.max(1); } else if a == 0 && bb == 0 { c.bush = 0.0; }
        } }

        let keep = h * keep_ratio * if in_bush { 0.6 } else { 1.0 };
        out.keep = keep;
        // 상대: 모델 + 빨간 체력바를 합쳐서 찾고, 프레임 사이를 이어 추적 (잠깐 놓쳐도 0.6초는 예상 위치로 유지)
        let mut raw: Vec<(f32, f32)> = detect::enemies(f, vl, vr);
        if model {
            for d in self.dets.iter().filter(|d| d.0 == DET_ENEMY) {
                let bh = d.1[3] - d.1[1];
                // 모델이 체력바만 잡은 납작한 상자면 캐릭터는 그 아래쪽
                let p = ((d.1[0] + d.1[2]) / 2.0, if bh < h * 0.05 { d.1[3] + h * 0.06 } else { d.1[1] + bh * 0.75 });
                if !raw.iter().any(|q| (q.0 - p.0).hypot(q.1 - p.1) < h * 0.07) { raw.push(p); }
            }
        }
        raw.retain(|p| (p.0 - sx).hypot(p.1 - sy) > h * 0.05);   // 내 캐릭터는 제외
        let enemies = self.track_enemies(&raw, now, h);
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
            // 짜 둔 경로를 따라가는 중에는 맵 맞추기가 조금 흔들려도 목표를 안 바꿈 (위험·벽일 때만)
            Some(g) => self.danger(g.0, g.1) || (self.plan.is_empty() && (self.is_wall(g.0, g.1) || (self.goal_kind == Goal::Bush && !self.is_bush(g.0, g.1)))),
        };
        // 내가 경로에서 2칸 넘게 벗어나면(직접 움직였을 때) 즉시 다시 계획
        let off_path = self.path.first().map_or(false, |&p| ((p.0 - me.0).abs().max((p.1 - me.1).abs())) > 4);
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
        } else if self.goal_kind == Goal::Explore && !in_bush && self.plan.is_empty() && now - self.last_plan > 1000 {
            // 돌아다니는 중에도 1초마다 부쉬가 새로 보였는지 확인
            let keep_goal = (self.goal, self.path.clone());
            self.pick_goal(me, Goal::Bush, foe_cell, now);
            if self.goal.is_some() { mode = Mode::ToBush; } else {
                self.goal = keep_goal.0; self.path = keep_goal.1; self.goal_kind = Goal::Explore; self.last_plan = now;
                if self.goal.is_none() { self.pick_goal(me, Goal::Explore, foe_cell, now); }
                mode = Mode::Search;
            }
        } else {
            // 경로는 한 번 짜면 그대로 따라감 (어긋났을 때만 다시 짬 — 아래 '순서 따라가기')
            if self.goal_kind == Goal::Flee && now - self.last_plan > 2500 {
                // 상대는 움직이므로 1.5초마다 피할 곳을 다시 정함
                self.pick_goal(me, Goal::Flee, foe_cell, now);
            } else if let Some(g) = self.goal { if off_path || (self.path.is_empty() && self.plan.is_empty()) { self.plan_to(me, g, foe_cell, now); } }
            mode = match self.goal_kind { Goal::Safe => Mode::Gas, Goal::Flee => Mode::Flee, Goal::Bush => Mode::ToBush, Goal::Wiggle => Mode::Wiggle, Goal::Explore | Goal::None => Mode::Search };
        }
        if foe_dist < keep * 1.25 && foe_dist >= keep && self.goal_kind != Goal::Safe { mode = Mode::Keep; }

        // ── 부쉬 안: 가만히 기다림. "어서 움직이세요!"가 뜨면(또는 20초 지나면) 부쉬 안에서만 1~2칸 움직임
        let (vl0, vr0) = (vl, vr);
        let afk_now = detect::afk_warning(f, vl0, vr0) >= detect::AFK_WARNING;
        if afk_now { self.afk_until = now + 1500; }
        out.afk = afk_now;
        if in_bush && !in_danger && foe_dist >= keep {
            if self.wait_since == 0 { self.wait_since = now; }
            if matches!(self.goal_kind, Goal::Bush | Goal::Explore) { self.clear_goal(); }
            if (now < self.afk_until || now - self.wait_since > 20000) && self.goal.is_none() {
                // 부쉬 칸만 지나서 갈 수 있는 1~2칸 옆 (사방이 부쉬인 칸 우선) → 부쉬 밖으로 안 나감
                let mut opts: Vec<((i32, i32), Vec<(i32, i32)>, bool)> = vec![];
                for (a, b) in [(1, 0), (-1, 0), (0, 1), (0, -1)] {
                    let mut cells = vec![];
                    for k in 1..=2 {
                        let c = (me.0 + a * k, me.1 + b * k);
                        if !self.is_bush(c.0, c.1) || self.is_wall(c.0, c.1) || self.danger(c.0, c.1) { break; }
                        cells.push(c);
                    }
                    if let Some(&last) = cells.last() {
                        let deep = [(1, 0), (-1, 0), (0, 1), (0, -1)].iter().filter(|(x, y)| self.is_bush(last.0 + x, last.1 + y)).count() >= 3;
                        opts.push((last, cells, deep));
                    }
                }
                if opts.iter().any(|o| o.2) { opts.retain(|o| o.2); }
                if !opts.is_empty() {
                    let (g, cells, _) = opts[self.wiggle % opts.len()].clone();
                    self.wiggle += 1;
                    self.goal = Some(g); self.goal_kind = Goal::Wiggle; self.path = cells; self.plan_dirty = true;
                }
                self.wait_since = now;
            }
            mode = if self.goal.is_none() { Mode::InBush } else { Mode::Wiggle };
        } else { self.wait_since = 0; }

        // ── 경로 따라가기: 지나간 칸은 지우고 2~3칸 앞을 향함
        while let Some(&p) = self.path.first() {
            let (px, py) = self.cell_center(p);
            if (px - sx).hypot(py - sy) < self.cw * 0.8 { self.path.remove(0); } else { break; }
        }
        // ── 미리 짠 순서(각도·시간)대로 조이스틱. 실제 위치가 예상과 1.3칸 넘게 어긋나면 그 자리에서 다시 짬
        let mut planned = self.follow_plan(now, sx, sy);
        // 순서를 다 했는데 아직 목표 칸에 못 갔으면(속도 차이 등) 그 자리에서 남은 길을 다시 짬
        if planned.0.is_none() && !planned.1 {
            if let Some(g) = self.goal { let (gx, gy) = self.cell_center(g);
                if ((gx - sx) / self.cw).hypot((gy - sy) / self.ch) > 0.8 && now - self.last_plan > 300 { planned.1 = true; } }
        }
        if planned.1 { if let Some(g) = self.goal { self.plan_to(me, g, foe_cell, now); planned = self.follow_plan(now, sx, sy); } }
        out.plan = self.plan.iter().map(|&(a, ms)| (a, ms as f32 / 1000.0)).collect();
        if let Some((idx, left)) = planned.2 { out.plan_idx = idx; out.plan_left = left; }
        let dir = if let Some(a) = planned.0 {
            Some(a)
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
        self.last_dir = dir.map(|a| (a, now));
        out.gas_depth = if self.map.is_some() { self.gas_est() } else { -1.0 };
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

    /// 경로 칸들 → (조이스틱 각도, 누를 시간) 순서. 같은 방향 칸은 하나로 묶음.
    /// 화면은 위아래가 눌려 보이므로(타일 세로 0.0625H, 가로 0.0722H) 칸 단위로 바꿔서 각도·거리를 셈
    fn build_plan(&mut self, sx: f32, sy: f32, now: u64) {
        self.plan.clear();
        let mut pts = vec![(sx, sy)];
        pts.extend(self.path.iter().map(|&c| self.cell_center(c)));
        let mut cur: Option<(f32, f32)> = None;   // 묶는 중인 칸 단위 이동량
        let mut segs: Vec<(f32, f32)> = vec![];
        for w in pts.windows(2) {
            let d = ((w[1].0 - w[0].0) / self.cw, (w[1].1 - w[0].1) / self.ch);
            if d.0.hypot(d.1) < 0.05 { continue; }
            match cur {
                Some(c) => {
                    let a0 = c.1.atan2(c.0); let a1 = d.1.atan2(d.0);
                    let mut da = (a1 - a0).abs(); if da > std::f32::consts::PI { da = 2.0 * std::f32::consts::PI - da; }
                    if da < 0.21 { cur = Some((c.0 + d.0, c.1 + d.1)); } else { segs.push(c); cur = Some(d); }
                }
                None => cur = Some(d),
            }
        }
        if let Some(c) = cur { segs.push(c); }
        for (dx, dy) in segs {
            let ms = (dx.hypot(dy) / self.speed * 1000.0) as u64;
            if ms >= 30 { self.plan.push((dy.atan2(dx), ms)); }
        }
        // 처음 누를 때 게임이 반응하기까지 약간 걸림
        if let Some(first) = self.plan.first_mut() { first.1 += 120; }
        self.plan_t0 = now; self.plan_cam0 = self.cam; self.plan_dirty = false;
    }

    /// (지금 각도, 다시 짜야 함, (몇 번째 구간, 그 구간 남은 초))
    fn follow_plan(&mut self, now: u64, sx: f32, sy: f32) -> (Option<f32>, bool, Option<(usize, f32)>) {
        if self.plan_dirty { self.build_plan(sx, sy, now); }
        if self.plan.is_empty() { return (None, false, None); }
        let el = now - self.plan_t0;
        // 예상 위치 (칸 단위)
        let (mut ex, mut ey, mut t) = (0.0f32, 0.0f32, 0u64);
        let mut cur = None;
        for (i, &(a, ms)) in self.plan.iter().enumerate() {
            let run = el.saturating_sub(t).min(ms) as f32 / 1000.0;
            ex += a.cos() * self.speed * run; ey += a.sin() * self.speed * run;
            if cur.is_none() && el < t + ms { cur = Some((i, a, (t + ms - el) as f32 / 1000.0)); }
            t += ms;
        }
        // 실제 움직인 칸 수 (카메라 이동). 속도도 같이 보정
        let (ax, ay) = ((self.cam.0 - self.plan_cam0.0) / self.cw, (self.cam.1 - self.plan_cam0.1) / self.ch);
        if self.track_ok {
            if self.speed_meas.0 == 0 { self.speed_meas = (now, self.cam); }
            else if now - self.speed_meas.0 >= 1000 {
                let d = ((self.cam.0 - self.speed_meas.1 .0) / self.cw).hypot((self.cam.1 - self.speed_meas.1 .1) / self.ch);
                let v = d / ((now - self.speed_meas.0) as f32 / 1000.0);
                if cur.is_some() && (1.2..4.5).contains(&v) { self.speed = self.speed * 0.8 + v * 0.2; }
                self.speed_meas = (now, self.cam);
            }
        }
        let off = (ax - ex).hypot(ay - ey);
        // 짜 둔 경로는 끝까지 그대로 감. 2.5칸 넘게 크게 어긋났을 때만 다시 짬
        let replan = self.track_ok && el > 700 && off > 2.5 && now - self.last_plan > 600;
        match cur {
            Some((i, a, left)) => (Some(a), replan, Some((i, left))),
            None => { self.plan.clear(); (None, false, None) }
        }
    }

    /// 맵 찾기·위치 맞추기.
    ///  - 아직 모름: 1.5초마다 지금까지 본 칸(다수결)을 모든 맵과 맞춰 봄. 확실히 1등이면 그 맵으로 정함
    ///  - 앎: 매 화면 지금 보이는 칸으로 주변 ±2칸만 다시 맞춤 → 화면 추적이 밀려도 바로 바로잡힘
    fn locate_on_map(&mut self, now: u64) {
        if self.maps.is_empty() { return; }
        match self.map {
            None => {
                if now - self.last_ident < 1500 || (self.obs_acc.len() < 120 && self.cur_obs.len() < 80) { return; }
                self.last_ident = now;
                // 어느 색이 이 판의 부쉬인지 모르니 세 가지로 다 맞춰 보고 가장 확실한 쪽을 고름
                //  (테마에 따라 초록이 바닥·파이프이고 청록이 부쉬일 때가 있음)
                let mut best_pick: Option<(f32, u8, usize, i32, i32)> = None;
                // 지금 화면 한 장만으로도 맞춰 봄 (추적이 밀려 쌓인 기록이 흐려져도 한 장은 정확함)
                let cur = self.cur_obs.clone();
                let rare_cur = cur.iter().filter(|o| o.1 != mapdb::GROUND).count();
                if rare_cur >= 18 {
                    if let Some((k, ox, oy, best, second)) = mapdb::identify(&self.maps, &cur, false) {
                        if best >= rare_cur as f32 * 0.6 && best >= second * 1.25 + 5.0 {
                            best_pick = Some((best / rare_cur as f32 + (best - second) / best.max(1.0), self.palette.bush_mask, k, ox, oy));
                        }
                    }
                }
                for mask in [0b111u8, 0b101, 0b110] {
                    let obs: Vec<((i32, i32), u8)> = self.obs_acc.iter().filter_map(|(&k, v)| {
                        let mut c = [0u16; 4];
                        c[0] = v[0]; c[2] = v[2]; c[3] = v[3];
                        for (q, bit) in [(4usize, 1u8), (5, 2), (6, 4)] {
                            if mask & bit != 0 { c[1] += v[q]; } else { c[0] += v[q]; }
                        }
                        let (bi, bv) = c.iter().enumerate().max_by_key(|x| *x.1)?;
                        let tot: u16 = c.iter().sum();
                        if *bv as f32 >= tot as f32 * 0.6 { Some((k, bi as u8)) } else { None }
                    }).collect();
                    let rare = obs.iter().filter(|o| o.1 != mapdb::GROUND).count();
                    if rare < 25 { continue; }
                    // '지금 안 도는 맵'으로 표시된 맵도 실제로 나오므로 전부에서 찾음
                    let r = mapdb::identify(&self.maps, &obs, false);
                    if let Some((k, ox, oy, best, second)) = r {
                        if best >= rare as f32 * 0.6 && best >= second * 1.25 + 5.0 {
                            let q = best / rare as f32 + (best - second) / best.max(1.0);
                            if best_pick.map_or(true, |b| q > b.0) { best_pick = Some((q, mask, k, ox, oy)); }
                        }
                    }
                }
                if let Some((_, mask, k, ox, oy)) = best_pick {
                    self.map = Some((k, ox, oy)); self.map_bad = 0; self.last_plan = 0;
                    if mask != self.palette.bush_mask {
                        // 부쉬가 아닌 색으로 기억한 칸은 지움
                        self.palette.bush_mask = mask;
                        for c in self.cells.values_mut() { c.bush = 0.0; }
                    }
                }
            }
            Some((k, ox, oy)) => {
                if self.cur_obs.len() < 40 { return; }
                let m = &self.maps[k];
                let cur = mapdb::score_at(m, &self.cur_obs, ox, oy);
                let mut best = (cur, ox, oy);
                for dx in -4..=4 { for dy in -4..=4 {
                    if dx == 0 && dy == 0 { continue; }
                    let s = mapdb::score_at(m, &self.cur_obs, ox + dx, oy + dy);
                    if s > best.0 { best = (s, ox + dx, oy + dy); }
                } }
                // 조금 나은 정도로는 안 바꿈 (흔들림 방지)
                if best.0 > cur + 2.0 { self.map = Some((k, best.1, best.2)); }
                let rare = self.cur_obs.iter().filter(|o| o.1 != mapdb::GROUND).count() as f32;
                // 계속 안 맞으면(다른 맵이었거나 크게 밀림) 다시 찾기
                if best.0 < rare * 0.2 { self.map_bad += 1; } else { self.map_bad = 0; }
                if self.map_bad > 30 { self.map = None; self.obs_acc.clear(); }
            }
        }
    }

    /// 기억한 칸: ((i, j), 부쉬, 벽) — 맵 맞추기용
    pub fn known_cells(&self) -> Vec<((i32, i32), bool, bool)> {
        self.cells.iter().filter(|(_, c)| c.seen >= 1).map(|(&k, c)| (k, c.bush >= 0.5, c.wall >= 0.5)).collect()
    }

    /// 상대 추적. 화면 좌표 → 월드(카메라 더함)로 이어 붙이고, 2번 이상 본 것만 내보냄
    fn track_enemies(&mut self, raw: &[(f32, f32)], now: u64, h: f32) -> Vec<(f32, f32)> {
        let cam = self.cam;
        let mut used = vec![false; raw.len()];
        for t in self.tracks.iter_mut() {
            let dt = ((now - t.4) as f32 / 1000.0).min(0.6);
            let (px, py) = (t.0 + t.2 * dt, t.1 + t.3 * dt);
            let mut best: Option<(usize, f32)> = None;
            for (k, p) in raw.iter().enumerate() {
                if used[k] { continue; }
                let d = (p.0 + cam.0 - px).hypot(p.1 + cam.1 - py);
                if d < h * 0.12 && best.map_or(true, |b| d < b.1) { best = Some((k, d)); }
            }
            if let Some((k, _)) = best {
                used[k] = true;
                let (wx, wy) = (raw[k].0 + cam.0, raw[k].1 + cam.1);
                let dt = ((now - t.4) as f32 / 1000.0).clamp(0.02, 0.6);
                t.2 = t.2 * 0.6 + (wx - t.0) / dt * 0.4; t.3 = t.3 * 0.6 + (wy - t.1) / dt * 0.4;
                t.0 = t.0 * 0.3 + wx * 0.7; t.1 = t.1 * 0.3 + wy * 0.7;
                t.4 = now; t.5 += 1;
            }
        }
        for (k, p) in raw.iter().enumerate() { if !used[k] { self.tracks.push((p.0 + cam.0, p.1 + cam.1, 0.0, 0.0, now, 1)); } }
        self.tracks.retain(|t| now - t.4 < 600);
        self.tracks.iter().filter(|t| t.5 >= 2).map(|t| {
            let dt = ((now - t.4) as f32 / 1000.0).min(0.3);
            (t.0 + t.2 * dt - cam.0, t.1 + t.3 * dt - cam.1)
        }).collect()
    }

    /// 맵 격자 기반 한 화면 (nav.rs)
    #[allow(clippy::too_many_arguments)]
    fn update_on_map(&mut self, f: &Frame, k: usize, ter: &detect::Terrain, vl: usize, vr: usize, sx: f32, sy: f32, in_bush: bool, keep_ratio: f32, now: u64, mut out: Output) -> Output {
        let (cw, ch, h) = (self.cw, self.ch, f.h as f32);
        let m = &self.maps[k];
        self.nav.localize(m, ter, vl, f.h, cw, ch, sx, sy, now);
        // 상대: 화면(체력바 + 인식 모델) → 맵 좌표
        let mut raw: Vec<(f32, f32)> = detect::enemies(f, vl, vr);
        if now.saturating_sub(self.dets_at) < 400 {
            for d in self.dets.iter().filter(|d| d.0 == DET_ENEMY) {
                let bh = d.1[3] - d.1[1];
                let p = ((d.1[0] + d.1[2]) / 2.0, if bh < h * 0.05 { d.1[3] + h * 0.06 } else { d.1[1] + bh * 0.75 });
                if !raw.iter().any(|q| (q.0 - p.0).hypot(q.1 - p.1) < h * 0.07) { raw.push(p); }
            }
        }
        raw.retain(|p| (p.0 - sx).hypot(p.1 - sy) > h * 0.05);
        let foes_screen = self.track_enemies(&raw, now, h);
        let foes: Vec<(f32, f32)> = foes_screen.iter().filter_map(|&(x, y)| self.nav.to_map(x, y, cw, ch)).collect();
        // 독구름: 보이는 독구름 칸이 맵 가장자리에서 몇 칸 들어왔는지 (가운데값) → 시간에 따라 예상
        if self.battle_t0 == 0 { self.battle_t0 = now; }
        if ter.gas.len() > 20 {
            let mut ds: Vec<i32> = ter.gas.iter().step_by(4).filter_map(|&(x, y)| self.nav.to_map(x as f32, y as f32, cw, ch)).map(|(mx, my)| {
                let (mx, my) = (mx.floor() as i32, my.floor() as i32);
                self.maps[k].edge(mx, my)
            }).filter(|&d| d >= 0 && d < mapdb::N / 2).collect();
            if ds.len() > 5 {
                ds.sort();
                let d = ds[ds.len() * 7 / 10] as f32 + 1.0;
                match self.gas_obs {
                    Some((t, d0)) if now - t > 3000 && d > d0 => {
                        let v = ((d - d0) / ((now - t) as f32 / 1000.0)).clamp(0.05, 0.6);
                        self.gas_v = if self.gas_v > 0.0 { self.gas_v * 0.6 + v * 0.4 } else { v };
                        self.gas_obs = Some((now, d));
                    }
                    None => self.gas_obs = Some((now, d)),
                    _ => {}
                }
            }
        }
        let gas_depth = self.gas_est();
        let afk = detect::afk_warning(f, vl, vr) >= detect::AFK_WARNING;
        let keep_tiles = keep_ratio * h / cw;
        let m = &self.maps[k];
        let (dir, mode) = self.nav.decide(m, now, in_bush, afk, &foes, keep_tiles, gas_depth);
        self.last_dir = dir.map(|a| (a, now));

        // ── 화면에 그릴 것 (맵 좌표 → 화면)
        out.in_bush = in_bush; out.dir = dir; out.afk = afk; out.self_xy = (sx, sy);
        out.keep = keep_tiles * if in_bush { 0.6 } else { 1.0 } * cw;
        out.mode = match mode { 2 => Mode::ToBush, 3 => Mode::InBush, 4 => Mode::Wiggle, 5 => Mode::Flee, 7 => Mode::Gas, _ => Mode::Search };
        out.enemies = foes_screen;
        out.gas_depth = gas_depth;
        let nav = &self.nav;
        if let Some(p) = nav.pos { out.self_xy = nav.to_screen(p.0, p.1, cw, ch).unwrap_or((sx, sy)); }
        out.path = nav.path.iter().filter_map(|&c| nav.to_screen(c.0 as f32 + 0.5, c.1 as f32 + 0.5, cw, ch)).collect();
        out.trail = nav.trail.iter().filter_map(|&(x, y)| nav.to_screen(x, y, cw, ch)).collect();
        if let (Some((x0, y0, ox, oy)), Some(_)) = (nav.frame_tf, nav.pos) {
            let i0 = ox + ((vl as f32 - x0) / cw).floor() as i32 - 1; let i1 = ox + ((vr as f32 - x0) / cw).ceil() as i32 + 1;
            let j0 = oy + ((h * 0.09 - y0) / ch).floor() as i32 - 1; let j1 = oy + ((h - y0) / ch).ceil() as i32 + 1;
            let clip = |r: [f32; 4]| -> Option<[f32; 4]> {
                let r = [r[0].max(vl as f32), r[1].max(h * 0.09), r[2].min(vr as f32), r[3].min(h)];
                if r[2] > r[0] && r[3] > r[1] { Some(r) } else { None }
            };
            let edge = |i: i32, j: i32| m.edge(i, j) as f32;
            for j in j0..=j1 { for i in i0..=i1 {
                let (l, t) = (x0 + (i - ox) as f32 * cw, y0 + (j - oy) as f32 * ch);
                if m.at(i, j) == mapdb::BUSH {
                    if let Some(r) = clip([l, t, l + cw, t + ch]) { out.bush_cells.push(r); }
                    // 바깥 테두리만 (이웃이 부쉬가 아닌 쪽)
                    for (a, b, e) in [(0, -1, [l, t, l + cw, t]), (0, 1, [l, t + ch, l + cw, t + ch]), (-1, 0, [l, t, l, t + ch]), (1, 0, [l + cw, t, l + cw, t + ch])] {
                        if m.at(i + a, j + b) != mapdb::BUSH && e[0] >= vl as f32 && e[2] <= vr as f32 && e[1] >= h * 0.09 && e[3] <= h { out.bush_edges.push(e); }
                    }
                }
                if gas_depth > 0.0 && i >= 0 && j >= 0 && i < m.n && j < m.n && edge(i, j) < gas_depth {
                    if let Some(r) = clip([l, t, l + cw, t + ch]) { out.gas_cells.push(r); }
                }
            } }
        }
        out
    }

    /// 인식 모델 결과 넣기
    pub fn set_detections(&mut self, dets: Vec<(u8, [f32; 4], f32)>, now: u64) { self.dets = dets; self.dets_at = now; }

    /// 시험용 요약
    pub fn debug(&self) -> String { format!("tf={:?} nav={:?} pos={:?} path={} gd={} cam=({:.0},{:.0}) goal={:?} walls={} rej={}", self.nav.frame_tf, self.nav.map.map(|k| self.maps[k].name.clone()), self.nav.pos.map(|p| ((p.0 * 10.0).round() / 10.0, (p.1 * 10.0).round() / 10.0)), self.nav.path.len(), self.gas_depth, self.cam.0, self.cam.1, self.goal, self.cells.values().filter(|c| c.wall > 0.5).count(), self.reject.len()) }

    /// 맵 가장자리에서 독구름 깊이+2칸 안쪽까지는 곧 독이 옴
    fn gas_soon(&self, c: (i32, i32)) -> bool {
        match self.map { Some((_, ox, oy)) if self.gas_est() > 0.0 => {
            let (mx, my) = (c.0 + ox, c.1 + oy);
            (self.maps[self.map.unwrap().0].edge(mx, my) as f32) <= self.gas_est() + 3.0
        } _ => false }
    }

    fn is_blocked(&self, c: (i32, i32)) -> bool { self.blocked.iter().any(|&(k, t)| k == c && self.now < t) }

    fn rejected(&self, c: (i32, i32)) -> bool { self.reject.iter().any(|&(k, t)| k == c && self.now < t) }

    fn clear_goal(&mut self) { self.goal = None; self.goal_kind = Goal::None; self.path.clear(); self.plan.clear(); self.plan_dirty = false; }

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
        let mut cost = if self.map.is_none() && self.cell(c.0, c.1).is_none() { 1.4 } else { 1.0 };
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
            // 가장 가까운 부쉬 (독구름 칸·독구름이 곧 올 가장자리 쪽은 뺌). 사방이 부쉬인 칸이면 조금 더 좋게
            Goal::Bush => self.search(me, foe, false, |s, c, d| if s.is_bush(c.0, c.1) && d >= 1.9 && !s.rejected(c) && !s.danger(c.0, c.1) && !s.gas_soon(c) {
                let deep = [(1, 0), (-1, 0), (0, 1), (0, -1)].iter().filter(|(a, b)| s.is_bush(c.0 + a, c.1 + b)).count() >= 3;
                Some((-d - if deep { 0.0 } else { 0.8 }, deep && d < 6.0)) } else { None }),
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
            Some((g, p)) => { self.goal = Some(g); self.goal_kind = kind; self.path = p; self.plan_dirty = true; }
            None => self.clear_goal(),
        }
    }

    fn plan_to(&mut self, me: (i32, i32), g: (i32, i32), foe: Option<(i32, i32)>, now: u64) {
        let allow = self.goal_kind == Goal::Safe;
        let res = self.search(me, foe, allow, |_, c, _| if c == g { Some((0.0, true)) } else { None });
        self.last_plan = now;
        match res { Some((_, p)) => { self.path = p; self.plan_dirty = true; } None => self.clear_goal() }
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
        let wa = count(&t.water, self);
        // 부쉬 색 종류별 점 수 (청록 / 초록 / 배운 색) — 맵 맞추기 때 어느 색이 진짜 부쉬인지 가림
        let mut bk: HashMap<(i32, i32), [i32; 3]> = HashMap::new();
        for &(x, y, k) in &t.bush_kinds {
            let e = bk.entry(self.to_cell(x as f32, y as f32)).or_insert([0; 3]);
            e[match k { 1 => 0, 2 => 1, _ => 2 }] += 1;
        }
        self.cur_obs.clear();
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
        // 맵 맞추기용 관찰 (애매한 칸은 뺌). 한 칸이 여러 화면에 걸쳐 투표됨
        for i in i0 + 1..i1 { for j in j0 + 1..j1 {
            let (cx, cy) = self.cell_center((i, j));
            if (cx - sx).hypot(cy - sy) < ex { continue; }
            let nb = (*b.get(&(i, j)).unwrap_or(&0) as f32 / expected).min(1.0);
            let nw = (*w.get(&(i, j)).unwrap_or(&0) as f32 / expected).min(1.0);
            let nwa = (*wa.get(&(i, j)).unwrap_or(&0) as f32 / expected).min(1.0);
            let ng = (*g.get(&(i, j)).unwrap_or(&0) as f32 / expected).min(1.0);
            if ng > 0.1 { continue; }
            let kinds = bk.get(&(i, j)).copied().unwrap_or([0; 3]);
            let nall = ((kinds[0] + kinds[1] + kinds[2]) as f32 / expected).min(1.0);
            let kind = if nb >= 0.45 { mapdb::BUSH } else if nwa >= 0.45 { mapdb::WATER } else if nw >= 0.35 { mapdb::WALL }
                else if nb < 0.1 && nw < 0.1 && nwa < 0.1 && nall < 0.1 { mapdb::GROUND } else { 9 };
            if kind != 9 { self.cur_obs.push(((i, j), kind)); }
            if self.map.is_none() {
                // 투표: 0 땅 1(안 씀) 2 벽 3 물 4 청록 풀 5 초록 풀 6 배운 색
                let v = if nall >= 0.45 {
                    let m = (0..3).max_by_key(|&q| kinds[q]).unwrap_or(0); 4 + m
                } else if kind == mapdb::BUSH || kind == 9 { continue } else { kind as usize };
                self.obs_acc.entry((i, j)).or_insert([0; 7])[v] += 1;
            }
        } }
        if self.cells.len() > 30000 { self.cells.retain(|_, c| c.bush > 0.1 || c.wall > 0.1 || c.gas); }
    }
}
