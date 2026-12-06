//! 시험용: 맵 격자 기반 결과(부쉬 테두리·경로·내 위치)를 영상 프레임 위에 그림
use brawl_core::brain::Brain;
use brawl_core::frame::Frame;
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let (dir, step) = (&a[1], a[2].parse::<f32>().unwrap());
    let times: Vec<f32> = a[3].split(',').map(|x| x.parse().unwrap()).collect();
    let mut v: Vec<_> = std::fs::read_dir(dir).unwrap().map(|e| e.unwrap().path()).collect(); v.sort();
    let mut b = Brain::new();
    b.maps = brawl_core::mapdb::parse(&std::fs::read_to_string(std::env::var("MAPS").unwrap()).unwrap());
    for (i, p) in v.iter().enumerate() {
        let t = i as f32 * step;
        let img = image::open(p).unwrap().to_rgb8();
        let (w, h) = (img.width() as usize, img.height() as usize);
        let px: Vec<u32> = img.pixels().map(|p| 0xff000000 | (p[0] as u32) << 16 | (p[1] as u32) << 8 | p[2] as u32).collect();
        let o = b.update(&Frame::new(w, h, &px), (t * 1000.0) as u64 + 1000, 0.3);
        if times.iter().any(|&x| (x - t).abs() < step / 2.0) {
            let mut im = img.clone();
            let mut line = |x0: f32, y0: f32, x1: f32, y1: f32, c: [u8; 3]| {
                let n = ((x1 - x0).abs().max((y1 - y0).abs()) as usize).max(1);
                for k in 0..=n { let (x, y) = (x0 + (x1 - x0) * k as f32 / n as f32, y0 + (y1 - y0) * k as f32 / n as f32);
                    for d in 0..2 { let (xx, yy) = (x as i32 + d, y as i32); if xx >= 0 && yy >= 0 && (xx as usize) < w && (yy as usize) < h { im.put_pixel(xx as u32, yy as u32, image::Rgb(c)); } } }
            };
            for e in &o.bush_edges { for d in 0..3 { line(e[0] + d as f32, e[1] + d as f32, e[2] + d as f32, e[3] + d as f32, [255, 0, 0]); } }
            let mut prev = o.self_xy;
            for &q in &o.path { line(prev.0, prev.1, q.0, q.1, [255, 230, 0]); prev = q; }
            for r in &o.gas_cells { line(r[0], r[1], r[2], r[3], [200, 0, 255]); }
            let (sx, sy) = o.self_xy; line(sx - 10.0, sy, sx + 10.0, sy, [255, 0, 0]); line(sx, sy - 10.0, sx, sy + 10.0, [255, 0, 0]);
            let out = format!("/tmp/navov_{}.jpg", (t * 10.0) as i32);
            image::imageops::resize(&im, (w / 2) as u32, (h / 2) as u32, image::imageops::FilterType::Triangle).save(&out).unwrap();
            println!("{} {:?} {}", out, o.mode, b.debug());
        }
    }
}
