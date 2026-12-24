//! 자바와의 접점. 전부 메인 스레드에서만 불린다.
use crate::app::{App, Cmd, Screen};
use crate::sensors::Hub;
use crate::settings::{Key, Settings};
use crate::ui::{Kind, Msg, Ui, Update};
use jni::objects::{GlobalRef, JByteArray, JClass, JStaticMethodID, JString};
use jni::signature::{Primitive, ReturnType};
use jni::sys::{jboolean, jbyteArray, jfloat, jint, jvalue};
use jni::{JNIEnv, JavaVM};
use std::cell::RefCell;

pub struct Core {
    pub app: App,
    pub hub: Hub,
}
struct Java {
    vm: JavaVM,
    class: GlobalRef,
    cmd: JStaticMethodID,
}

thread_local! {
    static CORE: RefCell<Option<Core>> = const { RefCell::new(None) };
    static JAVA: RefCell<Option<Java>> = const { RefCell::new(None) };
}

/// uptimeMillis·센서 시각과 같은 부팅 이후 시계
pub fn now() -> f64 {
    #[repr(C)]
    struct Ts(i64, i64);
    extern "C" {
        fn clock_gettime(id: i32, t: *mut Ts) -> i32;
    }
    let mut t = Ts(0, 0);
    unsafe { clock_gettime(7, &mut t) }; // CLOCK_BOOTTIME
    t.0 as f64 * 1e3 + t.1 as f64 / 1e6
}

/// 상태를 바꾸고, 빌림을 푼 다음에 자바로 명령을 보낸다(자바가 바로 다시 들어와도 안전).
pub fn with<R: Default>(f: impl FnOnce(&mut Core) -> R) -> R {
    let (r, cmds) = CORE.with(|c| {
        let mut c = c.borrow_mut();
        let Some(core) = c.as_mut() else { return (R::default(), vec![]) };
        let r = f(core);
        let want = core.app.sensors();
        core.hub.apply(want);
        (r, std::mem::take(&mut core.app.cmds))
    });
    if !cmds.is_empty() {
        JAVA.with(|j| {
            let j = j.borrow();
            let Some(j) = j.as_ref() else { return };
            let Ok(mut env) = j.vm.get_env() else { return };
            for c in cmds {
                send(&mut env, j, c);
            }
        });
    }
    r
}

fn send(env: &mut JNIEnv, j: &Java, c: Cmd) {
    let z = (0.0, 0.0);
    let (op, i, a, b, ms) = match c {
        Cmd::Frame => (0, 0, z, z, 0.0),
        Cmd::Timer(ms) => (1, 0, z, z, ms),
        Cmd::Window(id, x, y, w, h) => (2, id as i32, (x as f32, y as f32), (w as f32, h as f32), 0.0),
        Cmd::Close(id) => (3, id as i32, z, z, 0.0),
        Cmd::Redraw(id) => (4, id as i32, z, z, 0.0),
        Cmd::Touch(s) => (5, s.continues as i32 | (s.will_continue as i32) << 1, s.from, s.to, s.ms),
        Cmd::Stroke(at, ms, from, to) => (6, at, from, to, ms),
        Cmd::Commit => (7, 0, z, z, 0.0),
        Cmd::Global(g) => (8, g, z, z, 0.0),
        Cmd::Volume(d) => (9, d, z, z, 0.0),
        Cmd::KeepVolume(back) => (14, back as i32, z, z, 0.0),
        Cmd::Buzz => (10, 0, z, z, 0.0),
        Cmd::OpenApp => (11, 0, z, z, 0.0),
        Cmd::Permission => (12, 0, z, z, 0.0),
        Cmd::AppInfo => (13, 0, z, z, 0.0),
        Cmd::CheckUpdate => (15, 0, z, z, 0.0),
        Cmd::Install => (16, 0, z, z, 0.0),
    };
    let args = [
        jvalue { i: op },
        jvalue { i },
        jvalue { f: a.0 },
        jvalue { f: a.1 },
        jvalue { f: b.0 },
        jvalue { f: b.1 },
        jvalue { f: ms },
    ];
    // 서명은 init에서 확인한 (IIFFFFF)V
    let class: &JClass = j.class.as_obj().into();
    let _ = unsafe { env.call_static_method_unchecked(class, j.cmd, ReturnType::Primitive(Primitive::Void), &args) };
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_describe();
        let _ = env.exception_clear();
    }
}

fn bytes(env: &JNIEnv, v: &[u8]) -> jbyteArray {
    env.byte_array_from_slice(v).map_or(std::ptr::null_mut(), JByteArray::into_raw)
}

macro_rules! export {
    ($name:ident($($a:ident: $t:ty),*) $(-> $r:ty)? $body:block) => {
        #[no_mangle]
        pub extern "system" fn $name(_e: JNIEnv, _c: JClass, $($a: $t),*) $(-> $r)? $body
    };
}

#[no_mangle]
pub extern "system" fn Java_dev_tilt_pointer_Core_init(mut env: JNIEnv, class: JClass, dir: JString) {
    if CORE.with(|c| c.borrow().is_some()) {
        return;
    }
    let dir: String = env.get_string(&dir).map(Into::into).unwrap_or_default();
    let java = Java {
        vm: env.get_java_vm().unwrap(),
        cmd: env.get_static_method_id(&class, "cmd", "(IIFFFFF)V").unwrap(),
        class: env.new_global_ref(&class).unwrap(),
    };
    JAVA.with(|j| *j.borrow_mut() = Some(java));
    let hub = Hub::new();
    let mut set = Settings::load(Some(format!("{dir}/settings.txt").into()));
    if !hub.has_gyro() {
        set.set(Key::Mode, 0);
    }
    CORE.with(|c| *c.borrow_mut() = Some(Core { app: App::new(set), hub }));
}

export!(Java_dev_tilt_pointer_Core_connect(on: jboolean) {
    with(|c| c.app.connect(on != 0, now()))
});
export!(Java_dev_tilt_pointer_Core_screen(on: jboolean, w: jint, h: jint, d: jfloat, rot: jint, radius: jint) {
    let s = Screen { on: on != 0, w: w as f32, h: h as f32, d, rot: rot as u8, radius: radius as f32 };
    with(|c| c.app.screen(s, now()))
});
export!(Java_dev_tilt_pointer_Core_key(up: jboolean, down: jboolean, repeat: jboolean) -> jboolean {
    with(|c| c.app.key(up != 0, down != 0, repeat != 0, now())) as jboolean
});
export!(Java_dev_tilt_pointer_Core_frame() { with(|c| c.app.frame(now())) });
export!(Java_dev_tilt_pointer_Core_timer() { with(|c| c.app.timer(now())) });
export!(Java_dev_tilt_pointer_Core_gestureDone(ok: jboolean) { with(|c| c.app.gesture_done(ok != 0)) });
export!(Java_dev_tilt_pointer_Core_finger(id: jint, phase: jint, x: jfloat, y: jfloat) {
    with(|c| c.app.finger(id as u8, phase as u8, x, y, now()))
});
export!(Java_dev_tilt_pointer_Core_panel(w: jint, h: jint, d: jfloat, l: jint, t: jint, r: jint, b: jint) {
    with(|c| {
        if w == 0 {
            c.app.panel = None;
            return;
        }
        if c.app.panel.is_none() {
            c.app.check_update();
        }
        let ui = c.app.panel.get_or_insert_with(|| Ui::new(Kind::Panel, 0.0, 0.0, d));
        (ui.w, ui.h, ui.density) = (w as f32 / d, h as f32 / d, d);
        ui.inset = [l, t, r, b].map(|v| v as f32 / d);
        c.app.redraw_panel();
    })
});
export!(Java_dev_tilt_pointer_Core_change(key: jint, delta: jint) {
    // 커버 위젯 버튼: 0 켜기·끄기, 1 속도
    with(|c| {
        let m = if key == 0 {
            Msg::Set(Key::Enabled, 1 - c.app.set.get(Key::Enabled))
        } else {
            Msg::Step(Key::Speed, delta as i8)
        };
        c.app.message(m, now())
    })
});

#[no_mangle]
pub extern "system" fn Java_dev_tilt_pointer_Core_update(mut env: JNIEnv, _c: JClass, kind: jint, value: jint, text: JString) {
    let text: String = env.get_string(&text).map(Into::into).unwrap_or_default();
    // 번호는 Updater.java와 짝
    let u = match kind {
        1 => Update::Latest,
        2 => Update::Ready(text),
        3 => Update::Loading(value),
        4 => Update::Installing,
        _ => Update::Failed(text),
    };
    with(|c| {
        c.app.update = u;
        c.app.redraw_panel();
    });
}
#[no_mangle]
pub extern "system" fn Java_dev_tilt_pointer_Core_draw(env: JNIEnv, _c: JClass, id: jint) -> jbyteArray {
    // 그리기는 상태를 바꾸지 않으므로 명령을 보내지 않는다
    let v = CORE.with(|c| c.borrow_mut().as_mut().map(|c| c.app.draw(id as u8)).unwrap_or_default());
    bytes(&env, &v)
}
#[no_mangle]
pub extern "system" fn Java_dev_tilt_pointer_Core_status(env: JNIEnv, _c: JClass) -> jbyteArray {
    bytes(&env, with(|c| c.app.status()).as_bytes())
}
