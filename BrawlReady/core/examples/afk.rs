use brawl_core::detect; use brawl_core::frame::Frame;
fn main() {
    for p in std::env::args().skip(1) {
        let img = image::open(&p).unwrap().to_rgb8();
        let (w, h) = (img.width() as usize, img.height() as usize);
        let px: Vec<u32> = img.pixels().map(|p| 0xff000000 | (p[0] as u32) << 16 | (p[1] as u32) << 8 | p[2] as u32).collect();
        let f = Frame::new(w, h, &px); let (vl, vr) = detect::viewport(&f);
        let st = detect::raw_state(&detect::cues(&f));
        println!("{:.4} {:?} {}", detect::afk_warning(&f, vl, vr), st, p.rsplit('/').next().unwrap());
    }
}
