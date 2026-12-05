use brawl_core::detect;
use brawl_core::frame::Frame;
fn main() {
    let dir = std::env::args().nth(1).unwrap();
    let mut v: Vec<_> = std::fs::read_dir(dir).unwrap().map(|e| e.unwrap().path()).collect(); v.sort();
    let pal = detect::Palette { bush: vec![], wall: vec![] };
    for (i, p) in v.iter().enumerate() {
        let t = i as f32 * 0.5; if !(20.0..72.0).contains(&t) { continue; }
        let img = image::open(p).unwrap().to_rgb8();
        let (w, h) = (img.width() as usize, img.height() as usize);
        let px: Vec<u32> = img.pixels().map(|p| 0xff000000 | (p[0] as u32) << 16 | (p[1] as u32) << 8 | p[2] as u32).collect();
        let f = Frame::new(w, h, &px);
        let (vl, vr) = detect::viewport(&f);
        let g = detect::terrain(&f, vl, vr, &pal).gas;
        if g.len() > 3 { let (mx, my) = (g.iter().map(|p| p.0 as u32).sum::<u32>() / g.len() as u32, g.iter().map(|p| p.1 as u32).sum::<u32>() / g.len() as u32);
            println!("{t}s gas={} center=({mx},{my}) view={vl}..{vr}", g.len()); }
    }
}
