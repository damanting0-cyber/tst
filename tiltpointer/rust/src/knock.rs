//! 폰을 손가락으로 톡 친 순간 찾기. 톡은 짧고 날카로운 충격 하나이고 앞뒤가 조용하다.
//! 흔들기·걷기는 계속 이어지므로 앞이나 뒤가 조용하지 않아 걸러진다.

/// 감도 1~5에서 필요한 세기: 연속한 두 샘플(5ms) 사이 가속도 변화, m/s²
const NEED: [f32; 5] = [6.0, 4.2, 3.0, 2.1, 1.4];
const RING_MS: f64 = 55.0; // 충격의 여운
const DECIDE_MS: f64 = 100.0; // 여운 뒤 조용한지 볼 때까지. 뒤따라오는 볼륨키 신호도 이 안에 온다
const QUIET_MS: f64 = 80.0;

#[derive(Default)]
pub struct Knock {
    last: Option<[f32; 3]>,
    loud_at: f64, // 마지막으로 시끄러웠던 때
    hit: Option<(f64, f32, bool)>, // 시작 시각, 세기, 아직 톡으로 볼 수 있는지
    mute: f64,
    /// 마지막 톡의 세기 ÷ 필요한 세기
    pub level: f32,
}

#[derive(PartialEq, Debug)]
pub enum Sense {
    Nothing,
    /// 약해서 클릭은 아니지만 막대에는 보여준다
    Weak,
    /// 톡! 친 시각
    Knock(f64),
}

impl Knock {
    /// 이때까지의 충격은 무시한다
    pub fn mute(&mut self, until: f64) {
        self.mute = self.mute.max(until);
        self.hit = None;
    }
    /// 충격이 톡인지 판단하는 중
    pub fn busy(&self, now: f64) -> bool {
        self.hit.is_some_and(|h| h.2 && now - h.0 < 2.0 * DECIDE_MS)
    }
    pub fn feed(&mut self, v: [f32; 3], now: f64, sense: u8) -> Sense {
        let need = NEED[(sense.clamp(1, 5) - 1) as usize];
        let Some(l) = self.last.replace(v) else { return Sense::Nothing };
        let jerk = ((v[0] - l[0]).powi(2) + (v[1] - l[1]).powi(2) + (v[2] - l[2]).powi(2)).sqrt();
        let floor = need * 0.4;
        let loud = jerk > floor;
        let calm = now - self.loud_at > QUIET_MS;
        if loud {
            self.loud_at = now;
        }
        if now < self.mute {
            return Sense::Nothing;
        }
        match &mut self.hit {
            None if loud => self.hit = Some((now, jerk, calm)),
            Some((at, peak, ok)) => {
                let age = now - *at;
                if age <= RING_MS {
                    *peak = peak.max(jerk);
                } else if loud {
                    *ok = false; // 충격이 이어진다 = 흔들리는 중
                }
                if age >= DECIDE_MS {
                    let (at, peak, ok) = (*at, *peak, *ok);
                    self.hit = None;
                    if ok {
                        self.level = peak / need;
                        return if peak >= need { Sense::Knock(at) } else { Sense::Weak };
                    }
                }
            }
            _ => {}
        }
        Sense::Nothing
    }
}

#[cfg(test)]
pub mod tests {
    use super::*;
    /// 손가락으로 톡: 약 60Hz로 떨리다 20ms 안에 사라지는 충격
    pub fn tap(ms: f64, peak: f32) -> f32 {
        if ms < 0.0 { 0.0 } else { peak * (-ms as f32 / 9.0).exp() * (ms as f32 * 0.4 + 1.0).sin() }
    }
    fn run(ms: i32, sense: u8, f: impl Fn(f64) -> [f32; 3]) -> Vec<f64> {
        let mut k = Knock::default();
        let mut out = vec![];
        for i in 0..ms / 5 {
            let t = i as f64 * 5.0;
            let noise = ((i * 7919) % 13) as f32 / 13.0 * 0.12;
            let v = f(t);
            if let Sense::Knock(at) = k.feed([v[0], v[1] + noise, v[2]], 1000.0 + t, sense) {
                out.push(at - 1000.0);
            }
        }
        out
    }
    #[test]
    fn hears_single_and_double_taps() {
        let one = run(1000, 3, |t| [0.0, 0.0, 9.8 + tap(t - 300.0, 8.0)]);
        assert_eq!(one, [300.0]);
        let two = run(1000, 3, |t| [0.0, 4.0, 8.9 + tap(t - 300.0, 8.0) + tap(t - 480.0, 7.0)]);
        assert_eq!(two.len(), 2, "{two:?}");
    }
    #[test]
    fn sensitivity_changes_what_counts() {
        let soft = |t: f64| [0.0, 0.0, 9.8 + tap(t - 300.0, 2.6)];
        assert!(run(800, 1, soft).is_empty());
        assert_eq!(run(800, 5, soft).len(), 1);
    }
    #[test]
    fn ignores_tilting_shaking_and_walking() {
        // 빠르게 기울이기
        let tilt = |t: f64| { let a = (t as f32 / 100.0).sin() * 0.8; [9.8 * a.sin(), 0.0, 9.8 * a.cos()] };
        assert!(run(4000, 5, tilt).is_empty());
        // 세게 흔들기: 초당 6번
        let shake = |t: f64| [30.0 * (t as f32 * 0.0377).sin(), 0.0, 9.8];
        assert!(run(4000, 5, shake).is_empty(), "{:?}", run(4000, 5, shake));
        assert!(run(4000, 3, shake).is_empty());
        // 걷기: 초당 2번, 부드러운 충격
        let walk = |t: f64| [0.0, 1.0, 9.8 + 4.0 * (t as f32 * 0.0126).sin().powi(3)];
        assert!(run(4000, 5, walk).is_empty());
        // 덜컹거리는 차: 충격이 계속 이어짐
        let rattle = |t: f64| [0.0, 0.0, 9.8 + tap(t % 60.0, 8.0)];
        assert!(run(4000, 3, rattle).len() <= 1);
    }
}
