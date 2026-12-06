use brawl_core::detect; use brawl_core::frame::Frame;
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let img = image::open(&a[1]).unwrap().to_rgb8();
    let (w, h) = (img.width() as usize, img.height() as usize);
    let px: Vec<u32> = img.pixels().map(|p| 0xff000000 | (p[0] as u32) << 16 | (p[1] as u32) << 8 | p[2] as u32).collect();
    let f = Frame::new(w, h, &px); let pal = detect::Palette::new();
    let mut out = img.clone();
    for y in 0..h { for x in 0..w { let (r, g, b) = f.rgb(x, y); let k = detect::bush_kind(r, g, b, &pal);
        if k == 1 { out.put_pixel(x as u32, y as u32, image::Rgb([0, 255, 255])); } else if k == 2 { out.put_pixel(x as u32, y as u32, image::Rgb([255, 255, 0])); } } }
    image::imageops::resize(&out, (w / 2) as u32, (h / 2) as u32, image::imageops::FilterType::Triangle).save(&a[2]).unwrap();
}
