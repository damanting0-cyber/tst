//! 쇼다운 맵 칸 지도 (Brawlify 맵 그림 → 60x60 칸).
//! 한 줄 = "id|이름|현재돌고있음(1/0)|칸 3600글자"  ( . 땅  B 부쉬  W 벽·상자  ~ 물 )
//!
//! 화면에서 본 칸(부쉬·벽·물·땅)을 모든 맵과 겹쳐 보고 가장 잘 맞는 맵·자리를 찾음.
//! 찾은 뒤에는 매 화면 주변(±2칸)만 다시 맞춰서 위치가 밀리지 않게 함.

/// 가장 큰 맵 칸 수 (보통 62: 60칸 + 가장자리 테두리, 일부 맵은 60)
pub const N: i32 = 62;

pub const GROUND: u8 = 0;
pub const BUSH: u8 = 1;
pub const WALL: u8 = 2;
pub const WATER: u8 = 3;

pub struct MapInfo {
    pub id: u32,
    pub name: String,
    pub active: bool,
    /// 한 변의 칸 수
    pub n: i32,
    pub g: Vec<u8>,
}

impl MapInfo {
    /// 맵 밖은 벽
    pub fn at(&self, x: i32, y: i32) -> u8 {
        if x < 0 || y < 0 || x >= self.n || y >= self.n { WALL } else { self.g[(y * self.n + x) as usize] }
    }
    /// 맵 가장자리까지 칸 수
    pub fn edge(&self, x: i32, y: i32) -> i32 { x.min(y).min(self.n - 1 - x).min(self.n - 1 - y) }
}

pub fn parse(text: &str) -> Vec<MapInfo> {
    text.lines().filter_map(|l| {
        // 새 형식: id|이름|도는맵|칸수|칸들 , 예전 형식: id|이름|도는맵|칸들(60x60)
        let p: Vec<&str> = l.trim_end().split('|').collect();
        let (n, cells) = match p.len() { 5 => (p[3].parse::<i32>().ok()?, p[4]), 4 => (60, p[3]), _ => return None };
        if cells.len() != (n * n) as usize { return None; }
        let g = cells.bytes().map(|c| match c { b'B' => BUSH, b'W' => WALL, b'~' => WATER, _ => GROUND }).collect();
        Some(MapInfo { id: p[0].parse().ok()?, name: p[1].to_string(), active: p[2] == "1", n, g })
    }).collect()
}

/// 본 것(행)과 맵(열)이 같을 때 점수. 부쉬·물은 드물어서 맞으면 크게, 땅은 흔해서 작게.
fn score(obs: u8, m: u8) -> f32 {
    match (obs, m) {
        (BUSH, BUSH) => 2.0, (WATER, WATER) => 2.0, (WALL, WALL) => 1.0, (GROUND, GROUND) => 0.2,
        (WALL, WATER) | (WATER, WALL) => 0.7,   // 둘 다 못 지나감 (테마에 따라 물이 연두 바닥처럼 보임)
        (BUSH, GROUND) | (BUSH, WALL) | (BUSH, WATER) | (WATER, GROUND) | (GROUND, WATER) | (WATER, BUSH) | (WALL, BUSH) => -1.0,
        (GROUND, BUSH) => -0.5, (WALL, GROUND) => -0.6, (GROUND, WALL) => -0.4,
        _ => 0.0,
    }
}

/// obs: (내 칸 좌표, 종류). 맵 칸 = 내 칸 + (ox, oy)
pub fn score_at(m: &MapInfo, obs: &[((i32, i32), u8)], ox: i32, oy: i32) -> f32 {
    obs.iter().map(|&((i, j), c)| score(c, m.at(i + ox, j + oy))).sum()
}

/// 모든 맵·자리 중 가장 잘 맞는 것: (맵 번호, ox, oy, 점수, 다른 모양 맵 중 2등 점수)
pub fn identify(maps: &[MapInfo], obs: &[((i32, i32), u8)], only_active: bool) -> Option<(usize, i32, i32, f32, f32)> {
    if obs.is_empty() { return None; }
    let (i0, i1) = (obs.iter().map(|o| o.0 .0).min()?, obs.iter().map(|o| o.0 .0).max()?);
    let (j0, j1) = (obs.iter().map(|o| o.0 .1).min()?, obs.iter().map(|o| o.0 .1).max()?);
    // 드문 것(부쉬·물·벽)만으로 먼저 훑고, 좋은 후보만 전체로 다시 셈 (휴대폰에서도 빠르게)
    let rare: Vec<_> = obs.iter().cloned().filter(|o| o.1 != GROUND).collect();
    let mut per_map: Vec<(f32, usize, i32, i32)> = vec![];
    for (k, m) in maps.iter().enumerate() {
        if only_active && !m.active { continue; }
        let mut best = (f32::MIN, 0, 0);
        for ox in -i0 - 2..=m.n - 1 - i1 + 2 { for oy in -j0 - 2..=m.n - 1 - j1 + 2 {
            let s = score_at(m, &rare, ox, oy);
            if s > best.0 { best = (s, ox, oy); }
        } }
        per_map.push((best.0, k, best.1, best.2));
    }
    per_map.sort_by(|a, b| b.0.partial_cmp(&a.0).unwrap_or(std::cmp::Ordering::Equal));
    // 상위 후보는 주변까지 땅 포함 전체 점수로 다시
    let mut full: Vec<(f32, usize, i32, i32)> = per_map.iter().take(12).map(|&(_, k, ox, oy)| {
        let mut b = (f32::MIN, ox, oy);
        for dx in -1..=1 { for dy in -1..=1 { let s = score_at(&maps[k], obs, ox + dx, oy + dy); if s > b.0 { b = (s, ox + dx, oy + dy); } } }
        (b.0, k, b.1, b.2)
    }).collect();
    full.sort_by(|a, b| b.0.partial_cmp(&a.0).unwrap_or(std::cmp::Ordering::Equal));
    let best = *full.first()?;
    // 2등: 모양이 다른 맵 (솔로·듀오처럼 거의 같은 맵은 빼고)
    let second = full.iter().skip(1).find(|c| {
        let (a, b) = (&maps[best.1], &maps[c.1]);
        a.name != b.name && (a.n != b.n || a.g.iter().zip(&b.g).filter(|(x, y)| x != y).count() > 200)
    }).map_or(0.0, |c| c.0);
    Some((best.1, best.2, best.3, best.0, second))
}
