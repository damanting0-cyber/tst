//! 앱 전체의 두뇌. 안드로이드와는 입력 함수와 `Cmd` 목록으로만 이야기한다.
//! 시간은 전부 밀리초(now)로 받아서 기기 없이도 테스트할 수 있다.
use crate::ball::Ball;
use crate::draw::{alpha, List, Rect};
use crate::knock::{Knock, Sense};
use crate::motion::{Motion, Tuning};
use crate::settings::{Key, Settings};
use crate::touch::{Segment, Touch};
use crate::ui::{ball_radius, cursor, cursor_half, Act, Kind, Msg, Practice, Ui, Update, View};

pub const PANEL: u8 = 0;
pub const MENU: u8 = 1;
pub const CURSOR: u8 = 2;
pub const EDGE: u8 = 3; // 3 위, 4 아래, 5 왼쪽, 6 오른쪽

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Cmd {
    Frame,
    Timer(f32),
    Window(u8, i32, i32, i32, i32),
    Close(u8),
    Redraw(u8),
    Touch(Segment),
    /// 동작용 손짓: 시작 시각, 길이(ms), 시작점, 끝점. Commit에서 한 번에 보낸다.
    Stroke(i32, f32, (f32, f32), (f32, f32)),
    Commit,
    Global(i32),
    Volume(i32),
    /// 동시에 누르는 동안 바뀐 음량을 되돌리기 위한 기억(false)·복원(true)
    KeepVolume(bool),
    Buzz,
    OpenApp,
    Permission,
    AppInfo,
    CheckUpdate,
    Install,
}

#[derive(Clone, Copy, Default, PartialEq, Debug)]
pub struct Sensors {
    pub gravity_us: i32, // 0 = 끔
    pub gyro_us: i32,
    pub hinge: bool,
    pub knock_us: i32,
}

#[derive(Clone, Copy, PartialEq, Default)]
pub struct Screen {
    pub on: bool,
    pub w: f32,
    pub h: f32,
    pub d: f32,
    pub rot: u8,
    pub radius: f32,
}

const LONG_MS: f64 = 550.0;
const CHORD_MS: f64 = 600.0; // 위+아래를 이만큼 누르면 정지·다시 시작
const WAIT_MS: f64 = 100.0; // 아래 키가 같이 눌리는지 잠깐 기다린다
const SERIES_MS: f64 = 340.0; // 이 안에 또 치면 이어서 센다
const TAP_MS: f64 = 70.0; // 톡 클릭이 화면을 누르고 있는 시간
const IDLE_MS: f64 = 5000.0;
const FREEZE_MS: f64 = 140.0;
const DRAG_SLOP: f32 = 14.0; // dp

pub struct App {
    pub set: Settings,
    pub cmds: Vec<Cmd>,
    connected: bool,
    screen: Screen,
    hinge: Option<f32>,
    paused: bool,
    active: bool,
    scroll_mode: bool,
    motion: Motion,
    pos: (f32, f32), // px
    win: (i32, i32),
    touch: Touch,
    held: Option<Held>,
    keys: [bool; 2], // 우리가 가져간 키(위, 아래)
    down_at: Option<f64>,
    raw: [bool; 2],            // 실제로 눌려 있는 키
    click_at: Option<f64>,     // 아직 터치를 시작하지 않은 볼륨 위
    unkeep: Option<(f64, u8)>, // 두 키를 뗀 뒤 음량을 되돌릴 시각과 남은 횟수(늦게 처리되는 키가 있어 두 번)
    chord: Option<(f64, bool)>, // 동시에 누른 시각, 이미 처리했는지
    menu: Option<(Ui, Rect, (f32, f32))>, // 화면, 창 위치(px), 열기 전 포인터 위치
    pub panel: Option<Ui>,
    panel_finger: bool,
    practice: Practice,
    pub update: Update,
    ball: Ball,
    knock: Knock,
    knocks: Option<(u8, f64)>,  // 이어서 친 횟수, 마지막으로 친 시각
    release_at: Option<f64>, // 톡 클릭을 뗄 시각
    latched: bool,           // 톡톡으로 누른 채 유지 중
    key_at: f64,
    buzzed: bool,
    later: Option<(f64, Act)>,
    moved_at: f64,
    armed: f32, // 자동 클릭: 마지막 클릭 뒤 움직인 거리(px)
    idle: bool,
    framing: bool,
    last_frame: f64,
    timer: Option<f64>,
}

struct Held {
    at: f64,
    slack: (f32, f32), // 누른 뒤 쌓인 이동량. 일정 이상이면 끌기 시작
    dragging: bool,
    menu: bool,
}

impl App {
    pub fn new(set: Settings) -> Self {
        App {
            ball: Ball::new(set.on(Key::Ball)),
            set,
            cmds: vec![],
            connected: false,
            screen: Screen::default(),
            hinge: None,
            paused: false,
            active: false,
            scroll_mode: false,
            motion: Motion::default(),
            pos: (0.0, 0.0),
            win: (i32::MIN, 0),
            touch: Touch::default(),
            held: None,
            keys: [false; 2],
            down_at: None,
            raw: [false; 2],
            click_at: None,
            chord: None,
            unkeep: None,
            menu: None,
            panel: None,
            panel_finger: false,
            practice: Practice { p: (0.5, 0.5), target: (0.8, 0.25), ..Default::default() },
            update: Update::Latest,
            knock: Knock::default(),
            knocks: None,
            release_at: None,
            latched: false,
            key_at: f64::MIN,
            buzzed: false,
            later: None,
            moved_at: 0.0,
            armed: 0.0,
            idle: false,
            framing: false,
            last_frame: 0.0,
            timer: None,
        }
    }

    // ───────── 상태 ─────────

    fn open(&self) -> bool {
        self.set.on(Key::When) || self.hinge.map_or(true, |a| a >= 45.0)
    }
    fn ready(&self) -> bool {
        self.connected && self.set.on(Key::Enabled) && self.open() && self.screen.on && self.screen.w > 0.0
    }
    fn practicing(&self) -> bool {
        !self.active && self.panel.as_ref().is_some_and(|p| p.tab == 3)
    }
    pub fn is_active(&self) -> bool {
        self.active
    }
    pub fn connected(&self) -> bool {
        self.connected
    }
    fn tuning(&self) -> Tuning {
        Tuning {
            gyro: self.set.on(Key::Mode),
            speed: self.set.get(Key::Speed),
            steady: self.set.get(Key::Steady),
            invert: (self.set.on(Key::InvertX), self.set.on(Key::InvertY)),
            accel: self.set.on(Key::Accel),
        }
    }
    /// 지금 꼭 필요한 센서만, 가만히 있을 때는 더 느리게
    pub fn sensors(&self) -> Sensors {
        let run = self.active || self.practicing();
        let gyro = self.set.on(Key::Mode);
        let slow = self.idle && !self.practicing();
        Sensors {
            gravity_us: if run && !gyro { if slow { 66_000 } else { 20_000 } } else { 0 },
            gyro_us: if run && gyro { if slow { 40_000 } else { 10_000 } } else { 0 },
            hinge: self.connected && self.set.on(Key::Enabled) && !self.set.on(Key::When) && self.screen.on,
            knock_us: if run && self.set.on(Key::Knock) { 5_000 } else { 0 },
        }
    }
    fn view(&self) -> View<'_> {
        View {
            set: &self.set,
            connected: self.connected,
            active: self.active,
            open: self.open(),
            paused: self.paused,
            practice: self.practice,
            update: &self.update,
            ball: self.ball,
            knock: self.knock.level,
        }
    }

    pub fn connect(&mut self, on: bool, now: f64) {
        self.connected = on;
        self.redraw_panel();
        self.refresh(now);
    }
    pub fn screen(&mut self, s: Screen, now: f64) {
        if s == self.screen {
            return;
        }
        let old = std::mem::replace(&mut self.screen, s);
        if self.active && s.on && (old.w, old.h, old.rot, old.d, old.radius) != (s.w, s.h, s.rot, s.d, s.radius) {
            self.deactivate(now); // 크기·방향이 바뀌면 창을 새로 깐다
        }
        self.refresh(now);
    }
    pub fn hinge(&mut self, angle: f32, now: f64) {
        self.hinge = Some(angle);
        self.refresh(now);
    }
    fn refresh(&mut self, now: f64) {
        if !self.ready() {
            self.raw = [false; 2];
            self.chord = None;
            self.unkeep = None;
        }
        let want = self.ready() && !self.paused;
        if want != self.active {
            if want {
                self.activate(now);
            } else {
                self.deactivate(now);
            }
            self.redraw_panel();
        }
        self.edges();
        self.plan(now);
    }
    fn activate(&mut self, now: f64) {
        self.active = true;
        self.knock.mute(now + 700.0); // 폰을 펼치는 충격
        self.knocks = None;
        self.pos = (self.screen.w / 2.0, self.screen.h / 2.0);
        self.motion.recenter();
        self.moved_at = now;
        self.idle = false;
        self.armed = 0.0;
        self.win.0 = i32::MIN;
        self.place_cursor();
    }
    fn deactivate(&mut self, now: f64) {
        self.lift();
        self.close_menu(false);
        self.scroll_mode = false;
        self.later = None;
        self.down_at = None;
        self.click_at = None;
        self.knocks = None;
        self.active = false;
        self.cmds.push(Cmd::Close(CURSOR));
        self.plan(now);
    }

    // ───────── 창 ─────────

    fn cursor_side(&self) -> i32 {
        (cursor_half(&self.set) * 2.0 * self.screen.d).ceil() as i32
    }
    fn place_cursor(&mut self) {
        let s = self.cursor_side();
        let at = (self.pos.0.round() as i32 - s / 2, self.pos.1.round() as i32 - s / 2);
        if at != self.win {
            self.win = at;
            self.cmds.push(Cmd::Window(CURSOR, at.0, at.1, s, s));
        }
    }
    fn edge_rects(&self) -> [Rect; 4] {
        let s = self.screen;
        let t = (self.set.get(Key::BezelWidth) as f32 * 1.5 + 5.0) * s.d;
        let c = (s.radius + 2.0).max(t).min(s.h / 3.0).ceil();
        let t = t.ceil();
        [
            Rect::new(0.0, 0.0, s.w, c),
            Rect::new(0.0, s.h - c, s.w, c),
            Rect::new(0.0, c, t, s.h - 2.0 * c),
            Rect::new(s.w - t, c, t, s.h - 2.0 * c),
        ]
    }
    /// 테두리 빛: 얇은 창 네 개라서 움직일 때 다시 그릴 일이 없다.
    fn edges(&mut self) {
        let n = if !self.ready() { 0 } else { [4, 1, 0][self.set.get(Key::Bezel) as usize] };
        let r = self.edge_rects();
        for i in 0..4 {
            if i < n {
                let r = r[i];
                self.cmds.push(Cmd::Window(EDGE + i as u8, r.x as i32, r.y as i32, r.w as i32, r.h as i32));
                self.cmds.push(Cmd::Redraw(EDGE + i as u8));
            } else {
                self.cmds.push(Cmd::Close(EDGE + i as u8));
            }
        }
    }
    fn glow(&mut self) {
        for i in 0..4 {
            self.cmds.push(Cmd::Redraw(EDGE + i));
        }
        self.cmds.push(Cmd::Redraw(CURSOR));
    }
    pub fn redraw_panel(&mut self) {
        if self.panel.is_some() {
            self.cmds.push(Cmd::Redraw(PANEL));
        }
    }

    /// 자바의 onDraw에서 호출
    pub fn draw(&mut self, id: u8) -> Vec<u8> {
        match id {
            PANEL => {
                let Some(mut ui) = self.panel.take() else { return vec![] };
                let out = ui.draw(&self.view());
                self.panel = Some(ui);
                out
            }
            MENU => {
                let Some((mut ui, r, o)) = self.menu.take() else { return vec![] };
                let out = ui.draw(&self.view());
                self.menu = Some((ui, r, o));
                out
            }
            CURSOR => {
                let mut l = List::new(self.screen.d);
                let c = self.cursor_side() as f32 / 2.0 / self.screen.d;
                cursor(&mut l, (c, c), &self.set, self.held.is_some(), self.scroll_mode, &self.ball);
                l.out
            }
            _ => self.draw_edge((id - EDGE) as usize),
        }
    }
    fn draw_edge(&self, i: usize) -> Vec<u8> {
        let (s, d) = (self.screen, self.screen.d);
        let r = self.edge_rects()[i.min(3)];
        let mut l = List::new(d);
        l.off = (-r.x / d, -r.y / d);
        let w = self.set.get(Key::BezelWidth) as f32 * 1.5;
        let accent = self.set.accent();
        let c = if self.paused {
            0x80A0A8B0
        } else if self.held.is_some() {
            0xFFFFFFFF
        } else {
            alpha(accent, if self.idle { 0.5 } else { 1.0 })
        };
        let full = Rect::new(0.0, 0.0, s.w / d, s.h / d);
        let rad = s.radius / d;
        if !self.paused {
            let g = w / 2.0 + 1.5;
            l.rect(full.inset(g), (rad - g).max(0.0), alpha(c, 0.28), w + 3.0);
        }
        l.rect(full.inset(w / 2.0), (rad - w / 2.0).max(0.0), c, w);
        l.out
    }

    // ───────── 센서와 프레임 ─────────

    pub fn on_gravity(&mut self, v: [f32; 3], accel_only: bool, now: f64) {
        let t = self.tuning();
        self.motion.gravity(v, self.screen_rot(), now, if accel_only { 0.13 } else { 0.035 }, &t);
        self.after_sample(now);
    }
    pub fn on_gyro(&mut self, v: [f32; 3], now: f64) {
        let t = self.tuning();
        self.motion.gyro(v, self.screen_rot(), now, &t);
        self.after_sample(now);
    }
    pub fn on_accel(&mut self, v: [f32; 3], now: f64) {
        if std::mem::take(&mut self.buzzed) {
            self.knock.mute(now + 100.0); // 우리가 울린 진동
        }
        match self.knock.feed(v, now, self.set.get(Key::KnockSense)) {
            Sense::Nothing => return,
            Sense::Weak => {}
            // 볼륨키를 누르고 떼는 충격은 톡이 아니다
            Sense::Knock(at) if at - self.key_at > 300.0 && self.raw == [false; 2] => self.knocked(at, now),
            Sense::Knock(_) => {}
        }
        if self.panel.as_ref().is_some_and(|p| p.tab == 1) {
            self.redraw_panel();
        }
        self.plan(now);
    }
    fn knocked(&mut self, at: f64, now: f64) {
        if self.latched {
            self.click_up(now);
            return;
        }
        if self.held.is_some() {
            return;
        }
        let n = self.knocks.map_or(0, |k| k.0) + 1;
        let need = self.set.get(Key::Knock);
        self.knocks = Some((n, at));
        // 메뉴·스크롤 모드·연습에서는 누른 채 유지할 일이 없으니 바로
        let quick = self.menu.is_some() || self.scroll_mode || !self.active;
        if n > need || (quick && n == need) {
            self.finish_knocks(now);
        }
    }
    fn finish_knocks(&mut self, now: f64) {
        let Some((n, _)) = self.knocks.take() else { return };
        let need = self.set.get(Key::Knock);
        if n < need || need == 0 {
            return;
        }
        if !self.active {
            if self.practicing() {
                self.practice_click();
            }
            return;
        }
        self.click_down(now);
        if self.held.is_some() {
            if n > need {
                self.latched = true;
            } else {
                self.release_at = Some(now + TAP_MS);
            }
        }
    }
    fn knocks_due(&self) -> Option<f64> {
        self.knocks.map(|k| k.1 + SERIES_MS)
    }
    fn screen_rot(&self) -> u8 {
        self.screen.rot
    }
    fn after_sample(&mut self, now: f64) {
        if self.motion.moving() && (self.active || self.practicing()) {
            self.want_frame(now);
        }
    }
    fn want_frame(&mut self, now: f64) {
        if !self.framing {
            self.framing = true;
            self.last_frame = now;
            self.cmds.push(Cmd::Frame);
        }
    }

    /// 화면 주사율마다. 움직일 때만 불린다.
    pub fn frame(&mut self, now: f64) {
        self.framing = false;
        let dt = ((now - self.last_frame) / 1000.0).clamp(0.0, 0.05) as f32;
        let mut again = false;
        let morphing = self.ball.t != self.set.get(Key::Ball) as f32;
        if self.panel.as_mut().is_some_and(|p| p.glide()) {
            self.redraw_panel();
            again = true;
        }
        if self.active || self.practicing() {
            let d = self.motion.take(dt, self.set.on(Key::Accel));
            if d != (0.0, 0.0) {
                if self.active {
                    self.shift((d.0 * self.screen.d, d.1 * self.screen.d), now);
                } else {
                    self.practice_shift(d, now);
                }
            }
            again |= self.motion.moving();
        }
        if self.ball.morph(self.set.on(Key::Ball), dt) {
            again = true;
        }
        if morphing {
            self.cmds.push(Cmd::Redraw(CURSOR));
            self.redraw_panel();
        }
        if again {
            self.want_frame(now);
        }
        self.last_frame = now;
        self.plan(now);
    }

    fn shift(&mut self, mut d: (f32, f32), now: f64) {
        if self.click_at.is_some() || self.knocks.is_some() || (self.held.is_none() && self.knock.busy(now)) {
            return; // 치는 동안 흔들려 빗나가지 않게
        }
        if let Some(h) = &mut self.held {
            // 키를 누르는 충격으로 흔들린 것은 무시하고, 확실히 기울였을 때만 끌기
            if !h.dragging {
                if now - h.at < FREEZE_MS {
                    return;
                }
                h.slack.0 += d.0;
                h.slack.1 += d.1;
                if h.slack.0.hypot(h.slack.1) < DRAG_SLOP * self.screen.d {
                    return;
                }
                h.dragging = true;
                d = (0.0, 0.0);
            }
        }
        let p = (
            (self.pos.0 + d.0).clamp(0.0, self.screen.w - 1.0),
            (self.pos.1 + d.1).clamp(0.0, self.screen.h - 1.0),
        );
        let d = (p.0 - self.pos.0, p.1 - self.pos.1);
        let step = d.0.hypot(d.1);
        if step < 0.01 {
            self.unstick(now);
            return;
        }
        self.pos = p;
        self.moved_at = now;
        self.armed += step;
        if self.idle {
            self.idle = false;
            self.glow();
        }
        self.place_cursor();
        if self.set.on(Key::Ball) {
            self.ball.roll(d.0, d.1, ball_radius(&self.set) * self.screen.d);
            self.cmds.push(Cmd::Redraw(CURSOR));
        }
        let held = self.held.as_ref().map(|h| h.menu);
        match held {
            Some(true) => {
                self.menu_touch(1);
            }
            Some(false) => {
                if let Some(s) = self.touch.drag(self.pos) {
                    self.cmds.push(Cmd::Touch(s));
                }
            }
            None => self.hover(),
        }
    }
    /// 구석에 붙은 채 자세가 그대로면 그 자세를 새 기준으로
    fn unstick(&mut self, now: f64) {
        if self.held.is_none() && !self.set.on(Key::Mode) && now - self.moved_at > 1200.0
            && self.motion.steady_for(now) > 1000.0
        {
            self.motion.recenter();
        }
    }
    fn hover(&mut self) {
        let Some((ui, r, _)) = &mut self.menu else { return };
        let h = ui.hit(((self.pos.0 - r.x) / ui.density, (self.pos.1 - r.y) / ui.density));
        if h != ui.hover {
            ui.hover = h;
            self.cmds.push(Cmd::Redraw(MENU));
        }
    }

    // ───────── 연습 ─────────

    fn practice_shift(&mut self, d: (f32, f32), now: f64) {
        let Some(pad) = self.panel.as_ref().map(|p| p.pad) else { return };
        let p = &mut self.practice;
        let to = ((p.p.0 + d.0 / pad.w).clamp(0.0, 1.0), (p.p.1 + d.1 / pad.h).clamp(0.0, 1.0));
        if to != p.p {
            self.ball.roll((to.0 - p.p.0) * pad.w, (to.1 - p.p.1) * pad.h, ball_radius(&self.set));
            p.p = to;
            self.moved_at = now;
            self.redraw_panel();
        } else {
            self.unstick(now);
        }
    }
    fn practice_click(&mut self) {
        let Some(pad) = self.panel.as_ref().map(|p| p.pad) else { return };
        let (p, t) = (self.practice.p, self.practice.target);
        if ((p.0 - t.0) * pad.w).hypot((p.1 - t.1) * pad.h) < 24.0 {
            self.hit_target();
        }
    }
    fn hit_target(&mut self) {
        let p = &mut self.practice;
        p.hits += 1;
        // 황금비로 흩뿌려 매번 다른 곳에
        let n = p.hits as f32;
        p.target = ((0.8 + n * 0.618_034).fract(), (0.25 + n * 0.381_966 * 1.7).fract());
        self.buzz();
        self.redraw_panel();
    }

    // ───────── 볼륨키 ─────────

    /// 돌려주는 값이 true면 시스템 음량 조절로 넘어가지 않는다.
    pub fn key(&mut self, up_key: bool, down: bool, repeat: bool, now: f64) -> bool {
        let i = !up_key as usize;
        self.key_at = now;
        self.knocks = None;
        if down && !repeat {
            self.keys[i] = self.active || (up_key && self.practicing());
        }
        let mine = self.keys[i];
        if !down {
            self.keys[i] = false;
        }
        if self.ready() && !repeat {
            if self.both(i, down, now) {
                self.plan(now);
                return mine;
            }
        } else if !down {
            self.raw[i] = false;
        }
        if !mine {
            return false; // 정지 중이거나 접혀 있으면 시스템 음량 조절 그대로
        }
        if self.active {
            match (up_key, down) {
                (true, true) if !repeat => {
                    if self.held.is_some() {
                        self.click_up(now); // 톡톡으로 누르고 있던 것을 놓는다
                        self.plan(now);
                        return true;
                    }
                    self.click_at = Some(now);
                    self.motion.hold(true);
                }
                (true, false) => {
                    if self.click_at.take().is_some() {
                        self.click_down(now);
                    }
                    self.click_up(now);
                }
                (false, true) if !repeat => self.down_at = Some(now),
                (false, false) if self.down_at.take().is_some() => {
                    if self.scroll_mode {
                        self.run(Act::Swipe(0, 1), now);
                    } else if self.menu.is_some() {
                        self.close_menu(true);
                    } else {
                        self.open_menu();
                    }
                }
                _ => {}
            }
        } else if self.practicing() && up_key && !repeat {
            self.practice.down = down;
            self.motion.hold(down);
            if down {
                self.practice_click();
            }
            self.redraw_panel();
        }
        self.plan(now);
        true
    }

    /// 위+아래 동시 누름. 처리 중이면 true
    fn both(&mut self, i: usize, down: bool, now: f64) -> bool {
        if self.raw[i] == down {
            return self.chord.is_some(); // 같은 키가 두 번 들어와도 한 번만
        }
        if self.paused && down && self.raw == [false; 2] {
            self.cmds.push(Cmd::KeepVolume(false));
        }
        self.raw[i] = down;
        if self.chord.is_none() {
            if self.raw != [true; 2] {
                return false;
            }
            self.chord = Some((now, false));
            self.click_at = None;
            self.down_at = None;
            self.lift();
            return true;
        }
        if let Some((at, false)) = self.chord {
            self.chord = Some((at, true)); // 꾹 누르지 않고 뗐으면 아무 일도 하지 않는다
        }
        if self.raw == [false; 2] {
            self.chord = None;
            if self.unkeep.is_some() {
                self.unkeep = Some((now + 200.0, 2));
            }
        }
        true
    }

    fn click_down(&mut self, now: f64) {
        if self.scroll_mode {
            self.run(Act::Swipe(0, -1), now);
            return;
        }
        self.armed = 0.0;
        self.moved_at = now;
        self.idle = false;
        let in_menu = match &self.menu {
            Some((_, r, _)) if r.has(self.pos) => true,
            Some(_) => {
                self.close_menu(false); // 메뉴 바깥 클릭 = 닫기
                return;
            }
            None => false,
        };
        self.motion.hold(true);
        self.held = Some(Held { at: now, slack: (0.0, 0.0), dragging: false, menu: in_menu });
        if in_menu {
            self.menu_touch(0);
        } else if let Some(s) = self.touch.press(self.pos) {
            self.cmds.push(Cmd::Touch(s));
        }
        self.buzz();
        self.glow();
    }
    fn click_up(&mut self, now: f64) {
        self.release_at = None;
        self.latched = false;
        self.motion.hold(false);
        let Some(h) = self.held.take() else { return };
        self.glow();
        self.moved_at = now;
        if h.menu {
            if let Some(m) = self.menu_touch(2) {
                self.message(m, now);
            }
        } else if let Some(s) = self.touch.release() {
            self.cmds.push(Cmd::Touch(s));
        }
    }
    /// 화면이 꺼지거나 접힐 때 누르고 있던 것을 놓는다
    fn lift(&mut self) {
        self.release_at = None;
        self.latched = false;
        self.motion.hold(false);
        if self.held.take().is_some_and(|h| !h.menu) {
            if let Some(s) = self.touch.release() {
                self.cmds.push(Cmd::Touch(s));
            }
        }
    }
    pub fn gesture_done(&mut self, ok: bool) {
        if let Some(s) = self.touch.done(ok) {
            self.cmds.push(Cmd::Touch(s));
        }
    }
    fn buzz(&mut self) {
        if self.set.on(Key::Haptic) {
            self.buzzed = true;
            self.cmds.push(Cmd::Buzz);
        }
    }

    // ───────── 메뉴 ─────────

    fn open_menu(&mut self) {
        let s = self.screen;
        let (w, h) = Ui::menu_size(s.w / s.d, s.h / s.d);
        let r = Rect::new(((s.w - w * s.d) / 2.0).round(), ((s.h - h * s.d) / 2.0).round(), (w * s.d).round(), (h * s.d).round());
        let from = self.pos;
        self.menu = Some((Ui::new(Kind::Menu, w, h, s.d), r, from));
        self.pos = (r.cx(), r.y + r.h * 0.45);
        self.motion.recenter();
        self.cmds.push(Cmd::Window(MENU, r.x as i32, r.y as i32, r.w as i32, r.h as i32));
        self.cmds.push(Cmd::Close(CURSOR)); // 메뉴 위에 오도록 다시 올린다
        self.win.0 = i32::MIN;
        self.place_cursor();
        self.draw(MENU); // 눌릴 곳을 먼저 계산해 포인터 아래 칸을 바로 강조한다
        self.hover();
        self.buzz();
    }
    fn close_menu(&mut self, restore: bool) {
        if let Some((_, _, from)) = self.menu.take() {
            self.cmds.push(Cmd::Close(MENU));
            if restore {
                self.pos = from;
                self.motion.recenter();
                self.place_cursor();
            }
        }
    }
    fn menu_touch(&mut self, phase: u8) -> Option<Msg> {
        let (ui, r, _) = self.menu.as_mut()?;
        let p = ((self.pos.0 - r.x) / ui.density, (self.pos.1 - r.y) / ui.density);
        let m = match phase {
            0 => {
                ui.down(p);
                None
            }
            1 => {
                ui.drag(p);
                None
            }
            _ => ui.up(false),
        };
        self.cmds.push(Cmd::Redraw(MENU));
        m
    }

    /// 손가락 입력. id = PANEL 또는 MENU, phase 0 누름 1 이동 2 뗌 3 취소
    pub fn finger(&mut self, id: u8, phase: u8, x: f32, y: f32, now: f64) {
        let ui = match id {
            PANEL => self.panel.as_mut(),
            _ => self.menu.as_mut().map(|m| &mut m.0),
        };
        let Some(ui) = ui else { return };
        let p = (x / ui.density, y / ui.density);
        let msg = match phase {
            0 => {
                ui.down(p);
                None
            }
            1 => {
                ui.drag(p);
                None
            }
            _ => ui.up(phase == 3),
        };
        self.panel_finger = id == PANEL;
        self.cmds.push(Cmd::Redraw(id));
        if let Some(m) = msg {
            self.message(m, now);
        }
        if phase == 2 && id == PANEL {
            self.want_frame(now);
        }
        self.plan(now);
    }

    pub fn message(&mut self, m: Msg, now: f64) {
        match m {
            Msg::Tab(t) => {
                let ui = if self.menu.is_some() && !self.panel_finger { self.menu.as_mut().map(|m| &mut m.0) } else { self.panel.as_mut() };
                if let Some(ui) = ui {
                    ui.set_tab(t);
                }
                if self.practicing() {
                    self.motion.recenter();
                }
            }
            Msg::Set(k, v) => {
                self.set.set(k, v);
                self.changed(k, now);
            }
            Msg::Step(k, d) => {
                self.set.step(k, d);
                self.changed(k, now);
            }
            Msg::Recenter => {
                self.motion.recenter();
                self.practice.p = (0.5, 0.5);
                self.buzz();
            }
            Msg::Permission => self.cmds.push(Cmd::Permission),
            Msg::AppInfo => self.cmds.push(Cmd::AppInfo),
            Msg::Target => self.hit_target(),
            Msg::Update => match self.update {
                Update::Ready(_) => {
                    self.update = Update::Loading(0);
                    self.cmds.push(Cmd::Install);
                }
                Update::Latest | Update::Failed(_) => self.check_update(),
                _ => {}
            },
            Msg::Do(a) => self.choose(a, now),
        }
        self.panel_finger = false;
        if self.menu.is_some() {
            self.cmds.push(Cmd::Redraw(MENU));
        }
        self.redraw_panel();
        self.plan(now);
    }
    /// 설정 화면을 열 때마다, 그리고 직접 누를 때
    pub fn check_update(&mut self) {
        if !matches!(self.update, Update::Checking | Update::Loading(_) | Update::Installing) {
            self.update = Update::Checking;
            self.cmds.push(Cmd::CheckUpdate);
            self.redraw_panel();
        }
    }
    fn changed(&mut self, k: Key, now: f64) {
        if k == Key::Enabled {
            self.paused = false;
        }
        if k == Key::Mode {
            self.motion.recenter();
        }
        if matches!(k, Key::Knock | Key::KnockSense) {
            self.knock.level = 0.0;
            self.knocks = None;
        }
        self.refresh(now);
        if k == Key::Ball {
            self.buzz();
            self.want_frame(now); // 변신 시작
        }
        if self.active && matches!(k, Key::Size | Key::Ball) {
            self.win.0 = i32::MIN;
            self.place_cursor();
        }
        if self.ready() {
            self.glow();
        }
    }
    /// 메뉴에서 고른 동작. 메뉴가 사라진 다음에 실행해야 앱 화면에 적용된다.
    fn choose(&mut self, a: Act, now: f64) {
        if let Act::Volume(d) = a {
            self.cmds.push(Cmd::Volume(d)); // 연달아 누를 수 있게 메뉴 유지
            return;
        }
        self.close_menu(true);
        self.later = Some((now + if a == Act::Global(9) { 400.0 } else { 90.0 }, a));
    }
    fn run(&mut self, a: Act, now: f64) {
        let s = self.screen;
        let p = self.pos;
        match a {
            Act::Global(g) => self.cmds.push(Cmd::Global(g)),
            Act::Volume(d) => self.cmds.push(Cmd::Volume(d)),
            Act::OpenApp => self.cmds.push(Cmd::OpenApp),
            Act::Pause => {
                self.paused = true;
                self.refresh(now);
            }
            Act::Ball => {
                self.set.set(Key::Ball, 1 - self.set.get(Key::Ball));
                self.changed(Key::Ball, now);
                self.redraw_panel();
            }
            Act::ScrollMode => {
                self.scroll_mode = true;
                self.glow();
            }
            Act::DoubleTap => {
                self.cmds.push(Cmd::Stroke(0, 40.0, p, p));
                self.cmds.push(Cmd::Stroke(140, 40.0, p, p));
                self.cmds.push(Cmd::Commit);
            }
            Act::LongPress => {
                self.cmds.push(Cmd::Stroke(0, 900.0, p, p));
                self.cmds.push(Cmd::Commit);
            }
            Act::Swipe(x, y) => {
                // 화면 가장자리는 뒤로가기 제스처라서 피한다
                let (cx, cy) = (s.w / 2.0, s.h / 2.0);
                let (rx, ry) = (s.w * 0.3 * x as f32, s.h * 0.22 * y as f32);
                self.cmds.push(Cmd::Stroke(0, 260.0, (cx + rx, cy + ry), (cx - rx, cy - ry)));
                self.cmds.push(Cmd::Commit);
            }
            Act::Pinch(zoom) => {
                let far = s.w.min(s.h) * 0.3;
                let c = (p.0.clamp(far + 1.0, s.w - far - 1.0), p.1.clamp(far + 1.0, s.h - far - 1.0));
                let (a, b) = if zoom { (far * 0.25, far) } else { (far, far * 0.25) };
                for k in [-1.0, 1.0] {
                    self.cmds.push(Cmd::Stroke(0, 350.0, (c.0 + a * k, c.1), (c.0 + b * k, c.1)));
                }
                self.cmds.push(Cmd::Commit);
            }
        }
    }

    // ───────── 시간 ─────────

    fn dwell_at(&self) -> Option<f64> {
        let ms = self.set.dwell_ms()?;
        (self.active && self.held.is_none() && self.click_at.is_none() && !self.scroll_mode && self.armed > 16.0 * self.screen.d)
            .then_some(self.moved_at + ms)
    }
    /// 다음에 깨어날 시각 하나만 예약한다.
    fn plan(&mut self, now: f64) {
        let next = [
            self.down_at.map(|t| t + LONG_MS),
            self.click_at.map(|t| t + WAIT_MS),
            self.unkeep.map(|u| u.0).filter(|t| *t < f64::MAX),
            self.chord.filter(|c| !c.1).map(|c| c.0 + CHORD_MS),
            self.later.map(|l| l.0),
            self.dwell_at(),
            self.knocks_due(),
            self.release_at,
            (self.active && !self.idle && self.held.is_none()).then_some(self.moved_at + IDLE_MS),
        ]
        .into_iter()
        .flatten()
        .reduce(f64::min);
        if next != self.timer {
            self.timer = next;
            self.cmds.push(Cmd::Timer(next.map_or(-1.0, |t| (t - now).max(1.0) as f32)));
        }
    }
    pub fn timer(&mut self, now: f64) {
        self.timer = None;
        let now = now + 1.0;
        if self.click_at.is_some_and(|t| now >= t + WAIT_MS) {
            self.click_at = None;
            self.click_down(now);
        }
        if self.release_at.is_some_and(|t| now >= t) {
            self.click_up(now);
        }
        if self.knocks_due().is_some_and(|t| now >= t) {
            if self.knock.busy(now) {
                // 막 또 친 참이면 그 결과까지 보고 정한다
                self.knocks = self.knocks.map(|k| (k.0, now - SERIES_MS + 30.0));
            } else {
                self.finish_knocks(now);
            }
        }
        if let Some((_, n)) = self.unkeep.filter(|u| now >= u.0) {
            self.unkeep = (n > 1).then_some((now + 1000.0, n - 1));
            self.cmds.push(Cmd::KeepVolume(true));
        }
        if self.chord.is_some_and(|c| !c.1 && now >= c.0 + CHORD_MS) {
            self.chord = Some((now, true));
            if self.paused {
                self.unkeep = Some((f64::MAX, 2)); // 떼기 전까지는 시스템이 계속 음량을 바꾼다
            }
            self.paused = !self.paused;
            self.buzz();
            self.refresh(now);
        }
        if self.down_at.is_some_and(|t| now >= t + LONG_MS) {
            self.down_at = None;
            if self.scroll_mode {
                self.scroll_mode = false;
                self.glow();
            } else {
                self.motion.recenter();
                self.pos = (self.screen.w / 2.0, self.screen.h / 2.0);
                self.place_cursor();
                self.hover();
            }
            self.buzz();
        }
        if self.later.is_some_and(|l| now >= l.0) {
            let a = self.later.take().unwrap().1;
            self.run(a, now);
        }
        if self.dwell_at().is_some_and(|t| now >= t) {
            self.click_down(now);
            self.click_up(now);
        }
        if self.active && !self.idle && self.held.is_none() && now >= self.moved_at + IDLE_MS {
            self.idle = true;
            self.glow();
        }
        self.plan(now);
    }

    /// 위젯에 보여줄 한 줄 상태
    pub fn status(&self) -> String {
        let s = if !self.connected {
            "권한이 필요해요"
        } else if !self.set.on(Key::Enabled) {
            "꺼져 있어요"
        } else if self.active {
            "작동 중이에요"
        } else {
            "폰을 열면 작동해요"
        };
        format!("{}\n{}\n{}", self.set.get(Key::Enabled), self.set.get(Key::Speed), s)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    const S: Screen = Screen { on: true, w: 720.0, h: 1600.0, d: 2.0, rot: 0, radius: 40.0 };

    fn opened() -> App {
        let mut a = App::new(Settings::load(None));
        a.connect(true, 0.0);
        a.hinge(0.0, 0.0);
        a.screen(S, 1.0);
        assert!(!a.active);
        a.hinge(170.0, 2.0);
        a.on_gravity([0.0, 0.0, 9.8], false, 10.0);
        a.on_gravity([0.0, 0.0, 9.8], false, 400.0);
        a
    }
    fn tilt(a: &mut App, from: f64, ms: f64, v: [f32; 3]) -> f64 {
        let mut t = from;
        while t < from + ms {
            t += 16.0;
            a.on_gravity(v, false, t);
            if a.framing {
                a.frame(t);
            }
        }
        t
    }
    fn touches(a: &mut App) -> Vec<Segment> {
        let v = a.cmds.iter().filter_map(|c| if let Cmd::Touch(s) = c { Some(*s) } else { None }).collect();
        a.cmds.clear();
        v
    }

    #[test]
    fn opens_and_closes_with_hinge() {
        let mut a = opened();
        assert!(a.active);
        assert!(a.cmds.iter().any(|c| matches!(c, Cmd::Window(CURSOR, ..))));
        a.hinge(0.0, 500.0);
        assert!(!a.active);
        assert_eq!(a.sensors().gravity_us, 0);
        assert!(a.sensors().hinge);
        assert!(!a.key(true, true, false, 600.0), "접혀 있으면 음량키는 그대로");
        a.hinge(180.0, 700.0);
        assert!(a.active);
        a.screen(Screen { on: false, ..S }, 800.0);
        assert!(!a.active && a.sensors() == Sensors::default(), "화면이 꺼지면 센서 0개");
        a.screen(S, 900.0);
        assert!(a.active);
    }
    #[test]
    fn works_without_hinge_sensor() {
        let mut a = App::new(Settings::load(None));
        a.connect(true, 0.0);
        a.screen(S, 1.0);
        assert!(a.active);
    }
    #[test]
    fn tilt_moves_and_volume_clicks_at_cursor() {
        let mut a = opened();
        let t = tilt(&mut a, 400.0, 400.0, [-2.5, 0.0, 9.4]);
        assert!(a.pos.0 > 400.0, "{:?}", a.pos);
        let t = tilt(&mut a, t, 200.0, [0.0, 0.0, 9.8]);
        a.cmds.clear();
        let p = a.pos;
        assert!(a.key(true, true, false, t));
        assert!(touches(&mut a).is_empty(), "같이 누르는지 기다림");
        a.timer(t + 100.0);
        let s = touches(&mut a);
        assert_eq!(s[0].from, p);
        a.gesture_done(true);
        assert!(a.key(true, false, false, t + 180.0));
        assert!(!touches(&mut a)[0].will_continue);
    }
    #[test]
    fn holding_while_tilted_stays_put_then_drags() {
        let mut a = opened();
        let tilted = [-2.0, 0.0, 9.5];
        let t = tilt(&mut a, 400.0, 200.0, tilted);
        a.key(true, true, false, t);
        a.timer(t + 100.0);
        a.gesture_done(true);
        let p = a.pos;
        let t = tilt(&mut a, t, 1000.0, tilted);
        assert_eq!(a.pos, p, "기울인 채 눌러도 길게 누르기");
        touches(&mut a);
        tilt(&mut a, t, 500.0, [-2.0, 3.5, 8.9]);
        assert!(a.pos.1 > p.1 + 5.0, "더 기울이면 끌기");
        assert!(!touches(&mut a).is_empty());
    }
    #[test]
    fn menu_opens_selects_and_acts() {
        let mut a = opened();
        a.key(false, true, false, 500.0);
        a.key(false, false, false, 600.0);
        assert!(a.menu.is_some());
        a.draw(MENU);
        let (r, d) = (a.menu.as_ref().unwrap().1, 2.0);
        a.pos = (r.x + 60.0 * d, r.y + 90.0 * d); // 첫 칸 = 뒤로
        a.hover();
        a.cmds.clear();
        a.key(true, true, false, 700.0);
        a.key(true, false, false, 760.0);
        assert!(touches(&mut a).is_empty(), "메뉴 클릭은 앱으로 새지 않는다");
        assert!(a.menu.is_none());
        a.timer(900.0);
        assert!(a.cmds.contains(&Cmd::Global(1)));
    }
    #[test]
    fn long_down_recenters_without_menu() {
        let mut a = opened();
        a.pos = (10.0, 10.0);
        a.key(false, true, false, 500.0);
        a.timer(1100.0);
        a.key(false, false, false, 1200.0);
        assert!(a.menu.is_none());
        assert_eq!(a.pos, (360.0, 800.0));
    }
    /// 두 키를 거의 같이 누르고 ms 뒤에 뗀다. 시스템으로 넘어간 키가 있으면 false
    fn chord(a: &mut App, t: f64, ms: f64) -> bool {
        let mut mine = a.key(true, true, false, t);
        mine &= a.key(false, true, false, t + 40.0);
        a.timer(t + 101.0);
        if ms > CHORD_MS {
            a.timer(t + 40.0 + CHORD_MS);
        }
        mine &= a.key(false, false, false, t + ms);
        mine & a.key(true, false, false, t + ms + 30.0)
    }
    #[test]
    fn both_keys_short_does_nothing() {
        let mut a = opened();
        let tilted = [-3.0, 0.0, 9.3];
        let t = tilt(&mut a, 400.0, 300.0, tilted);
        touches(&mut a);
        let p = a.pos;
        assert!(chord(&mut a, t, 200.0));
        assert!(touches(&mut a).is_empty(), "클릭되지 않는다");
        assert!(a.menu.is_none() && a.active);
        tilt(&mut a, t + 300.0, 300.0, tilted);
        assert!(a.pos.0 > p.0 + 5.0, "기준이 바뀌지 않아 계속 오른쪽으로 {p:?} {:?}", a.pos);
    }
    #[test]
    fn both_keys_long_pauses_until_long_again() {
        let mut a = opened();
        assert!(chord(&mut a, 500.0, 900.0));
        assert!(!a.active && a.paused);
        assert_eq!(a.sensors().gravity_us, 0);
        // 정지 중 볼륨키는 전부 시스템 몫
        for up in [true, false] {
            assert!(!a.key(up, true, false, 2000.0));
            a.timer(2700.0);
            assert!(!a.key(up, false, false, 2800.0));
        }
        assert!(a.paused && a.menu.is_none());
        // 짧게 같이 누르는 것으로는 풀리지 않는다
        chord(&mut a, 3000.0, 200.0);
        assert!(a.paused);
        // 접었다 펴도 유지
        a.hinge(0.0, 4000.0);
        a.hinge(180.0, 4100.0);
        assert!(!a.active);
        a.cmds.clear();
        // 넘긴 키가 설정 화면을 거쳐 다시 들어오는 경우
        a.key(true, true, false, 5000.0);
        a.key(false, true, false, 5030.0);
        a.key(true, true, false, 5060.0);
        a.timer(5640.0);
        a.key(false, false, false, 5900.0);
        a.key(true, false, false, 5930.0);
        a.key(true, false, false, 5960.0);
        assert!(a.active);
        assert!(!a.cmds.contains(&Cmd::KeepVolume(true)));
        a.timer(6200.0);
        assert!(a.cmds.contains(&Cmd::KeepVolume(false)) && a.cmds.contains(&Cmd::KeepVolume(true)));
        assert!(a.menu.is_none());
        // 이어서 평소처럼 클릭
        touches(&mut a);
        assert!(a.key(true, true, false, 7000.0));
        a.key(true, false, false, 7050.0);
        assert_eq!(touches(&mut a).len(), 1);
    }
    #[test]
    fn menu_pause_item() {
        let mut a = opened();
        a.message(Msg::Do(Act::Pause), 500.0);
        a.timer(600.0);
        assert!(!a.active && a.paused);
        chord(&mut a, 700.0, 900.0);
        assert!(a.active);
    }
    #[test]
    fn scroll_mode_uses_both_keys() {
        let mut a = opened();
        a.message(Msg::Do(Act::ScrollMode), 500.0);
        a.timer(600.0);
        a.cmds.clear();
        a.key(true, true, false, 700.0);
        a.key(true, false, false, 750.0);
        assert!(a.cmds.contains(&Cmd::Commit));
        a.key(false, true, false, 800.0);
        a.timer(1400.0);
        assert!(!a.scroll_mode);
    }
    #[test]
    fn dwell_clicks_once() {
        let mut a = opened();
        a.message(Msg::Set(Key::Dwell, 1), 400.0);
        let t = tilt(&mut a, 400.0, 300.0, [-3.0, 0.0, 9.3]);
        let t = tilt(&mut a, t, 200.0, [0.0, 0.0, 9.8]);
        touches(&mut a);
        a.timer(t + 900.0);
        assert_eq!(touches(&mut a).len(), 1);
        a.gesture_done(true);
        touches(&mut a);
        a.gesture_done(true);
        a.timer(t + 3000.0);
        assert!(touches(&mut a).is_empty());
    }
    #[test]
    fn stuck_corner_recovers() {
        let mut a = opened();
        let tilted = [-4.0, 0.0, 8.9];
        let t = tilt(&mut a, 400.0, 6000.0, tilted);
        assert_eq!(a.pos.0, 719.0);
        tilt(&mut a, t, 600.0, [0.0, 0.0, 9.8]);
        assert!(a.pos.0 < 700.0, "바뀐 자세에서도 다시 움직인다");
    }
    #[test]
    fn idle_slows_sensor() {
        let mut a = opened();
        assert_eq!(a.sensors().gravity_us, 20_000);
        a.timer(6000.0);
        assert_eq!(a.sensors().gravity_us, 66_000);
        let mut t = 6000.0;
        t = tilt(&mut a, t, 300.0, [-3.0, 0.0, 9.3]);
        assert_eq!(a.sensors().gravity_us, 20_000);
        assert!(t > 0.0);
    }
    /// 5ms마다 센서값을 넣으면서 taps 시각(from 기준)에 폰을 톡 친다
    fn knock_at(a: &mut App, from: f64, ms: f64, taps: &[f64]) -> f64 {
        let mut t = from;
        while t < from + ms {
            t += 5.0;
            let z: f32 = taps.iter().map(|k| crate::knock::tests::tap(t - from - k, 8.0)).sum();
            a.on_accel([0.0, 0.0, 9.8 + z], t);
            if a.timer.is_some_and(|k| t >= k) {
                a.timer(t);
            }
        }
        t
    }
    fn knocking(mode: u8) -> App {
        let mut a = opened();
        assert_eq!(a.sensors().knock_us, 0, "끄면 센서도 끔");
        a.message(Msg::Set(Key::Knock, mode), 500.0);
        assert_eq!(a.sensors().knock_us, 5_000);
        touches(&mut a);
        a
    }
    #[test]
    fn one_knock_clicks_two_hold() {
        let mut a = knocking(1);
        let t = knock_at(&mut a, 1000.0, 1000.0, &[200.0]);
        assert_eq!(touches(&mut a).len(), 1);
        assert!(a.held.is_none(), "눌렀다 뗌");
        a.gesture_done(true);
        touches(&mut a);
        let t = knock_at(&mut a, t, 1500.0, &[200.0, 400.0]);
        assert!(a.latched && a.held.is_some(), "톡톡이면 누른 채 유지");
        let t = knock_at(&mut a, t, 600.0, &[200.0]);
        assert!(a.held.is_none() && !a.latched, "다시 톡 하면 놓기");
        // 볼륨 위로도 놓을 수 있고, 그때 새로 클릭되지 않는다
        let t = knock_at(&mut a, t, 1500.0, &[200.0, 400.0]);
        assert!(a.latched);
        a.key(true, true, false, t);
        a.key(true, false, false, t + 50.0);
        assert!(a.held.is_none() && a.click_at.is_none());
    }
    #[test]
    fn two_knock_mode_ignores_one() {
        let mut a = knocking(2);
        let t = knock_at(&mut a, 1000.0, 1000.0, &[200.0]);
        assert!(touches(&mut a).is_empty());
        let t = knock_at(&mut a, t, 1000.0, &[200.0, 420.0]);
        assert_eq!(touches(&mut a).len(), 1);
        a.gesture_done(true);
        knock_at(&mut a, t, 1500.0, &[200.0, 400.0, 600.0]);
        assert!(a.latched);
    }
    #[test]
    fn key_presses_and_opening_are_not_knocks() {
        let mut a = knocking(1);
        // 볼륨 아래를 누르는 충격 뒤 20ms에 키 신호가 온다
        let t = knock_at(&mut a, 1000.0, 220.0, &[200.0]);
        a.key(false, true, false, t);
        a.key(false, false, false, t + 60.0);
        assert!(a.menu.is_some());
        knock_at(&mut a, t, 600.0, &[60.0]);
        assert!(a.menu.is_some() && touches(&mut a).is_empty(), "메뉴가 눌리지 않는다");
        a.hinge(0.0, 3000.0);
        assert_eq!(a.sensors().knock_us, 0, "접으면 센서 끔");
        a.hinge(180.0, 3100.0);
        touches(&mut a);
        knock_at(&mut a, 3100.0, 1200.0, &[300.0]);
        assert!(touches(&mut a).is_empty());
    }
    #[test]
    fn marble_morphs_rolls_and_rests() {
        let mut a = opened();
        a.message(Msg::Do(Act::Ball), 500.0);
        a.timer(600.0);
        assert!(a.set.on(Key::Ball) && a.framing);
        let t = tilt(&mut a, 600.0, 1300.0, [0.0, 0.0, 9.8]);
        assert_eq!(a.ball.t, 1.0);
        assert!(!a.framing, "변신이 끝나고 멈춰 있으면 다시 그리지 않는다");
        a.cmds.clear();
        tilt(&mut a, t, 300.0, [-3.0, 0.0, 9.3]);
        assert!(a.cmds.contains(&Cmd::Redraw(CURSOR)), "구르는 동안 회전");
        assert_eq!(a.pos.0.round() as i32, a.win.0 + a.cursor_side() / 2, "클릭 위치는 구슬 한가운데");
    }
    #[test]
    fn update_is_one_tap() {
        let mut a = opened();
        a.check_update();
        a.check_update();
        assert_eq!(a.cmds.iter().filter(|c| **c == Cmd::CheckUpdate).count(), 1);
        a.update = Update::Ready("9.9".into());
        a.message(Msg::Update, 500.0);
        a.message(Msg::Update, 510.0);
        assert_eq!(a.cmds.iter().filter(|c| **c == Cmd::Install).count(), 1, "두 번 눌러도 한 번만");
        a.check_update();
        assert_eq!(a.update, Update::Loading(0), "받는 중에는 다시 확인하지 않는다");
    }
    #[test]
    fn practice_on_cover_while_closed() {
        let mut a = opened();
        a.hinge(0.0, 500.0);
        a.panel = Some(Ui::new(Kind::Panel, 340.0, 360.0, 2.0));
        a.panel_finger = true;
        a.message(Msg::Tab(3), 510.0);
        a.draw(PANEL);
        assert_eq!(a.sensors().gravity_us, 20_000);
        let t = tilt(&mut a, 520.0, 400.0, [0.0, 0.0, 9.8]);
        tilt(&mut a, t, 300.0, [-3.0, 0.0, 9.3]);
        assert!(a.practice.p.0 > 0.55);
        tilt(&mut a, 1300.0, 6000.0, [-3.0, 0.0, 9.3]);
        assert!(!a.motion.moving(), "벽에 붙은 채로 계속 그리지 않는다");
        a.practice.p = a.practice.target;
        assert!(a.key(true, true, false, 8000.0));
        assert_eq!(a.practice.hits, 1);
        assert!(!a.key(false, true, false, 8100.0), "커버에서 볼륨 아래는 원래대로");
    }
}
