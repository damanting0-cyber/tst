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
 * - 짧게 맞댔다 떼면 → 확실한 클릭 한 번 (Tap)
 * - 0.6초(맞댐 학습으로 조정) 넘게 붙이고 있으면 → 그때부터 '누르고 있는' 상태 (그대로 두면 길게 누르기, 움직이면 끌기/스크롤)
 * - 붙인 채 바로 움직이면 → 바로 끌기 시작
 * - 붙임 판정: 학습했으면 내 손으로 학습한 분류기, 아니면 기본 거리 기준 (연속 2장 이상일 때만 인정해 오인식 방지)
 * - 닿을 때 손이 살짝 흔들려도 끌기가 되지 않게, 일정 거리 이상 움직이기 전까진 누른 자리에 고정
 *
 * 거리 판정은 MediaPipe 3D 월드 좌표(미터)를 써서 손 방향·카메라 거리와 상관없이 일정하게 잼.
 */
class GestureEngine(
    var screenW: Int,
    var screenH: Int,
    /** 손 학습 결과 (없으면 기본 범위 대응·기본 판정 사용) */
    private val model: HandModel? = null,
    /** 맞댐 학습 결과 (클릭/홀드 구분 시간, 흔들림 허용 거리, 클릭 위치 보정) */
    private val tuning: Tuning = Tuning(),
) {
    /**
     * @param holdMs 이보다 오래 붙이면 '누르고 있기' (짧으면 클릭)
     * @param slopPx 붙인 동안 이만큼 넘게 움직여야 끌기 (맞대는 동작의 흔들림은 무시)
     * @param dx, dy 클릭 위치 보정 (조준한 곳과 실제 눌린 곳의 차이)
     */
    data class Tuning(val holdMs: Long = 600L, val slopPx: Float = 130f, val dx: Float = 0f, val dy: Float = 0f) {
        fun save(ctx: android.content.Context) = Regression.prefs(ctx).edit()
            .putLong("t_hold", holdMs).putFloat("t_slop", slopPx).putFloat("t_dx", dx).putFloat("t_dy", dy).apply()

        companion object {
            fun exists(ctx: android.content.Context) = Regression.prefs(ctx).contains("t_hold")
            fun load(ctx: android.content.Context): Tuning {
                val p = Regression.prefs(ctx)
                if (!p.contains("t_hold")) return Tuning()
                return Tuning(p.getLong("t_hold", 600L), p.getFloat("t_slop", 130f), p.getFloat("t_dx", 0f), p.getFloat("t_dy", 0f))
            }
        }
    }

    /**
     * xs, ys: 이미지 위 좌표(0~1).
     * w: MediaPipe '월드 좌표'(손 중심 기준 실제 3D, 미터) x,y,z 번갈아 63개.
     */
    class Hand(val xs: FloatArray, val ys: FloatArray, val w: FloatArray? = null)

    sealed class Action {
        data class Tap(val x: Float, val y: Float) : Action()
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
        /** 보정 전 커서 위치 (맞댐 학습에서 흔들림 측정용) */
        val rawX: Float = cursorX,
        val rawY: Float = cursorY,
    )

    companion object {
        const val THUMB = 4
        const val INDEX = 8

        const val P_ON = 0.75f          // 붙었을 확률이 이 위면 붙음
        const val P_OFF = 0.35f         // 이 아래면 뗌
        const val ON_FRAMES = 2         // 연속 이만큼 붙어야 붙음 (오인식 방지)
        const val OFF_FRAMES = 2        // 연속 이만큼 떨어져야 뗌 (순간 튐 방지)

        /**
         * 집게 판정용 손 모양 특징. 3D 월드 좌표(미터)를 손바닥 크기로 나눠 손 크기·거리와 무관하게.
         * [엄지끝-검지끝, 엄지끝-검지끝마디, 엄지마디-검지끝, 엄지끝-검지가운데마디, 이미지상 엄지끝-검지끝 비율]
         */
        fun pinchFeatures(h: Hand, aspect: Float): FloatArray {
            val img = hypot((h.xs[THUMB] - h.xs[INDEX]) * aspect, h.ys[THUMB] - h.ys[INDEX]) /
                max(HandModel.handSize(h, aspect), 1e-4f)
            val w = h.w ?: return floatArrayOf(img, img, img, img, img)
            fun d(a: Int, b: Int): Float {
                val dx = w[a * 3] - w[b * 3]; val dy = w[a * 3 + 1] - w[b * 3 + 1]; val dz = w[a * 3 + 2] - w[b * 3 + 2]
                return sqrt(dx * dx + dy * dy + dz * dz)
            }
            val palm = max(d(0, 9), 1e-4f)
            return floatArrayOf(d(4, 8) / palm, d(4, 7) / palm, d(3, 8) / palm, d(4, 6) / palm, img)
        }

        /** 학습 전 기본 판정: 엄지끝-검지끝 거리 ÷ 손바닥 → 확률처럼 */
        fun defaultProb(f: FloatArray): Float = ((0.36f - f[0]) / 0.14f).coerceIn(0f, 1f)

        const val LOST_MS = 250L        // 누른 채 손이 이만큼 안 보이면 뗌
        const val LOOKBACK_MS = 70L

        // 카메라 화면 중 이 범위를 화면 전체에 대응.
        // 위쪽을 너무 높게 잡으면 화면 위를 가리킬 때 손가락이 카메라 밖으로 나가서 인식이 끊김
        // → 카메라 화면의 가운데~아래쪽으로 내림 (손을 덜 들어도 화면 맨 위까지 닿음)
        const val REGION_X0 = 0.18f
        const val REGION_X1 = 0.82f
        const val REGION_Y0 = 0.30f
        const val REGION_Y1 = 0.80f
    }


    private val fx = OneEuro(minCutoff = 0.9f, beta = 0.004f)
    private val fy = OneEuro(minCutoff = 0.9f, beta = 0.004f)

    private var cx = 0f
    private var cy = 0f
    private var pressed = false     // 실제로 누르고 있음 (Down 보냄)
    private var pinched = false     // 손가락이 붙어 있음 (아직 Down 전일 수 있음)
    private var pinchT = 0L
    private var dragging = false
    private var onCount = 0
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
                if (pressed) acts += Action.Up(touchX(), touchY())
                pressed = false; pinched = false; dragging = false; onCount = 0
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

        // 붙었을 확률
        val prob = pinchProb(h, aspect)

        if (!pinched) {
            onCount = if (prob > P_ON) onCount + 1 else 0
            if (onCount >= ON_FRAMES) {
                pinched = true
                pinchT = tMs
                dragging = false
                offCount = 0
                // 손가락이 오므려지며 생긴 흔들림 전 위치
                val (bx, by) = lookback(tMs - LOOKBACK_MS)
                downX = bx; downY = by
            }
        } else {
            val moved = hypot(cx - downX, cy - downY) > tuning.slopPx
            offCount = if (prob < P_OFF) offCount + 1 else 0
            if (offCount >= OFF_FRAMES) {
                // 뗌
                if (pressed) acts += Action.Up(touchX(), touchY())
                else acts += Action.Tap(downX + tuning.dx, downY + tuning.dy)   // 짧게 맞댔다 뗌 → 클릭
                pinched = false; pressed = false; dragging = false; onCount = 0
            } else {
                if (!pressed && (tMs - pinchT >= tuning.holdMs || moved)) {
                    // 오래 붙이고 있거나 붙인 채 크게 움직임 → 누르기 시작
                    pressed = true
                    downX += tuning.dx; downY += tuning.dy
                    acts += Action.Down(downX, downY)
                }
                if (pressed && !dragging && moved) dragging = true
                if (pressed && dragging) acts += Action.Move(cx, cy)
            }
        }

        return Output(touchX(), touchY(), true, pinched, if (pinched) 1f else prob, acts, cx, cy)
    }

    private fun touchX() = if (pinched && !dragging) downX else cx
    private fun touchY() = if (pinched && !dragging) downY else cy

    /** 엄지·검지가 붙었을 확률 0~1 (학습 화면에서도 씀) */
    fun pinchProb(h: Hand, aspect: Float): Float {
        val f = pinchFeatures(h, aspect)
        return model?.pinchProb(f) ?: defaultProb(f)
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
