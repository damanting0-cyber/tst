package com.handmouse

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 한 손 검지 '까딱'으로 클릭하는 두뇌. (안드로이드 의존 없음)
 *
 * - 커서 = 검지 끝
 * - 검지를 폈다가 빠르게 구부렸다 펴면 → 클릭
 *   클릭 위치는 '구부리기 직전' 검지 끝 자리 (구부리는 동안 끝이 내려가도 엉뚱한 곳이 눌리지 않게)
 * - 구부린 채로 크게 움직였다 펴면 → 스와이프(스크롤)
 * - 구부린 채 오래 가만히 있으면 → 아무것도 안 함 (원치 않는 홀드 없음)
 * - 구부림 정도 = 검지 뿌리(5)→가운데 마디(6) 방향과 가운데 마디(6)→끝(8) 방향 사이 각도
 */
class GestureEngine(
    var screenW: Int,
    var screenH: Int,
    /** 손 학습 결과 (없으면 기본 범위 대응·기본 각도 사용) */
    private val model: HandModel? = null,
) {
    private val bendOn = model?.bendOn ?: BEND_ON_DEG
    private val bendOff = model?.bendOff ?: BEND_OFF_DEG

    /**
     * xs, ys: 이미지 위 좌표(0~1).
     * w: MediaPipe '월드 좌표'(손 중심 기준 실제 3D, 미터) x,y,z 번갈아 63개.
     *    손가락이 카메라를 향해도 진짜 꺾인 각도를 잴 수 있어 까딱 판정이 훨씬 정확해짐.
     */
    class Hand(val xs: FloatArray, val ys: FloatArray, val w: FloatArray? = null)

    sealed class Action {
        data class Tap(val x: Float, val y: Float) : Action()
        data class Swipe(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val durationMs: Long) : Action()
    }

    data class Output(
        val cursorX: Float,
        val cursorY: Float,
        val visible: Boolean,
        /** 검지가 구부러진 상태(누름) */
        val pressed: Boolean,
        /** 구부림 정도 0(쭉 폄)~1(클릭될 만큼 구부림) — 화면 링 표시용 */
        val bend: Float,
        val action: Action?,
    )

    companion object {
        const val TIP = 8
        const val BEND_ON_DEG = 62f    // 이 각도 넘게 구부리면 '누름'
        const val BEND_OFF_DEG = 38f   // 이 아래로 펴면 '뗌'
        const val STRAIGHT_DEG = 25f   // 링 표시 시작 각도
        const val ON_FRAMES = 2
        const val OFF_FRAMES = 2
        const val TAP_MAX_MS = 650L    // 이보다 오래 구부리고 있으면 클릭 아님
        const val SWIPE_MIN_PX = 170f
        const val LOOKBACK_MS = 140L   // 클릭 위치 = 이만큼 전 커서 자리

        const val REGION_X0 = 0.15f
        const val REGION_X1 = 0.85f
        const val REGION_Y0 = 0.10f
        const val REGION_Y1 = 0.70f
    }

    private val fx = OneEuro(minCutoff = 0.9f, beta = 0.004f)
    private val fy = OneEuro(minCutoff = 0.9f, beta = 0.004f)

    private var cx = 0f
    private var cy = 0f
    private var pressed = false
    private var onCount = 0
    private var offCount = 0
    private var downX = 0f
    private var downY = 0f
    private var downT = 0L
    private var maxMove = 0f
    private var lastSeen = 0L

    // 최근 커서 위치 기록 (클릭 위치를 '구부리기 직전'으로 되돌리기 위해)
    private val histT = LongArray(32)
    private val histX = FloatArray(32)
    private val histY = FloatArray(32)
    private var histN = 0
    private var histI = 0

    fun update(hands: List<Hand>, aspect: Float, tMs: Long): Output {
        if (hands.isEmpty()) {
            if (tMs - lastSeen > 300) {
                pressed = false; onCount = 0; offCount = 0
                fx.reset(); fy.reset(); histN = 0
            }
            return Output(cx, cy, false, pressed, 0f, null)
        }
        lastSeen = tMs
        val h = hands[0]

        lastSize = HandModel.handSize(h, aspect)
        val (rx, ry) = toScreen(h.xs[TIP], h.ys[TIP])
        val px = rx.coerceIn(0f, screenW - 1f)
        val py = ry.coerceIn(0f, screenH - 1f)
        val deg = bendDeg(h, aspect)

        var action: Action? = null

        if (!pressed) {
            // 구부리기 시작하면 커서를 멈춰서 끝이 내려가는 걸 따라가지 않음
            if (deg < bendOff) {
                cx = fx.filter(px, tMs)
                cy = fy.filter(py, tMs)
                push(tMs, cx, cy)
            }
            onCount = if (deg > bendOn) onCount + 1 else 0
            if (onCount >= ON_FRAMES) {
                pressed = true
                offCount = 0
                val (bx, by) = lookback(tMs - LOOKBACK_MS)
                downX = bx; downY = by; downT = tMs
                cx = bx; cy = by
                maxMove = 0f
                fx.reset(); fy.reset()
            }
        } else {
            // 구부린 채로 움직이면 스와이프: 구부린 손가락 끝을 따라감
            val nx = fx.filter(px, tMs)
            val ny = fy.filter(py, tMs)
            if (!startedDrag) { dragOffX = downX - nx; dragOffY = downY - ny; startedDrag = true }
            cx = nx + dragOffX
            cy = ny + dragOffY
            maxMove = max(maxMove, hypot(cx - downX, cy - downY))
            offCount = if (deg < bendOff) offCount + 1 else 0
            if (offCount >= OFF_FRAMES) {
                pressed = false
                startedDrag = false
                onCount = 0
                val held = tMs - downT
                action = when {
                    maxMove >= SWIPE_MIN_PX -> Action.Swipe(downX, downY, cx, cy, held.coerceIn(150L, 600L))
                    held <= TAP_MAX_MS -> Action.Tap(downX, downY)
                    else -> null
                }
                fx.reset(); fy.reset(); histN = 0
            }
        }

        val showX = if (pressed && maxMove < SWIPE_MIN_PX) downX else cx
        val showY = if (pressed && maxMove < SWIPE_MIN_PX) downY else cy
        val bend = ((deg - bendOff * 0.6f) / (bendOn - bendOff * 0.6f)).coerceIn(0f, 1f)
        return Output(showX, showY, true, pressed, if (pressed) 1f else bend, action)
    }

    private var startedDrag = false
    private var dragOffX = 0f
    private var dragOffY = 0f

    /** 검지 가운데 마디에서 꺾인 각도(도). 쭉 펴면 0에 가까움 */
    private fun bendDeg(h: Hand, aspect: Float): Float {
        h.w?.let { w ->
            // 3D: 뿌리(5)→가운데 마디(6), 가운데 마디(6)→끝(8)
            val ax = w[18] - w[15]; val ay = w[19] - w[16]; val az = w[20] - w[17]
            val bx = w[24] - w[18]; val by = w[25] - w[19]; val bz = w[26] - w[20]
            val la = sqrt(ax * ax + ay * ay + az * az); val lb = sqrt(bx * bx + by * by + bz * bz)
            if (la > 1e-6f && lb > 1e-6f) {
                val c = ((ax * bx + ay * by + az * bz) / (la * lb)).coerceIn(-1f, 1f)
                return (acos(c) * 180.0 / PI).toFloat()
            }
        }
        val ax = (h.xs[6] - h.xs[5]) * aspect; val ay = h.ys[6] - h.ys[5]
        val bx = (h.xs[8] - h.xs[6]) * aspect; val by = h.ys[8] - h.ys[6]
        val la = hypot(ax, ay); val lb = hypot(bx, by)
        if (la < 1e-5f || lb < 1e-5f) return 0f
        val cos = ((ax * bx + ay * by) / (la * lb)).coerceIn(-1f, 1f)
        return (acos(cos) * 180.0 / PI).toFloat()
    }

    private fun push(t: Long, x: Float, y: Float) {
        histT[histI] = t; histX[histI] = x; histY[histI] = y
        histI = (histI + 1) % histT.size
        histN = min(histN + 1, histT.size)
    }

    private fun lookback(t: Long): Pair<Float, Float> {
        if (histN == 0) return cx to cy
        // 가장 최근부터 거슬러 올라가 t 이전 기록을 찾음
        var best = (histI - 1 + histT.size) % histT.size
        for (k in 1..histN) {
            val i = (histI - k + histT.size) % histT.size
            best = i
            if (histT[i] <= t) break
        }
        return histX[best] to histY[best]
    }

    private var lastSize = 0.2f

    /** 카메라 좌표(0~1) → 화면 좌표. 학습했으면 학습 모델로, 아니면 고정 범위로. 화면 밖으로 넘쳐도 자르지 않음 */
    fun toScreen(x: Float, y: Float): Pair<Float, Float> =
        model?.predict(x, y, lastSize, screenW, screenH)
            ?: (((x - REGION_X0) / (REGION_X1 - REGION_X0) * screenW) to ((y - REGION_Y0) / (REGION_Y1 - REGION_Y0) * screenH))

    /** 각도(도) — 학습 화면에서도 씀 */
    fun angle(h: Hand, aspect: Float) = bendDeg(h, aspect)

    private fun map(v: Float, lo: Float, hi: Float): Float =
        min(1f, max(0f, (v - lo) / (hi - lo)))

    /** One Euro 필터: 느린 움직임의 떨림은 지우고 빠른 움직임은 지연 없이 따라감 */
    class OneEuro(private val minCutoff: Float, private val beta: Float, private val dCutoff: Float = 1f) {
        private var x = Float.NaN
        private var dx = 0f
        private var lastT = 0L

        fun reset() { x = Float.NaN; dx = 0f }

        fun filter(v: Float, tMs: Long): Float {
            if (x.isNaN()) { x = v; lastT = tMs; return v }
            val dt = max((tMs - lastT) / 1000f, 1e-3f)
            lastT = tMs
            val rawD = (v - x) / dt
            dx += alpha(dCutoff, dt) * (rawD - dx)
            val cutoff = minCutoff + beta * abs(dx)
            x += alpha(cutoff, dt) * (v - x)
            return x
        }

        private fun alpha(cutoff: Float, dt: Float): Float {
            val tau = 1f / (2f * PI.toFloat() * cutoff)
            return 1f / (1f + tau / dt)
        }
    }
}
