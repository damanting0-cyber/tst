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
    fun distance(c: Context) = p(c).getFloat("distance2", 0.35f)
    fun setDistance(c: Context, v: Float) = p(c).edit().putFloat("distance2", v).apply()

    /** 두드림 감지 기준 (m/s²), 작을수록 예민 */
    fun threshold(c: Context) = p(c).getFloat("threshold", 2.5f)
    fun setThreshold(c: Context, v: Float) = p(c).edit().putFloat("threshold", v).apply()

    /**
     * 두드림 방향 (+1/-1, 0=무시) — 뒷면/화면 터치 구분.
     * 플립은 접었을 때와 폈을 때 센서가 달린 쪽이 뒤집혀서 방향이 반대가 될 수 있음 → 자세별로 따로 저장.
     */
    fun direction(c: Context, open: Boolean = isOpen(c)) = p(c).getInt(if (open) "dir_open" else "dir_folded", 0)
    fun setDirection(c: Context, v: Int, open: Boolean = isOpen(c)) =
        p(c).edit().putInt(if (open) "dir_open" else "dir_folded", v).apply()

    /** 펼친 상태인가 (켜진 화면 중 큰 안쪽 화면이 있나) */
    fun isOpen(c: Context): Boolean {
        val dm = c.getSystemService(android.hardware.display.DisplayManager::class.java)
        val ds = runCatching { dm.displays }.getOrNull() ?: return true
        if (ds.isEmpty()) return true
        return ds.any { d ->
            val m = d.mode
            d.state == android.view.Display.STATE_ON && maxOf(m.physicalWidth, m.physicalHeight) >= 1600
        }
    }

    /** X에서만 작동 (false면 모든 앱) */
    fun onlyX(c: Context) = p(c).getBoolean("onlyX", true)
    fun setOnlyX(c: Context, v: Boolean) = p(c).edit().putBoolean("onlyX", v).apply()

    /** 두드림이 잡힐 때마다 짧은 진동 */
    fun vibrate(c: Context) = p(c).getBoolean("vibrate", true)
    fun setVibrate(c: Context, v: Boolean) = p(c).edit().putBoolean("vibrate", v).apply()

    /** 조작 방식: true=기울이기, false=뒷면 두드림 */
    fun tiltMode(c: Context) = p(c).getBoolean("tiltMode", true)
    fun setTiltMode(c: Context, v: Boolean) = p(c).edit().putBoolean("tiltMode", v).apply()

    /** 한 칸 넘길 기울기 (도) */
    fun tiltAngle(c: Context) = p(c).getFloat("tiltAngle", 18f)
    fun setTiltAngle(c: Context, v: Float) = p(c).edit().putFloat("tiltAngle", v).apply()

    /** 기울인 채 있으면 계속 넘김 */
    fun tiltRepeat(c: Context) = p(c).getBoolean("tiltRepeat", true)
    fun setTiltRepeat(c: Context, v: Boolean) = p(c).edit().putBoolean("tiltRepeat", v).apply()

    /** 좌우 바꾸기 (오른쪽=올리기) */
    fun tiltFlip(c: Context) = p(c).getBoolean("tiltFlip", false)
    fun setTiltFlip(c: Context, v: Boolean) = p(c).edit().putBoolean("tiltFlip", v).apply()

    fun applyTilt(c: Context, t: TiltDetector) {
        t.angle = tiltAngle(c); t.repeat = tiltRepeat(c); t.flip = tiltFlip(c)
    }
}
