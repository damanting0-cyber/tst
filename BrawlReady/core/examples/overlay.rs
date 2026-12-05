//! 시험용: 영상 프레임을 차례로 넣고, 지정한 시각의 화면에 부쉬 테두리·경로를 그려 저장
use brawl_core::brain::Brain;
use brawl_core::frame::Frame;
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let (dir, at, outp) = (&a[1], a[2].parse::<f32>().unwrap(), &a[3]);
    let mut v: Vec<_> = std::fs::read_dir(dir).unwrap().map(|e| e.unwrap().path()).collect(); v.sort();
    let mut b = Brain::new();
    if let Ok(m) = std::env::var("MAPS") { b.maps = brawl_core::mapdb::parse(&std::fs::read_to_string(m).unwrap()); }
    for (i, p) in v.iter().enumerate() {
        let t = i as f32 * 0.5; if t > at { break; }
        let mut img = image::open(p).unwrap().to_rgb8();
        let (w, h) = (img.width() as usize, img.height() as usize);
        let px: Vec<u32> = img.pixels().map(|p| 0xff000000 | (p[0] as u32) << 16 | (p[1] as u32) << 8 | p[2] as u32).collect();
        let o = b.update(&Frame::new(w, h, &px), (t * 1000.0) as u64, 0.3);
        if (t - at).abs() < 0.01 {
            let mut put = |x: f32, y: f32, c: [u8; 3]| { let (x, y) = (x as i64, y as i64); if x >= 0 && y >= 0 && (x as usize) < w && (y as usize) < h { img.put_pixel(x as u32, y as u32, image::Rgb(c)); } };
            for e in &o.bush_edges { let n = 60; for k in 0..=n { let s = k as f32 / n as f32;
                let (x, y) = (e[0] + (e[2] - e[0]) * s, e[1] + (e[3] - e[1]) * s); put(x, y, [255, 255, 255]); put(x + 1.0, y, [255, 255, 255]); put(x, y + 1.0, [255, 255, 255]); } }
            for w2 in o.path.windows(2) { for k in 0..=40 { let s = k as f32 / 40.0; put(w2[0].0 + (w2[1].0 - w2[0].0) * s, w2[0].1 + (w2[1].1 - w2[0].1) * s, [255, 230, 0]); } }
            println!("state={:?} mode={:?} inBush={} bushEdges={} path={}", o.state, o.mode, o.in_bush, o.bush_edges.len(), o.path.len());
            img.save(outp).unwrap();
        }
    }
}
