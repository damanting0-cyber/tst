//! 구슬 모드: 굴러간 만큼 실제로 회전하는 유리구슬을 픽셀 단위로 그린다.

#[derive(Clone, Copy)]
pub struct Ball {
    m: [[f32; 3]; 3], // 구슬의 자세(회전 행렬)
    /// 고리(0) → 구슬(1) 변신 정도
    pub t: f32,
}

/// 변신에 걸리는 시간(초)
const MORPH: f32 = 0.9;

impl Ball {
    pub fn new(on: bool) -> Self {
        Ball { m: [[1.0, 0.0, 0.0], [0.0, 0.8, -0.6], [0.0, 0.6, 0.8]], t: on as u8 as f32 }
    }
    /// 변신을 dt만큼 진행. 아직 움직이는 중이면 true
    pub fn morph(&mut self, on: bool, dt: f32) -> bool {
        let to = on as u8 as f32;
        if self.t == to {
            return false;
        }
        if on {
            self.t = (self.t + dt / MORPH).min(1.0);
            self.roll(dt * 22.0 * (1.0 - self.t), dt * 9.0 * (1.0 - self.t), 1.0); // 팽그르르
        } else {
            self.t = (self.t - dt / (MORPH * 0.4)).max(0.0);
        }
        self.t != to
    }
    /// 바닥에서 미끄러지지 않고 (dx, dy)만큼 구른다. 보이는 윗면이 진행 방향으로 돈다.
    pub fn roll(&mut self, dx: f32, dy: f32, radius: f32) {
        let dist = dx.hypot(dy);
        if dist < 1e-6 {
            return;
        }
        let (s, c) = (dist / radius).sin_cos();
        // 축 = z × 진행 방향
        let (x, y) = (-dy / dist, dx / dist);
        let r = [
            [c + x * x * (1.0 - c), x * y * (1.0 - c), y * s],
            [x * y * (1.0 - c), c + y * y * (1.0 - c), -x * s],
            [-y * s, x * s, c],
        ];
        let a = self.m;
        for i in 0..3 {
            for j in 0..3 {
                self.m[i][j] = (0..3).map(|k| r[i][k] * a[k][j]).sum();
            }
        }
        self.straighten();
    }
    /// 오래 굴려도 모양이 찌그러지지 않게 축을 다시 직각으로
    fn straighten(&mut self) {
        let [a, b, _] = self.m;
        let norm = |v: [f32; 3]| {
            let l = (v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).sqrt();
            v.map(|q| q / l)
        };
        let a = norm(a);
        let d = a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
        let b = norm([b[0] - a[0] * d, b[1] - a[1] * d, b[2] - a[2] * d]);
        self.m = [a, b, [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]];
    }
    /// 튕기듯 커지는 크기 배율(최대 약 1.25)
    pub fn scale(&self) -> f32 {
        if self.t >= 1.0 { 1.0 } else { 1.0 - (-6.0 * self.t).exp() * (13.0 * self.t).cos() }
    }

    /// size×size 픽셀(RGBA, 알파 곱해짐). radius도 픽셀 단위
    pub fn render(&self, size: usize, radius: f32, color: u32, lit: bool) -> Vec<u8> {
        let mut out = vec![0u8; size * size * 4];
        if radius < 1.0 {
            return out;
        }
        let ch = |s: u32| (color >> s & 255) as f32 / 255.0;
        let tint = [ch(16), ch(8), ch(0)];
        let pale = tint[0].min(tint[1]).min(tint[2]) > 0.9; // 흰 구슬은 무늬를 회색으로
        let half = size as f32 / 2.0;
        let m = &self.m;
        for (i, px) in out.chunks_exact_mut(4).enumerate() {
            let x = ((i % size) as f32 + 0.5 - half) / radius;
            let y = ((i / size) as f32 + 0.5 - half) / radius;
            // 오른쪽 아래로 떨어지는 부드러운 그림자
            let (sx, sy) = (x - 0.10, y - 0.20);
            let sh = (1.0 - (sx * sx + sy * sy) / 1.32).clamp(0.0, 1.0);
            let shadow = 0.75 * self.t * sh.min(0.4) / 0.4;
            let d2 = x * x + y * y;
            let edge = ((1.0 - d2.sqrt()) * radius + 0.5).clamp(0.0, 1.0);
            let mut rgb = [0.0; 3];
            if edge > 0.0 {
                let z = (1.0 - d2).max(0.0).sqrt();
                // 화면 위의 점 → 구슬 표면의 점
                let p: [f32; 3] = std::array::from_fn(|j| m[0][j] * x + m[1][j] * y + m[2][j] * z);
                let swirl = (3.0 * p[1].atan2(p[0]) + 3.2 * p[2]).sin();
                let white = ((swirl - 0.35) / 0.3).clamp(0.0, 1.0);
                let deep = ((-swirl - 0.55) / 0.3).clamp(0.0, 1.0);
                // 빛: 왼쪽 위 앞
                let n_l = -0.42 * x - 0.58 * y + 0.70 * z;
                let light = 0.34 + 0.80 * n_l.max(0.0);
                let rim = 1.0 - z;
                let glow = (0.55 * x + 0.70 * y).max(0.0) * rim * 0.9; // 유리 안에서 모이는 빛
                let h = (-0.23 * x - 0.31 * y + 0.922 * z).max(0.0);
                let h2 = h * h;
                let spec = h2.powi(24) * 0.95 + h2.powi(5) * 0.10;
                for k in 0..3 {
                    let base = if pale { 0.62 } else { tint[k] };
                    let mut c = base + (1.0 - base) * white * 0.88;
                    c *= 1.0 - 0.55 * deep;
                    c = c * light * (1.0 - 0.45 * rim * rim) + tint[k] * glow + spec;
                    if lit {
                        c += 0.18;
                    }
                    rgb[k] = c.min(1.0);
                }
            }
            for k in 0..3 {
                px[k] = (rgb[k] * edge * 255.0) as u8;
            }
            px[3] = ((edge + (1.0 - edge) * shadow) * 255.0) as u8;
        }
        out
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn top_moves_with_travel_and_full_turn_returns() {
        let mut b = Ball::new(true);
        let start = b.m;
        let up = [start[0][2], start[1][2], start[2][2]];
        b.roll(0.0, 0.0, 10.0);
        assert_eq!(b.m, start);
        // 반지름 10인 구슬이 둘레만큼 구르면 제자리
        for _ in 0..1000 {
            b.roll(std::f32::consts::TAU * 10.0 / 1000.0, 0.0, 10.0);
        }
        for i in 0..3 {
            for j in 0..3 {
                assert!((b.m[i][j] - start[i][j]).abs() < 0.01);
            }
        }
        // 앞을 보던 점(z)은 진행 방향(+x)으로 간다
        let mut c = Ball { m: [[1.0, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]], t: 1.0 };
        c.roll(1.0, 0.0, 10.0);
        assert!(c.m[0][2] > 0.05 && up[2] > 0.0);
        c = Ball { m: [[1.0, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]], t: 1.0 };
        c.roll(0.0, 1.0, 10.0);
        assert!(c.m[1][2] > 0.05);
    }
    #[test]
    fn morph_finishes_both_ways() {
        let mut b = Ball::new(false);
        let mut n = 0;
        while b.morph(true, 0.016) {
            assert!(b.scale() < 1.3);
            n += 1;
        }
        assert!((50..60).contains(&n) && b.scale() == 1.0);
        while b.morph(false, 0.016) {}
        assert_eq!(b.t, 0.0);
    }
    #[test]
    fn pixels_are_premultiplied_and_round() {
        let b = Ball::new(true);
        let v = b.render(100, 40.0, 0xFFFF6B4A, false);
        assert_eq!(&v[..4], &[0, 0, 0, 0]);
        assert_eq!(v[(50 * 100 + 50) * 4 + 3], 255);
        assert!(v.chunks(4).all(|p| p[0] <= p[3] && p[1] <= p[3] && p[2] <= p[3]));
    }
}
