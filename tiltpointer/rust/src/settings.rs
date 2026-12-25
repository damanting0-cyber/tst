//! 설정값. 전부 작은 정수라서 표 하나로 기본값·범위·저장을 처리한다.
use std::{fs, path::PathBuf};

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
#[repr(usize)]
pub enum Key {
    Enabled,
    When, // 0 펼쳤을 때, 1 항상
    Mode, // 0 기울기, 1 자이로
    Speed,
    Steady,
    InvertX,
    InvertY,
    Dwell, // 0 끔, 1.. = DWELL_MS
    Size,
    Color,
    Bezel, // 0 전체, 1 위쪽만, 2 끔
    BezelWidth,
    Haptic,
    Accel, // 기울인 채 있으면 점점 빨라진다
    Ball,  // 포인터를 3D 구슬로
    Knock, // 폰을 쳐서 클릭: 0 끔, 1 한 번, 2 두 번
    KnockSense,
}

/// 이름, 기본값, 최소, 최대
const TABLE: [(&str, u8, u8, u8); 17] = [
    ("enabled", 1, 0, 1),
    ("when", 0, 0, 1),
    ("mode", 0, 0, 1),
    ("speed", 5, 1, 10),
    ("steady", 3, 1, 5),
    ("invert_x", 0, 0, 1),
    ("invert_y", 0, 0, 1),
    ("dwell", 0, 0, 3),
    ("size", 3, 1, 5),
    ("color", 0, 0, 4),
    ("bezel", 0, 0, 2),
    ("bezel_width", 2, 1, 4),
    ("haptic", 1, 0, 1),
    ("accel", 1, 0, 1),
    ("ball", 0, 0, 1),
    ("knock", 0, 0, 2),
    ("knock_sense", 3, 1, 5),
];

pub const COLORS: [u32; 5] = [0xFFFF6B4A, 0xFFFFD23F, 0xFF3DDC84, 0xFF4DB8FF, 0xFFFFFFFF];
const DWELL_MS: [f64; 4] = [0.0, 800.0, 1200.0, 1800.0];

pub struct Settings {
    v: [u8; 17],
    file: Option<PathBuf>,
}

impl Settings {
    pub fn load(file: Option<PathBuf>) -> Self {
        let mut s = Settings { v: TABLE.map(|t| t.1), file };
        if let Some(text) = s.file.as_ref().and_then(|f| fs::read_to_string(f).ok()) {
            for line in text.lines() {
                let Some((k, v)) = line.split_once('=') else { continue };
                if let (Some(i), Ok(v)) = (TABLE.iter().position(|t| t.0 == k), v.parse::<u8>()) {
                    s.v[i] = v.clamp(TABLE[i].2, TABLE[i].3);
                }
            }
        }
        s
    }
    pub fn get(&self, k: Key) -> u8 {
        self.v[k as usize]
    }
    pub fn on(&self, k: Key) -> bool {
        self.get(k) != 0
    }
    pub fn max(k: Key) -> u8 {
        TABLE[k as usize].3
    }
    pub fn min(k: Key) -> u8 {
        TABLE[k as usize].2
    }
    pub fn set(&mut self, k: Key, v: u8) {
        let v = v.clamp(Self::min(k), Self::max(k));
        if self.v[k as usize] != v {
            self.v[k as usize] = v;
            self.save();
        }
    }
    pub fn step(&mut self, k: Key, d: i8) {
        self.set(k, self.get(k).saturating_add_signed(d));
    }
    fn save(&self) {
        let Some(f) = &self.file else { return };
        let text: String = TABLE.iter().zip(self.v).map(|(t, v)| format!("{}={}\n", t.0, v)).collect();
        let tmp = f.with_extension("tmp");
        if fs::write(&tmp, text).is_ok() {
            let _ = fs::rename(tmp, f);
        }
    }
    pub fn accent(&self) -> u32 {
        COLORS[self.get(Key::Color) as usize]
    }
    pub fn dwell_ms(&self) -> Option<f64> {
        Some(DWELL_MS[self.get(Key::Dwell) as usize]).filter(|m| *m > 0.0)
    }
}
