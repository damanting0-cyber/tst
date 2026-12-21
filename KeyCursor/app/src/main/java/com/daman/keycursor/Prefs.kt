package com.daman.keycursor

import android.content.Context
import android.content.SharedPreferences

/** 설정값 (앱과 서비스가 같이 씀) */
object Prefs {
    const val NAME = "keycursor"
    const val ENABLED = "enabled"   // 펴면 자동 시작
    const val SWEEP = "sweep_ms"    // 선이 화면을 한 번 지나가는 시간
    const val LONG = "long_ms"      // 길게 누르기 판정
    const val HAPTIC = "haptic"
    const val HINTS = "hints"
    const val STATS = "stats"       // 위쪽에 CPU·메모리 표시
    const val THEME = "theme"
    const val METHOD = "method"     // 0 기울기, 1 스캔
    const val SENS = "sens"         // 기울기 감도 % (100 = 기본)
    const val INVERT = "invert"     // 스크롤 방향 반대

    fun get(c: Context): SharedPreferences = c.getSharedPreferences(NAME, Context.MODE_PRIVATE)
    fun enabled(p: SharedPreferences) = p.getBoolean(ENABLED, true)
    fun sweep(p: SharedPreferences) = p.getInt(SWEEP, 2600)
    fun long(p: SharedPreferences) = p.getInt(LONG, 450)
    fun haptic(p: SharedPreferences) = p.getBoolean(HAPTIC, true)
    fun hints(p: SharedPreferences) = p.getBoolean(HINTS, true)
    fun stats(p: SharedPreferences) = p.getBoolean(STATS, true)
    fun method(p: SharedPreferences) = p.getInt(METHOD, 0).coerceIn(0, 1)
    fun sens(p: SharedPreferences) = p.getInt(SENS, 100)
    fun invert(p: SharedPreferences) = p.getBoolean(INVERT, false)
    /** 두뇌에 설정 한 번에 넣기 */
    fun apply(p: SharedPreferences, c: Core, sweepScale: Float = 1f) {
        c.config(sweep(p) * sweepScale, long(p))
        c.tiltConfig(method(p), sens(p) / 100f, invert(p))
    }
    fun theme(p: SharedPreferences) = p.getInt(THEME, 0).coerceIn(0, Theme.ALL.size - 1)
}

/** 테두리 그라데이션 색 */
class Theme(val name: String, val a: Int, val b: Int) {
    companion object {
        val ALL = listOf(
            Theme("마젠타", 0xFFD10FA0.toInt(), 0xFFFF5CE1.toInt()),
            Theme("오로라", 0xFF8B6BFF.toInt(), 0xFF22D3FF.toInt()),
            Theme("민트", 0xFF00E0A4.toInt(), 0xFF1E9BFF.toInt()),
            Theme("선셋", 0xFFFF7A45.toInt(), 0xFFFF3D9A.toInt()),
            Theme("모노", 0xFFFFFFFF.toInt(), 0xFF8A93A0.toInt()),
        )
        /** 메뉴가 열렸을 때 색 */
        val MENU = Theme("메뉴", 0xFFFF8AE6.toInt(), 0xFFFFE3F8.toInt())
        val PAUSED = Theme("정지", 0xFF6B7280.toInt(), 0xFF374151.toInt())
    }
}
