package com.backscroll

import android.content.Context

/** 설정 저장 */
object Prefs {
    const val X_PACKAGE = "com.twitter.android"

    private fun p(c: Context) = c.getSharedPreferences("backscroll", Context.MODE_PRIVATE)

    /** 자동 스크롤 간격 (초) */
    fun interval(c: Context) = p(c).getFloat("interval", 4f)
    fun setInterval(c: Context, v: Float) = p(c).edit().putFloat("interval", v).apply()

    /** 한 번에 넘길 길이 (화면 높이 비율) */
    fun distance(c: Context) = p(c).getFloat("distance", 0.6f)
    fun setDistance(c: Context, v: Float) = p(c).edit().putFloat("distance", v).apply()

    /** 두드림 감지 기준 (m/s²), 작을수록 예민 */
    fun threshold(c: Context) = p(c).getFloat("threshold", 2.5f)
    fun setThreshold(c: Context, v: Float) = p(c).edit().putFloat("threshold", v).apply()

    /** 두드림 방향 (+1/-1, 0=무시) — 뒷면/화면 터치 구분 */
    fun direction(c: Context) = p(c).getInt("direction", 0)
    fun setDirection(c: Context, v: Int) = p(c).edit().putInt("direction", v).apply()

    /** X에서만 작동 (false면 모든 앱) */
    fun onlyX(c: Context) = p(c).getBoolean("onlyX", true)
    fun setOnlyX(c: Context, v: Boolean) = p(c).edit().putBoolean("onlyX", v).apply()

    /** 켜고 끌 때 진동 */
    fun vibrate(c: Context) = p(c).getBoolean("vibrate", true)
    fun setVibrate(c: Context, v: Boolean) = p(c).edit().putBoolean("vibrate", v).apply()
}
