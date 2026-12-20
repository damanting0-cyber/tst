//! 스캔 커서 상태기계.
//!
//! 키 2개(위 = 0, 아래 = 1)만으로 화면 어디든 누르는 방식:
//!   대기 ─위(짧게)→ 세로선이 좌우로 이동 ─위→ X 고정 → 가로선이 상하로 이동 ─위→ 그 지점 클릭
//!   선이 이동 중일 때 아래(짧게) = 방향 반대로, 길게 = 취소
//!   대기 ─아래(짧게)→ 메뉴 (아래 = 다음 항목, 위 = 실행, 길게 = 닫기)
//!   대기에서 위 길게 = 뒤로, 아래 길게 = 홈
//!   두 키 동시 = 일시정지/재개 (일시정지 중엔 볼륨키가 원래대로 동작)

pub const KEY_UP: i32 = 0;
pub const KEY_DOWN: i32 = 1;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Mode {
    Idle = 0,
    SweepX = 1,
    SweepY = 2,
    Menu = 3,
    Paused = 4,
}

/// 메뉴 항목 (순서 = 화면에 보이는 순서)
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Item {
    ScrollDown = 0,
    ScrollUp = 1,
    Back = 2,
    Home = 3,
    Recents = 4,
    Notifications = 5,
    VolUp = 6,
    VolDown = 7,
    LongPress = 8,
    Drag = 9,
    Pause = 10,
    Close = 11,
}
pub const MENU: [Item; 12] = [
    Item::ScrollDown, Item::ScrollUp, Item::Back, Item::Home, Item::Recents, Item::Notifications,
    Item::VolUp, Item::VolDown, Item::LongPress, Item::Drag, Item::Pause, Item::Close,
];

/// 코틀린이 실제로 실행할 일
#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Action {
    Tap(f32, f32),
    LongPress(f32, f32),
    Swipe(f32, f32, f32, f32),
    Global(Item),
    /// 진동/소리 피드백: 0 = 살짝(이동·고정), 1 = 실행, 2 = 취소
    Haptic(i32),
}

impl Action {
    /// [종류, a, b, c, d]
    pub fn encode(&self) -> [f32; 5] {
        match *self {
            Action::Tap(x, y) => [1.0, x, y, 0.0, 0.0],
            Action::LongPress(x, y) => [2.0, x, y, 0.0, 0.0],
            Action::Swipe(a, b, c, d) => [3.0, a, b, c, d],
            Action::Global(i) => [4.0, i as i32 as f32, 0.0, 0.0, 0.0],
            Action::Haptic(k) => [5.0, k as f32, 0.0, 0.0, 0.0],
        }
    }
}

#[derive(Clone, Copy, Default)]
struct KeyState {
    down: bool,
    t0: i64,
    /// 길게 판정이 이미 났거나 동시 누르기에 쓰여서 뗄 때 아무 일도 안 함
    used: bool,
    /// 누름을 시스템(볼륨)으로 흘려보냈음 → 뗌도 반드시 흘려보내야 볼륨 키가 안 꼬임
    passed: bool,
}

pub struct Config {
    /// 세로선이 화면 가로를 한 번 지나가는 시간 (ms)
    pub sweep_ms: f32,
    /// 길게 누르기 판정 시간 (ms)
    pub long_ms: i64,
    /// 메뉴를 가만히 두면 닫히는 시간 (ms)
    pub menu_timeout_ms: i64,
}

impl Default for Config {
    fn default() -> Self {
        Config { sweep_ms: 2600.0, long_ms: 450, menu_timeout_ms: 8000 }
    }
}

pub struct Engine {
    pub cfg: Config,
    pub w: f32,
    pub h: f32,
    pub mode: Mode,
    /// 마지막으로 고정한 지점 (다음 스캔이 여기서 출발)
    pub cur: (f32, f32),
    /// 지금 움직이는 선 위치
    pub line: (f32, f32),
    dir: f32,
    last_t: i64,
    keys: [KeyState; 2],
    pub menu_idx: usize,
    menu_t: i64,
    /// 다음 선택을 길게 누르기로
    pub hold_next: bool,
    /// 끌기: 첫 점을 골랐으면 Some
    pub drag_from: Option<(f32, f32)>,
    pub drag_armed: bool,
    /// 일시정지 전 모드
    before_pause: Mode,
    actions: Vec<Action>,
    /// 마지막으로 실행한 지점 (클릭 효과 그리기용)
    pub last_hit: (f32, f32, i64),
}

impl Engine {
    pub fn new(w: f32, h: f32) -> Self {
        Engine {
            cfg: Config::default(),
            w, h,
            mode: Mode::Idle,
            cur: (w * 0.5, h * 0.5),
            line: (w * 0.5, h * 0.5),
            dir: 1.0,
            last_t: -1,
            keys: [KeyState::default(); 2],
            menu_idx: 0,
            menu_t: 0,
            hold_next: false,
            drag_from: None,
            drag_armed: false,
            before_pause: Mode::Idle,
            actions: Vec::new(),
            last_hit: (0.0, 0.0, -100_000),
        }
    }

    pub fn resize(&mut self, w: f32, h: f32) {
        if w <= 0.0 || h <= 0.0 { return; }
        let (ow, oh) = (self.w.max(1.0), self.h.max(1.0));
        self.cur = (self.cur.0 / ow * w, self.cur.1 / oh * h);
        self.line = (self.line.0 / ow * w, self.line.1 / oh * h);
        self.w = w;
        self.h = h;
    }

    /// 처음 상태로 (접었다 폈을 때 등)
    pub fn reset(&mut self) {
        let paused = self.mode == Mode::Paused;
        self.mode = if paused { Mode::Paused } else { Mode::Idle };
        self.keys = [KeyState::default(); 2];
        self.hold_next = false;
        self.drag_from = None;
        self.drag_armed = false;
        self.actions.clear();
    }

    fn other(k: i32) -> usize { if k == KEY_UP { 1 } else { 0 } }

    /// 키 입력. 돌려주는 값: 이 키를 앱이 먹었는지 (false면 원래 볼륨 동작)
    pub fn key(&mut self, k: i32, down: bool, t: i64) -> bool {
        if !(k == KEY_UP || k == KEY_DOWN) { return false; }
        let i = k as usize;
        let o = Self::other(k);
        if down {
            if self.keys[i].down { return !self.keys[i].passed; } // 반복 입력
            self.keys[i] = KeyState { down: true, t0: t, used: false, passed: false };
            if self.keys[o].down && !self.keys[o].used && t - self.keys[o].t0 < self.cfg.long_ms * 2 {
                // 두 키 동시 → 일시정지/재개
                self.keys[i].used = true;
                self.keys[o].used = true;
                self.toggle_pause();
                return true;
            }
            if self.mode == Mode::Paused {
                // 일시정지 중: 혹시 다른 키도 누르는지 지켜보되 볼륨은 그대로
                self.keys[i].passed = true;
                return false;
            }
            true
        } else {
            let st = self.keys[i];
            self.keys[i].down = false;
            if !st.down { return self.mode != Mode::Paused; }
            if st.passed { return false; }
            if st.used { return true; }
            if self.mode == Mode::Paused { return false; }
            // 다른 키가 아직 눌려 있는데 그쪽이 동시 판정 대기 중이면 이 키는 짧게로 처리
            self.short(k, t);
            true
        }
    }

    fn toggle_pause(&mut self) {
        if self.mode == Mode::Paused {
            self.mode = Mode::Idle;
            self.push(Action::Haptic(1));
        } else {
            self.before_pause = self.mode;
            self.mode = Mode::Paused;
            self.hold_next = false;
            self.drag_from = None;
            self.drag_armed = false;
            self.push(Action::Haptic(2));
        }
    }

    fn push(&mut self, a: Action) { self.actions.push(a); }

    fn start_sweep_x(&mut self, t: i64) {
        self.mode = Mode::SweepX;
        self.line = self.cur;
        // 오른쪽 끝 근처면 왼쪽으로 출발
        self.dir = if self.cur.0 > self.w * 0.85 { -1.0 } else { 1.0 };
        self.last_t = t;
        self.push(Action::Haptic(0));
    }

    fn start_sweep_y(&mut self, t: i64) {
        self.mode = Mode::SweepY;
        self.line.1 = self.cur.1;
        self.dir = if self.cur.1 > self.h * 0.85 { -1.0 } else { 1.0 };
        self.last_t = t;
        self.push(Action::Haptic(0));
    }

    fn short(&mut self, k: i32, t: i64) {
        match self.mode {
            Mode::Idle => {
                if k == KEY_UP { self.start_sweep_x(t); } else { self.open_menu(t); }
            }
            Mode::SweepX => {
                if k == KEY_UP {
                    self.advance(t);
                    self.cur.0 = self.line.0;
                    self.start_sweep_y(t);
                } else {
                    self.advance(t);
                    self.dir = -self.dir;
                    self.push(Action::Haptic(0));
                }
            }
            Mode::SweepY => {
                if k == KEY_UP {
                    self.advance(t);
                    self.cur.1 = self.line.1;
                    let long = self.hold_next;
                    self.hit(long, t);
                } else {
                    self.advance(t);
                    self.dir = -self.dir;
                    self.push(Action::Haptic(0));
                }
            }
            Mode::Menu => {
                self.menu_t = t;
                if k == KEY_DOWN {
                    self.menu_idx = (self.menu_idx + 1) % MENU.len();
                    self.push(Action::Haptic(0));
                } else {
                    self.run_item(MENU[self.menu_idx], t);
                }
            }
            Mode::Paused => {}
        }
    }

    fn long(&mut self, k: i32, t: i64) {
        match self.mode {
            Mode::Idle => {
                self.push(Action::Global(if k == KEY_UP { Item::Back } else { Item::Home }));
                self.push(Action::Haptic(1));
            }
            Mode::SweepX => self.cancel(),
            Mode::SweepY => {
                if k == KEY_UP {
                    // 위 길게 = 그 자리 길게 누르기
                    self.advance(t);
                    self.cur.1 = self.line.1;
                    self.hit(true, t);
                } else {
                    self.cancel();
                }
            }
            Mode::Menu => {
                self.mode = Mode::Idle;
                self.push(Action::Haptic(2));
            }
            Mode::Paused => {}
        }
    }

    fn cancel(&mut self) {
        self.mode = Mode::Idle;
        self.line = self.cur;
        self.hold_next = false;
        self.drag_armed = false;
        self.drag_from = None;
        self.push(Action::Haptic(2));
    }

    /// 고른 지점에서 실행 (클릭 / 길게 / 끌기)
    fn hit(&mut self, long: bool, t: i64) {
        let (x, y) = self.cur;
        self.mode = Mode::Idle;
        self.hold_next = false;
        if self.drag_armed {
            match self.drag_from {
                None => {
                    // 첫 점 기억하고 바로 두 번째 점 고르기
                    self.drag_from = Some((x, y));
                    self.push(Action::Haptic(0));
                    self.start_sweep_x(t);
                    return;
                }
                Some((x0, y0)) => {
                    self.drag_from = None;
                    self.drag_armed = false;
                    self.push(Action::Swipe(x0, y0, x, y));
                }
            }
        } else if long {
            self.push(Action::LongPress(x, y));
        } else {
            self.push(Action::Tap(x, y));
        }
        self.last_hit = (x, y, t);
        self.push(Action::Haptic(1));
    }

    fn open_menu(&mut self, t: i64) {
        self.mode = Mode::Menu;
        self.menu_idx = 0;
        self.menu_t = t;
        self.push(Action::Haptic(0));
    }

    fn run_item(&mut self, it: Item, t: i64) {
        let (cx, cy) = self.cur;
        let span = self.h * 0.22;
        let mid = cy.clamp(self.h * 0.3, self.h * 0.7);
        match it {
            Item::ScrollDown => {
                // 내용이 위로 올라가게: 아래 → 위로 쓸기. 메뉴는 열어 둬서 연속으로 내릴 수 있게
                self.push(Action::Swipe(cx, mid + span, cx, mid - span));
                self.push(Action::Haptic(1));
                return;
            }
            Item::ScrollUp => {
                self.push(Action::Swipe(cx, mid - span, cx, mid + span));
                self.push(Action::Haptic(1));
                return;
            }
            Item::VolUp | Item::VolDown => {
                self.push(Action::Global(it));
                self.push(Action::Haptic(0));
                return;
            }
            Item::LongPress => {
                self.hold_next = true;
                self.start_sweep_x(t);
                return;
            }
            Item::Drag => {
                self.drag_armed = true;
                self.drag_from = None;
                self.start_sweep_x(t);
                return;
            }
            Item::Pause => {
                self.mode = Mode::Idle;
                self.toggle_pause();
                return;
            }
            Item::Close => {
                self.mode = Mode::Idle;
                self.push(Action::Haptic(2));
                return;
            }
            Item::Back | Item::Home | Item::Recents | Item::Notifications => {
                self.push(Action::Global(it));
            }
        }
        self.mode = Mode::Idle;
        self.push(Action::Haptic(1));
    }

    /// 선 위치를 시간에 맞춰 이동 (끝에 닿으면 튕김)
    fn advance(&mut self, t: i64) {
        if self.last_t < 0 { self.last_t = t; }
        let dt = (t - self.last_t).clamp(0, 200) as f32;
        self.last_t = t;
        match self.mode {
            Mode::SweepX => {
                let v = self.w / self.cfg.sweep_ms.max(300.0);
                let (p, d) = bounce(self.line.0 + self.dir * v * dt, self.dir, self.w);
                self.line.0 = p;
                self.dir = d;
            }
            Mode::SweepY => {
                // 세로는 길어서 가로보다 1.6배 시간만 쓰도록
                let v = self.h / (self.cfg.sweep_ms.max(300.0) * 1.6);
                let (p, d) = bounce(self.line.1 + self.dir * v * dt, self.dir, self.h);
                self.line.1 = p;
                self.dir = d;
            }
            _ => {}
        }
    }

    /// 매 화면(약 60~120fps)마다 호출
    pub fn tick(&mut self, t: i64) {
        // 길게 판정
        for k in [KEY_UP, KEY_DOWN] {
            let st = self.keys[k as usize];
            if st.down && !st.used && t - st.t0 >= self.cfg.long_ms && self.mode != Mode::Paused {
                // 다른 키도 눌려 있으면 동시 누르기 쪽이 처리함
                if self.keys[Self::other(k)].down { continue; }
                self.keys[k as usize].used = true;
                self.long(k, t);
            }
        }
        if self.mode == Mode::Menu && t - self.menu_t > self.cfg.menu_timeout_ms {
            self.mode = Mode::Idle;
        }
        self.advance(t);
    }

    pub fn take_actions(&mut self) -> Vec<Action> { std::mem::take(&mut self.actions) }

    /// [모드, 선x, 선y, 커서x, 커서y, 메뉴번호, 길게예약, 끌기상태(0없음 1첫점대기 2두번째), 끌기x, 끌기y,
    ///  마지막실행x, 마지막실행y, 마지막실행후ms, 동작수, (종류,a,b,c,d)…]
    pub fn encode(&mut self, t: i64) -> Vec<f32> {
        let acts = self.take_actions();
        let drag = if !self.drag_armed { 0.0 } else if self.drag_from.is_none() { 1.0 } else { 2.0 };
        let (dx, dy) = self.drag_from.unwrap_or((-1.0, -1.0));
        let mut v = vec![
            self.mode as i32 as f32, self.line.0, self.line.1, self.cur.0, self.cur.1,
            self.menu_idx as f32, self.hold_next as i32 as f32, drag, dx, dy,
            self.last_hit.0, self.last_hit.1, (t - self.last_hit.2).min(100_000) as f32,
            acts.len() as f32,
        ];
        for a in acts { v.extend_from_slice(&a.encode()); }
        v
    }
}

fn bounce(mut p: f32, mut d: f32, max: f32) -> (f32, f32) {
    let lo = 0.0;
    let hi = (max - 1.0).max(1.0);
    for _ in 0..4 {
        if p < lo { p = lo + (lo - p); d = 1.0; } else if p > hi { p = hi - (p - hi); d = -1.0; } else { break; }
    }
    (p.clamp(lo, hi), d)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn press(e: &mut Engine, k: i32, t: &mut i64, hold: i64) -> bool {
        let c = e.key(k, true, *t);
        let mut x = 0;
        while x < hold { *t += 16; x += 16; e.tick(*t); }
        e.key(k, false, *t);
        *t += 16;
        e.tick(*t);
        c
    }

    fn taps(e: &mut Engine) -> Vec<Action> {
        e.take_actions().into_iter().filter(|a| !matches!(a, Action::Haptic(_))).collect()
    }

    #[test]
    fn tap_flow() {
        let mut e = Engine::new(1080.0, 2640.0);
        let mut t = 1000;
        press(&mut e, KEY_UP, &mut t, 50);
        assert_eq!(e.mode, Mode::SweepX);
        for _ in 0..40 { t += 16; e.tick(t); }
        let x0 = e.line.0;
        assert!(x0 > 540.0, "선이 오른쪽으로 움직여야 함: {x0}");
        press(&mut e, KEY_UP, &mut t, 50);
        assert_eq!(e.mode, Mode::SweepY);
        for _ in 0..30 { t += 16; e.tick(t); }
        press(&mut e, KEY_UP, &mut t, 50);
        assert_eq!(e.mode, Mode::Idle);
        let a = taps(&mut e);
        assert_eq!(a.len(), 1);
        match a[0] { Action::Tap(x, y) => { assert!((x - x0).abs() < 30.0); assert!(y > 1320.0); } _ => panic!("{:?}", a) }
    }

    #[test]
    fn reverse_and_cancel() {
        let mut e = Engine::new(1000.0, 2000.0);
        let mut t = 0;
        press(&mut e, KEY_UP, &mut t, 30);
        for _ in 0..20 { t += 16; e.tick(t); }
        let a = e.line.0;
        press(&mut e, KEY_DOWN, &mut t, 30);
        for _ in 0..20 { t += 16; e.tick(t); }
        assert!(e.line.0 < a + 30.0, "반대로 가야 함");
        press(&mut e, KEY_DOWN, &mut t, 600);
        assert_eq!(e.mode, Mode::Idle);
        assert!(taps(&mut e).is_empty());
    }

    #[test]
    fn bounce_edges() {
        let mut e = Engine::new(1000.0, 2000.0);
        e.cfg.sweep_ms = 1000.0;
        let mut t = 0;
        press(&mut e, KEY_UP, &mut t, 30);
        for _ in 0..200 { t += 16; e.tick(t); assert!(e.line.0 >= 0.0 && e.line.0 < 1000.0); }
    }

    #[test]
    fn menu_scroll_stays_open() {
        let mut e = Engine::new(1000.0, 2000.0);
        let mut t = 0;
        press(&mut e, KEY_DOWN, &mut t, 30);
        assert_eq!(e.mode, Mode::Menu);
        press(&mut e, KEY_UP, &mut t, 30);
        assert_eq!(e.mode, Mode::Menu);
        assert!(matches!(taps(&mut e)[0], Action::Swipe(_, a, _, b) if a > b));
        press(&mut e, KEY_DOWN, &mut t, 30);
        press(&mut e, KEY_DOWN, &mut t, 30);
        assert_eq!(MENU[e.menu_idx], Item::Back);
        press(&mut e, KEY_UP, &mut t, 30);
        assert_eq!(e.mode, Mode::Idle);
        assert_eq!(taps(&mut e), vec![Action::Global(Item::Back)]);
    }

    #[test]
    fn long_in_idle_is_back_home() {
        let mut e = Engine::new(1000.0, 2000.0);
        let mut t = 0;
        press(&mut e, KEY_UP, &mut t, 600);
        assert_eq!(taps(&mut e), vec![Action::Global(Item::Back)]);
        press(&mut e, KEY_DOWN, &mut t, 600);
        assert_eq!(taps(&mut e), vec![Action::Global(Item::Home)]);
        assert_eq!(e.mode, Mode::Idle);
    }

    #[test]
    fn both_keys_pause() {
        let mut e = Engine::new(1000.0, 2000.0);
        let mut t = 0;
        assert!(e.key(KEY_UP, true, t));
        t += 40;
        assert!(e.key(KEY_DOWN, true, t));
        assert_eq!(e.mode, Mode::Paused);
        t += 300; e.tick(t);
        e.key(KEY_UP, false, t); e.key(KEY_DOWN, false, t);
        // 일시정지 중엔 볼륨 원래대로
        assert!(!e.key(KEY_UP, true, t + 100));
        assert!(!e.key(KEY_UP, false, t + 150));
        assert_eq!(e.mode, Mode::Paused);
        // 다시 동시 → 재개 (먼저 누른 키는 볼륨으로 흘려보냈으니 뗌도 흘려보냄)
        assert!(!e.key(KEY_DOWN, true, t + 500));
        assert!(e.key(KEY_UP, true, t + 520));
        assert_eq!(e.mode, Mode::Idle);
        assert!(e.key(KEY_UP, false, t + 600));
        assert!(!e.key(KEY_DOWN, false, t + 600));
        assert_eq!(e.mode, Mode::Idle);
    }

    #[test]
    fn long_press_in_sweep_y() {
        let mut e = Engine::new(1000.0, 2000.0);
        let mut t = 0;
        press(&mut e, KEY_UP, &mut t, 30);
        press(&mut e, KEY_UP, &mut t, 30);
        press(&mut e, KEY_UP, &mut t, 600);
        assert!(matches!(taps(&mut e)[..], [Action::LongPress(_, _)]));
    }

    #[test]
    fn drag_two_points() {
        let mut e = Engine::new(1000.0, 2000.0);
        let mut t = 0;
        press(&mut e, KEY_DOWN, &mut t, 30);
        for _ in 0..9 { press(&mut e, KEY_DOWN, &mut t, 30); }
        assert_eq!(MENU[e.menu_idx], Item::Drag);
        press(&mut e, KEY_UP, &mut t, 30);
        assert_eq!(e.mode, Mode::SweepX);
        press(&mut e, KEY_UP, &mut t, 30);
        press(&mut e, KEY_UP, &mut t, 30);
        assert_eq!(e.mode, Mode::SweepX, "두 번째 점 고르기");
        for _ in 0..30 { t += 16; e.tick(t); }
        press(&mut e, KEY_UP, &mut t, 30);
        press(&mut e, KEY_UP, &mut t, 30);
        assert!(matches!(taps(&mut e)[..], [Action::Swipe(..)]));
        assert_eq!(e.mode, Mode::Idle);
    }
}
