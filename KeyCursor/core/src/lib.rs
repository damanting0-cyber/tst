//! 키커서 두뇌 (Rust). 코틀린은 키 입력과 시간만 넘기고, 화면에 그릴 값과 실행할 동작을 숫자 배열로 받음.

pub mod engine;

use engine::Engine;
use jni::objects::JClass;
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
