//! NDK 센서를 메인 스레드 루퍼에 직접 연결한다. 자바를 거치지 않으므로 샘플마다 쓰레기가 생기지 않는다.
use crate::app::Sensors;
use std::ffi::{c_char, c_int, c_void};
use std::ptr::null_mut;

#[repr(C)]
struct Event {
    version: i32,
    sensor: i32,
    kind: i32,
    reserved0: i32,
    timestamp: i64,
    data: [f32; 16],
    flags: u32,
    reserved1: [i32; 3],
}
type P = *mut c_void;
type Callback = extern "C" fn(c_int, c_int, P) -> c_int;

#[link(name = "android")]
extern "C" {
    fn ASensorManager_getInstanceForPackage(name: *const c_char) -> P;
    fn ASensorManager_getDefaultSensor(m: P, kind: c_int) -> P;
    fn ASensorManager_getDefaultSensorEx(m: P, kind: c_int, wake: bool) -> P;
    fn ASensorManager_createEventQueue(m: P, looper: P, ident: c_int, cb: Callback, data: P) -> P;
    fn ASensorEventQueue_registerSensor(q: P, s: P, us: i32, latency: i64) -> c_int;
    fn ASensorEventQueue_setEventRate(q: P, s: P, us: i32) -> c_int;
    fn ASensorEventQueue_disableSensor(q: P, s: P) -> c_int;
    fn ASensorEventQueue_getEvents(q: P, e: *mut Event, n: usize) -> isize;
    fn ALooper_forThread() -> P;
}

const ACCEL: c_int = 1;
const GYRO: c_int = 4;
const GRAVITY: c_int = 9;
const HINGE: c_int = 36;

pub struct Hub {
    /// 톡은 연결을 따로 쓴다. 한 연결에서 중력 센서의 주기를 바꾸면 안드로이드가
    /// 같은 연결의 가속도 센서 주기까지 바꿔 버린다.
    queues: [P; 2],
    gravity: P,
    accel_only: bool,
    accel: P,
    gyro: P,
    hinge: P,
    now: Sensors,
}

impl Hub {
    pub fn new() -> Self {
        unsafe {
            let m = ASensorManager_getInstanceForPackage(c"dev.tilt.pointer".as_ptr());
            let mut gravity = ASensorManager_getDefaultSensor(m, GRAVITY);
            let accel_only = gravity.is_null();
            if accel_only {
                gravity = ASensorManager_getDefaultSensor(m, ACCEL);
            }
            let mut hinge = ASensorManager_getDefaultSensorEx(m, HINGE, true);
            if hinge.is_null() {
                hinge = ASensorManager_getDefaultSensorEx(m, HINGE, false);
            }
            Hub {
                queues: [(); 2].map(|_| ASensorManager_createEventQueue(m, ALooper_forThread(), 0, on_events, null_mut())),
                gravity,
                accel_only,
                accel: ASensorManager_getDefaultSensor(m, ACCEL),
                gyro: ASensorManager_getDefaultSensor(m, GYRO),
                hinge,
                now: Sensors::default(),
            }
        }
    }
    pub fn has_gyro(&self) -> bool {
        !self.gyro.is_null()
    }
    /// 필요한 센서만 켜고 나머지는 끈다. 바뀐 것만 건드린다.
    pub fn apply(&mut self, want: Sensors) {
        if want == self.now {
            return;
        }
        // 중력 센서가 없으면 가속도 센서 하나를 기울기와 톡이 같이 쓴다
        let split = |w: Sensors| match (self.accel_only, w.gravity_us, w.knock_us) {
            (false, g, k) => (g, k),
            (_, g, 0) | (_, 0, g) => (0, g),
            (_, g, k) => (0, g.min(k)),
        };
        let (old, new) = (split(self.now), split(want));
        let hz = |on: bool| if on { 100_000 } else { 0 };
        let [main, knock] = self.queues;
        for (q, s, old, new) in [
            (main, self.gravity, old.0, new.0),
            (knock, self.accel, old.1, new.1),
            (main, self.gyro, self.now.gyro_us, want.gyro_us),
            (main, self.hinge, hz(self.now.hinge), hz(want.hinge)),
        ] {
            if s.is_null() || old == new {
                continue;
            }
            unsafe {
                match (old, new) {
                    (_, 0) => ASensorEventQueue_disableSensor(q, s),
                    (0, _) => ASensorEventQueue_registerSensor(q, s, new, 0),
                    _ => ASensorEventQueue_setEventRate(q, s, new),
                };
            }
        }
        self.now = want;
    }
}

extern "C" fn on_events(_: c_int, _: c_int, _: P) -> c_int {
    crate::android::with(|core| {
        for q in core.hub.queues {
            let mut buf: [Event; 8] = unsafe { std::mem::zeroed() };
            loop {
                let n = unsafe { ASensorEventQueue_getEvents(q, buf.as_mut_ptr(), buf.len()) };
                if n <= 0 {
                    break;
                }
                for e in &buf[..n as usize] {
                    let v = [e.data[0], e.data[1], e.data[2]];
                    let now = e.timestamp as f64 / 1e6;
                    match e.kind {
                        GRAVITY => core.app.on_gravity(v, false, now),
                        ACCEL => {
                            if core.hub.now.knock_us > 0 {
                                core.app.on_accel(v, now);
                            }
                            if core.hub.accel_only && core.hub.now.gravity_us > 0 {
                                core.app.on_gravity(v, true, now);
                            }
                        }
                        GYRO => core.app.on_gyro(v, now),
                        HINGE => core.app.hinge(v[0], crate::android::now()),
                        _ => {}
                    }
                }
            }
        }
    });
    1
}
