//! 커버 브라우저 두뇌 (Rust). 코틀린 앱이 JNI 로 부름.
pub mod logic;

use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jstring};
use jni::JNIEnv;

fn get(env: &mut JNIEnv, s: &JString) -> String {
    match env.get_string(s) { Ok(v) => v.into(), Err(_) => String::new() }
}
fn put(env: &mut JNIEnv, s: &str) -> jstring {
    env.new_string(s).map(|j| j.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_daman_coverbrowser_Core_nativeResolve<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, cfg: JString<'l>, host: JString<'l>) -> jstring {
    let (c, h) = (get(&mut env, &cfg), get(&mut env, &host));
    put(&mut env, &logic::resolve(&c, &h))
}

#[no_mangle]
pub extern "system" fn Java_com_daman_coverbrowser_Core_nativeNormalize<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, input: JString<'l>, cfg: JString<'l>) -> jstring {
    let (i, c) = (get(&mut env, &input), get(&mut env, &cfg));
    put(&mut env, &logic::normalize(&i, &c))
}

#[no_mangle]
pub extern "system" fn Java_com_daman_coverbrowser_Core_nativeHost<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, url: JString<'l>) -> jstring {
    let u = get(&mut env, &url);
    put(&mut env, &logic::host_of(&u))
}

#[no_mangle]
pub extern "system" fn Java_com_daman_coverbrowser_Core_nativeUserAgent<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, ua: JString<'l>, eff: JString<'l>) -> jstring {
    let (u, e) = (get(&mut env, &ua), get(&mut env, &eff));
    put(&mut env, &logic::user_agent(&u, &e))
}

#[no_mangle]
pub extern "system" fn Java_com_daman_coverbrowser_Core_nativePageScript<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, eff: JString<'l>) -> jstring {
    let e = get(&mut env, &eff);
    put(&mut env, &logic::page_script(&e))
}

#[no_mangle]
pub extern "system" fn Java_com_daman_coverbrowser_Core_nativeUserScript<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, eff: JString<'l>) -> jstring {
    let e = get(&mut env, &eff);
    put(&mut env, &logic::user_script(&e))
}

#[no_mangle]
pub extern "system" fn Java_com_daman_coverbrowser_Core_nativeSetBlock<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, text: JString<'l>) {
    let t = get(&mut env, &text);
    logic::set_custom_block(&t);
}

#[no_mangle]
pub extern "system" fn Java_com_daman_coverbrowser_Core_nativeIsBlocked<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, host: JString<'l>) -> jboolean {
    let h = get(&mut env, &host);
    logic::is_blocked(&h) as jboolean
}
