//! 화면 한 장. 안드로이드 Bitmap.getPixels 그대로의 ARGB 정수 배열.

pub struct Frame<'a> {
    pub w: usize,
    pub h: usize,
    pub px: &'a [u32],
}

impl<'a> Frame<'a> {
    pub fn new(w: usize, h: usize, px: &'a [u32]) -> Self { Frame { w, h, px } }

    #[inline]
    pub fn rgb(&self, x: usize, y: usize) -> (i32, i32, i32) {
        let c = self.px[y.min(self.h - 1) * self.w + x.min(self.w - 1)];
        (((c >> 16) & 0xff) as i32, ((c >> 8) & 0xff) as i32, (c & 0xff) as i32)
    }

    /// 사각형(비율 좌표) 안에서 조건에 맞는 점의 비율
    pub fn frac(&self, x0: f32, x1: f32, y0: f32, y1: f32, step: usize, f: impl Fn(i32, i32, i32) -> bool) -> f32 {
        let (w, h) = (self.w as f32, self.h as f32);
        let (mut hit, mut tot) = (0u32, 0u32);
        let mut y = (y0 * h) as usize;
        while y < ((y1 * h) as usize).min(self.h) {
            let mut x = (x0 * w) as usize;
            while x < ((x1 * w) as usize).min(self.w) {
                let (r, g, b) = self.rgb(x, y);
                tot += 1;
                if f(r, g, b) { hit += 1; }
                x += step;
            }
            y += step;
        }
        if tot == 0 { 0.0 } else { hit as f32 / tot as f32 }
    }
}
