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
    const val THEME = "theme"

    fun get(c: Context): SharedPreferences = c.getSharedPreferences(NAME, Context.MODE_PRIVATE)
    fun enabled(p: SharedPreferences) = p.getBoolean(ENABLED, true)
    fun sweep(p: SharedPreferences) = p.getInt(SWEEP, 2600)
    fun long(p: SharedPreferences) = p.getInt(LONG, 450)
    fun haptic(p: SharedPreferences) = p.getBoolean(HAPTIC, true)
    fun hints(p: SharedPreferences) = p.getBoolean(HINTS, true)
    fun theme(p: SharedPreferences) = p.getInt(THEME, 0).coerceIn(0, Theme.ALL.size - 1)
}

/** 테두리 그라데이션 색 */
class Theme(val name: String, val a: Int, val b: Int) {
    companion object {
        val ALL = listOf(
            Theme("오로라", 0xFF8B6BFF.toInt(), 0xFF22D3FF.toInt()),
            Theme("민트", 0xFF00E0A4.toInt(), 0xFF1E9BFF.toInt()),
            Theme("선셋", 0xFFFF7A45.toInt(), 0xFFFF3D9A.toInt()),
            Theme("모노", 0xFFFFFFFF.toInt(), 0xFF8A93A0.toInt()),
        )
        /** 메뉴가 열렸을 때 색 */
        val MENU = Theme("메뉴", 0xFFFFB547.toInt(), 0xFFFF5E7E.toInt())
        val PAUSED = Theme("정지", 0xFF6B7280.toInt(), 0xFF374151.toInt())
    }
}
