package com.backscroll

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign

/**
 * 가속도 센서 값으로 '폰 뒷면 두드림'을 찾는다. (안드로이드 의존 없음)
 *
 * - 중력은 천천히 따라가는 저역 필터로 빼고, 남은 순간 충격만 본다.
 * - 화면에 수직(z축)으로 짧고 강한 튐 = 두드림 한 번. 옆으로 흔들린 것(x·y)이 더 크면 무시.
 * - 직전 0.3초 동안 폰이 계속 흔들리고 있었으면(걷기·주머니) 무시.
 * - 뒷면을 치면 폰이 사용자 쪽으로, 화면을 누르면 반대쪽으로 튄다 → 방향(+/-)으로 화면 터치와 구분.
 * - 0.09~0.45초 안에 두 번 → 두 번 두드림.
 */
class TapDetector(
    /** 두드림으로 볼 최소 충격 (m/s²). 작을수록 예민 */
    var threshold: Float = 2.5f,
    /** +1/-1: 이 방향 충격만 두드림으로 인정, 0: 방향 무시 */
    var direction: Int = 0,
) {
    /** TAP: 두드림 한 번마다 바로, DOUBLE: 두 번째 두드림 때 (TAP과 함께), SINGLE: 두 번째가 안 왔을 때 */
    enum class Event { TAP, SINGLE, DOUBLE }

    /** 두 번 두드림을 기다리지 않고 두드림마다 TAP을 바로 낼지 */
    var instantTaps = false

    private var gx = 0f
    private var gy = 0f
    private var gz = 0f
    private var init = false
    private var lastT = 0L

    // 최근 흔들림 정도 (두드림 직전 기준)
    private var calm = 0f

    private var inSpike = false
    private var spikeT = 0L
    private var spikePeak = 0f
    private var lastTapT = 0L
    private var pending = false

    /** 화면 표시용: 지금 z축 충격 (부호 포함) */
    @Volatile var level = 0f
        private set

    /** 마지막 두드림 방향 (+1/-1) — 방향 학습용 */
    var lastSign = 0
        private set

    /**
     * @return 두드림이 확정되면 이벤트 (두 번이면 DOUBLE). 한 번 두드림은 두 번째를 기다린 뒤에야 SINGLE로 나옴.
     */
    fun feed(ax: Float, ay: Float, az: Float, tMs: Long): Event? {
        if (!init) { gx = ax; gy = ay; gz = az; init = true; lastT = tMs; return null }
        val dt = (tMs - lastT).coerceIn(1, 50)
        lastT = tMs
        // 중력: 약 0.25초 시간상수로 천천히 따라감
        val a = (dt / 250f).coerceAtMost(1f)
        gx += (ax - gx) * a; gy += (ay - gy) * a; gz += (az - gz) * a
        val hx = ax - gx; val hy = ay - gy; val hz = az - gz
        level = hz

        var ev: Event? = null

        // 두 번째 두드림이 안 오면 한 번으로 확정
        if (pending && tMs - lastTapT > MAX_GAP_MS) {
            pending = false
            ev = Event.SINGLE
        }

        val side = max(abs(hx), abs(hy))
        val z = abs(hz)
        if (!inSpike) {
            val dirOk = direction == 0 || sign(hz).toInt() == direction
            if (z > threshold && z > side * 1.3f && dirOk && calm < threshold * 0.35f) {
                inSpike = true
                spikeT = tMs
                spikePeak = z
                lastSign = sign(hz).toInt()
            } else {
                // 평소 흔들림 (두드림 아닐 때만 갱신)
                val e = max(z, side)
                calm += (e - calm) * (dt / 300f).coerceAtMost(1f)
            }
        } else {
            spikePeak = max(spikePeak, z)
            // 튐이 가라앉거나 너무 길면(두드림이 아니라 흔든 것) 끝
            if (z < threshold * 0.5f || tMs - spikeT > 60) {
                val dur = tMs - spikeT
                inSpike = false
                if (dur <= 60 && instantTaps) {
                    ev = Event.TAP
                    lastTapT = tMs
                } else if (dur <= 60) {
                    val gap = tMs - lastTapT
                    if (pending && gap in MIN_GAP_MS..MAX_GAP_MS) {
                        pending = false
                        ev = Event.DOUBLE
                    } else {
                        pending = true
                    }
                    lastTapT = tMs
                }
                // 튐 뒤 잔진동이 '흔들림'으로 잡히지 않게 잠깐 무시
                calm = 0f
                holdUntil = tMs + 70
            }
        }
        if (tMs < holdUntil) calm = 0f
        return ev
    }

    private var holdUntil = 0L

    fun reset() {
        init = false; inSpike = false; pending = false; calm = 0f
    }

    companion object {
        const val MIN_GAP_MS = 90L
        const val MAX_GAP_MS = 450L
    }
}
