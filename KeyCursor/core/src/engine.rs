//! 키커서 두뇌. 키 2개(위 = 0, 아래 = 1) + 폰 기울기로 화면 조작.
//!
//! ■ 기울기 방식 (기본)
//!   폰을 기울이면 커서가 그쪽으로 굴러감 (조금 = 천천히, 많이 = 빠르게)
//!   ▲ = 마우스 버튼: 짧게 = 클릭, 누른 채 기울이기 = 끌기, 가만히 누르고 있기 = 길게 누르기
//!   ▼ 누른 채 기울이기 = 스크롤 (앞으로 기울이면 아래 내용, 뒤로 기울이면 위 내용)
//!   ▼ 짧게 = 메뉴 (첫 항목 = 뒤로 → ▼▲ 두 번이면 뒤로)
//!
//! ■ 스캔 방식
//!   ▲ → 세로선 이동 → ▲ X 고정 → 가로선 이동 → ▲ 클릭 / ▼ 방향 반대, 길게 = 취소
//!   ▲ 길게 = 뒤로, ▼ 길게 = 홈, ▼ 짧게 = 메뉴
//!
//! ■ 공통: 메뉴에서 ▼ 다음, ▲ 실행, 길게 닫기
//!   ▲▼ 같이: 메뉴에선 메뉴만 닫기. 그 밖엔 기울기 방식 = 기울기 기준 다시 잡기 (일시정지는 메뉴에서, 풀 땐 ▲▼ 같이) / 스캔 방식 = 일시정지·재개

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

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Method {
    Tilt = 0,
    Scan = 1,
}

/// 기울기 방식에서 가상 손가락 상태
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Finger {
    None = 0,
    /// ▲를 누르고 있음 (끌기·길게 누르기)
    Press = 1,
    /// 메뉴 '끌기'로 잠근 상태 (▲ 다시 누를 때까지 손가락 내림)
    Lock = 2,
    /// ▼를 누른 채 스크롤
    Scroll = 3,
}

/// 메뉴 항목 (순서 = 화면에 보이는 순서, 코틀린 목록과 같아야 함)
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Item {
    Back = 0,
    Home = 1,
    Recents = 2,
    Notifications = 3,
    ScrollDown = 4,
    ScrollUp = 5,
    VolUp = 6,
    VolDown = 7,
    LongPress = 8,
    Drag = 9,
    Pause = 10,
    Recenter = 11,
    Close = 12,
    /// 전원 + 볼륨↓ 에 해당
    Screenshot = 13,
    /// 전원 길게 누르기에 해당
    PowerMenu = 14,
    LockScreen = 15,
    QuickSettings = 16,
    /// 말로 명령 (여러 개를 이어서 말할 수 있음)
    Voice = 17,
    /// 빠른 설정의 핫스팟 버튼을 대신 누름
    Hotspot = 18,
}
pub const MENU: [Item; 19] = [
    Item::Back, Item::Home, Item::Recents, Item::Screenshot, Item::Notifications, Item::QuickSettings,
    Item::Hotspot, Item::PowerMenu, Item::LockScreen, Item::ScrollDown, Item::ScrollUp,
    Item::VolUp, Item::VolDown, Item::LongPress, Item::Drag, Item::Voice, Item::Pause, Item::Recenter, Item::Close,
];

/// 코틀린이 실제로 실행할 일
#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Action {
    Tap(f32, f32),
    LongPress(f32, f32),
    Swipe(f32, f32, f32, f32),
    Global(Item),
    /// 진동: 0 = 살짝, 1 = 실행, 2 = 취소
    Haptic(i32),
    /// 손가락 내림 / 이동 / 올림 (끌기·스크롤을 이어지는 한 번의 터치로)
    Down(f32, f32),
    Move(f32, f32),
    Up(f32, f32),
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
            Action::Down(x, y) => [6.0, x, y, 0.0, 0.0],
            Action::Move(x, y) => [7.0, x, y, 0.0, 0.0],
            Action::Up(x, y) => [8.0, x, y, 0.0, 0.0],
        }
    }
}

#[derive(Clone, Copy, Default)]
struct KeyState {
    down: bool,
    t0: i64,
    /// 길게/동시/누르고있기로 이미 처리됨 → 뗄 때 '짧게'로 안 봄
    used: bool,
    /// 누름을 시스템(볼륨)으로 흘려보냄 → 뗌도 흘려보내야 볼륨 키가 안 꼬임
    passed: bool,
}

pub struct Config {
    /// [스캔] 세로선이 화면 가로를 한 번 지나가는 시간 (ms)
    pub sweep_ms: f32,
    /// 길게 누르기 판정 (ms)
    pub long_ms: i64,
    /// [기울기] ▲를 이만큼 누르고 있으면 손가락을 내림 (그 전에 떼면 클릭)
    pub press_ms: i64,
    /// [기울기] ▼를 이만큼 누르고 있으면 스크롤 시작 (그 전에 떼면 메뉴)
    pub scroll_ms: i64,
    /// [기울기] 감도 (1.0 = 기본)
    pub sens: f32,
    /// [기울기] 스크롤 방향 반대로
    pub scroll_invert: bool,
    pub menu_timeout_ms: i64,
}

impl Default for Config {
    fn default() -> Self {
        Config { sweep_ms: 2600.0, long_ms: 450, press_ms: 220, scroll_ms: 230, sens: 1.0, scroll_invert: false, menu_timeout_ms: 8000 }
    }
}

pub struct Engine {
    pub cfg: Config,
    pub method: Method,
    pub w: f32,
    pub h: f32,
    pub mode: Mode,
    /// 커서 (스캔: 마지막으로 고른 지점)
    pub cur: (f32, f32),
    /// [스캔] 움직이는 선 위치
    pub line: (f32, f32),
    dir: f32,
    last_t: i64,
    keys: [KeyState; 2],
    pub menu_idx: usize,
    menu_t: i64,
    pub hold_next: bool,
    pub drag_from: Option<(f32, f32)>,
    pub drag_armed: bool,
    actions: Vec<Action>,
    pub last_hit: (f32, f32, i64),

    // ── 기울기
    /// 걸러진 중력 방향 (화면 기준, 길이 1)
    grav: Option<(f32, f32, f32)>,
    /// 기준 자세 (이 자세면 커서가 멈춤)
    neutral: Option<(f32, f32)>,
    pub finger: Finger,
    /// 가상 손가락 위치
    pub fpos: (f32, f32),
    last_move: (f32, f32),
    /// 지금 기울기로 나오는 속도 (px/s), 그리기용
    pub vel: (f32, f32),
    /// 가장 최근에 받은 시각 (ms) — 센서 값엔 시각이 없어서 기준 잡기 대기에 씀
    now: i64,
    settle_until: i64,
    pub anim: crate::anim::Anim,
}

impl Engine {
    pub fn new(w: f32, h: f32) -> Self {
        Engine {
            cfg: Config::default(),
            method: Method::Tilt,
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
            actions: Vec::new(),
            last_hit: (0.0, 0.0, -100_000),
            grav: None,
            neutral: None,
            finger: Finger::None,
            fpos: (w * 0.5, h * 0.5),
            last_move: (-1.0, -1.0),
            vel: (0.0, 0.0),
            now: 0,
            settle_until: 0,
            anim: crate::anim::Anim::new(),
        }
    }

    pub fn resize(&mut self, w: f32, h: f32) {
        if w <= 0.0 || h <= 0.0 { return; }
        let (ow, oh) = (self.w.max(1.0), self.h.max(1.0));
        self.cur = (self.cur.0 / ow * w, self.cur.1 / oh * h);
        self.line = (self.line.0 / ow * w, self.line.1 / oh * h);
        self.fpos = (self.fpos.0 / ow * w, self.fpos.1 / oh * h);
        self.w = w;
        self.h = h;
    }

    pub fn set_method(&mut self, m: Method) {
        if self.method == m { return; }
        self.lift();
        self.method = m;
        if self.mode != Mode::Paused { self.mode = Mode::Idle; }
    }

    /// 처음 상태로 (접었다 폈을 때 등). 기울기 기준도 다시 잡음
    pub fn reset(&mut self) {
        self.mode = if self.mode == Mode::Paused { Mode::Paused } else { Mode::Idle };
        self.keys = [KeyState::default(); 2];
        self.hold_next = false;
        self.drag_from = None;
        self.drag_armed = false;
        self.finger = Finger::None;
        self.actions.clear();
        self.recenter();
        self.vel = (0.0, 0.0);
        self.last_t = -1;
    }

    /// 지금 자세를 기준으로
    pub fn recenter(&mut self) {
        self.neutral = None;
        // 낡은 값은 버리고, 손이 멈춘 뒤(0.35초) 새로 들어온 값으로 한 번에 잡음
        self.grav = None;
        self.settle_until = self.now + 350;
    }

    /// 중력 센서 값 (화면 회전 반영된 x, y, z). 센서가 올 때마다 호출
    pub fn tilt(&mut self, gx: f32, gy: f32, gz: f32) {
        let n = (gx * gx + gy * gy + gz * gz).sqrt();
        if !(n > 1.0) { return; }
        let g = (gx / n, gy / n, gz / n);
        self.grav = Some(match self.grav {
            None => g,
            // 손떨림 줄이기 (가벼운 저역 통과)
            Some(p) => { let a = 0.35; (p.0 + (g.0 - p.0) * a, p.1 + (g.1 - p.1) * a, p.2 + (g.2 - p.2) * a) }
        });
        if self.neutral.is_none() && self.now >= self.settle_until {
            self.neutral = Some(angles(self.grav.unwrap()));
        }
    }

    /// 기울기 → 속도 (px/s). 화면 아래로 굴러가는 구슬처럼
    fn tilt_vel(&self) -> (f32, f32) {
        let (Some(g), Some(n)) = (self.grav, self.neutral) else { return (0.0, 0.0) };
        // 각도 차이로 계산 (세워 들어도, 눕혀 들어도 기울인 각도만큼 똑같이 반응)
        let (pitch, roll) = angles(g);
        let dx = -(roll - n.1).sin();
        let dy = -wrap(pitch - n.0).sin();
        let base = self.w.min(self.h) * 1.7 * self.cfg.sens;
        (curve(dx) * base, curve(dy) * base)
    }

    fn other(k: i32) -> usize { if k == KEY_UP { 1 } else { 0 } }

    /// 키 입력. 돌려주는 값: 이 키를 앱이 먹었는지 (false면 원래 볼륨 동작)
    pub fn key(&mut self, k: i32, down: bool, t: i64) -> bool {
        if !(k == KEY_UP || k == KEY_DOWN) { return false; }
        let i = k as usize;
        let o = Self::other(k);
        self.now = t;
        if down {
            if self.keys[i].down { return !self.keys[i].passed; } // 반복 입력
            self.keys[i] = KeyState { down: true, t0: t, used: false, passed: false };
            // 두 키 동시 → 일시정지/재개 (손가락이 내려가 있으면 동시로 안 봄)
            if self.keys[o].down && !self.keys[o].used && self.finger == Finger::None
                && t - self.keys[o].t0 < self.cfg.long_ms * 2 {
                self.keys[i].used = true;
                self.keys[o].used = true;
                // 기울기 방식: 같이 누르면 지금 자세를 기준으로. 스캔 방식이거나 일시정지 중이면 일시정지/재개
                // 메뉴가 열려 있으면 메뉴만 닫음 (커서·기준은 그대로)
                if self.mode == Mode::Menu { self.mode = Mode::Idle; self.push(Action::Haptic(2)); }
                else if self.method == Method::Tilt && self.mode != Mode::Paused { self.recenter_now(t); }
                else { self.toggle_pause(); }
                return true;
            }
            if self.mode == Mode::Paused {
                self.keys[i].passed = true;
                return false;
            }
            true
        } else {
            let st = self.keys[i];
            self.keys[i].down = false;
            if !st.down { return self.mode != Mode::Paused; }
            if st.passed { return false; }
            if self.method == Method::Tilt && self.mode == Mode::Idle && st.used {
                // 누르고 있기 끝
                if k == KEY_UP && self.finger == Finger::Press { self.lift(); self.push(Action::Haptic(0)); }
                if k == KEY_DOWN && self.finger == Finger::Scroll { self.lift(); }
                return true;
            }
            if st.used { return true; }
            if self.mode == Mode::Paused { return false; }
            self.short(k, t);
            true
        }
    }

    /// 기울기 기준 다시 잡기 + 커서를 가운데로 (메뉴·▲▼ 같이 누르기 공용)
    fn recenter_now(&mut self, t: i64) {
        self.mode = Mode::Idle;
        self.recenter();
        self.cur = (self.w * 0.5, self.h * 0.5);
        self.last_hit = (self.cur.0, self.cur.1, t); // 가운데 물결로 알려줌
        self.push(Action::Haptic(1));
    }

    fn toggle_pause(&mut self) {
        if self.mode == Mode::Paused {
            self.mode = Mode::Idle;
            self.recenter();
            self.push(Action::Haptic(1));
        } else {
            self.lift();
            self.mode = Mode::Paused;
            self.hold_next = false;
            self.drag_from = None;
            self.drag_armed = false;
            self.push(Action::Haptic(2));
        }
    }

    fn push(&mut self, a: Action) { self.actions.push(a); }

    /// 손가락 올리기 (내려가 있으면)
    fn lift(&mut self) {
        if self.finger != Finger::None {
            let p = self.fpos;
            self.push(Action::Up(p.0, p.1));
            self.finger = Finger::None;
            self.last_hit = (p.0, p.1, self.last_t.max(0));
        }
    }

    fn put_down(&mut self, f: Finger, p: (f32, f32)) {
        self.finger = f;
        self.fpos = p;
        self.last_move = p;
        self.push(Action::Down(p.0, p.1));
    }

    fn start_sweep_x(&mut self, t: i64) {
        self.mode = Mode::SweepX;
        self.line = self.cur;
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
                if k == KEY_DOWN { self.open_menu(t); return; }
                match self.method {
                    Method::Scan => self.start_sweep_x(t),
                    Method::Tilt => self.tilt_click(t),
                }
            }
            Mode::SweepX => {
                self.advance(t);
                if k == KEY_UP {
                    self.cur.0 = self.line.0;
                    self.start_sweep_y(t);
                } else {
                    self.dir = -self.dir;
                    self.push(Action::Haptic(0));
                }
            }
            Mode::SweepY => {
                self.advance(t);
                if k == KEY_UP {
                    self.cur.1 = self.line.1;
                    let long = self.hold_next;
                    self.hit(long, t);
                } else {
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

    /// [기울기] ▲ 짧게
    fn tilt_click(&mut self, t: i64) {
        let (x, y) = self.cur;
        if self.finger == Finger::Lock {
            // 끌기 잠금 풀기
            self.lift();
            self.drag_armed = false;
            self.push(Action::Haptic(1));
            return;
        }
        if self.drag_armed {
            self.put_down(Finger::Lock, (x, y));
            self.push(Action::Haptic(0));
            return;
        }
        if self.hold_next {
            self.hold_next = false;
            self.push(Action::LongPress(x, y));
        } else {
            self.push(Action::Tap(x, y));
        }
        self.last_hit = (x, y, t);
        self.push(Action::Haptic(1));
    }

    fn long(&mut self, k: i32, t: i64) {
        match self.mode {
            Mode::Idle => {
                // 스캔 방식만 (기울기 방식은 누르고 있기로 처리)
                self.push(Action::Global(if k == KEY_UP { Item::Back } else { Item::Home }));
                self.push(Action::Haptic(1));
            }
            Mode::SweepX => self.cancel(),
            Mode::SweepY => {
                if k == KEY_UP {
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

    /// [스캔] 고른 지점에서 실행
    fn hit(&mut self, long: bool, t: i64) {
        let (x, y) = self.cur;
        self.mode = Mode::Idle;
        self.hold_next = false;
        if self.drag_armed {
            match self.drag_from {
                None => {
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
        self.lift();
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
                self.push(Action::Swipe(cx, mid + span, cx, mid - span));
                self.push(Action::Haptic(1));
                return; // 메뉴 열어 둠 → 연속 스크롤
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
                self.mode = Mode::Idle;
                if self.method == Method::Scan { self.start_sweep_x(t); } else { self.push(Action::Haptic(0)); }
                return;
            }
            Item::Drag => {
                self.drag_armed = true;
                self.drag_from = None;
                self.mode = Mode::Idle;
                if self.method == Method::Scan { self.start_sweep_x(t); } else { self.push(Action::Haptic(0)); }
                return;
            }
            Item::Pause => {
                self.mode = Mode::Idle;
                self.toggle_pause();
                return;
            }
            Item::Recenter => {
                self.recenter();
                self.cur = (self.w * 0.5, self.h * 0.5);
            }
            Item::Close => {
                self.mode = Mode::Idle;
                self.push(Action::Haptic(2));
                return;
            }
            Item::Back | Item::Home | Item::Recents | Item::Notifications
            | Item::Screenshot | Item::PowerMenu | Item::LockScreen | Item::QuickSettings | Item::Voice | Item::Hotspot => {
                self.push(Action::Global(it));
            }
        }
        self.mode = Mode::Idle;
        self.push(Action::Haptic(1));
    }

    /// [스캔] 선 이동 (끝에서 튕김)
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
                let v = self.h / (self.cfg.sweep_ms.max(300.0) * 1.6);
                let (p, d) = bounce(self.line.1 + self.dir * v * dt, self.dir, self.h);
                self.line.1 = p;
                self.dir = d;
            }
            _ => {}
        }
    }

    /// 매 화면마다 호출
    pub fn tick(&mut self, t: i64) {
        self.now = t;
        if self.method == Method::Tilt && self.mode == Mode::Idle {
            self.tick_tilt(t);
        } else {
            for k in [KEY_UP, KEY_DOWN] {
                let st = self.keys[k as usize];
                if st.down && !st.used && t - st.t0 >= self.cfg.long_ms && self.mode != Mode::Paused {
                    if self.keys[Self::other(k)].down { continue; }
                    self.keys[k as usize].used = true;
                    self.long(k, t);
                }
            }
            if self.mode == Mode::Menu && t - self.menu_t > self.cfg.menu_timeout_ms {
                self.mode = Mode::Idle;
            }
            self.vel = (0.0, 0.0);
            self.advance(t);
        }
    }

    fn tick_tilt(&mut self, t: i64) {
        if self.last_t < 0 { self.last_t = t; }
        let dt = ((t - self.last_t).clamp(0, 100) as f32) / 1000.0;
        self.last_t = t;

        let up = self.keys[KEY_UP as usize];
        let dn = self.keys[KEY_DOWN as usize];
        let both = up.down && dn.down;

        // ▲ 누르고 있기 → 손가락 내림
        if up.down && !up.used && !both && t - up.t0 >= self.cfg.press_ms && self.finger == Finger::None {
            self.keys[KEY_UP as usize].used = true;
            let c = self.cur;
            self.put_down(Finger::Press, c);
            self.push(Action::Haptic(0));
        }
        // ▼ 누르고 있기 → 스크롤 (화면 끝에 붙어 있으면 안쪽에서 시작)
        if dn.down && !dn.used && !both && t - dn.t0 >= self.cfg.scroll_ms && self.finger == Finger::None {
            self.keys[KEY_DOWN as usize].used = true;
            let c = (self.cur.0.clamp(self.w * 0.15, self.w * 0.85), self.cur.1.clamp(self.h * 0.25, self.h * 0.75));
            self.put_down(Finger::Scroll, c);
            self.push(Action::Haptic(0));
        }

        let v = self.tilt_vel();
        self.vel = v;
        match self.finger {
            Finger::Scroll => {
                // 앞으로(위쪽을 멀리) 기울이면 손가락이 위로 → 아래 내용이 올라옴
                // 오른쪽으로 기울이면 손가락이 왼쪽으로 → 오른쪽 내용(다음 장)이 나옴
                let fv = self.finger_vel(v);
                let p = (self.fpos.0 + fv.0 * dt, self.fpos.1 + fv.1 * dt);
                let mx = self.w * 0.06;
                let my = self.h * 0.08;
                if p.0 < mx || p.0 > self.w - mx || p.1 < my || p.1 > self.h - my {
                    // 화면 끝에 닿으면 손가락 떼고 반대쪽에서 다시
                    self.push(Action::Up(self.fpos.0, self.fpos.1));
                    let c = self.scroll_anchor(fv);
                    self.fpos = c;
                    self.last_move = c;
                    self.push(Action::Down(c.0, c.1));
                } else {
                    self.fpos = p;
                }
            }
            _ => {
                // ▲를 막 누른 짧은 순간엔 커서를 멈춰서 클릭이 안 미끄러지게
                let settling = up.down && !up.used && self.finger == Finger::None;
                if !settling {
                    self.cur.0 = (self.cur.0 + v.0 * dt).clamp(0.0, self.w - 1.0);
                    self.cur.1 = (self.cur.1 + v.1 * dt).clamp(0.0, self.h - 1.0);
                }
                if self.finger != Finger::None { self.fpos = self.cur; }
            }
        }
        if self.finger != Finger::None {
            let p = self.fpos;
            if (p.0 - self.last_move.0).abs() + (p.1 - self.last_move.1).abs() >= 1.0 {
                self.last_move = p;
                self.push(Action::Move(p.0, p.1));
            }
        }
    }

    /// 스크롤 손가락 속도
    fn finger_vel(&self, v: (f32, f32)) -> (f32, f32) {
        let s = if self.cfg.scroll_invert { -1.0 } else { 1.0 };
        (-v.0 * s, v.1 * s)
    }

    /// 스크롤을 다시 시작할 자리: 손가락이 가는 반대쪽 끝에서 출발해 한 번에 길게 끌 수 있게
    fn scroll_anchor(&self, fv: (f32, f32)) -> (f32, f32) {
        let x = if fv.0.abs() > fv.1.abs() * 1.5 { if fv.0 < 0.0 { self.w * 0.8 } else { self.w * 0.2 } } else { self.cur.0.clamp(self.w * 0.15, self.w * 0.85) };
        let y = if fv.1.abs() > fv.0.abs() * 1.5 { if fv.1 < 0.0 { self.h * 0.78 } else { self.h * 0.22 } } else { self.cur.1.clamp(self.h * 0.2, self.h * 0.8) };
        (x, y)
    }

    pub fn take_actions(&mut self) -> Vec<Action> { std::mem::take(&mut self.actions) }

    /// [0 모드, 1 선x, 2 선y, 3 커서x, 4 커서y, 5 메뉴번호, 6 길게예약, 7 끌기(0/1/2), 8 끌기x, 9 끌기y,
    ///  10 실행x, 11 실행y, 12 실행후ms, 13 방식, 14 손가락, 15 손가락x, 16 손가락y, 17 속도x, 18 속도y,
    ///  19 동작수, (종류,a,b,c,d)…]
    pub fn encode(&mut self, t: i64) -> Vec<f32> {
        let acts = self.take_actions();
        let drag = if !self.drag_armed { 0.0 } else if self.drag_from.is_none() { 1.0 } else { 2.0 };
        let (dx, dy) = self.drag_from.unwrap_or((-1.0, -1.0));
        let mut v = vec![
            self.mode as i32 as f32, self.line.0, self.line.1, self.cur.0, self.cur.1,
            self.menu_idx as f32, self.hold_next as i32 as f32, drag, dx, dy,
            self.last_hit.0, self.last_hit.1, (t - self.last_hit.2).min(100_000) as f32,
            self.method as i32 as f32, self.finger as i32 as f32, self.fpos.0, self.fpos.1,
            self.vel.0, self.vel.1,
            acts.len() as f32,
        ];
        for a in acts { v.extend_from_slice(&a.encode()); }
        v
    }
}

/// 중력 방향 → (앞뒤 각도, 좌우 각도) 라디안
fn angles(g: (f32, f32, f32)) -> (f32, f32) {
    let pitch = g.2.atan2(g.1);
    let roll = g.0.atan2((g.1 * g.1 + g.2 * g.2).sqrt());
    (pitch, roll)
}

fn wrap(a: f32) -> f32 {
    let pi = std::f32::consts::PI;
    let mut a = a;
    while a > pi { a -= 2.0 * pi; }
    while a < -pi { a += 2.0 * pi; }
    a
}

/// 기울기(사인값) → 0..1 속도 비율. 2.5° 안쪽은 멈춤, 작게 기울이면 아주 천천히(정밀), 크게 기울이면 빠르게
fn curve(d: f32) -> f32 {
    let dead = 0.045;
    let full = 0.42;
    let a = d.abs();
    if a <= dead { return 0.0; }
    let r = ((a - dead) / (full - dead)).min(1.0);
    let s = r * r * (0.6 + 0.4 * r) + 0.04 * r;
    s.min(1.0) * d.signum()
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

    fn run(e: &mut Engine, t: &mut i64, ms: i64) { let mut x = 0; while x < ms { *t += 16; x += 16; e.tick(*t); } }

    fn acts(e: &mut Engine) -> Vec<Action> {
        e.take_actions().into_iter().filter(|a| !matches!(a, Action::Haptic(_))).collect()
    }

    fn scan() -> Engine { let mut e = Engine::new(1080.0, 2640.0); e.set_method(Method::Scan); e }

    // ── 스캔
    #[test]
    fn scan_tap_flow() {
        let mut e = scan();
        let mut t = 1000;
        press(&mut e, KEY_UP, &mut t, 50);
        assert_eq!(e.mode, Mode::SweepX);
        run(&mut e, &mut t, 640);
        let x0 = e.line.0;
        assert!(x0 > 540.0);
        press(&mut e, KEY_UP, &mut t, 50);
        assert_eq!(e.mode, Mode::SweepY);
        run(&mut e, &mut t, 480);
        press(&mut e, KEY_UP, &mut t, 50);
        let a = acts(&mut e);
        assert!(matches!(a[..], [Action::Tap(x, y)] if (x - x0).abs() < 30.0 && y > 1320.0), "{a:?}");
    }

    #[test]
    fn scan_reverse_cancel_bounce() {
        let mut e = scan();
        e.cfg.sweep_ms = 1000.0;
        let mut t = 0;
        press(&mut e, KEY_UP, &mut t, 30);
        run(&mut e, &mut t, 320);
        let a = e.line.0;
        press(&mut e, KEY_DOWN, &mut t, 30);
        run(&mut e, &mut t, 320);
        assert!(e.line.0 < a + 30.0);
        for _ in 0..200 { t += 16; e.tick(t); assert!(e.line.0 >= 0.0 && e.line.0 < 1080.0); }
        press(&mut e, KEY_DOWN, &mut t, 600);
        assert_eq!(e.mode, Mode::Idle);
        assert!(acts(&mut e).is_empty());
    }

    #[test]
    fn scan_long_back_home() {
        let mut e = scan();
        let mut t = 0;
        press(&mut e, KEY_UP, &mut t, 600);
        assert_eq!(acts(&mut e), vec![Action::Global(Item::Back)]);
        press(&mut e, KEY_DOWN, &mut t, 600);
        assert_eq!(acts(&mut e), vec![Action::Global(Item::Home)]);
    }

    #[test]
    fn scan_drag_two_points() {
        let mut e = scan();
        let mut t = 0;
        press(&mut e, KEY_DOWN, &mut t, 30);
        while MENU[e.menu_idx] != Item::Drag { press(&mut e, KEY_DOWN, &mut t, 30); }
        press(&mut e, KEY_UP, &mut t, 30);
        press(&mut e, KEY_UP, &mut t, 30);
        press(&mut e, KEY_UP, &mut t, 30);
        assert_eq!(e.mode, Mode::SweepX);
        run(&mut e, &mut t, 480);
        press(&mut e, KEY_UP, &mut t, 30);
        press(&mut e, KEY_UP, &mut t, 30);
        assert!(matches!(acts(&mut e)[..], [Action::Swipe(..)]));
    }

    // ── 공통
    #[test]
    fn menu_first_is_back() {
        let mut e = Engine::new(1000.0, 2000.0);
        let mut t = 0;
        press(&mut e, KEY_DOWN, &mut t, 30);
        assert_eq!(e.mode, Mode::Menu);
        press(&mut e, KEY_UP, &mut t, 30);
        assert_eq!(acts(&mut e), vec![Action::Global(Item::Back)]);
        assert_eq!(e.mode, Mode::Idle);
        // 스크롤 항목은 메뉴 열어 둠
        press(&mut e, KEY_DOWN, &mut t, 30);
        while MENU[e.menu_idx] != Item::ScrollDown { press(&mut e, KEY_DOWN, &mut t, 30); }
        assert_eq!(MENU[e.menu_idx], Item::ScrollDown);
        press(&mut e, KEY_UP, &mut t, 30);
        assert_eq!(e.mode, Mode::Menu);
        assert!(matches!(acts(&mut e)[0], Action::Swipe(_, a, _, b) if a > b));
    }

    #[test]
    fn both_keys_pause_and_passthrough() {
        let mut e = scan();
        let mut t = 0;
        assert!(e.key(KEY_UP, true, t));
        t += 40;
        assert!(e.key(KEY_DOWN, true, t));
        assert_eq!(e.mode, Mode::Paused);
        t += 300; e.tick(t);
        e.key(KEY_UP, false, t); e.key(KEY_DOWN, false, t);
        assert!(!e.key(KEY_UP, true, t + 100));
        assert!(!e.key(KEY_UP, false, t + 150));
        assert!(!e.key(KEY_DOWN, true, t + 500));
        assert!(e.key(KEY_UP, true, t + 520));
        assert_eq!(e.mode, Mode::Idle);
        assert!(e.key(KEY_UP, false, t + 600));
        assert!(!e.key(KEY_DOWN, false, t + 600));
    }

    #[test]
    fn both_keys_recenter_in_tilt_mode() {
        let mut e = Engine::new(1000.0, 2000.0);
        e.cur = (10.0, 10.0);
        let mut t = 0;
        assert!(e.key(KEY_DOWN, true, t));
        t += 40;
        assert!(e.key(KEY_UP, true, t));
        assert_eq!(e.mode, Mode::Idle);
        assert_eq!(e.cur, (500.0, 1000.0));
        t += 300; e.tick(t);
        e.key(KEY_UP, false, t); e.key(KEY_DOWN, false, t);
        // 뗄 때 클릭이나 메뉴가 따라 나오면 안 됨
        assert_eq!(e.mode, Mode::Idle);
        assert!(acts(&mut e).is_empty(), "클릭 같은 동작은 없어야 함");
    }

    #[test]
    fn both_keys_close_menu_only() {
        for mut e in [Engine::new(1000.0, 2000.0), scan()] {
            let mut t = 0;
            press(&mut e, KEY_DOWN, &mut t, 30);
            assert_eq!(e.mode, Mode::Menu);
            e.cur = (10.0, 10.0);
            acts(&mut e);
            t += 100;
            e.key(KEY_DOWN, true, t);
            t += 40;
            e.key(KEY_UP, true, t);
            e.key(KEY_UP, false, t + 60);
            e.key(KEY_DOWN, false, t + 60);
            e.tick(t + 80);
            assert_eq!(e.mode, Mode::Idle);
            assert_eq!(e.cur, (10.0, 10.0));
            assert!(acts(&mut e).is_empty());
        }
    }

    // ── 기울기
    fn tilted(e: &mut Engine, t: &mut i64, gx: f32, gy: f32, ms: i64) {
        let mut x = 0;
        while x < ms { e.tilt(gx, gy, 9.0); *t += 16; x += 16; e.tick(*t); }
    }

    #[test]
    fn tilt_moves_cursor() {
        let mut e = Engine::new(1080.0, 2640.0);
        let mut t = 0;
        tilted(&mut e, &mut t, 0.0, 4.0, 200); // 기준 자세
        let c0 = e.cur;
        tilted(&mut e, &mut t, 0.0, 4.0, 500);
        assert!((e.cur.0 - c0.0).abs() < 1.0 && (e.cur.1 - c0.1).abs() < 1.0, "기준 자세에선 멈춤");
        // 오른쪽 아래로 기울임 (중력 x 감소) → 오른쪽으로
        tilted(&mut e, &mut t, -3.0, 4.0, 500);
        assert!(e.cur.0 > c0.0 + 150.0, "{:?}", e.cur);
        // 위쪽을 멀리 (중력 y 감소) → 위로
        let y0 = e.cur.1;
        tilted(&mut e, &mut t, 0.0, 1.0, 500);
        assert!(e.cur.1 < y0 - 150.0);
        // 조금만 기울이면 천천히
        let x0 = e.cur.0;
        tilted(&mut e, &mut t, -0.9, 4.0, 1000);
        let slow = e.cur.0 - x0;
        assert!(slow > 0.0 && slow < 200.0, "정밀 이동 {slow}");
    }

    #[test]
    fn recenter_takes_new_pose_in_one_go() {
        let mut e = Engine::new(1080.0, 2640.0);
        let mut t = 0;
        tilted(&mut e, &mut t, 0.0, 4.0, 300);
        // 폰을 한쪽으로 기울인 채로 기준 맞추기
        tilted(&mut e, &mut t, -3.0, 4.0, 300);
        e.recenter();
        tilted(&mut e, &mut t, -3.0, 4.0, 600);
        let c = e.cur;
        tilted(&mut e, &mut t, -3.0, 4.0, 600);
        assert!((e.cur.0 - c.0).abs() < 1.0 && (e.cur.1 - c.1).abs() < 1.0, "새 자세가 기준이 되어 멈춰야 함 {:?} {:?}", c, e.cur);
    }

    #[test]
    fn menu_has_power_volume_combos() {
        assert!(MENU.contains(&Item::Screenshot) && MENU.contains(&Item::PowerMenu) && MENU.contains(&Item::Voice));
        assert_eq!(MENU[0], Item::Back);
    }

    #[test]
    fn tilt_upright_pitch_is_sensitive() {
        // 폰을 거의 세워 든 상태(에뮬레이터 기본)에서 위쪽을 약 25° 멀리 → 충분히 빨리 위로
        let mut e = Engine::new(1080.0, 2400.0);
        let mut t = 0;
        let mut go = |e: &mut Engine, t: &mut i64, g: (f32, f32, f32), ms: i64| {
            let mut x = 0; while x < ms { e.tilt(g.0, g.1, g.2); *t += 16; x += 16; e.tick(*t); }
        };
        go(&mut e, &mut t, (0.0, 9.776, 0.813), 200);
        let y0 = e.cur.1;
        go(&mut e, &mut t, (0.0, 8.6, 4.6), 500);
        assert!(y0 - e.cur.1 > 200.0, "위로 {}", y0 - e.cur.1);
        // 좌우도 같은 정도
        let x0 = e.cur.0;
        go(&mut e, &mut t, (-4.1, 8.9, 0.8), 500);
        assert!(e.cur.0 - x0 > 200.0, "오른쪽 {}", e.cur.0 - x0);
    }

    #[test]
    fn tilt_click_and_hold_drag() {
        let mut e = Engine::new(1080.0, 2640.0);
        let mut t = 0;
        tilted(&mut e, &mut t, 0.0, 4.0, 100);
        // 짧게 = 클릭
        e.key(KEY_UP, true, t); run(&mut e, &mut t, 80); e.key(KEY_UP, false, t); run(&mut e, &mut t, 16);
        assert!(matches!(acts(&mut e)[..], [Action::Tap(..)]));
        // 누른 채 기울이기 = 끌기
        e.key(KEY_UP, true, t);
        run(&mut e, &mut t, 300);
        assert!(matches!(acts(&mut e)[..], [Action::Down(..)]));
        assert_eq!(e.finger, Finger::Press);
        tilted(&mut e, &mut t, -3.0, 4.0, 400);
        let a = acts(&mut e);
        assert!(a.iter().all(|x| matches!(x, Action::Move(..))) && !a.is_empty());
        e.key(KEY_UP, false, t); run(&mut e, &mut t, 16);
        assert!(matches!(acts(&mut e)[..], [Action::Up(..)]));
        assert_eq!(e.finger, Finger::None);
    }

    #[test]
    fn tilt_scroll_with_down_held() {
        let mut e = Engine::new(1080.0, 2640.0);
        let mut t = 0;
        tilted(&mut e, &mut t, 0.0, 4.0, 100);
        e.key(KEY_DOWN, true, t);
        run(&mut e, &mut t, 300);
        assert_eq!(e.finger, Finger::Scroll);
        let c = e.cur;
        // 위쪽을 멀리 기울임(앞으로) → 손가락은 위로 → 아래 내용이 올라옴
        tilted(&mut e, &mut t, 0.0, 1.0, 3000);
        assert_eq!(e.cur, c, "스크롤 중 커서는 그대로");
        let a = acts(&mut e);
        assert!(matches!(a[0], Action::Down(..)));
        assert!(a.iter().filter(|x| matches!(x, Action::Up(..))).count() >= 1, "끝에서 다시 잡기");
        assert!(a.iter().any(|x| matches!(x, Action::Move(_, y) if *y < c.1 - 200.0)));
        e.key(KEY_DOWN, false, t); run(&mut e, &mut t, 16);
        assert!(matches!(acts(&mut e).last(), Some(Action::Up(..))));
        assert_eq!(e.mode, Mode::Idle, "메뉴가 열리면 안 됨");
    }

    #[test]
    fn tilt_down_short_is_menu() {
        let mut e = Engine::new(1080.0, 2640.0);
        let mut t = 0;
        e.key(KEY_DOWN, true, t); run(&mut e, &mut t, 100); e.key(KEY_DOWN, false, t);
        assert_eq!(e.mode, Mode::Menu);
        assert_eq!(e.finger, Finger::None);
    }

    #[test]
    fn tilt_drag_lock() {
        let mut e = Engine::new(1080.0, 2640.0);
        let mut t = 0;
        tilted(&mut e, &mut t, 0.0, 4.0, 100);
        press(&mut e, KEY_DOWN, &mut t, 30);
        while MENU[e.menu_idx] != Item::Drag { press(&mut e, KEY_DOWN, &mut t, 30); }
        press(&mut e, KEY_UP, &mut t, 30);
        acts(&mut e);
        press(&mut e, KEY_UP, &mut t, 30);
        assert_eq!(e.finger, Finger::Lock);
        tilted(&mut e, &mut t, -3.0, 4.0, 300);
        press(&mut e, KEY_UP, &mut t, 30);
        assert_eq!(e.finger, Finger::None);
        let a = acts(&mut e);
        assert!(matches!(a.first(), Some(Action::Down(..))) && matches!(a.last(), Some(Action::Up(..))));
    }
}
