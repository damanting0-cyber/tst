use brawl_core::detect; use brawl_core::frame::Frame;
fn main() {
    let pal = detect::Palette::new();
    for p in std::env::args().skip(1) {
        let img = image::open(&p).unwrap().to_rgb8();
        let (w, h) = (img.width() as usize, img.height() as usize);
        let px: Vec<u32> = img.pixels().map(|p| 0xff000000 | (p[0] as u32) << 16 | (p[1] as u32) << 8 | p[2] as u32).collect();
        let f = Frame::new(w, h, &px); let (vl, vr) = detect::viewport(&f);
        let t = detect::terrain(&f, vl, vr, &pal);
        let n = |k| t.bush_kinds.iter().filter(|q| q.2 == k).count();
        println!("teal={} green={} total_pts~{} {}", n(1), n(2), ((vr-vl)/t.step)*(h/t.step), p.rsplit('/').next().unwrap());
    }
}
