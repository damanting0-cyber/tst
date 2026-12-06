//! 브롤 준비 두뇌 (Rust). 안드로이드 앱(코틀린)이 화면을 넘기면 판단 결과를 숫자 배열로 돌려줌.

pub mod brain;
pub mod detect;
pub mod frame;
pub mod mapdb;
pub mod nav;

use brain::Brain;
use frame::Frame;
use jni::objects::{JClass, JIntArray, JString};
use jni::sys::{jfloatArray, jint, jlong, jstring};
use jni::JNIEnv;

/// 결과를 코틀린으로 넘기는 숫자 배열:
/// [상태, 부쉬안, 방향있음, 방향, 내x, 내y, 거리, 모드, 플레이x, 플레이y,
///  상대수, (x,y)…, 경로수, (x,y)…, 부쉬칸수, (l,t,r,b)…, 독칸수, (l,t,r,b)…, 부쉬테두리수, (x1,y1,x2,y2)…]
pub fn encode(o: &brain::Output) -> Vec<f32> {
    let mut v = vec![
        o.state as i32 as f32, o.in_bush as i32 as f32, o.dir.is_some() as i32 as f32, o.dir.unwrap_or(0.0),
        o.self_xy.0, o.self_xy.1, o.keep, o.mode as i32 as f32,
        o.play.map_or(-1.0, |p| p.0), o.play.map_or(-1.0, |p| p.1),
    ];
    v.push(o.enemies.len() as f32); for e in &o.enemies { v.push(e.0); v.push(e.1); }
    v.push(o.path.len() as f32); for p in &o.path { v.push(p.0); v.push(p.1); }
    v.push(o.bush_cells.len() as f32); for c in &o.bush_cells { v.extend_from_slice(c); }
    v.push(o.gas_cells.len() as f32); for c in &o.gas_cells { v.extend_from_slice(c); }
    v.push(o.bush_edges.len() as f32); for c in &o.bush_edges { v.extend_from_slice(c); }
    // 미리 짠 조이스틱 순서: 구간수, (각도, 초)…, 지금 구간, 남은 초, 잠수경고
    v.push(o.plan.len() as f32); for &(a, t) in &o.plan { v.push(a); v.push(t); }
    v.push(o.plan_idx as f32); v.push(o.plan_left); v.push(o.afk as i32 as f32);
    // 지나온 길: 개수, (x, y)…
    v.push(o.trail.len() as f32); for &(x, y) in &o.trail { v.push(x); v.push(y); }
    v.push(o.gas_depth);
    v
}

#[no_mangle]
pub extern "system" fn Java_com_daman_brawlready_Core_nativeNew(_e: JNIEnv, _c: JClass) -> jlong {
    Box::into_raw(Box::new(Brain::new())) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_daman_brawlready_Core_nativeFree(_e: JNIEnv, _c: JClass, h: jlong) {
    if h != 0 { unsafe { drop(Box::from_raw(h as *mut Brain)); } }
}

#[no_mangle]
pub extern "system" fn Java_com_daman_brawlready_Core_nativeReset(_e: JNIEnv, _c: JClass, h: jlong) {
    if h != 0 { unsafe { (*(h as *mut Brain)).reset_map(); } }
}

/// 배운 색(부쉬·벽) 넘기기
#[no_mangle]
pub extern "system" fn Java_com_daman_brawlready_Core_nativePalette<'l>(env: JNIEnv<'l>, _c: JClass, h: jlong, bush: JIntArray<'l>, wall: JIntArray<'l>) {
    if h == 0 { return; }
    let read = |a: &JIntArray| -> Vec<u32> {
        let n = env.get_array_length(a).unwrap_or(0) as usize;
        let mut buf = vec![0i32; n];
        if n > 0 { let _ = env.get_int_array_region(a, 0, &mut buf); }
        buf.into_iter().map(|x| x as u32).collect()
    };
    let b = unsafe { &mut *(h as *mut Brain) };
    b.palette.bush = read(&bush);
    b.palette.wall = read(&wall);
}

#[no_mangle]
pub extern "system" fn Java_com_daman_brawlready_Core_nativeUpdate<'l>(
    mut env: JNIEnv<'l>, _c: JClass, h: jlong, px: JIntArray<'l>, w: jint, hh: jint, now: jlong, keep_pct: jint,
) -> jfloatArray {
    let empty = || env.new_float_array(0).map(|a| a.into_raw()).unwrap_or(std::ptr::null_mut());
    if h == 0 || w <= 0 || hh <= 0 { return empty(); }
    let n = (w * hh) as usize;
    let mut buf = vec![0i32; n];
    if env.get_int_array_region(&px, 0, &mut buf).is_err() { return empty(); }
    let pix: &[u32] = unsafe { std::slice::from_raw_parts(buf.as_ptr() as *const u32, n) };
    let brain = unsafe { &mut *(h as *mut Brain) };
    let out = brain.update(&Frame::new(w as usize, hh as usize, pix), now as u64, keep_pct as f32 / 100.0);
    let v = encode(&out);
    match env.new_float_array(v.len() as i32) {
        Ok(arr) => { let _ = env.set_float_array_region(&arr, 0, &v); arr.into_raw() }
        Err(_) => std::ptr::null_mut(),
    }
}

/// 맵 칸 지도 넘기기 (grids.txt 내용). 돌려주는 값: 읽은 맵 수
#[no_mangle]
pub extern "system" fn Java_com_daman_brawlready_Core_nativeMaps<'l>(mut env: JNIEnv<'l>, _c: JClass, h: jlong, text: JString<'l>) -> jint {
    if h == 0 { return 0; }
    let t: String = match env.get_string(&text) { Ok(s) => s.into(), Err(_) => return 0 };
    let b = unsafe { &mut *(h as *mut Brain) };
    b.maps = mapdb::parse(&t);
    b.map = None;
    b.maps.len() as jint
}

/// 지금 맵 이름 (모르면 빈 글자)
#[no_mangle]
pub extern "system" fn Java_com_daman_brawlready_Core_nativeMapName<'l>(env: JNIEnv<'l>, _c: JClass, h: jlong) -> jstring {
    let name = if h == 0 { String::new() } else { unsafe { &*(h as *mut Brain) }.map_name().unwrap_or_default() };
    env.new_string(name).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

/// 인식 모델 결과: [종류, x0, y0, x1, y1, 확신도] 반복 (update 에 넘기는 프레임 좌표)
#[no_mangle]
pub extern "system" fn Java_com_daman_brawlready_Core_nativeDetections<'l>(env: JNIEnv<'l>, _c: JClass, h: jlong, arr: jni::objects::JFloatArray<'l>, now: jlong) {
    if h == 0 { return; }
    let n = env.get_array_length(&arr).unwrap_or(0) as usize;
    let mut v = vec![0f32; n];
    if env.get_float_array_region(&arr, 0, &mut v).is_err() { return; }
    let dets = v.chunks_exact(6).map(|c| (c[0] as u8, [c[1], c[2], c[3], c[4]], c[5])).collect();
    unsafe { &mut *(h as *mut Brain) }.set_detections(dets, now as u64);
}

/// 앱 패널이 떠 있는 곳 (update 에 넘기는 프레임 좌표). x1 <= x0 이면 없음
#[no_mangle]
pub extern "system" fn Java_com_daman_brawlready_Core_nativeSkip(_e: JNIEnv, _c: JClass, h: jlong, x0: f32, y0: f32, x1: f32, y1: f32) {
    if h == 0 { return; }
    unsafe { &mut *(h as *mut Brain) }.skip = if x1 > x0 && y1 > y0 { Some([x0, y0, x1, y1]) } else { None };
}
