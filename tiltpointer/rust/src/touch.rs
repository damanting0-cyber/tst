//! 볼륨키 누름을 실제 손가락 터치처럼 이어 붙이는 상태 기계.
//! 안드로이드는 제스처 조각이 끝났다고 알려준 뒤에만 다음 조각을 이을 수 있다.

#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Segment {
    pub from: (f32, f32),
    pub to: (f32, f32),
    pub ms: f32,
    pub continues: bool,
    pub will_continue: bool,
}

#[derive(Default)]
pub struct Touch {
    started: bool,
    in_flight: bool,
    finishing: bool,
    ended: bool,
    last: (f32, f32),
    target: (f32, f32),
    want: bool,
    queued: Option<((f32, f32), bool)>, // 앞 터치가 끝나기 전에 들어온 다음 누름(위치, 이미 뗐는지)
}

const SEG_MS: f32 = 20.0;

impl Touch {
    pub fn press(&mut self, p: (f32, f32)) -> Option<Segment> {
        if self.want {
            self.queued = Some((p, false));
            return None;
        }
        self.want = true;
        self.last = p;
        self.target = p;
        self.pump()
    }
    pub fn drag(&mut self, p: (f32, f32)) -> Option<Segment> {
        if self.finishing || !self.want {
            return None;
        }
        self.target = p;
        self.pump()
    }
    pub fn release(&mut self) -> Option<Segment> {
        if let Some(q) = &mut self.queued {
            q.1 = true;
            return None;
        }
        if !self.want {
            return None;
        }
        self.finishing = true;
        self.pump()
    }
    /// 조각이 끝남. ok=false면 시스템이 취소한 것
    pub fn done(&mut self, ok: bool) -> Option<Segment> {
        self.in_flight = false;
        if ok && !self.ended {
            return self.pump();
        }
        let next = self.queued.take();
        *self = Touch::default();
        let (p, released) = next?;
        let seg = self.press(p);
        self.finishing = released;
        seg
    }
    fn pump(&mut self) -> Option<Segment> {
        if self.in_flight {
            return None;
        }
        let first = !self.started;
        if !first && !self.finishing && self.target == self.last {
            return None; // 가만히 누르고 있는 중 — 조각을 보내지 않아도 눌림은 유지된다
        }
        let to = if first { self.last } else { self.target };
        self.ended = !first && self.finishing;
        let seg = Segment { from: self.last, to, ms: SEG_MS, continues: !first, will_continue: !self.ended };
        self.started = true;
        self.in_flight = true;
        self.last = to;
        Some(seg)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn tap() {
        let mut t = Touch::default();
        let a = t.press((5.0, 5.0)).unwrap();
        assert!(!a.continues && a.will_continue);
        assert_eq!(t.release(), None);
        let b = t.done(true).unwrap();
        assert!(b.continues && !b.will_continue);
        assert_eq!(t.done(true), None);
        assert!(t.press((1.0, 1.0)).is_some());
    }
    #[test]
    fn hold_then_drag_is_contiguous() {
        let mut t = Touch::default();
        t.press((0.0, 0.0));
        assert_eq!(t.done(true), None);
        let s = t.drag((10.0, 0.0)).unwrap();
        assert_eq!((s.from, s.to), ((0.0, 0.0), (10.0, 0.0)));
        assert_eq!(t.drag((20.0, 0.0)), None);
        assert_eq!(t.drag((30.0, 0.0)), None);
        let s = t.done(true).unwrap();
        assert_eq!((s.from, s.to), ((10.0, 0.0), (30.0, 0.0)));
        t.release();
        assert!(!t.done(true).unwrap().will_continue);
    }
    #[test]
    fn fast_double_tap_is_not_lost() {
        let mut t = Touch::default();
        t.press((1.0, 1.0));
        t.release();
        t.done(true);
        assert_eq!(t.press((1.0, 1.0)), None);
        t.release();
        let s = t.done(true).unwrap();
        assert!(!s.continues);
        assert!(!t.done(true).unwrap().will_continue);
        assert_eq!(t.done(true), None);
    }
    #[test]
    fn cancel_resets() {
        let mut t = Touch::default();
        t.press((1.0, 1.0));
        assert_eq!(t.done(false), None);
        assert_eq!(t.release(), None);
        assert!(t.press((2.0, 2.0)).is_some());
    }
}
