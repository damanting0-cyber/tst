package com.handmouse

import android.app.Activity
import android.os.Bundle

/**
 * 보이지 않는 화면. 잠깐 떴다 사라지면서 손 인식 서비스를 켜거나 끈다.
 * 카메라 서비스는 '앱이 화면에 보일 때'만 시작할 수 있어서,
 * 재부팅·화면 켜짐 뒤 자동 재시작과 알림의 '끄기' 버튼이 이 화면을 거친다.
 */
class StartActivity : Activity() {
    companion object {
        const val ACTION_OFF = "com.handmouse.OFF"
    }

    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == ACTION_OFF) {
            HandTrackService.stop(this)
            done = true
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        if (done) return
        done = true
        if (!HandTrackService.running) runCatching { HandTrackService.start(this) }
        finish()
        overridePendingTransition(0, 0)
    }
}
