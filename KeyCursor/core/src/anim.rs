//! 그리기용 애니메이션과 자원 측정 (Rust).
//!  - 메뉴 열림/닫힘, 선택 칸 이동, 테두리 색·밝기·회전, 안내 문구 전환을 여기서 계산 (ease-out)
//!  - 코틀린은 받은 값으로 그리기만 함 → 객체 할당 없이 숫자 배열 하나만 주고받음
//!  - 이 프로세스의 CPU·메모리를 /proc 에서 1초마다 읽음
//!  - 다시 그릴지 말지도 여기서 결정 (가만히 있으면 낮은 프레임으로)

use std::fs;
use std::io::Read;

/// 코틀린이 받는 배열 크기
pub const OUT_LEN: usize = 16;

// out 배열 위치
pub const O_MENU_OPEN: usize = 0;
pub const O_MENU_POS: usize = 1;
pub const O_GLOW_ALPHA: usize = 2;
pub const O_PHASE: usize = 3;
pub const O_TO_MENU: usize = 4;
pub const O_TO_PAUSED: usize = 5;
pub const O_HINT_P: usize = 6;
pub const O_DRAW: usize = 7;
pub const O_CPU: usize = 8;
pub const O_MEM: usize = 9;
pub const O_FPS: usize = 10;
pub const O_PULSE: usize = 11;

pub fn ease_out_cubic(x: f32) -> f32 {
    let x = x.clamp(0.0, 1.0);
    let y = 1.0 - x;
    1.0 - y * y * y
}

/// 지수 감쇠: 목표로 갈수록 느려지는 ease-out. tau = 시간 상수(ms)
pub fn approach(cur: f32, target: f32, dt_ms: f32, tau_ms: f32) -> f32 {
    let k = 1.0 - (-dt_ms / tau_ms).exp();
    cur + (target - cur) * k
}

/// 프로세스 CPU·메모리 측정
pub struct Stats {
    last_ticks: u64,
    last_ms: i64,
    pub cpu: f32,
    pub mem_mb: f32,
    buf: String,
}

impl Stats {
    pub fn new() -> Self { Stats { last_ticks: 0, last_ms: -1, cpu: 0.0, mem_mb: 0.0, buf: String::with_capacity(512) } }

    /// 이 프로세스가 쓴 CPU 시간 (1/100초 단위)
    fn read_ticks(&mut self) -> Option<u64> {
        self.buf.clear();
        fs::File::open("/proc/self/stat").ok()?.read_to_string(&mut self.buf).ok()?;
        parse_stat_ticks(&self.buf)
    }

    fn read_mem_mb(&mut self) -> Option<f32> {
        self.buf.clear();
        fs::File::open("/proc/self/statm").ok()?.read_to_string(&mut self.buf).ok()?;
        parse_statm_mb(&self.buf)
    }

    /// 1초에 한 번만 실제로 읽음
    pub fn sample(&mut self, t: i64) {
        if self.last_ms >= 0 && t - self.last_ms < 1000 { return; }
        let ticks = self.read_ticks();
        if let (Some(tk), true) = (ticks, self.last_ms >= 0) {
            let dt = (t - self.last_ms).max(1) as f32;
            // 1틱 = 10ms, 한 코어 100% 기준
            let used = tk.saturating_sub(self.last_ticks) as f32 * 10.0;
            self.cpu = (used / dt * 100.0).clamp(0.0, 800.0);
        }
        if let Some(tk) = ticks { self.last_ticks = tk; }
        if let Some(m) = self.read_mem_mb() { self.mem_mb = m; }
        self.last_ms = t;
    }
}

/// /proc/self/stat 의 utime + stime. 프로세스 이름에 공백이 있을 수 있어 마지막 ')' 뒤부터 센다.
pub fn parse_stat_ticks(s: &str) -> Option<u64> {
    let rest = &s[s.rfind(')')? + 1..];
    let mut it = rest.split_whitespace();
    // ')' 뒤 첫 칸이 state(3번째 필드). utime = 14번째, stime = 15번째 → state 기준 11, 12번째
    let ut: u64 = it.nth(11)?.parse().ok()?;
    let st: u64 = it.next()?.parse().ok()?;
    Some(ut + st)
}

/// /proc/self/statm 의 두 번째 값(resident, 쪽 수) → MB
pub fn parse_statm_mb(s: &str) -> Option<f32> {
    let pages: f32 = s.split_whitespace().nth(1)?.parse().ok()?;
    Some(pages * 4096.0 / 1_048_576.0)
}

pub struct Anim {
    menu_open: f32,
    menu_pos: f32,
    glow_alpha: f32,
    phase: f32,
    speed: f32,
    to_menu: f32,
    to_paused: f32,
    hint_id: i32,
    hint_t0: i64,
    hint_p: f32,
    last_t: i64,
    last_draw: i64,
    frames: u32,
    fps_t0: i64,
    pub fps: f32,
    pub stats: Stats,
}

impl Anim {
    pub fn new() -> Self {
        Anim {
            menu_open: 0.0, menu_pos: 0.0, glow_alpha: 0.7, phase: 0.0, speed: 30.0,
            to_menu: 0.0, to_paused: 0.0, hint_id: i32::MIN, hint_t0: 0, hint_p: 1.0,
            last_t: -1, last_draw: -1000, frames: 0, fps_t0: -1, fps: 0.0, stats: Stats::new(),
        }
    }

    /// 한 번 돌림. busy = 코틀린이 아는 '움직이는 중' (커서 이동, 누르는 중 등)
    /// mode: 0 대기, 1·2 스캔, 3 메뉴, 4 정지
    pub fn update(&mut self, t: i64, mode: i32, menu_idx: usize, hint_id: i32, busy: bool, out: &mut [f32]) {
        if out.len() < OUT_LEN { return; }
        let dt = if self.last_t < 0 { 16.0 } else { (t - self.last_t).clamp(0, 100) as f32 };
        self.last_t = t;
        let menu = mode == 3;

        // 메뉴: 열릴 땐 빠르게, 닫힐 땐 더 빠르게 (ease-out)
        self.menu_open = approach(self.menu_open, if menu { 1.0 } else { 0.0 }, dt, if menu { 40.0 } else { 32.0 });
        if self.menu_open < 0.004 && !menu { self.menu_open = 0.0; }
        if self.menu_open > 0.996 && menu { self.menu_open = 1.0; }
        // 선택 칸은 미끄러지듯 (처음 열릴 땐 바로 그 자리)
        if self.menu_open < 0.05 { self.menu_pos = menu_idx as f32; }
        self.menu_pos = approach(self.menu_pos, menu_idx as f32, dt, 35.0);
        if (self.menu_pos - menu_idx as f32).abs() < 0.003 { self.menu_pos = menu_idx as f32; }

        // 테두리: 모드마다 목표 밝기·회전 속도, 색은 섞어서 바꿈
        let (speed_t, base) = match mode {
            1 | 2 => (110.0, 0.95),
            3 => (60.0, 0.90),
            4 => (0.0, 0.30),
            _ => (28.0, 0.62),
        };
        let secs = t as f32 / 1000.0;
        let breathe = if mode == 0 { 0.16 * (secs * std::f32::consts::TAU / 3.6).sin() } else { 0.0 };
        self.speed = approach(self.speed, speed_t, dt, 220.0);
        self.glow_alpha = approach(self.glow_alpha, (base + breathe).clamp(0.0, 1.0), dt, 160.0);
        self.phase = (self.phase + self.speed * dt / 1000.0) % 360.0;
        self.to_menu = approach(self.to_menu, if menu { 1.0 } else { 0.0 }, dt, 140.0);
        self.to_paused = approach(self.to_paused, if mode == 4 { 1.0 } else { 0.0 }, dt, 180.0);

        // 안내 문구 바뀔 때 0→1 (ease-out)
        if hint_id != self.hint_id {
            // 맨 처음엔 전환 없이 바로 보여줌
            self.hint_t0 = if self.hint_id == i32::MIN { t - 1000 } else { t };
            self.hint_id = hint_id;
        }
        let raw = ((t - self.hint_t0) as f32 / 160.0).clamp(0.0, 1.0);
        self.hint_p = ease_out_cubic(raw);

        // 다시 그릴까?
        let animating = (self.menu_open > 0.0 && self.menu_open < 1.0)
            || (self.menu_pos - menu_idx as f32).abs() > 0.0
            || self.hint_p < 1.0
            || (self.to_menu > 0.002 && self.to_menu < 0.998 && (menu || self.to_menu > 0.0))
            || self.to_paused > 0.002 && self.to_paused < 0.998;
        let interval: i64 = if busy || animating || mode == 1 || mode == 2 || mode == 3 { 0 }
            else if mode == 4 { 125 }   // 정지: 8fps
            else { 42 };                 // 대기: 약 24fps (숨쉬는 빛만)
        let draw = t - self.last_draw >= interval;
        if draw {
            self.last_draw = t;
            self.frames += 1;
        }
        if self.fps_t0 < 0 { self.fps_t0 = t; }
        if t - self.fps_t0 >= 1000 {
            self.fps = self.frames as f32 * 1000.0 / (t - self.fps_t0) as f32;
            self.frames = 0;
            self.fps_t0 = t;
        }
        self.stats.sample(t);

        out[O_MENU_OPEN] = self.menu_open;
        out[O_MENU_POS] = self.menu_pos;
        out[O_GLOW_ALPHA] = self.glow_alpha;
        out[O_PHASE] = self.phase;
        out[O_TO_MENU] = self.to_menu;
        out[O_TO_PAUSED] = self.to_paused;
        out[O_HINT_P] = self.hint_p;
        out[O_DRAW] = if draw { 1.0 } else { 0.0 };
        out[O_CPU] = self.stats.cpu;
        out[O_MEM] = self.stats.mem_mb;
        out[O_FPS] = self.fps;
        out[O_PULSE] = 1.0 + 0.12 * (secs * std::f32::consts::TAU * 1.6).sin();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ease_out_is_fast_then_slow() {
        assert!(ease_out_cubic(0.5) > 0.8);
        assert_eq!(ease_out_cubic(0.0), 0.0);
        assert_eq!(ease_out_cubic(1.0), 1.0);
    }

    #[test]
    fn approach_converges_without_overshoot() {
        let mut v = 0.0;
        for _ in 0..200 { v = approach(v, 1.0, 16.0, 65.0); assert!(v <= 1.0); }
        assert!(v > 0.999);
    }

    #[test]
    fn menu_opens_and_slides_selection() {
        let mut a = Anim::new();
        let mut o = [0f32; OUT_LEN];
        let mut t = 0;
        for _ in 0..10 { t += 16; a.update(t, 0, 0, 1, false, &mut o); }
        assert_eq!(o[O_MENU_OPEN], 0.0);
        for _ in 0..40 { t += 16; a.update(t, 3, 0, 2, false, &mut o); }
        assert!(o[O_MENU_OPEN] > 0.99);
        // 선택이 3칸 아래로 → 한 프레임 뒤엔 아직 중간
        t += 16; a.update(t, 3, 3, 2, false, &mut o);
        assert!(o[O_MENU_POS] > 0.0 && o[O_MENU_POS] < 3.0);
        assert_eq!(o[O_DRAW], 1.0);
        for _ in 0..60 { t += 16; a.update(t, 3, 3, 2, false, &mut o); }
        assert_eq!(o[O_MENU_POS], 3.0);
        // 닫히면 열림 값이 0으로
        for _ in 0..60 { t += 16; a.update(t, 0, 3, 1, false, &mut o); }
        assert_eq!(o[O_MENU_OPEN], 0.0);
    }

    #[test]
    fn hint_change_restarts_fade() {
        let mut a = Anim::new();
        let mut o = [0f32; OUT_LEN];
        a.update(0, 0, 0, 1, false, &mut o);
        assert_eq!(o[O_HINT_P], 1.0); // 처음엔 바로
        a.update(16, 0, 0, 2, false, &mut o);
        assert!(o[O_HINT_P] < 0.5);
        a.update(400, 0, 0, 2, false, &mut o);
        assert_eq!(o[O_HINT_P], 1.0);
    }

    #[test]
    fn idle_draws_slower_than_busy() {
        let mut a = Anim::new();
        let mut o = [0f32; OUT_LEN];
        let (mut idle, mut busy) = (0, 0);
        let mut t = 0;
        for _ in 0..100 { t += 16; a.update(t, 0, 0, 1, false, &mut o); }
        for _ in 0..100 { t += 16; a.update(t, 0, 0, 1, false, &mut o); if o[O_DRAW] > 0.5 { idle += 1; } }
        for _ in 0..100 { t += 16; a.update(t, 0, 0, 1, true, &mut o); if o[O_DRAW] > 0.5 { busy += 1; } }
        assert!(idle < busy / 2, "idle {idle} busy {busy}");
    }

    #[test]
    fn parses_proc_stat_with_spaces_in_name() {
        let s = "1234 (key cursor) S 1 2 3 4 5 6 7 8 9 10 111 22 0 0 20 0 5 0 100 200 300";
        assert_eq!(parse_stat_ticks(s), Some(133));
    }

    #[test]
    fn parses_statm() {
        let mb = parse_statm_mb("5000 2560 100 10 0 300 0").unwrap();
        assert!((mb - 10.0).abs() < 0.01);
    }

    #[test]
    fn stats_read_own_process() {
        let mut s = Stats::new();
        s.sample(0);
        // 약간 일 시키기
        let mut x = 0u64;
        for i in 0..30_000_000u64 { x = x.wrapping_add(i * i); }
        assert!(x != 1);
        s.sample(1500);
        assert!(s.mem_mb > 0.5, "mem {}", s.mem_mb);
    }
}
