//! 그리기 명령 목록. Rust가 좌표까지 전부 정하고, 자바 쪽은 캔버스에 옮기기만 한다.

#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Rect {
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
}
impl Rect {
    pub const fn new(x: f32, y: f32, w: f32, h: f32) -> Self {
        Rect { x, y, w, h }
    }
    pub fn has(&self, p: (f32, f32)) -> bool {
        p.0 >= self.x && p.0 < self.x + self.w && p.1 >= self.y && p.1 < self.y + self.h
    }
    pub fn inset(&self, d: f32) -> Self {
        Rect::new(self.x + d, self.y + d, self.w - 2.0 * d, self.h - 2.0 * d)
    }
    pub fn cx(&self) -> f32 {
        self.x + self.w / 2.0
    }
    pub fn cy(&self) -> f32 {
        self.y + self.h / 2.0
    }
}

#[derive(Clone, Copy)]
pub enum Align {
    Left,
    Center,
    Right,
}

pub fn alpha(c: u32, a: f32) -> u32 {
    let base = (c >> 24) as f32;
    ((base * a) as u32) << 24 | (c & 0xFFFFFF)
}
pub fn mix(a: u32, b: u32, t: f32) -> u32 {
    let ch = |s: u32| {
        let (x, y) = ((a >> s & 255) as f32, (b >> s & 255) as f32);
        ((x + (y - x) * t) as u32) << s
    };
    ch(24) | ch(16) | ch(8) | ch(0)
}

/// 좌표는 dp로 받고 px로 내보낸다.
pub struct List {
    pub out: Vec<u8>,
    d: f32,
    pub off: (f32, f32),
}

impl List {
    pub fn new(density: f32) -> Self {
        List { out: Vec::with_capacity(2048), d: density, off: (0.0, 0.0) }
    }
    fn f(&mut self, v: f32) {
        self.out.extend_from_slice(&v.to_le_bytes());
    }
    fn len(&mut self, v: f32) {
        self.f(v * self.d);
    }
    fn pt(&mut self, x: f32, y: f32) {
        self.len(x + self.off.0);
        self.len(y + self.off.1);
    }
    fn color(&mut self, c: u32) {
        self.out.extend_from_slice(&c.to_le_bytes());
    }
    /// stroke 0 = 채우기
    pub fn rect(&mut self, r: Rect, radius: f32, color: u32, stroke: f32) {
        self.out.push(1);
        self.pt(r.x, r.y);
        self.len(r.w);
        self.len(r.h);
        self.len(radius);
        self.len(stroke);
        self.color(color);
    }
    pub fn circle(&mut self, c: (f32, f32), r: f32, color: u32, stroke: f32) {
        self.out.push(2);
        self.pt(c.0, c.1);
        self.len(r);
        self.len(stroke);
        self.color(color);
    }
    /// y는 글자 세로 가운데. max 폭을 넘으면 글자가 줄어든다.
    #[allow(clippy::too_many_arguments)]
    pub fn text(&mut self, s: &str, x: f32, y: f32, size: f32, color: u32, align: Align, bold: bool, max: f32) {
        self.out.push(3);
        self.pt(x, y);
        self.len(size);
        self.len(max);
        self.color(color);
        self.out.push(align as u8);
        self.out.push(bold as u8);
        self.out.extend_from_slice(&(s.len() as u16).to_le_bytes());
        self.out.extend_from_slice(s.as_bytes());
    }
    /// 정사각형 RGBA 그림. 가운데 위치만 dp, 크기는 픽셀
    pub fn image(&mut self, c: (f32, f32), size: usize, rgba: &[u8]) {
        self.out.push(7);
        let half = size as f32 / 2.0;
        self.f(((c.0 + self.off.0) * self.d - half).round());
        self.f(((c.1 + self.off.1) * self.d - half).round());
        self.out.extend_from_slice(&(size as u32).to_le_bytes());
        self.out.extend_from_slice(rgba);
    }
    pub fn density(&self) -> f32 {
        self.d
    }
    pub fn clip(&mut self, r: Rect) {
        self.out.push(5);
        self.pt(r.x, r.y);
        self.len(r.w);
        self.len(r.h);
    }
    pub fn unclip(&mut self) {
        self.out.push(6);
    }
    /// 24칸 격자에 그린 선 아이콘. M·L·Q(좌표), O(원), Z(닫기)
    pub fn icon(&mut self, path: &str, c: (f32, f32), size: f32, color: u32, width: f32) {
        let k = size / 24.0;
        let (ox, oy) = (c.0 - size / 2.0, c.1 - size / 2.0);
        self.out.push(4);
        self.len(width);
        self.color(color);
        let mut it = path.split_ascii_whitespace();
        while let Some(v) = it.next() {
            let mut n = || it.next().and_then(|s| s.parse::<f32>().ok()).unwrap_or(0.0) * k;
            let (verb, pts) = match v {
                "M" => (1, 1),
                "L" => (2, 1),
                "Q" => (3, 2),
                "O" => (4, 1),
                _ => (5, 0),
            };
            let nums: Vec<(f32, f32)> = (0..pts).map(|_| (n(), n())).collect();
            let r = if verb == 4 { n() } else { 0.0 };
            self.out.push(verb);
            for p in nums {
                self.pt(ox + p.0, oy + p.1);
            }
            if verb == 4 {
                self.len(r);
            }
        }
        self.out.push(0);
    }
}
