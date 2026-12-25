//! 센서값 → 포인터 이동량.
//! 기울기 모드: 기준 자세에서 기울인 만큼 구슬처럼 굴러간다(속도).
//! 자이로 모드: 폰을 돌린 각도만큼 움직인다(위치).

#[derive(Clone, Copy)]
pub struct Tuning {
    pub gyro: bool,
    pub speed: u8,
    pub steady: u8,
    pub invert_x: bool,
    pub accel: bool,
}

impl Tuning {
    fn dead(&self) -> f32 {
        (0.8 + self.steady as f32 * 0.9).to_radians()
    }
    fn sign(&self, v: (f32, f32)) -> (f32, f32) {
        (if self.invert_x { -v.0 } else { v.0 }, v.1)
    }
}

const RANGE: f32 = 0.42; // 최고 속도가 되는 각도(약 24도)
const STABLE: f32 = 0.026; // 이 안에서만 흔들리면 가만히 든 것으로 본다(1.5도)

#[derive(Default)]
pub struct Motion {
    up: Option<[f32; 3]>,
    ang: (f32, f32),
    weight: f32,
    neutral: Option<(f32, f32)>,
    saved: Option<(f32, f32)>, // 누르는 동안 임시 기준을 쓰므로 원래 기준을 보관
    calib_start: Option<f64>,
    stable: Option<((f32, f32), f64)>,
    vel: (f32, f32),     // 기울기가 정한 속도, dp/s
    roll: (f32, f32),    // 관성을 더한 실제 속도, dp/s
    rolling: f32,        // 같은 쪽으로 구른 시간, 초
    pending: (f32, f32), // dp
    last: f64,
}

fn wrap(a: f32) -> f32 {
    use std::f32::consts::{PI, TAU};
    (a + PI).rem_euclid(TAU) - PI
}

/// 기기 좌표 → 지금 화면 방향 좌표
fn remap(v: [f32; 3], rot: u8) -> [f32; 3] {
    match rot {
        1 => [-v[1], v[0], v[2]],
        2 => [-v[0], -v[1], v[2]],
        3 => [v[1], -v[0], v[2]],
        _ => v,
    }
}

impl Motion {
    /// 지금 자세를 새 기준으로. 손이 잠깐 멈춘 순간을 골라 잡는다.
    pub fn recenter(&mut self) {
        *self = Motion { up: self.up, ang: self.ang, last: self.last, ..Default::default() };
    }
    /// 기다리지 않고 바로 지금 자세를 기준으로
    pub fn recenter_now(&mut self) {
        let known = self.up.is_some();
        self.recenter();
        self.neutral = known.then_some(self.ang);
    }
    /// 버튼을 누르는 동안은 누른 순간의 자세가 기준 → 홀드 중 포인터가 흐르지 않는다.
    pub fn hold(&mut self, on: bool) {
        if on && self.saved.is_none() && self.neutral.is_some() {
            self.saved = self.neutral;
            self.neutral = Some(self.ang);
            self.vel = (0.0, 0.0);
            self.roll = (0.0, 0.0);
            self.rolling = 0.0;
        } else if !on {
            if let Some(n) = self.saved.take() {
                self.neutral = Some(n);
            }
        }
    }
    pub fn moving(&self) -> bool {
        self.vel != (0.0, 0.0) || self.roll != (0.0, 0.0) || self.pending != (0.0, 0.0)
    }
    pub fn steady_for(&self, now: f64) -> f64 {
        self.stable.map_or(0.0, |s| now - s.1)
    }
    /// 이번 프레임에 움직일 거리(dp)
    pub fn take(&mut self, dt: f32, accel: bool) -> (f32, f32) {
        let p = std::mem::take(&mut self.pending);
        if accel {
            self.accelerate(dt);
        } else {
            self.roll = self.vel;
        }
        (p.0 + self.roll.0 * dt, p.1 + self.roll.1 * dt)
    }
    /// 구슬처럼: 서서히 출발하고, 계속 기울이면 최대 1.6배까지 빨라지고, 되돌리면 금방 멈춘다.
    fn accelerate(&mut self, dt: f32) {
        let (v, r) = (self.vel, self.roll);
        let stop = v == (0.0, 0.0);
        let turn = v.0 * r.0 + v.1 * r.1 < 0.0;
        self.rolling = if stop || turn { 0.0 } else { (self.rolling + dt).min(1.2) };
        let boost = 1.0 + 0.6 * self.rolling / 1.2;
        let k = dt / (if stop || turn { 0.05 } else { 0.14 } + dt);
        self.roll = (r.0 + (v.0 * boost - r.0) * k, r.1 + (v.1 * boost - r.1) * k);
        if stop && self.roll.0.hypot(self.roll.1) < 10.0 {
            self.roll = (0.0, 0.0);
        }
    }

    pub fn gyro(&mut self, w: [f32; 3], rot: u8, now: f64, t: &Tuning) {
        let dt = ((now - self.last) / 1000.0).clamp(0.0, 0.05) as f32;
        self.last = now;
        let w = remap(w, rot);
        let m = w[0].hypot(w[1]);
        let dead = 0.006 * t.steady as f32;
        if m <= dead {
            return;
        }
        // 천천히 돌릴 때는 더 정밀하게
        let fine = 0.45 + 0.55 * ((m - dead) / 0.5).min(1.0);
        let k = 900.0 * 1.15f32.powi(t.speed as i32) * fine * (m - dead) / m * dt;
        let (x, y) = t.sign((w[1] * k, w[0] * k));
        self.pending.0 += x;
        self.pending.1 += y;
    }

    /// g: 가속도/중력 센서값(평평하게 두면 +z). tau: 평활 시간(초)
    pub fn gravity(&mut self, g: [f32; 3], rot: u8, now: f64, tau: f32, t: &Tuning) {
        let dt = ((now - self.last) / 1000.0).clamp(0.0, 0.2) as f32;
        self.last = now;
        let len = (g[0] * g[0] + g[1] * g[1] + g[2] * g[2]).sqrt();
        if !(len > 1.0) {
            return;
        }
        let g = remap(g.map(|v| v / len), rot);
        let a = dt / (tau + dt);
        let up = match self.up {
            Some(u) if self.stable.is_some() => std::array::from_fn(|i| u[i] + (g[i] - u[i]) * a),
            _ => g,
        };
        self.up = Some(up);
        let side = up[1].hypot(up[2]);
        self.ang = (-up[0].clamp(-1.0, 1.0).asin(), up[1].atan2(up[2]));
        self.weight = (side / 0.35).min(1.0); // 옆으로 세우면 앞뒤 각도가 불안정해진다

        let moved = self.stable.map_or(true, |(r, _)| {
            (self.ang.0 - r.0).hypot(wrap(self.ang.1 - r.1) * self.weight) > STABLE
        });
        if moved {
            self.stable = Some((self.ang, now));
        }

        let Some(n) = self.neutral else {
            let start = *self.calib_start.get_or_insert(now);
            if self.steady_for(now) > 250.0 || now - start > 1200.0 {
                self.neutral = Some(self.ang);
            }
            return;
        };
        let d = (self.ang.0 - n.0, wrap(self.ang.1 - n.1) * self.weight);
        let m = d.0.hypot(d.1);
        let dead = t.dead();
        if m <= dead {
            self.vel = (0.0, 0.0);
            if self.saved.is_none() {
                // 자세가 조금씩 바뀌는 것은 천천히 따라간다
                let k = dt / 8.0;
                self.neutral = Some((n.0 + d.0 * k, wrap(n.1 + wrap(self.ang.1 - n.1) * k)));
            }
            return;
        }
        let f = ((m - dead) / (RANGE - dead)).min(1.0).powf(1.6);
        let v = 260.0 * 1.28f32.powi(t.speed as i32) * f / m;
        self.vel = t.sign((d.0 * v, d.1 * v));
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    const T: Tuning = Tuning { gyro: false, speed: 5, steady: 3, invert_x: false, accel: true };

    /// 앞뒤 pitch, 좌우 roll(오른쪽이 내려가면 +) 자세의 센서값
    fn g(pitch: f32, roll: f32) -> [f32; 3] {
        let (p, r) = (pitch.to_radians(), roll.to_radians());
        [-r.sin() * 9.8, r.cos() * p.sin() * 9.8, r.cos() * p.cos() * 9.8]
    }
    fn feed(m: &mut Motion, v: [f32; 3], rot: u8, from: f64, ms: f64) -> f64 {
        let mut t = from;
        while t < from + ms {
            t += 20.0;
            m.gravity(v, rot, t, 0.03, &T);
        }
        t
    }

    #[test]
    fn tilts_in_every_posture() {
        for base in [0.0, 45.0, 80.0, 130.0] {
            let mut m = Motion::default();
            let t = feed(&mut m, g(base, 0.0), 0, 0.0, 400.0);
            assert!(!m.moving(), "기준 자세에서는 정지 {base}");
            let t = feed(&mut m, g(base, 12.0), 0, t, 300.0);
            assert!(m.vel.0 > 50.0 && m.vel.1.abs() < 20.0, "오른쪽 {base} {:?}", m.vel);
            let t = feed(&mut m, g(base + 12.0, 0.0), 0, t, 300.0);
            assert!(m.vel.1 > 50.0 && m.vel.0.abs() < 20.0, "아래 {base} {:?}", m.vel);
            feed(&mut m, g(base - 12.0, 0.0), 0, t, 300.0);
            assert!(m.vel.1 < -50.0, "위 {base}");
        }
    }
    #[test]
    fn landscape_follows_screen() {
        // ROTATION_90: 기기 왼쪽 변이 아래. 화면 오른쪽 = 기기 위쪽(-y가 아니라 화면 x = -y)
        let mut m = Motion::default();
        let t = feed(&mut m, [0.0, 0.0, 9.8], 1, 0.0, 400.0);
        // 화면 오른쪽이 내려감 → 화면좌표 x가 음수 → 기기 y가 양수
        feed(&mut m, [0.0, 2.0, 9.6], 1, t, 300.0);
        assert!(m.vel.0 > 50.0 && m.vel.1.abs() < 5.0, "{:?}", m.vel);
    }
    #[test]
    fn recenter_now_takes_effect_at_once() {
        let mut m = Motion::default();
        let t = feed(&mut m, g(40.0, 0.0), 0, 0.0, 400.0);
        let t = feed(&mut m, g(40.0, 12.0), 0, t, 300.0);
        m.recenter_now();
        assert!(!m.moving());
        // 바로 다음 샘플부터 새 기준으로 움직인다
        let t = feed(&mut m, g(40.0, 12.0), 0, t, 20.0);
        assert!(!m.moving(), "{:?}", m.vel);
        feed(&mut m, g(40.0, 0.0), 0, t, 100.0);
        assert!(m.vel.0 < -50.0, "{:?}", m.vel);
    }
    #[test]
    fn hold_freezes_then_restores() {
        let mut m = Motion::default();
        let t = feed(&mut m, g(40.0, 0.0), 0, 0.0, 400.0);
        let t = feed(&mut m, g(40.0, 10.0), 0, t, 300.0);
        assert!(m.moving());
        m.hold(true);
        let t = feed(&mut m, g(40.0, 10.5), 0, t, 300.0);
        assert!(!m.moving(), "누르는 동안 흐르지 않음");
        m.hold(false);
        feed(&mut m, g(40.0, 10.0), 0, t, 100.0);
        assert!(m.moving());
    }
    #[test]
    fn gyro_moves_by_angle() {
        let mut m = Motion::default();
        for i in 0..=50 {
            m.gyro([0.0, 0.5, 0.0], 0, i as f64 * 10.0, &T);
        }
        let d = m.take(0.0, true);
        assert!(d.0 > 200.0 && d.0 < 700.0 && d.1 == 0.0, "{d:?}");
        assert!(!m.moving());
    }
    #[test]
    fn accelerates_like_a_ball_and_brakes_fast() {
        let mut m = Motion { vel: (100.0, 0.0), ..Default::default() };
        let run = |m: &mut Motion, ms: i32| (0..ms / 16).map(|_| m.take(0.016, true).0).sum::<f32>();
        assert!(run(&mut m, 100) < 7.0, "서서히 출발");
        run(&mut m, 2000);
        assert!((m.roll.0 - 160.0).abs() < 3.0, "계속 기울이면 1.6배: {}", m.roll.0);
        m.vel = (0.0, 0.0);
        assert!(run(&mut m, 400) < 14.0, "되돌리면 금방 멈춤");
        assert!(!m.moving());
        m.vel = (100.0, 0.0);
        assert!((m.take(0.01, false).0 - 1.0).abs() < 1e-4, "끄면 기울기 그대로");
    }
    #[test]
    fn upside_down_wraps() {
        let mut m = Motion::default();
        let t = feed(&mut m, g(178.0, 0.0), 0, 0.0, 400.0);
        feed(&mut m, g(188.0, 0.0), 0, t, 300.0);
        assert!(m.vel.1 > 50.0 && m.vel.1 < 900.0, "{:?}", m.vel);
    }
}
