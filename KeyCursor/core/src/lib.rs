//! 키커서 두뇌 (Rust). 코틀린은 키 입력과 시간만 넘기고, 화면에 그릴 값과 실행할 동작을 숫자 배열로 받음.

pub mod anim;
pub mod engine;

use engine::Engine;
use jni::objects::{JClass, JFloatArray};
use jni::sys::{jboolean, jfloat, jfloatArray, jint, jlong, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

fn eng<'a>(h: jlong) -> Option<&'a mut Engine> {
    if h == 0 { None } else { Some(unsafe { &mut *(h as *mut Engine) }) }
}

#[no_mangle]
pub extern "system" fn Java_com_daman_keycursor_Core_nativeNew(_e: JNIEnv, _c: JClass, w: jfloat, h: jfloat) -> jlong {
    Box::into_raw(Box::new(Engine::new(w, h))) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_daman_keycursor_Core_nativeFree(_e: JNIEnv, _c: JClass, h: jlong) {
    if h != 0 { unsafe { drop(Box::from_raw(h as *mut Engine)); } }
}

#[no_mangle]
pub extern "system" fn Java_com_daman_keycursor_Core_nativeResize(_e: JNIEnv, _c: JClass, h: jlong, w: jfloat, hh: jfloat) {
    if let Some(e) = eng(h) { e.resize(w, hh); }
}

#[no_mangle]
pub extern "system" fn Java_com_daman_keycursor_Core_nativeConfig(_e: JNIEnv, _c: JClass, h: jlong, sweep_ms: jfloat, long_ms: jint) {
    if let Some(e) = eng(h) {
        e.cfg.sweep_ms = sweep_ms.clamp(500.0, 10_000.0);
        e.cfg.long_ms = (long_ms as i64).clamp(200, 1500);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_daman_keycursor_Core_nativeTiltConfig(_e: JNIEnv, _c: JClass, h: jlong, method: jint, sens: jfloat, invert: jboolean) {
    if let Some(e) = eng(h) {
        e.set_method(if method == 1 { engine::Method::Scan } else { engine::Method::Tilt });
        e.cfg.sens = sens.clamp(0.3, 3.0);
        e.cfg.scroll_invert = invert != 0;
    }
}

#[no_mangle]
pub extern "system" fn Java_com_daman_keycursor_Core_nativeTilt(_e: JNIEnv, _c: JClass, h: jlong, x: jfloat, y: jfloat, z: jfloat) {
    if let Some(e) = eng(h) { e.tilt(x, y, z); }
}

#[no_mangle]
pub extern "system" fn Java_com_daman_keycursor_Core_nativeRecenter(_e: JNIEnv, _c: JClass, h: jlong) {
    if let Some(e) = eng(h) { e.recenter(); }
}

#[no_mangle]
pub extern "system" fn Java_com_daman_keycursor_Core_nativeReset(_e: JNIEnv, _c: JClass, h: jlong) {
    if let Some(e) = eng(h) { e.reset(); }
}

#[no_mangle]
pub extern "system" fn Java_com_daman_keycursor_Core_nativeKey(_e: JNIEnv, _c: JClass, h: jlong, key: jint, down: jboolean, t: jlong) -> jboolean {
    match eng(h) {
        Some(e) => if e.key(key, down != 0, t) { JNI_TRUE } else { JNI_FALSE },
        None => JNI_FALSE,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_daman_keycursor_Core_nativeTick(env: JNIEnv, _c: JClass, h: jlong, t: jlong) -> jfloatArray {
    let v = match eng(h) {
        Some(e) => { e.tick(t); e.encode(t) }
        None => vec![],
    };
    let arr = match env.new_float_array(v.len() as i32) { Ok(a) => a, Err(_) => return std::ptr::null_mut() };
    let _ = env.set_float_array_region(&arr, 0, &v);
    arr.into_raw()
}

/// 매 화면: 두뇌를 돌리고 결과를 미리 만들어 둔 배열에 채움 (새 배열을 만들지 않아 가비지 없음). 돌려주는 값 = 채운 개수
#[no_mangle]
pub extern "system" fn Java_com_daman_keycursor_Core_nativeTickInto(env: JNIEnv, _c: JClass, h: jlong, t: jlong, buf: JFloatArray) -> jint {
    let Some(e) = eng(h) else { return 0 };
    e.tick(t);
    let mut v = e.encode(t);
    let cap = env.get_array_length(&buf).unwrap_or(0) as usize;
    if v.len() > cap {
        // 동작이 너무 많으면 넘치는 것은 버림 (실제로는 거의 없음)
        let keep = cap.saturating_sub(20) / 5;
        v.truncate(20 + keep * 5);
        v[19] = keep as f32;
    }
    if v.len() > cap { return 0; }
    let _ = env.set_float_array_region(&buf, 0, &v);
    v.len() as jint
}

/// 애니메이션 값 + 자원 사용량을 배열에 채움. hint_id = 안내 문구 번호, busy = 움직이는 중
#[no_mangle]
pub extern "system" fn Java_com_daman_keycursor_Core_nativeAnim(env: JNIEnv, _c: JClass, h: jlong, t: jlong, hint_id: jint, busy: jboolean, out: JFloatArray) {
    let Some(e) = eng(h) else { return };
    let mut o = [0f32; anim::OUT_LEN];
    let (mode, idx) = (e.mode as i32, e.menu_idx);
    e.anim.update(t, mode, idx, hint_id, busy != 0, &mut o);
    let _ = env.set_float_array_region(&out, 0, &o);
}
