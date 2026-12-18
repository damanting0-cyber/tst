package com.backscroll

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt

/**
 * 폰 좌우 기울기로 올리기/내리기. (안드로이드 의존 없음)
 *
 * - 기울기 = 중력이 폰 가로(x)축으로 얼마나 쏠렸나 → 각도.
 *   x축만 보므로 플립을 접든 펴든(경첩이 x축과 나란해서) 같은 방향으로 잡힘.
 * - 평소 쥐는 각도(기준)는 가만히 있는 동안 천천히 따라가서 자동으로 맞춤.
 * - 기준에서 [angle]도 넘게 기울이면 한 칸 → 기울인 채 있으면 [repeatMs]마다 계속.
 * - 걷거나 흔들 때(중력 크기가 크게 출렁)는 무시.
 */
class TiltDetector(
    /** 한 칸 넘길 기울기 (도) */
    var angle: Float = 18f,
    /** 기울인 채 유지하면 반복 */
    var repeat: Boolean = true,
    /** 좌우 바꾸기 */
    var flip: Boolean = false,
) {
    enum class Event { UP, DOWN }

    private var gx = 0f; private var gy = 0f; private var gz = 0f
    private var init = false
    private var lastT = 0L
    private var base = 0f
    private var tilted = 0          // -1 왼쪽, +1 오른쪽, 0 가운데
    private var nextRepeat = 0L
    private var shakeUntil = 0L

    /** 화면 표시용: 기준에서 지금 기울어진 각도 (오른쪽 +) */
    @Volatile var current = 0f
        private set

    fun reset() { init = false; tilted = 0 }

    fun feed(ax: Float, ay: Float, az: Float, tMs: Long): Event? {
        if (!init) { gx = ax; gy = ay; gz = az; init = true; lastT = tMs; base = rawAngle(); return null }
        val dt = (tMs - lastT).coerceIn(1, 100)
        lastT = tMs
        // 중력: 짧은 저역 필터로 손떨림만 걸러냄
        val a = (dt / 80f).coerceAtMost(1f)
        gx += (ax - gx) * a; gy += (ay - gy) * a; gz += (az - gz) * a

        // 흔들림 검사: 가속도 크기가 중력(9.8)에서 많이 벗어나면 잠깐 무시
        val mag = sqrt(ax * ax + ay * ay + az * az)
        if (abs(mag - 9.81f) > 3.5f) shakeUntil = tMs + 400

        val ang = rawAngle()
        var d = ang - base
        if (flip) d = -d
        current = d

        // 가운데 근처에 있을 땐 기준을 천천히 따라감 (평소 쥐는 각도가 바뀌어도 맞춰짐)
        if (tilted == 0 && abs(d) < angle * 0.45f) {
            base += (ang - base) * (dt / 2500f).coerceAtMost(1f)
        }

        if (tMs < shakeUntil) return null

        var ev: Event? = null
        if (tilted == 0) {
            if (d > angle) { tilted = 1; ev = Event.DOWN; nextRepeat = tMs + FIRST_REPEAT_MS }
            else if (d < -angle) { tilted = -1; ev = Event.UP; nextRepeat = tMs + FIRST_REPEAT_MS }
        } else {
            // 거의 돌아오면 가운데로
            if (abs(d) < angle * 0.5f || d * tilted < 0) tilted = 0
            else if (repeat && tMs >= nextRepeat) {
                ev = if (tilted > 0) Event.DOWN else Event.UP
                nextRepeat = tMs + REPEAT_MS
            }
        }
        return ev
    }

    private fun rawAngle(): Float {
        val g = sqrt(gx * gx + gy * gy + gz * gz).coerceAtLeast(0.1f)
        // 오른쪽 모서리를 내리면(오른쪽으로 기울이면) 센서 x값이 음수가 됨 → 부호를 뒤집어 오른쪽을 +로
        return -Math.toDegrees(asin((gx / g).coerceIn(-1f, 1f).toDouble())).toFloat()
    }

    companion object {
        const val FIRST_REPEAT_MS = 700L
        const val REPEAT_MS = 550L
    }
}
