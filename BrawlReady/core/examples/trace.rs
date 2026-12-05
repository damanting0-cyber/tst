//! 시험용: 프레임마다 상태·모드·방향 출력
use brawl_core::brain::Brain;
use brawl_core::frame::Frame;
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let (dir, step) = (&a[1], a[2].parse::<f32>().unwrap());
    let mut v: Vec<_> = std::fs::read_dir(dir).unwrap().map(|e| e.unwrap().path()).filter(|p| p.extension().map_or(false, |e| e == "jpg")).collect(); v.sort();
    let mut b = Brain::new();
    if let Ok(m) = std::env::var("MAPS") { b.maps = brawl_core::mapdb::parse(&std::fs::read_to_string(m).unwrap()); }
    for (i, p) in v.iter().enumerate() {
        let t = i as f32 * step;
        let sc: f32 = std::env::var("SC").ok().and_then(|v| v.parse().ok()).unwrap_or(1.0);
        let mut img = image::open(p).unwrap().to_rgb8();
        if sc != 1.0 { img = image::imageops::resize(&img, (img.width() as f32 * sc) as u32, (img.height() as f32 * sc) as u32, image::imageops::FilterType::Triangle); }
        let (w, h) = (img.width() as usize, img.height() as usize);
        let px: Vec<u32> = img.pixels().map(|p| 0xff000000 | (p[0] as u32) << 16 | (p[1] as u32) << 8 | p[2] as u32).collect();
        let o = b.update(&Frame::new(w, h, &px), (t * 1000.0) as u64 + 1000, 0.3);
        println!("{:6.1} {:?} {:?} inb={} dir={:?} path={} bush={} {}", t, o.state, o.mode, o.in_bush as u8, o.dir.map(|d| (d.to_degrees()) as i32), o.path.len(), o.bush_cells.len(), format!("{} map={:?} {:?}", b.debug(), b.map_name(), b.map.map(|m| (m.1, m.2))));
    }
}
