//! 녹화 영상 프레임으로 판단 시험. 프레임 폴더를 BRAWL_FRAMES 환경변수로 지정 (0.5초 간격 jpg).
//! 프레임이 없으면 건너뜀 (저장소에는 영상이 없음).

use brawl_core::brain::Brain;
use brawl_core::detect::{self, State};
use brawl_core::frame::Frame;

fn load(path: &std::path::Path) -> (usize, usize, Vec<u32>) {
    let img = image::open(path).unwrap().to_rgb8();
    let (w, h) = (img.width() as usize, img.height() as usize);
    let px = img.pixels().map(|p| 0xff000000 | (p[0] as u32) << 16 | (p[1] as u32) << 8 | p[2] as u32).collect();
    (w, h, px)
}

fn frames() -> Option<Vec<std::path::PathBuf>> {
    let dir = std::env::var("BRAWL_FRAMES").ok()?;
    let mut v: Vec<_> = std::fs::read_dir(dir).ok()?.filter_map(|e| e.ok().map(|e| e.path())).collect();
    v.sort();
    Some(v)
}

/// 영상 시간표 (사람이 보고 붙인 정답)
fn truth(t: f32) -> Option<State> {
    match t {
        t if t < 3.6 => Some(State::Lobby),
        t if (4.4..8.6).contains(&t) => Some(State::Matchmaking),
        t if (20.0..109.0).contains(&t) => Some(State::Battle),
        t if (111.5..115.0).contains(&t) => Some(State::Over),   // 패배 연출 (공격 버튼 사라짐)
        t if t >= 116.0 => Some(State::Result),
        _ => None, // 로딩·카운트다운·패배 연출 등 전환 구간
    }
}

#[test]
fn states_follow_the_match() {
    let Some(fs) = frames() else { eprintln!("BRAWL_FRAMES 없음 — 건너뜀"); return };
    let mut b = Brain::new();
    let (mut ok, mut bad) = (0, 0);
    let mut wrong = vec![];
    for (i, p) in fs.iter().enumerate() {
        let t = i as f32 * 0.5;
        let (w, h, px) = load(p);
        let o = b.update(&Frame::new(w, h, &px), (t * 1000.0) as u64, 0.3);
        if let Some(exp) = truth(t) {
            // 상태가 바뀐 직후 1초는 흔들림 방지 때문에 늦게 바뀌는 게 정상
            let settle = [3.6, 4.4, 20.0, 109.0, 116.0].iter().any(|&b| t >= b && t < b + 1.6);
            if o.state == exp { ok += 1 } else if !settle { bad += 1; wrong.push((t, exp, o.state)); }
        }
    }
    eprintln!("상태 맞음 {ok}, 틀림 {bad}: {wrong:?}");
    assert!(bad <= 2, "상태 판단이 {bad}번 틀림: {wrong:?}");
}

#[test]
fn gas_only_after_it_arrives() {
    let Some(fs) = frames() else { return };
    let pal = detect::Palette { bush: vec![], wall: vec![] };
    let (mut early, mut late, mut late_n) = (0usize, 0usize, 0usize);
    for (i, p) in fs.iter().enumerate() {
        let t = i as f32 * 0.5;
        if !(20.0..109.0).contains(&t) { continue; }
        let (w, h, px) = load(p);
        let f = Frame::new(w, h, &px);
        let (vl, vr) = detect::viewport(&f);
        let g = detect::terrain(&f, vl, vr, &pal).gas.len();
        if t < 72.0 { early = early.max(g); } else { late += g; late_n += 1; }
    }
    eprintln!("독구름 전 최대 {early}점, 독구름 후 평균 {}점", late / late_n.max(1));
    assert!(early <= 3, "독구름 오기 전인데 {early}점을 독구름으로 봄");
    assert!(late / late_n.max(1) >= 50, "독구름이 왔는데 거의 못 찾음");
}

#[test]
fn bush_contrast_separates() {
    let Some(fs) = frames() else { return };
    let inb = |t: u32| (21..29).contains(&t) || (35..49).contains(&t) || (89..105).contains(&t);
    let out = |t: u32| (29..32).contains(&t) || (50..57).contains(&t) || (65..88).contains(&t) || (105..109).contains(&t);
    let mut b = Brain::new();
    let (mut ok, mut n) = (0, 0);
    for (i, p) in fs.iter().enumerate() {
        let t = i as f32 * 0.5;
        let (w, h, px) = load(p);
        let o = b.update(&Frame::new(w, h, &px), (t * 1000.0) as u64, 0.3);
        if t.fract() != 0.0 { continue; }
        let s = t as u32;
        if inb(s) || out(s) { n += 1; if o.in_bush == inb(s) { ok += 1; } }
    }
    eprintln!("부쉬 안/밖 {ok}/{n} 맞음");
    assert!(ok * 100 >= n * 80, "부쉬 안/밖 정확도 낮음 {ok}/{n}");
}

#[test]
fn camera_still_when_standing() {
    let Some(fs) = frames() else { return };
    let mut b = Brain::new();
    let mut cams = vec![];
    for (i, p) in fs.iter().enumerate() {
        let t = i as f32 * 0.5;
        let (w, h, px) = load(p);
        b.update(&Frame::new(w, h, &px), (t * 1000.0) as u64, 0.3);
        cams.push((t, b.cam()));
    }
    let moved = |a: f32, z: f32| {
        let s: Vec<_> = cams.iter().filter(|(t, _)| *t >= a && *t <= z).collect();
        s.windows(2).map(|w| (w[1].1 .0 - w[0].1 .0).hypot(w[1].1 .1 - w[0].1 .1)).sum::<f32>()
    };
    let still = moved(90.0, 100.0);   // 부쉬 안에 가만히 (잠수 경고가 뜬 구간)
    let walk = moved(50.0, 60.0);     // 걸어 다닌 구간
    eprintln!("가만히 10초 동안 카메라 이동 {still:.0}px, 걸은 10초 동안 {walk:.0}px");
    assert!(still < walk * 0.25, "가만히 있을 때도 많이 움직였다고 봄");
}

/// 두 번째 영상(앱을 켠 채 찍음): 시작 전 화면·패배 뒤에는 '게임 중'이 아니어야 함
#[test]
fn not_battle_before_start_or_after_death() {
    let Ok(dir) = std::env::var("BRAWL_FRAMES2") else { return };
    let mut v: Vec<_> = std::fs::read_dir(dir).unwrap().filter_map(|e| e.ok().map(|e| e.path())).collect();
    v.sort();
    let mut b = Brain::new();
    let mut wrong = vec![];
    for (i, p) in v.iter().enumerate() {
        let t = i as f32 * 0.5;
        let (w, h, px) = load(p);
        let o = b.update(&Frame::new(w, h, &px), (t * 1000.0) as u64, 0.3);
        let battle = o.state == State::Battle;
        let exp = if t <= 8.0 || t >= 24.5 { Some(false) } else if (10.5..=22.5).contains(&t) { Some(true) } else { None };
        if let Some(e) = exp { if e != battle { wrong.push((t, o.state)); } }
    }
    eprintln!("두 번째 영상 틀린 장면: {wrong:?}");
    assert!(wrong.is_empty());
}
