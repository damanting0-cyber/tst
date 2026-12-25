//! 화면 두 개(커버·앱 설정, 포인터 메뉴)를 그리고, 눌린 곳을 메시지로 바꾼다.
use crate::ball::Ball;
use crate::draw::{alpha, mix, Align, List, Rect};
use crate::settings::{Key, Settings, COLORS};

pub const BG: u32 = 0xFF0F1113;
const CARD: u32 = 0xFF1A1D21;
const RAISED: u32 = 0xFF292E34;
const TEXT: u32 = 0xFFF3F5F6;
const DIM: u32 = 0xFF9DA6AE;
const INK: u32 = 0xFF0F1113;

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Act {
    Global(i32), // AccessibilityService.GLOBAL_ACTION_*
    Volume(i32),
    Swipe(i8, i8),
    DoubleTap,
    LongPress,
    Pinch(bool),
    ScrollMode,
    Pause,
    OpenApp,
    Ball,
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Msg {
    Tab(u8),
    Set(Key, u8),
    Step(Key, i8),
    Do(Act),
    Recenter,
    Permission,
    AppInfo,
    Target,
    Update,
}

#[derive(Clone, PartialEq, Debug)]
pub enum Update {
    Checking,
    Latest,
    Ready(String),
    Loading(i32),
    Installing,
    Failed(String),
}

/// 그릴 때 필요한 바깥 상태
pub struct View<'a> {
    pub set: &'a Settings,
    pub connected: bool,
    pub active: bool,
    pub open: bool,
    pub paused: bool,
    pub practice: Practice,
    pub update: &'a Update,
    pub ball: Ball,
    /// 마지막 톡의 세기(1 이상이면 클릭)
    pub knock: f32,
}

#[derive(Clone, Copy, Default)]
pub struct Practice {
    pub p: (f32, f32), // 0..1
    pub target: (f32, f32),
    pub down: bool,
    pub hits: u32,
}

#[derive(Clone, Copy, PartialEq)]
pub enum Kind {
    Panel,
    Menu,
}

pub struct Ui {
    pub kind: Kind,
    pub tab: u8,
    pub w: f32,
    pub h: f32,
    pub density: f32,
    pub inset: [f32; 4], // 왼, 위, 오른, 아래
    pub scroll: f32,
    fling: f32,
    content: f32,
    view_h: f32,
    hits: Vec<(Rect, Msg)>,
    press: Option<Press>,
    pub hover: Option<Msg>,
    pub pad: Rect,
}

struct Press {
    start: (f32, f32),
    last: (f32, f32),
    scroll0: f32,
    dragging: bool,
    msg: Option<Msg>,
}

const BACK: &str = "M 20 12 L 5 12 M 11 6 L 5 12 L 11 18";
const HOME: &str = "M 4 11 L 12 4 L 20 11 M 6 10 L 6 20 L 18 20 L 18 10";
const RECENT: &str = "M 8 4 L 20 4 L 20 16 L 8 16 Z M 4 8 L 4 20 L 16 20";
const BELL: &str = "M 5 17 L 19 17 L 17 14 L 17 10 Q 17 5 12 5 Q 7 5 7 10 L 7 14 Z M 10 20 L 14 20";
const QUICK: &str = "M 4 7 L 10 7 M 16 7 L 20 7 O 13 7 2.6 M 4 17 L 7 17 M 13 17 L 20 17 O 10 17 2.6";
const SHOT: &str = "M 4 8 L 4 4 L 8 4 M 16 4 L 20 4 L 20 8 M 20 16 L 20 20 L 16 20 M 8 20 L 4 20 L 4 16 O 12 12 3";
const VOL_DN: &str = "M 4 9 L 8 9 L 13 5 L 13 19 L 8 15 L 4 15 Z M 16.5 12 L 21.5 12";
const VOL_UP: &str = "M 4 9 L 8 9 L 13 5 L 13 19 L 8 15 L 4 15 Z M 16.5 12 L 21.5 12 M 19 9.5 L 19 14.5";
const CALL: &str = "M 4 6 L 11 12 L 4 18 Z M 15 6 L 15 18 M 20 6 L 20 18";
const LOCK: &str = "M 6 11 L 18 11 L 18 20 L 6 20 Z M 8 11 L 8 8 Q 8 4 12 4 Q 16 4 16 8 L 16 11";
const POWER: &str = "M 12 3 L 12 11 M 7 6 Q 3 10 5 15 Q 7 20 12 20 Q 17 20 19 15 Q 21 10 17 6";
const PAUSE: &str = "O 12 12 8.5 M 10 9 L 10 15 M 14 9 L 14 15";
const SCROLL: &str = "M 7 9 L 12 4 L 17 9 M 7 15 L 12 20 L 17 15";
const UP: &str = "M 12 20 L 12 5 M 6 11 L 12 5 L 18 11";
const DOWN: &str = "M 12 4 L 12 19 M 6 13 L 12 19 L 18 13";
const LEFT: &str = "M 20 12 L 5 12 M 11 6 L 5 12 L 11 18";
const RIGHT: &str = "M 4 12 L 19 12 M 13 6 L 19 12 L 13 18";
const TWICE: &str = "O 12 12 3 O 12 12 8.5";
const LONG: &str = "O 12 12 8.5 M 12 7 L 12 12 L 16 14";
const ZOOM_IN: &str = "O 10.5 10.5 6.5 M 15.5 15.5 L 20 20 M 7.5 10.5 L 13.5 10.5 M 10.5 7.5 L 10.5 13.5";
const ZOOM_OUT: &str = "O 10.5 10.5 6.5 M 15.5 15.5 L 20 20 M 7.5 10.5 L 13.5 10.5";
const MARBLE: &str = "O 12 12 8.5 M 5 8 Q 13 9 12 20.5 M 12 3.5 Q 14 9 20.5 12";
const SPLIT: &str = "M 5 4 L 19 4 L 19 10 L 5 10 Z M 5 14 L 19 14 L 19 20 L 5 20 Z";

type Tile = (&'static str, &'static str, Act);
const ACTIONS: [Tile; 12] = [
    ("뒤로", BACK, Act::Global(1)),
    ("홈", HOME, Act::Global(2)),
    ("최근 앱", RECENT, Act::Global(3)),
    ("알림", BELL, Act::Global(4)),
    ("빠른 설정", QUICK, Act::Global(5)),
    ("화면 캡처", SHOT, Act::Global(9)),
    ("음량 낮춤", VOL_DN, Act::Volume(-1)),
    ("음량 높임", VOL_UP, Act::Volume(1)),
    ("전화·재생", CALL, Act::Global(10)),
    ("화면 끄기", LOCK, Act::Global(8)),
    ("전원 메뉴", POWER, Act::Global(6)),
    ("정지", PAUSE, Act::Pause),
];
const GESTURES: [Tile; 12] = [
    ("위로 보기", UP, Act::Swipe(0, -1)),
    ("아래로 보기", DOWN, Act::Swipe(0, 1)),
    ("스크롤 모드", SCROLL, Act::ScrollMode),
    ("왼쪽 화면", LEFT, Act::Swipe(-1, 0)),
    ("오른쪽 화면", RIGHT, Act::Swipe(1, 0)),
    ("두 번 탭", TWICE, Act::DoubleTap),
    ("확대", ZOOM_IN, Act::Pinch(true)),
    ("축소", ZOOM_OUT, Act::Pinch(false)),
    ("길게 누르기", LONG, Act::LongPress),
    ("분할 화면", SPLIT, Act::Global(7)),
    ("전체 설정", QUICK, Act::OpenApp),
    ("구슬 모드", MARBLE, Act::Ball),
];

const PANEL_TABS: [&str; 4] = ["홈", "포인터", "표시", "연습"];
const MENU_TABS: [&str; 3] = ["동작", "제스처", "설정"];
const GAP: f32 = 8.0;

/// 위에서 아래로 쌓으며 그리는 도우미
struct Pen<'a> {
    l: List,
    hits: Vec<(Rect, Msg)>,
    x: f32,
    w: f32,
    y: f32,
    v: &'a View<'a>,
    accent: u32,
    lit: Option<Msg>, // 눌렸거나 포인터가 올라간 것
}

impl Pen<'_> {
    fn button(&mut self, r: Rect, m: Msg, base: u32) -> u32 {
        self.hits.push((r, m));
        if self.lit == Some(m) { mix(base, 0xFFFFFFFF, 0.16) } else { base }
    }
    fn card(&mut self, h: f32) -> Rect {
        let r = Rect::new(self.x, self.y, self.w, h);
        self.l.rect(r, 18.0, CARD, 0.0);
        self.y += h + GAP;
        r
    }
    fn label(&mut self, r: Rect, s: &str, max: f32) {
        self.l.text(s, r.x + 16.0, r.y + 28.0, 16.0, TEXT, Align::Left, false, max);
    }
    fn toggle(&mut self, s: &str, k: Key) {
        let r = self.card(56.0);
        let on = self.v.set.on(k);
        let c = self.button(r, Msg::Set(k, !on as u8), CARD);
        self.l.rect(r, 18.0, c, 0.0);
        self.label(r, s, r.w - 100.0);
        let t = Rect::new(r.x + r.w - 66.0, r.cy() - 15.0, 50.0, 30.0);
        self.l.rect(t, 15.0, if on { self.accent } else { RAISED }, 0.0);
        let cx = if on { t.x + 35.0 } else { t.x + 15.0 };
        self.l.circle((cx, t.cy()), 11.0, if on { INK } else { DIM }, 0.0);
    }
    /// 구슬 모드 스위치: 손잡이가 굴러가면서 진짜 구슬로 변한다
    fn marble(&mut self) {
        let r = self.card(106.0);
        let on = self.v.set.on(Key::Ball);
        let c = self.button(r, Msg::Set(Key::Ball, !on as u8), CARD);
        self.l.rect(r, 18.0, c, 0.0);
        self.label(r, "3D 구슬 모드", r.w - 100.0);
        let word = if on { "ON" } else { "OFF" };
        self.l.text(word, r.x + r.w - 16.0, r.y + 28.0, 15.0, if on { self.accent } else { DIM }, Align::Right, true, 60.0);
        let t = Rect::new(r.x + 12.0, r.y + 50.0, r.w - 24.0, 44.0);
        let k = 1.0 - (1.0 - self.v.ball.t).powi(3);
        self.l.rect(t, 22.0, BG, 0.0);
        self.l.rect(Rect::new(t.x, t.y, 44.0 + (t.w - 44.0) * k, t.h), 22.0, alpha(self.accent, 0.30 * k), 0.0);
        let at = (t.x + 22.0 + (t.w - 44.0) * k, t.cy());
        if self.v.ball.t > 0.0 {
            let mut b = Ball::new(true);
            b.roll(at.0 - t.x, 0.0, 18.0);
            let d = self.l.density();
            let size = (46.0 * d) as usize;
            let px = b.render(size, 18.0 * d, self.accent, false);
            self.l.image(at, size, &px);
        } else {
            self.l.circle(at, 16.0, DIM, 0.0);
        }
    }
    fn stepper(&mut self, s: &str, k: Key) {
        let r = self.card(60.0);
        let (v, lo, hi) = (self.v.set.get(k), Settings::min(k), Settings::max(k));
        self.l.text(s, r.x + 16.0, r.cy(), 16.0, TEXT, Align::Left, false, r.w - 176.0);
        for (dx, d, icon) in [(150.0, -1i8, "M 5 12 L 19 12"), (54.0, 1, "M 5 12 L 19 12 M 12 5 L 12 19")] {
            let b = Rect::new(r.x + r.w - dx, r.y + 7.0, 46.0, 46.0);
            let c = self.button(b, Msg::Step(k, d), RAISED);
            self.l.rect(b, 14.0, c, 0.0);
            let live = if d < 0 { v > lo } else { v < hi };
            self.l.icon(icon, (b.cx(), b.cy()), 20.0, if live { TEXT } else { alpha(DIM, 0.4) }, 2.0);
        }
        self.l.text(&v.to_string(), r.x + r.w - 79.0, r.cy(), 18.0, self.accent, Align::Center, true, 44.0);
    }
    fn segments(&mut self, s: &str, k: Key, opts: &[&str]) {
        let r = self.card(100.0);
        self.label(r, s, r.w - 32.0);
        let n = opts.len() as f32;
        let t = Rect::new(r.x + 8.0, r.y + 46.0, r.w - 16.0, 46.0);
        self.l.rect(t, 14.0, BG, 0.0);
        for (i, o) in opts.iter().enumerate() {
            let c = Rect::new(t.x + t.w / n * i as f32, t.y, t.w / n, t.h);
            let sel = self.v.set.get(k) as usize == i;
            let bg = self.button(c, Msg::Set(k, i as u8), if sel { self.accent } else { BG });
            self.l.rect(c.inset(3.0), 11.0, bg, 0.0);
            self.l.text(o, c.cx(), c.cy(), 14.5, if sel { INK } else { DIM }, Align::Center, sel, c.w - 10.0);
        }
    }
    /// 톡의 세기 막대. 세로선을 넘으면 클릭
    fn meter(&mut self) {
        let r = self.card(74.0);
        let v = self.v.knock;
        self.l.text("방금 친 세기", r.x + 16.0, r.y + 24.0, 14.5, TEXT, Align::Left, false, r.w - 130.0);
        let (word, c) = match v {
            v if v <= 0.0 => ("톡 쳐 보세요", DIM),
            v if v < 1.0 => ("조금 약해요", DIM),
            _ => ("클릭!", self.accent),
        };
        self.l.text(word, r.x + r.w - 16.0, r.y + 24.0, 14.0, c, Align::Right, true, 110.0);
        let t = Rect::new(r.x + 16.0, r.y + 46.0, r.w - 32.0, 12.0);
        self.l.rect(t, 6.0, BG, 0.0);
        if v > 0.0 {
            self.l.rect(Rect::new(t.x, t.y, (t.w * v / 3.0).clamp(12.0, t.w), t.h), 6.0, c, 0.0);
        }
        self.l.rect(Rect::new(t.x + t.w / 3.0 - 1.0, t.y - 4.0, 2.0, t.h + 8.0), 1.0, TEXT, 0.0);
    }
    fn colors(&mut self) {
        let r = self.card(64.0);
        self.l.text("색", r.x + 16.0, r.cy(), 16.0, TEXT, Align::Left, false, 40.0);
        let step = ((r.w - 56.0) / 5.0).min(50.0);
        for (i, c) in COLORS.iter().enumerate() {
            let b = Rect::new(r.x + r.w - 8.0 - step * (5 - i) as f32, r.y + 8.0, step, 48.0);
            self.hits.push((b, Msg::Set(Key::Color, i as u8)));
            self.l.circle((b.cx(), b.cy()), 12.0, *c, 0.0);
            if self.v.set.get(Key::Color) as usize == i {
                self.l.circle((b.cx(), b.cy()), 17.0, *c, 2.0);
            }
        }
    }
    fn wide(&mut self, s: &str, m: Msg, strong: bool) {
        let r = Rect::new(self.x, self.y, self.w, 54.0);
        let c = self.button(r, m, if strong { self.accent } else { RAISED });
        self.l.rect(r, 18.0, c, 0.0);
        self.l.text(s, r.cx(), r.cy(), 16.0, if strong { INK } else { TEXT }, Align::Center, true, r.w - 24.0);
        self.y += r.h + GAP;
    }
    fn tiles(&mut self, t: &[Tile]) {
        let w = (self.w - 2.0 * GAP) / 3.0;
        for (i, (name, icon, act)) in t.iter().enumerate() {
            let r = Rect::new(self.x + (i % 3) as f32 * (w + GAP), self.y + (i / 3) as f32 * 80.0, w, 72.0);
            let m = Msg::Do(*act);
            let hot = self.lit == Some(m);
            self.hits.push((r, m));
            self.l.rect(r, 16.0, if hot { self.accent } else { CARD }, 0.0);
            let c = if hot { INK } else { TEXT };
            self.l.icon(icon, (r.cx(), r.y + 27.0), 24.0, c, 1.9);
            self.l.text(name, r.cx(), r.y + 55.0, 13.0, c, Align::Center, false, r.w - 8.0);
        }
        self.y += (t.len() as f32 / 3.0).ceil() * 80.0;
    }

    /// 홈 탭 맨 위: 폰 테두리 불빛으로 지금 상태를 보여준다.
    fn hero(&mut self) {
        let v = self.v;
        let on = v.connected && v.set.on(Key::Enabled) && !v.paused;
        let (title, sub) = if !v.connected {
            ("권한이 필요해요", "접근성에서 틸트 포인터를 켜 주세요")
        } else if !v.set.on(Key::Enabled) {
            ("꺼져 있어요", "아래에서 켜면 폰을 열 때 작동해요")
        } else if v.paused {
            ("정지했어요", "볼륨 위+아래를 꾹 누르면 다시 작동해요")
        } else if v.active {
            ("작동 중이에요", "폰을 기울이면 포인터가 움직여요")
        } else if !v.open {
            ("준비됐어요", "폰을 열면 바로 작동해요")
        } else {
            ("준비됐어요", "화면이 켜지면 바로 작동해요")
        };
        let r = self.card(92.0);
        let p = Rect::new(r.x + 20.0, r.y + 14.0, 34.0, 64.0);
        let glow = if on { self.accent } else { alpha(DIM, 0.5) };
        if on {
            self.l.rect(p.inset(-3.0), 11.0, alpha(glow, 0.22), 5.0);
        }
        self.l.rect(p, 8.0, glow, 2.5);
        self.l.circle((p.cx() + 3.0, p.cy() + 7.0), 4.0, glow, 0.0);
        self.l.text(title, r.x + 74.0, r.y + 35.0, 19.0, TEXT, Align::Left, true, r.w - 88.0);
        self.l.text(sub, r.x + 74.0, r.y + 60.0, 13.0, DIM, Align::Left, false, r.w - 88.0);
    }
    /// 새 버전이 있을 때만 맨 위에 뜨는 버튼
    fn update_now(&mut self) {
        let text = match self.v.update {
            Update::Ready(name) => format!("눌러서 {name} 버전으로 업데이트"),
            Update::Loading(pct) => format!("받는 중 {}%", pct.max(&0)),
            Update::Installing => "설치 중… 앱이 잠깐 닫혀요".into(),
            _ => return,
        };
        self.wide(&text, Msg::Update, true);
    }
    fn update_row(&mut self) {
        let text = match self.v.update {
            Update::Checking => "새 버전 확인 중…",
            Update::Latest => "최신 버전이에요 · 다시 확인",
            Update::Failed(why) => why,
            _ => return,
        };
        self.wide(text, Msg::Update, false);
    }
    fn guide(&mut self) {
        let mut rows = vec![
            ("볼륨 위", "클릭, 누르고 있으면 홀드"),
            ("위 누른 채", "기울이면 끌기·스크롤"),
            ("볼륨 아래", "메뉴 열기·닫기"),
            ("아래 길게", "기준 잡고 가운데로"),
            ("위+아래 꾹", "정지·다시 작동"),
        ];
        match self.v.set.get(Key::Knock) {
            1 => rows.extend([("폰을 톡", "클릭"), ("톡톡", "누른 채 유지, 톡 하면 놓기")]),
            2 => rows.extend([("폰을 톡톡", "클릭"), ("톡톡톡", "누른 채 유지, 톡 하면 놓기")]),
            _ => {}
        }
        let r = self.card(rows.len() as f32 * 30.0 + 20.0);
        for (i, (k, d)) in rows.iter().enumerate() {
            let y = r.y + 25.0 + i as f32 * 30.0;
            self.l.text(k, r.x + 16.0, y, 13.5, self.accent, Align::Left, true, 94.0);
            self.l.text(d, r.x + 116.0, y, 13.5, TEXT, Align::Left, false, r.w - 130.0);
        }
    }
}

impl Ui {
    pub fn new(kind: Kind, w: f32, h: f32, density: f32) -> Self {
        Ui {
            kind, w, h, density,
            tab: 0,
            inset: [0.0; 4],
            scroll: 0.0,
            fling: 0.0,
            content: 0.0,
            view_h: h,
            hits: vec![],
            press: None,
            hover: None,
            pad: Rect::new(0.0, 0.0, 1.0, 1.0),
        }
    }
    /// 메뉴 창 크기(dp)
    pub fn menu_size(sw: f32, sh: f32) -> (f32, f32) {
        ((sw - 24.0).min(348.0), (sh - 48.0).min(412.0))
    }

    pub fn draw(&mut self, v: &View) -> Vec<u8> {
        let menu = self.kind == Kind::Menu;
        let mut l = List::new(self.density);
        let all = Rect::new(0.0, 0.0, self.w, self.h);
        if menu {
            l.rect(all.inset(0.5), 26.0, BG, 0.0);
            l.rect(all.inset(0.75), 26.0, alpha(v.set.accent(), 0.55), 1.5);
        } else {
            l.rect(all, 0.0, BG, 0.0);
        }
        let side = 12.0;
        let lit = self.press.as_ref().filter(|p| !p.dragging).and_then(|p| p.msg).or(self.hover);
        let mut p = Pen {
            l,
            hits: vec![],
            x: self.inset[0] + side,
            w: self.w - self.inset[0] - self.inset[2] - 2.0 * side,
            y: 0.0,
            v,
            accent: v.set.accent(),
            lit,
        };
        // 넓은 화면(폴드 안쪽)에서는 가운데로 모은다
        if p.w > 560.0 {
            p.x += (p.w - 560.0) / 2.0;
            p.w = 560.0;
        }

        // 탭은 항상 위에 고정
        let tabs: &[&str] = if menu { &MENU_TABS } else { &PANEL_TABS };
        let bar = Rect::new(p.x, self.inset[1] + 10.0, p.w, 44.0);
        let tw = bar.w / tabs.len() as f32;
        for (i, t) in tabs.iter().enumerate() {
            let c = Rect::new(bar.x + tw * i as f32, bar.y, tw, bar.h);
            let sel = self.tab as usize == i;
            let bg = p.button(c, Msg::Tab(i as u8), if sel { RAISED } else { BG });
            if bg != BG {
                p.l.rect(c.inset(2.0), 14.0, bg, 0.0);
            }
            p.l.text(t, c.cx(), c.cy(), 15.5, if sel { p.accent } else { DIM }, Align::Center, sel, tw - 10.0);
        }
        let tab_hits = std::mem::take(&mut p.hits);

        let top = bar.y + bar.h + 8.0;
        let view = Rect::new(0.0, top, self.w, self.h - top - if menu { 6.0 } else { 0.0 });
        self.view_h = view.h;
        p.l.clip(view);
        p.y = top - self.scroll;
        match (menu, self.tab) {
            (true, 0) => p.tiles(&ACTIONS),
            (true, 1) => p.tiles(&GESTURES),
            (true, _) => {
                p.stepper("포인터 속도", Key::Speed);
                p.stepper("떨림 방지", Key::Steady);
                p.stepper("포인터 크기", Key::Size);
                p.colors();
                p.wide("지금 자세를 기준으로", Msg::Recenter, false);
            }
            (_, 0) => {
                p.hero();
                p.update_now();
                if !v.connected {
                    p.wide("접근성 설정 열기", Msg::Permission, true);
                    p.wide("켜지지 않으면: 앱 정보 열기", Msg::AppInfo, false);
                }
                p.toggle("틸트 포인터 사용", Key::Enabled);
                p.segments("작동할 때", Key::When, &["폰을 펼쳤을 때", "항상"]);
                p.guide();
                p.update_row();
            }
            (_, 1) => {
                p.segments("폰을 쳐서 클릭", Key::Knock, &["끔", "톡", "톡톡"]);
                if v.set.on(Key::Knock) {
                    p.stepper("톡 감도", Key::KnockSense);
                    p.meter();
                }
                p.stepper("속도", Key::Speed);
                p.stepper("떨림 방지", Key::Steady);
                p.segments("움직이는 방식", Key::Mode, &["기울인 쪽으로 구르기", "돌린 만큼 이동"]);
                p.segments("멈추면 자동 클릭", Key::Dwell, &["끔", "0.8초", "1.2초", "1.8초"]);
                p.toggle("구슬처럼 점점 빠르게", Key::Accel);
                p.toggle("좌우 반대로", Key::InvertX);
                p.toggle("위아래 반대로", Key::InvertY);
            }
            (_, 2) => {
                p.marble();
                p.colors();
                p.stepper("포인터 크기", Key::Size);
                p.segments("작동 중 테두리 빛", Key::Bezel, &["전체", "위쪽만", "끔"]);
                p.stepper("테두리 굵기", Key::BezelWidth);
                p.toggle("진동으로 알림", Key::Haptic);
            }
            _ => {
                let pr = v.practice;
                let text = if v.active { "포인터로 원을 눌러 보세요" } else if v.set.on(Key::Knock) { "원에 맞추고 볼륨 위 또는 톡" } else { "기울여서 원에 맞추고 볼륨 위" };
                p.l.text(text, p.x + 6.0, p.y + 14.0, 14.0, TEXT, Align::Left, false, p.w - 80.0);
                p.l.text(&format!("{}번", pr.hits), p.x + p.w - 6.0, p.y + 14.0, 16.0, p.accent, Align::Right, true, 60.0);
                let h = (self.h - self.inset[3] - top - 34.0 - 82.0).max(140.0);
                let pad = Rect::new(p.x, p.y + 34.0, p.w, h);
                p.l.rect(pad, 20.0, CARD, 0.0);
                let at = |q: (f32, f32)| (pad.x + 28.0 + q.0 * (pad.w - 56.0), pad.y + 28.0 + q.1 * (pad.h - 56.0));
                let t = at(pr.target);
                p.l.circle(t, 22.0, alpha(p.accent, 0.25), 0.0);
                p.l.circle(t, 22.0, p.accent, 2.0);
                p.hits.push((Rect::new(t.0 - 28.0, t.1 - 28.0, 56.0, 56.0), Msg::Target));
                if !v.active {
                    cursor(&mut p.l, at(pr.p), v.set, pr.down, false, &v.ball);
                }
                self.pad = pad.inset(28.0);
                p.y = pad.y + pad.h + 10.0;
                p.wide("지금 자세를 기준으로", Msg::Recenter, false);
            }
        }
        p.l.unclip();
        self.content = p.y + self.scroll - top + self.inset[3] + if menu { 4.0 } else { 8.0 };
        let max = self.max_scroll();
        if max > 0.0 {
            // 더 있다는 표시
            let bh = (view.h * view.h / self.content).max(24.0);
            let by = view.y + (view.h - bh) * (self.scroll / max).clamp(0.0, 1.0);
            p.l.rect(Rect::new(self.w - self.inset[2] - 5.0, by, 3.0, bh), 1.5, alpha(DIM, 0.45), 0.0);
        }
        self.hits = p.hits;
        self.hits.retain(|(r, _)| r.y + r.h > view.y && r.y < view.y + view.h);
        for (r, _) in &mut self.hits {
            // 탭 막대 밑으로 스크롤된 부분은 눌리지 않게
            let cut = (view.y - r.y).max(0.0);
            r.y += cut;
            r.h -= cut;
        }
        self.hits.extend(tab_hits);
        if self.scroll > max + 0.01 {
            self.scroll = max;
            self.press = None;
            return self.draw(v);
        }
        p.l.out
    }

    fn max_scroll(&self) -> f32 {
        (self.content - self.view_h).max(0.0)
    }
    pub fn hit(&self, p: (f32, f32)) -> Option<Msg> {
        self.hits.iter().rev().find(|h| h.0.has(p)).map(|h| h.1)
    }
    pub fn set_tab(&mut self, t: u8) {
        self.tab = t;
        self.scroll = 0.0;
        self.fling = 0.0;
    }
    pub fn down(&mut self, p: (f32, f32)) {
        self.fling = 0.0;
        self.press = Some(Press { start: p, last: p, scroll0: self.scroll, dragging: false, msg: self.hit(p) });
    }
    pub fn drag(&mut self, p: (f32, f32)) {
        let max = self.max_scroll();
        let Some(pr) = &mut self.press else { return };
        if (p.0 - pr.start.0).hypot(p.1 - pr.start.1) > 10.0 {
            pr.dragging = true;
        }
        if pr.dragging {
            self.scroll = (pr.scroll0 + pr.start.1 - p.1).clamp(0.0, max);
            self.fling = self.fling * 0.4 + (pr.last.1 - p.1) * 0.6;
        }
        pr.last = p;
    }
    pub fn up(&mut self, cancel: bool) -> Option<Msg> {
        let p = self.press.take()?;
        if cancel || p.dragging {
            return None;
        }
        self.fling = 0.0;
        p.msg
    }
    /// 손을 뗀 뒤 미끄러지는 중이면 true
    pub fn glide(&mut self) -> bool {
        if self.press.is_some() || self.fling.abs() < 0.3 {
            return false;
        }
        self.scroll = (self.scroll + self.fling).clamp(0.0, self.max_scroll());
        self.fling *= 0.93;
        self.fling.abs() >= 0.3 && self.scroll > 0.0 && self.scroll < self.max_scroll()
    }
}

pub fn cursor_radius(s: &Settings) -> f32 {
    7.0 + s.get(Key::Size) as f32 * 2.6
}

/// 포인터 창의 반지름(dp). 구슬은 그림자와 튀는 동작까지 들어가야 한다.
pub fn cursor_half(s: &Settings) -> f32 {
    let r = cursor_radius(s);
    if s.on(Key::Ball) { r * BALL * 1.36 } else { r + 4.0 }
}
/// 구슬은 고리보다 살짝 크게
const BALL: f32 = 1.15;
pub fn ball_radius(s: &Settings) -> f32 {
    cursor_radius(s) * BALL
}

fn marble(l: &mut List, c: (f32, f32), s: &Settings, down: bool, scroll: bool, ball: &Ball) {
    let (r, d) = (ball_radius(s), l.density());
    let size = (cursor_half(s) * 2.0 * d).ceil() as usize;
    let px = ball.render(size, r * d * ball.scale() * if down { 0.86 } else { 1.0 }, s.accent(), down);
    l.image(c, size, &px);
    if ball.t < 1.0 {
        // 변신하는 순간 퍼져 나가는 빛 고리
        l.circle(c, r * (0.5 + 0.8 * ball.t), alpha(0xFFFFFFFF, (1.0 - ball.t) * 0.9), 2.5 * (1.0 - ball.t) + 0.5);
    }
    if scroll {
        l.icon(SCROLL, c, r * 1.5, 0xB0000000, 4.0);
        l.icon(SCROLL, c, r * 1.5, 0xFFFFFFFF, 2.0);
    } else {
        // 정확히 어디가 눌리는지는 늘 보여야 한다
        l.circle(c, 3.0, 0xA0000000, 0.0);
        l.circle(c, 1.9, 0xFFFFFFFF, 0.0);
    }
}

/// 밝은 화면·어두운 화면 어디서나 보이도록 어두운 테두리를 두른 고리 + 가운데 점
pub fn cursor(l: &mut List, c: (f32, f32), s: &Settings, down: bool, scroll: bool, ball: &Ball) {
    if s.on(Key::Ball) {
        return marble(l, c, s, down, scroll, ball);
    }
    let r = cursor_radius(s) * if down { 0.78 } else { 1.0 };
    let a = s.accent();
    l.circle(c, r, alpha(a, if down { 0.6 } else { 0.18 }), 0.0);
    l.circle(c, r, 0xB0000000, 5.0);
    l.circle(c, r, a, 2.6);
    if scroll {
        l.icon(SCROLL, c, r * 1.7, 0xB0000000, 4.0);
        l.icon(SCROLL, c, r * 1.7, 0xFFFFFFFF, 2.0);
    } else {
        l.circle(c, 3.4, 0xB0000000, 0.0);
        l.circle(c, 2.2, 0xFFFFFFFF, 0.0);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn view(set: &Settings) -> View<'_> {
        View { set, connected: false, active: false, open: true, paused: false, practice: Practice::default(), update: &Update::Latest, ball: Ball::new(false), knock: 0.5 }
    }
    #[test]
    fn every_control_fits_small_and_large_screens() {
        let mut s = Settings::load(None);
        s.set(Key::Knock, 2);
        // 플립 커버 / 폴드 커버 / 폴드 안쪽
        for (w, h) in [(280.0, 260.0), (344.0, 360.0), (384.0, 900.0), (720.0, 850.0)] {
            for tab in 0..4 {
                let mut ui = Ui::new(Kind::Panel, w, h, 2.0);
                ui.set_tab(tab);
                ui.draw(&view(&s));
                ui.scroll = 9999.0;
                ui.draw(&view(&s));
                for (r, m) in &ui.hits {
                    assert!(r.x >= 0.0 && r.x + r.w <= w + 0.1, "{m:?} {r:?} 화면 {w}");
                    assert!(r.w >= 40.0, "{m:?} 너무 작음 {r:?}");
                }
            }
        }
    }
    #[test]
    fn menu_fits_without_scrolling() {
        let s = Settings::load(None);
        for tab in 0..3 {
            let (w, h) = Ui::menu_size(360.0, 800.0);
            let mut ui = Ui::new(Kind::Menu, w, h, 2.0);
            ui.set_tab(tab);
            ui.draw(&view(&s));
            assert_eq!(ui.max_scroll(), 0.0, "탭 {tab}: {} > {}", ui.content, ui.view_h);
        }
    }
    #[test]
    fn tap_vs_scroll() {
        let s = Settings::load(None);
        let mut ui = Ui::new(Kind::Panel, 340.0, 300.0, 1.0);
        ui.set_tab(1);
        ui.draw(&view(&s));
        ui.down((280.0, 90.0));
        ui.drag((280.0, 40.0));
        assert_eq!(ui.up(false), None);
        assert!(ui.scroll > 0.0);
        ui.down((20.0, 30.0));
        assert_eq!(ui.up(false), Some(Msg::Tab(0)));
    }
}
