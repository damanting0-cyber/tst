package com.daman.kakaorust

/** Rust 코어(libkakaocore.so) 연결 */
object Core {
    init {
        System.loadLibrary("kakaocore")
    }

    /** action: login / passcode / register / checkin / loco */
    @JvmStatic
    external fun call(action: String, params: String): String
}
