//! 시험용: 영상으로 기억한 칸 지도를 쇼다운 맵들과 맞춰 봄
use brawl_core::brain::Brain;
use brawl_core::frame::Frame;
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let (dir, until, grids) = (&a[1], a[2].parse::<f32>().unwrap(), &a[3]);
    let maps: Vec<(String, String, Vec<u8>)> = std::fs::read_to_string(grids).unwrap().lines().filter_map(|l| {
        let p: Vec<&str> = l.split('|').collect(); if p.len() < 4 { return None; }
        Some((p[0].to_string(), p[1].to_string(), p[3].trim().as_bytes().to_vec()))
    }).collect();
    let mut v: Vec<_> = std::fs::read_dir(dir).unwrap().map(|e| e.unwrap().path()).collect(); v.sort();
    let mut b = Brain::new();
    for (i, p) in v.iter().enumerate() {
        let t = i as f32 * 0.5; if t > until { break; }
        let img = image::open(p).unwrap().to_rgb8();
        let (w, h) = (img.width() as usize, img.height() as usize);
        let px: Vec<u32> = img.pixels().map(|p| 0xff000000 | (p[0] as u32) << 16 | (p[1] as u32) << 8 | p[2] as u32).collect();
        b.update(&Frame::new(w, h, &px), (t * 1000.0) as u64 + 1000, 0.3);
    }
    let cells = b.known_cells();
    let (i0, i1) = (cells.iter().map(|c| c.0 .0).min().unwrap(), cells.iter().map(|c| c.0 .0).max().unwrap());
    let (j0, j1) = (cells.iter().map(|c| c.0 .1).min().unwrap(), cells.iter().map(|c| c.0 .1).max().unwrap());
    println!("cells={} span {}x{} bush={} wall={}", cells.len(), i1 - i0 + 1, j1 - j0 + 1, cells.iter().filter(|c| c.1).count(), cells.iter().filter(|c| c.2).count());
    let mut res = vec![];
    for (id, name, g) in &maps {
        let mut best = (f32::MIN, 0, 0);
        for ox in -i1..60 - i0 { for oy in -j1..60 - j0 {
            let mut sc = 0.0f32;
            for &((i, j), bu, wa) in &cells {
                let (x, y) = (i + ox, j + oy);
                let m = if x < 0 || y < 0 || x >= 60 || y >= 60 { b'W' } else { g[(y * 60 + x) as usize] };
                sc += match (bu, wa, m) {
                    (true, _, b'B') => 1.0, (true, _, b'W') | (true, _, b'~') => -1.0,
                    (false, true, b'W') | (false, true, b'~') => 1.0, (false, true, b'B') => -0.5, (false, true, b'.') => -0.5,
                    (false, false, b'.') => 0.2, (false, false, b'W') => -0.3, _ => 0.0,
                };
            }
            if sc > best.0 { best = (sc, ox, oy); }
        } }
        res.push((best.0, id.clone(), name.clone(), best.1, best.2));
    }
    res.sort_by(|a, b| b.0.partial_cmp(&a.0).unwrap());
    for r in res.iter().take(6) { println!("{:.1} {} {} off=({},{})", r.0, r.1, r.2, r.3, r.4); }
}
