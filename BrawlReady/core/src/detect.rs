//! 화면 판단: 녹화 영상(1760x720, 플립5 쇼다운 한 판)과 스크린샷에서 잰 값으로 맞춘 기준들.

use crate::frame::Frame;
use std::collections::VecDeque;

// ───────── 색 판정 ─────────

/// 맵마다 다른 부쉬·벽 색: 사용자가 찍어서 배운 색 (RGB)
pub struct Palette {
    pub bush: Vec<u32>,
    pub wall: Vec<u32>,
    /// 이번 판에서 부쉬로 칠 색 종류 (1: 청록, 2: 초록, 4: 직접 배운 색). 맵 테마마다 초록이 바닥·파이프일 수 있어서 판마다 정함
    pub bush_mask: u8,
}

impl Palette { pub fn new() -> Self { Palette { bush: vec![], wall: vec![], bush_mask: 0b111 } } }

fn near_any(r: i32, g: i32, b: i32, list: &[u32], tol: i32) -> bool {
    list.iter().any(|&c| {
        let (cr, cg, cb) = (((c >> 16) & 0xff) as i32, ((c >> 8) & 0xff) as i32, (c & 0xff) as i32);
        (r - cr).abs() + (g - cg).abs() + (b - cb).abs() < tol
    })
}

pub fn is_bush(r: i32, g: i32, b: i32, p: &Palette) -> bool { let k = bush_kind(r, g, b, p); k != 0 && p.bush_mask & k != 0 }

/// 부쉬 색 종류: 0 아님, 1 청록 풀, 2 초록 풀(잎 끝·그늘 포함), 4 직접 배운 색
pub fn bush_kind(r: i32, g: i32, b: i32, p: &Palette) -> u8 {
    // 청록 풀 (49, 170, 180) 등 — 빨강이 조금 있어도 파랑이 초록 이상이면 청록
    let teal = r < 75 && (105..=205).contains(&g) && (140..=225).contains(&b) && b + 8 >= g && b - r > 90;
    // 일반 초록 부쉬 (0~10, 157~196, 0~13) + 내가 다가가 연해진 밝은 부쉬 (0~40, 220~240, 0~80)
    // + 그늘진 어두운 부쉬 (0~20, 100~120, 0~60). 독구름(148, 229, 134)·내 초록 고리(91, 223, 85)는 빨강이 커서 제외
    let green = r < 88 && (95..=255).contains(&g) && b < 100 && g - r > 75 && g - b > 65;
    // 잎 끝 노란빛 초록 (75~105, 165~225, 15~30) — 내 고리·체력바는 파랑이 85 정도라 제외됨
    let tips = (60..=120).contains(&r) && (160..=235).contains(&g) && b < 45 && g - r > 80;
    // 그늘진 부쉬 (15~30, 90~105, 30~45)
    let shade = r < 40 && (80..=118).contains(&g) && (18..=62).contains(&b) && g - r > 55;
    if teal { 1 } else if green || tips || shade { 2 } else if near_any(r, g, b, &p.bush, 60) { 4 } else { 0 }
}

pub fn is_wall(r: i32, g: i32, b: i32, p: &Palette) -> bool {
    (r > 170 && g < 80 && (95..=175).contains(&b) && r - b > 45)
        || ((90..=135).contains(&r) && g < 40 && (60..=105).contains(&b))
        || near_any(r, g, b, &p.wall, 60)
}

/// 독구름: 연한 초록 구름 (148, 229, 134), 해골 (174, 218, 165)
pub fn is_gas(r: i32, g: i32, b: i32) -> bool {
    // 독구름 (150, 240, 130) 근처. 연두 바닥의 밝은 테두리 (115, 240, 100)는 빨강·파랑이 작아서 제외
    g > 195 && (135..=200).contains(&r) && (112..=185).contains(&b) && g - r > 40 && g - b > 35
}

/// 물웅덩이 (하늘색). 조이스틱 파랑(30,110,230)은 초록이 작아서, 청록 부쉬는 파랑이 작아서 제외
pub fn is_water(r: i32, g: i32, b: i32) -> bool { b > 200 && (130..=215).contains(&g) && r < 130 && b - r > 90 }

fn is_dark(r: i32, g: i32, b: i32) -> bool { r + g + b < 60 }
fn is_yellow(r: i32, g: i32, b: i32) -> bool { r > 200 && (150..=235).contains(&g) && b < 110 && r - b > 120 }
fn is_white(r: i32, g: i32, b: i32) -> bool { r > 225 && g > 225 && b > 225 }
fn is_blue_bg(r: i32, g: i32, b: i32) -> bool { b > 170 && r < 90 && g < 170 }
fn is_enemy_red(r: i32, g: i32, b: i32) -> bool { r > 195 && g < 75 && b < 95 && r - g > 140 }
fn is_enemy_bar(r: i32, g: i32, b: i32) -> bool {
    is_enemy_red(r, g, b) || ((100..=195).contains(&r) && g < 45 && b < 70 && r - g > 70)
}

// ───────── 게임 상태 ─────────

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum State { Unknown = 0, Lobby = 1, Matchmaking = 2, Battle = 3, Result = 4, Over = 5 }

/// 상태 단서. 영상에서 잰 값:
///  - 게임 중: 양옆 검은 띠 100% / 로비 55% / 매칭 69% / 결과 3%(대신 파란 배경 80%)
#[derive(Debug)]
pub struct Cues { pub side: f32, pub blue: f32, pub yellow: f32, pub attack: f32, pub side_max: f32 }

pub fn cues(f: &Frame) -> Cues {
    Cues {
        // 패널·프레임 표시가 있는 위쪽과 조이스틱이 있는 아래쪽은 빼고 가운데 높이만 봄
        side: f.frac(0.0, 0.12, 0.42, 0.62, 6, is_dark).min(f.frac(0.88, 1.0, 0.42, 0.62, 6, is_dark)),
        // 한쪽 띠가 앱 패널에 가려질 수 있어서 더 어두운 쪽도 따로
        side_max: f.frac(0.0, 0.12, 0.42, 0.62, 6, is_dark).max(f.frac(0.88, 1.0, 0.42, 0.62, 6, is_dark)),
        blue: f.frac(0.0, 1.0, 0.0, 1.0, 12, is_blue_bg),
        yellow: f.frac(0.55, 1.0, 0.75, 1.0, 6, is_yellow),
        // 오른쪽 아래 공격 버튼(어두운 빨강): 살아서 싸우는 중 0.22, 시작 전·카운트다운·패배·결과 0.00
        attack: f.frac(0.89, 0.995, 0.74, 0.99, 4, |r, g, b| r > 40 && r > 2 * g + 10 && r > 2 * b + 10),
    }
}

pub fn raw_state(c: &Cues) -> State {
    if c.side >= 0.9 { return if c.attack >= 0.1 { State::Battle } else { State::Over }; }
    // 한쪽 띠가 앱 패널에 가려져도, 다른 쪽 띠가 검고 공격 버튼이 보이면 전투
    if c.side_max >= 0.95 && c.attack >= 0.15 { return State::Battle; }
    if c.blue >= 0.5 && c.yellow >= 0.03 { return State::Result; }
    if c.yellow >= 0.08 && (0.3..0.8).contains(&c.side) { return State::Lobby; }
    if (0.6..0.85).contains(&c.side) && c.yellow < 0.05 { return State::Matchmaking; }
    State::Unknown
}

// ───────── 화면 영역 ─────────

/// 게임 영역 (양옆 검은 띠 제외)
pub fn viewport(f: &Frame) -> (usize, usize) {
    let lit = |x: usize| {
        let (mut s, mut n) = (0i32, 0i32);
        // 위쪽은 앱의 알약·패널이 검은 띠 위에 떠 있을 수 있어서 화면 중간 아래만 봄 (조이스틱보다는 위)
        let mut y = (f.h as f32 * 0.40) as usize;
        while (y as f32) < f.h as f32 * 0.66 { let (r, g, b) = f.rgb(x, y); s += r + g + b; n += 1; y += (f.h / 25).max(1); }
        s / n.max(1) > 60
    };
    let mut l = 0; while l < f.w / 3 && !lit(l) { l += 2; }
    let mut r = f.w - 1; while r > f.w * 2 / 3 && !lit(r) { r -= 2; }
    // 양옆 띠는 폭이 같음. 왼쪽이 앱 패널에 가려 밝게 보이면(띠가 좁게 잡힘) 오른쪽 기준으로 맞춤
    let lr = f.w - 1 - r;
    if lr > l + f.w / 100 { l = lr; }
    (l, r)
}

// ───────── 내 캐릭터 ─────────

/// 부쉬 안이면 캐릭터가 어둡고 반투명해져 명암 차이가 작아짐.
/// 영상 시험: 부쉬 안 중간값 16, 밖 중간값 32 → 22 미만이면 안 (75초 중 65초 맞음).
pub fn self_contrast(f: &Frame, cx: usize, cy: usize) -> f32 {
    let h = f.h as f32;
    let (y0, y1) = ((cy as f32 - 0.058 * h) as usize, (cy as f32 + 0.008 * h) as usize);
    let (x0, x1) = ((cx as f32 - 0.039 * h) as usize, (cx as f32 + 0.039 * h) as usize);
    let mut v: Vec<f32> = Vec::new();
    let step = ((h / 360.0) as usize).max(1) * 2;
    let mut y = y0;
    while y < y1 {
        let mut x = x0;
        while x < x1 {
            let (r, g, b) = f.rgb(x, y);
            if !(g > 150 && g - r > 50 && g - b > 50) { v.push(0.3 * r as f32 + 0.59 * g as f32 + 0.11 * b as f32); }
            x += step;
        }
        y += step;
    }
    if v.is_empty() { return 99.0; }
    let m = v.iter().sum::<f32>() / v.len() as f32;
    (v.iter().map(|x| (x - m) * (x - m)).sum::<f32>() / v.len() as f32).sqrt()
}

pub const IN_BUSH_CONTRAST: f32 = 22.0;

// ───────── 색 덩어리 ─────────

pub struct Blob { pub min_x: usize, pub min_y: usize, pub max_x: usize, pub max_y: usize, pub count: usize, pub step: usize }
impl Blob {
    pub fn w(&self) -> usize { (self.max_x - self.min_x + 1) * self.step }
    pub fn h(&self) -> usize { (self.max_y - self.min_y + 1) * self.step }
    pub fn cx(&self) -> usize { (self.min_x + self.max_x + 1) * self.step / 2 }
    pub fn cy(&self) -> usize { (self.min_y + self.max_y + 1) * self.step / 2 }
    pub fn fill(&self) -> f32 { self.count as f32 / ((self.max_x - self.min_x + 1) * (self.max_y - self.min_y + 1)) as f32 }
}

pub fn blobs(f: &Frame, x0: usize, y0: usize, x1: usize, y1: usize, step: usize, pred: impl Fn(i32, i32, i32) -> bool) -> Vec<Blob> {
    let (gx0, gy0) = (x0 / step, y0 / step);
    let gw = x1.saturating_sub(x0) / step; let gh = y1.saturating_sub(y0) / step;
    if gw == 0 || gh == 0 { return vec![]; }
    let mut mask = vec![false; gw * gh];
    for gy in 0..gh { for gx in 0..gw {
        let (r, g, b) = f.rgb((gx0 + gx) * step, (gy0 + gy) * step);
        mask[gy * gw + gx] = pred(r, g, b);
    } }
    let mut seen = vec![false; gw * gh];
    let mut out = vec![];
    let mut q = VecDeque::new();
    for s in 0..mask.len() {
        if !mask[s] || seen[s] { continue; }
        seen[s] = true; q.push_back(s);
        let (mut mnx, mut mny, mut mxx, mut mxy, mut n) = (usize::MAX, usize::MAX, 0, 0, 0);
        while let Some(i) = q.pop_front() {
            n += 1;
            let (x, y) = (i % gw, i / gw);
            mnx = mnx.min(x); mxx = mxx.max(x); mny = mny.min(y); mxy = mxy.max(y);
            let mut push = |k: usize| if mask[k] && !seen[k] { seen[k] = true; q.push_back(k); };
            if x > 0 { push(i - 1); } if x + 1 < gw { push(i + 1); }
            if y > 0 { push(i - gw); } if y + 1 < gh { push(i + gw); }
        }
        if n >= 6 { out.push(Blob { min_x: mnx + gx0, min_y: mny + gy0, max_x: mxx + gx0, max_y: mxy + gy0, count: n, step }); }
    }
    out
}

// ───────── 상대 ─────────

/// 상대 위치 (체력바 아래 몸통). 파워 큐브 상자(아래 주황 면)·초상화 테두리·공격 버튼 제외
pub fn enemies(f: &Frame, vl: usize, vr: usize) -> Vec<(f32, f32)> {
    let (w, h) = (f.w as f32, f.h as f32);
    let step = (f.w / 1300).max(1);
    let frac_in = |x0: usize, x1: usize, y0: usize, y1: usize, st: usize, p: &dyn Fn(i32, i32, i32) -> bool| {
        let (mut hit, mut tot) = (0, 0);
        let mut y = y0; while y < y1.min(f.h) { let mut x = x0; while x < x1.min(f.w) {
            let (r, g, b) = f.rgb(x, y); tot += 1; if p(r, g, b) { hit += 1; } x += st; } y += st; }
        if tot == 0 { 0.0 } else { hit as f32 / tot as f32 }
    };
    let mut out: Vec<(usize, f32, f32)> = blobs(f, vl, (h * 0.03) as usize, vr, (h * 0.97) as usize, step, is_enemy_bar)
        .into_iter()
        .filter(|b| {
            let (bw, bh) = (b.w() as f32, b.h() as f32);
            bw >= w * 0.015 && bh <= h * 0.03 && bw / bh >= 3.0 && b.fill() >= 0.5
        })
        .filter(|b| !(b.cx() as f32 > w * 0.86 && b.cy() as f32 > h * 0.68))
        .filter(|b| {
            let (x0, x1) = (b.min_x * b.step, (b.max_x + 1) * b.step);
            let wa = frac_in(x0, x1, (b.cy() as f32 - h * 0.055).max(0.0) as usize, b.cy().saturating_sub(b.h()), 2, &is_white);
            let crate_ = frac_in(x0, x1, (b.cy() as f32 + h * 0.02) as usize, (b.cy() as f32 + h * 0.08) as usize, 3,
                &|r, g, b| r > 200 && (110..=185).contains(&g) && b < 140);
            wa >= 0.03 && crate_ < 0.10
        })
        .map(|b| (b.count, b.cx() as f32, b.cy() as f32 + h * 0.075))
        .collect();
    out.sort_by(|a, b| b.0.cmp(&a.0));
    out.into_iter().take(5).map(|(_, x, y)| (x, y)).collect()
}

// ───────── 플레이 버튼 ─────────

pub fn play_button(f: &Frame) -> Option<(f32, f32)> {
    let (w, h) = (f.w as f32, f.h as f32);
    let step = (f.w / 400).max(4);
    blobs(f, 0, (h * 0.40) as usize, f.w, f.h, step, is_yellow)
        .into_iter()
        .filter(|b| {
            let a = b.w() as f32 / b.h() as f32;
            b.w() as f32 >= w * 0.09 && b.h() as f32 >= h * 0.05 && (1.8..7.0).contains(&a) && b.fill() >= 0.45
        })
        .max_by_key(|b| b.count)
        .map(|b| (b.cx() as f32, b.cy() as f32))
}

// ───────── 지형 점들 ─────────

pub struct Terrain {
    pub bush: Vec<(u16, u16)>,
    pub wall: Vec<(u16, u16)>,
    pub gas: Vec<(u16, u16)>,
    pub water: Vec<(u16, u16)>,
    /// 부쉬 색 점 전부 (종류 포함)
    pub bush_kinds: Vec<(u16, u16, u8)>,
    pub step: usize,
    /// 게임 화면 오른쪽 끝
    pub vr: usize,
    /// 나머지 점 (땅·벽·기타) 색: 맵 격자 맞추기에서 '땅 색'을 정해 벽과 가름
    pub rest: Vec<(u16, u16, u32)>,
}

/// 게임 영역을 훑어 부쉬·벽·독구름 점을 모음.
/// 독구름은 '화면 가장자리와 이어진 것'만 인정 (영상: 독구름 전엔 0칸, 들어온 뒤엔 수백 칸).
pub fn terrain(f: &Frame, vl: usize, vr: usize, pal: &Palette) -> Terrain { terrain_at(f, vl, vr, pal, (vl + vr) / 2, f.h / 2) }

/// (sx, sy): 내 캐릭터 화면 위치 (그 주변은 캐릭터라서 뺌)
pub fn terrain_at(f: &Frame, vl: usize, vr: usize, pal: &Palette, sx: usize, sy: usize) -> Terrain { terrain_skip(f, vl, vr, pal, sx, sy, None) }

/// skip: 앱 패널처럼 게임 위에 떠 있어서 보지 말아야 할 곳 [x0, y0, x1, y1]
pub fn terrain_skip(f: &Frame, vl: usize, vr: usize, pal: &Palette, sx: usize, sy: usize, skip: Option<[f32; 4]>) -> Terrain {
    let h = f.h;
    let step = ((h as f32 * 0.0665 / 8.0) as usize).max(2);
    let ex = h as f32 * 0.06;
    let y0 = (h as f32 * 0.08) as usize;
    let gw = (vr - vl) / step + 1; let gh = (h - y0) / step + 1;
    let mut gas_mask = vec![false; gw * gh];
    let mut t = Terrain { bush: vec![], wall: vec![], gas: vec![], water: vec![], bush_kinds: vec![], step, vr, rest: vec![] };
    for j in 0..gh { for i in 0..gw {
        let (x, y) = (vl + i * step, y0 + j * step);
        if x >= vr || y >= h { continue; }
        let (r, g, b) = f.rgb(x, y);
        let near_self = ((x as f32 - sx as f32).powi(2) + (y as f32 - sy as f32).powi(2)).sqrt() < ex;
        let panel = (y as f32) < h as f32 * 0.22 && x < vl + (vr - vl) * 35 / 100;
        let covered = skip.map_or(false, |k| (x as f32) >= k[0] && (x as f32) <= k[2] && (y as f32) >= k[1] && (y as f32) <= k[3]);
        if near_self || panel || covered { continue; }
        if is_gas(r, g, b) { gas_mask[j * gw + i] = true; }
        else if let k @ 1.. = bush_kind(r, g, b, pal) {
            // 종류는 다 모아 두고(맵 맞추기용), 이번 판에 부쉬로 치는 종류만 부쉬로
            t.bush_kinds.push((x as u16, y as u16, k));
            if pal.bush_mask & k != 0 { t.bush.push((x as u16, y as u16)); }
        }
        else if is_wall(r, g, b, pal) { t.wall.push((x as u16, y as u16)); }
        else if is_water(r, g, b) { t.water.push((x as u16, y as u16)); }
        else { t.rest.push((x as u16, y as u16, ((r as u32) << 16) | ((g as u32) << 8) | b as u32)); }
    } }
    // 독구름: 2칸 넓혀 구름 사이 틈을 메운 뒤, 가장자리에서 이어진 것만
    let r = 2usize;
    let mut dil = vec![false; gw * gh];
    for j in 0..gh { for i in 0..gw { if gas_mask[j * gw + i] {
        for b in j.saturating_sub(r)..(j + r + 1).min(gh) { for a in i.saturating_sub(r)..(i + r + 1).min(gw) { dil[b * gw + a] = true; } }
    } } }
    let mut seen = vec![false; gw * gh];
    let mut q = VecDeque::new();
    for j in 0..gh { for i in 0..gw {
        if dil[j * gw + i] && (i == 0 || j == 0 || i == gw - 1 || j == gh - 1) { seen[j * gw + i] = true; q.push_back(j * gw + i); }
    } }
    while let Some(k) = q.pop_front() {
        let (i, j) = (k % gw, k / gw);
        let mut push = |n: usize| if dil[n] && !seen[n] { seen[n] = true; q.push_back(n); };
        if i > 0 { push(k - 1); } if i + 1 < gw { push(k + 1); }
        if j > 0 { push(k - gw); } if j + 1 < gh { push(k + gw); }
    }
    for j in 0..gh { for i in 0..gw { if gas_mask[j * gw + i] && seen[j * gw + i] {
        t.gas.push(((vl + i * step) as u16, (y0 + j * step) as u16));
    } } }
    // 독구름은 넓게 퍼져 있음: 게임 영역의 1.2% 미만이면 효과(상자 깨짐 등)로 보고 버림
    // 영상: 독구름 전 최대 83점(상자 깨지는 효과), 독구름 후 평균 1,486점
    if (t.gas.len() as f32) < (gw * gh) as f32 * 0.012 { t.gas.clear(); }
    t
}

/// 카메라 추적용 축소 지형 지도: 1 부쉬, 2 벽, 0 기타, -1 판단 안 함(내 주변·패널 자리)
pub const TW: usize = 96;
pub const TH: usize = 40;
pub fn thumb(f: &Frame, vl: usize, vr: usize, pal: &Palette) -> Vec<i8> {
    let h = f.h as f32;
    let y0 = h * 0.08;
    let cw = (vr - vl) as f32 / TW as f32; let ch = (h - y0) / TH as f32;
    let (sx, sy) = ((vl + vr) as f32 / 2.0, h / 2.0);
    let mut out = vec![0i8; TW * TH];
    for j in 0..TH { for i in 0..TW {
        let x = vl as f32 + (i as f32 + 0.5) * cw; let y = y0 + (j as f32 + 0.5) * ch;
        out[j * TW + i] = if ((x - sx).powi(2) + (y - sy).powi(2)).sqrt() < h * 0.13 { -1 }
            else if y < h * 0.22 && x < vl as f32 + (vr - vl) as f32 * 0.35 { -1 }
            else {
                let (r, g, b) = f.rgb(x as usize, y as usize);
                if is_bush(r, g, b, pal) { 1 } else if is_wall(r, g, b, pal) { 2 } else { 0 }
            };
    } }
    out
}

/// 타일 줄 위치(화면 좌표 기준 위상): 벽·부쉬 경계가 가장 많이 겹치는 자리.
/// 타일 간격: 가로 0.0722H, 세로 0.0625H (맵 파일과 영상을 겹쳐 맞춰서 잼: 52px·45px @720)
pub fn tile_phase(f: &Frame, vl: usize, vr: usize, pal: &Palette, cw: f32, ch: f32) -> Option<(f32, f32)> {
    let h = f.h;
    let y0 = (h as f32 * 0.12) as usize;
    let cls = |x: usize, y: usize| { let (r, g, b) = f.rgb(x, y); if is_wall(r, g, b, pal) { 2 } else if is_bush(r, g, b, pal) { 1 } else { 0 } };
    let (nx, ny) = (cw.round() as usize, ch.round() as usize);
    if nx < 4 || ny < 4 { return None; }
    let mut hx = vec![0u32; nx]; let mut hy = vec![0u32; ny];
    let mut y = y0;
    while y < h - 2 {
        let mut prev = cls(vl, y);
        for x in (vl + 1)..vr { let c = cls(x, y); if c != prev && (c == 2 || prev == 2 || c == 1 || prev == 1) { hx[x % nx] += 1; } prev = c; }
        y += 6;
    }
    let mut x = vl + 2;
    while x < vr {
        let mut prev = cls(x, y0);
        for y in (y0 + 1)..h { let c = cls(x, y); if c != prev && (c == 2 || prev == 2 || c == 1 || prev == 1) { hy[y % ny] += 1; } prev = c; }
        x += 6;
    }
    let best = |hh: &Vec<u32>| {
        let n = hh.len();
        (0..n).max_by_key(|&i| hh[(i + n - 1) % n] + hh[i] * 2 + hh[(i + 1) % n]).map(|i| (i, hh.iter().sum::<u32>()))
    };
    let (px, sx) = best(&hx)?; let (py, sy) = best(&hy)?;
    if sx < 40 || sy < 40 { return None; }
    Some((px as f32, py as f32))
}

// ───────── "전투가 진행 중입니다! 어서 움직이세요!" (잠수 경고) ─────────

/// 화면 가운데 위쪽(높이 33~42%)에 검은 테두리를 두른 흰 글자 줄이 뜨는지.
/// 녹화 영상: 경고 화면 0.07~0.09, 평소 게임 화면 0.001 안팎 → 0.05 넘으면 경고.
/// 앱이 그리는 흰 선·원은 검은 테두리가 없어서 걸리지 않음.
pub fn afk_warning(f: &Frame, vl: usize, vr: usize) -> f32 {
    let h = f.h as f32; let vw = (vr - vl) as f32;
    let (y0, y1) = ((h * 0.33) as usize, (h * 0.42) as usize);
    let (x0, x1) = (vl + (vw * 0.18) as usize, vl + (vw * 0.82) as usize);
    let k = ((h / 360.0) as usize).max(1);   // 테두리 두께 (720p 기준 2~3픽셀)
    let dark = |x: usize, y: usize| { let (r, g, b) = f.rgb(x, y); r + g + b < 110 };
    let (mut hit, mut tot) = (0u32, 0u32);
    let mut y = y0;
    while y < y1 {
        let mut x = x0;
        while x < x1 {
            tot += 1;
            let (r, g, b) = f.rgb(x, y);
            if r.min(g).min(b) > 232 {
                let mut near = false;
                for d in 1..=k + 1 {
                    if dark(x + d, y) || dark(x.saturating_sub(d), y) || dark(x, y + d) || dark(x, y.saturating_sub(d)) { near = true; break; }
                }
                if near { hit += 1; }
            }
            x += 1;
        }
        y += 1;
    }
    if tot == 0 { 0.0 } else { hit as f32 / tot as f32 }
}

pub const AFK_WARNING: f32 = 0.03;

// ───────── 내 캐릭터 찾기 ─────────

/// 내 캐릭터 위치. 내 머리 위에는 초록 체력바 바로 아래에 주황 탄약 칸이 붙어 있음 (상대·팀원에는 탄약 칸 없음).
/// 맵 가장자리에서는 카메라가 멈춰서 캐릭터가 화면 가운데에 없으므로 이걸로 찾음.
/// 돌려주는 값: 캐릭터 몸 가운데 (체력바보다 0.092H 아래). 녹화 영상·캡처에서 확인.
pub fn self_bar(f: &Frame, vl: usize, vr: usize) -> Option<(f32, f32)> {
    let h = f.h as f32;
    let green = |x: usize, y: usize| { let (r, g, b) = f.rgb(x, y); g > 200 && g - r > 60 && g - b > 100 };
    let orange = |x: usize, y: usize| { let (r, g, b) = f.rgb(x, y); r > 190 && g > 95 && g < 175 && b < 130 && r - b > 90 };
    let minw = (h * 0.05) as usize; let maxw = (h * 0.16) as usize;
    let (k0, k1) = ((h * 0.006) as usize, (h * 0.025) as usize);
    let maxgap = ((h * 0.013) as usize).max(3);
    let mut best: Option<(f32, f32, f32)> = None;
    let mut y = (h * 0.08) as usize;
    while y < (h * 0.85) as usize {
        let mut x = vl; let mut run = 0usize; let mut gap = 0usize;
        while x <= vr {
            let g = x < vr && green(x, y);
            // 앱이 그린 선(방향 화살표 등)이 체력바를 가로질러도 이어지도록 틈을 조금 허용
            if g { run += 1 + gap; gap = 0; } else if run > 0 && gap < maxgap { gap += 1; } else {
                if run >= minw && run <= maxw {
                    let (s, e) = (x - gap - run, x - gap);
                    // 바로 아래에 주황 탄약 칸
                    let mut ok = 0.0f32;
                    for k in k0..k1 {
                        if y + k >= f.h { break; }
                        let mut c = 0; let mut n = 0; let mut xx = s; while xx < e { if orange(xx, y + k) { c += 1; } n += 1; xx += 2; }
                        ok = ok.max(c as f32 / n.max(1) as f32);
                    }
                    if ok > 0.4 && best.map_or(true, |b| ok > b.2) { best = Some(((s + e) as f32 / 2.0, y as f32 + h * 0.092, ok)); }
                }
                run = 0; gap = 0;
            }
            x += 1;
        }
        y += 2;
    }
    best.map(|b| (b.0, b.1))
}
