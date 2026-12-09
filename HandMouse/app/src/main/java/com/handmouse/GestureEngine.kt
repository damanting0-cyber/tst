package com.handmouse

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 엄지·검지 '집게'로 실제 터치를 만드는 두뇌. (안드로이드 의존 없음)
 *
 * - 커서 = 엄지 끝(4)과 검지 끝(8)의 가운데 → 집게를 오므려도 커서가 거의 안 움직임
 * - 두 손가락 끝이 닿는 순간 → 화면 누름(Down)
 * - 붙인 채로 있으면 → 계속 누르고 있음 (그대로 두면 길게 누르기, 움직이면 끌기/스크롤)
 * - 떼면 → 손 뗌(Up). 짧게 맞댔다 떼면 그냥 클릭
 * - 닿을 때 손이 살짝 흔들려도 끌기가 되지 않게, 일정 거리 이상 움직이기 전까진 누른 자리에 고정
 *
 * 거리 판정은 MediaPipe 3D 월드 좌표(미터)를 써서 손 방향·카메라 거리와 상관없이 일정하게 잼.
 */
class GestureEngine(
    var screenW: Int,
    var screenH: Int,
    /** 손 학습 결과 (없으면 기본 범위 대응·기본 거리 사용) */
    private val model: HandModel? = null,
) {
    /**
     * xs, ys: 이미지 위 좌표(0~1).
     * w: MediaPipe '월드 좌표'(손 중심 기준 실제 3D, 미터) x,y,z 번갈아 63개.
     */
    class Hand(val xs: FloatArray, val ys: FloatArray, val w: FloatArray? = null)

    sealed class Action {
        data class Down(val x: Float, val y: Float) : Action()
        data class Move(val x: Float, val y: Float) : Action()
        data class Up(val x: Float, val y: Float) : Action()
    }

    data class Output(
        val cursorX: Float,
        val cursorY: Float,
        val visible: Boolean,
        /** 지금 누르고 있음 */
        val pressed: Boolean,
        /** 집게가 닫히는 정도 0(벌림)~1(닿음) — 화면 링 표시용 */
        val bend: Float,
        val actions: List<Action>,
    )

    companion object {
        const val THUMB = 4
        const val INDEX = 8

        // 3D 거리 기준 (미터)
        const val PINCH_ON_M = 0.028f
        const val PINCH_OFF_M = 0.042f
        // 3D 좌표가 없을 때: 거리 ÷ 손 크기
        const val PINCH_ON_R = 0.22f
        const val PINCH_OFF_R = 0.33f

        const val OFF_FRAMES = 2        // 연속 이만큼 떨어져야 뗌 (순간 튐 방지)
        const val SLOP_PX = 42f         // 누른 뒤 이만큼 움직이기 전엔 누른 자리 고정
        const val LOST_MS = 250L        // 누른 채 손이 이만큼 안 보이면 뗌
        const val LOOKBACK_MS = 70L

        const val REGION_X0 = 0.15f
        const val REGION_X1 = 0.85f
        const val REGION_Y0 = 0.10f
        const val REGION_Y1 = 0.70f
    }

    private val onM = model?.bendOn ?: PINCH_ON_M
    private val offM = model?.bendOff ?: PINCH_OFF_M

    private val fx = OneEuro(minCutoff = 0.9f, beta = 0.004f)
    private val fy = OneEuro(minCutoff = 0.9f, beta = 0.004f)

    private var cx = 0f
    private var cy = 0f
    private var pressed = false
    private var dragging = false
    private var offCount = 0
    private var downX = 0f
    private var downY = 0f
    private var lastSeen = 0L
    private var lastSize = 0.2f

    private val histT = LongArray(32)
    private val histX = FloatArray(32)
    private val histY = FloatArray(32)
    private var histN = 0
    private var histI = 0

    fun update(hands: List<Hand>, aspect: Float, tMs: Long): Output {
        val acts = ArrayList<Action>(2)
        if (hands.isEmpty()) {
            if (tMs - lastSeen > LOST_MS) {
                if (pressed) { acts += Action.Up(touchX(), touchY()); pressed = false; dragging = false }
                fx.reset(); fy.reset(); histN = 0
            }
            return Output(cx, cy, false, pressed, 0f, acts)
        }
        lastSeen = tMs
        val h = hands[0]
        lastSize = HandModel.handSize(h, aspect)

        // 커서: 엄지 끝과 검지 끝의 가운데
        val mx = (h.xs[THUMB] + h.xs[INDEX]) / 2f
        val my = (h.ys[THUMB] + h.ys[INDEX]) / 2f
        val (rx, ry) = toScreen(mx, my)
        cx = fx.filter(rx.coerceIn(0f, screenW - 1f), tMs)
        cy = fy.filter(ry.coerceIn(0f, screenH - 1f), tMs)
        push(tMs, cx, cy)

        // 집게 거리 → 닫힘 정도
        val (d, on, off) = pinch(h, aspect)
        val closeness = ((off * 1.8f - d) / (off * 1.8f - on)).coerceIn(0f, 1f)

        if (!pressed) {
            if (d < on) {
                // 닿는 순간 바로 누름 (손가락이 오므려지며 생긴 흔들림 전 위치로)
                pressed = true
                dragging = false
                offCount = 0
                val (bx, by) = lookback(tMs - LOOKBACK_MS)
                downX = bx; downY = by
                acts += Action.Down(downX, downY)
            }
        } else {
            if (!dragging && hypot(cx - downX, cy - downY) > SLOP_PX) dragging = true
            offCount = if (d > off) offCount + 1 else 0
            if (offCount >= OFF_FRAMES) {
                acts += Action.Up(touchX(), touchY())
                pressed = false
                dragging = false
            } else if (dragging) {
                acts += Action.Move(cx, cy)
            }
        }

        return Output(touchX(), touchY(), true, pressed, if (pressed) 1f else closeness, acts)
    }

    private fun touchX() = if (pressed && !dragging) downX else cx
    private fun touchY() = if (pressed && !dragging) downY else cy

    /** (현재 거리, 누름 기준, 뗌 기준) */
    private fun pinch(h: Hand, aspect: Float): Triple<Float, Float, Float> {
        h.w?.let { w ->
            val dx = w[THUMB * 3] - w[INDEX * 3]
            val dy = w[THUMB * 3 + 1] - w[INDEX * 3 + 1]
            val dz = w[THUMB * 3 + 2] - w[INDEX * 3 + 2]
            return Triple(sqrt(dx * dx + dy * dy + dz * dz), onM, offM)
        }
        val d = hypot((h.xs[THUMB] - h.xs[INDEX]) * aspect, h.ys[THUMB] - h.ys[INDEX]) / max(lastSize, 1e-4f)
        return Triple(d, PINCH_ON_R, PINCH_OFF_R)
    }

    /** 학습 화면용: 집게 거리(미터, 3D 없으면 비율) */
    fun pinchDistance(h: Hand, aspect: Float): Float {
        lastSize = HandModel.handSize(h, aspect)
        return pinch(h, aspect).first
    }

    private fun push(t: Long, x: Float, y: Float) {
        histT[histI] = t; histX[histI] = x; histY[histI] = y
        histI = (histI + 1) % histT.size
        histN = min(histN + 1, histT.size)
    }

    private fun lookback(t: Long): Pair<Float, Float> {
        if (histN == 0) return cx to cy
        var best = (histI - 1 + histT.size) % histT.size
        for (k in 1..histN) {
            val i = (histI - k + histT.size) % histT.size
            best = i
            if (histT[i] <= t) break
        }
        return histX[best] to histY[best]
    }

    /** 카메라 좌표(0~1) → 화면 좌표. 학습했으면 학습 모델로, 아니면 고정 범위로. 화면 밖으로 넘쳐도 자르지 않음 */
    fun toScreen(x: Float, y: Float): Pair<Float, Float> =
        model?.predict(x, y, lastSize, screenW, screenH)
            ?: (((x - REGION_X0) / (REGION_X1 - REGION_X0) * screenW) to ((y - REGION_Y0) / (REGION_Y1 - REGION_Y0) * screenH))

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
