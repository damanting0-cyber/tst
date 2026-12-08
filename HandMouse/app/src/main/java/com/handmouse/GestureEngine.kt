package com.handmouse

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * 양손 검지 끝을 추적해 커서와 클릭으로 바꾸는 두뇌. (안드로이드 의존 없음)
 *
 * - 양손이 보이면: 커서 = 왼손 검지 끝과 오른손 검지 끝의 가운데 (= 두 손가락이 만날 지점)
 * - 한 손만 보이면: 커서 = 그 손 검지 끝 (클릭은 안 됨, 위치 잡기용)
 * - 두 검지 끝이 닿으면 '누름', 떨어지면 '뗌' → 닿았던 그 자리를 클릭
 *   닿은 채로 크게 움직였다 떼면 스와이프(스크롤). 길게 누르기 판정은 없음.
 * - 떨림 제거: One Euro 필터 (천천히 움직일 땐 강하게 걸러 떨림 없음, 빠르게 움직일 땐 바로 따라감)
 * - 잠깐 손이 안 잡히거나 거리가 경계에서 흔들려도 바로 떼지 않도록 몇 프레임 여유를 둠
 */
class GestureEngine(
    var screenW: Int,
    var screenH: Int,
) {
    class Hand(val xs: FloatArray, val ys: FloatArray)

    sealed class Action {
        data class Tap(val x: Float, val y: Float) : Action()
        data class Swipe(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val durationMs: Long) : Action()
    }

    data class Output(
        val cursorX: Float,
        val cursorY: Float,
        val visible: Boolean,
        val twoHands: Boolean,
        val touching: Boolean,
        val action: Action?,
        /** 두 검지 끝 거리 ÷ 손 크기 (양손 아닐 땐 큰 값). 작을수록 가까움 */
        val ratio: Float = Float.MAX_VALUE,
    )

    companion object {
        const val INDEX_TIP = 8

        // 검지 끝 사이 거리 ÷ 손 크기 (손목~중지 뿌리)
        const val TOUCH_ON = 0.20f
        const val TOUCH_OFF = 0.34f
        const val ON_FRAMES = 2      // 연속 이만큼 닿아야 누름
        const val OFF_FRAMES = 3     // 연속 이만큼 떨어져야 뗌
        const val LOST_GRACE_MS = 250L

        const val SWIPE_MIN_PX = 160f

        // 카메라 화면 중 이 범위를 화면 전체에 대응
        const val REGION_X0 = 0.15f
        const val REGION_X1 = 0.85f
        const val REGION_Y0 = 0.12f
        const val REGION_Y1 = 0.72f
    }

    private val fx = OneEuro(minCutoff = 0.8f, beta = 0.004f)
    private val fy = OneEuro(minCutoff = 0.8f, beta = 0.004f)

    private var cx = 0f
    private var cy = 0f
    private var touching = false
    private var onCount = 0
    private var offCount = 0
    private var downX = 0f
    private var downY = 0f
    private var downT = 0L
    private var maxMove = 0f
    private var lastTwoHandsT = 0L
    private var wasTwoHands = false

    fun update(hands: List<Hand>, aspect: Float, tMs: Long): Output {
        if (hands.isEmpty()) {
            // 손이 사라지면 누른 상태는 취소 (클릭 안 함)
            if (tMs - lastTwoHandsT > LOST_GRACE_MS) {
                touching = false; onCount = 0; offCount = 0
                fx.reset(); fy.reset()
            }
            return Output(cx, cy, false, false, touching, null)
        }

        val two = hands.size >= 2
        val tx: Float
        val ty: Float
        var ratio = Float.MAX_VALUE

        if (two) {
            val a = hands[0]
            val b = hands[1]
            tx = (a.xs[INDEX_TIP] + b.xs[INDEX_TIP]) / 2f
            ty = (a.ys[INDEX_TIP] + b.ys[INDEX_TIP]) / 2f
            val gap = hypot((a.xs[INDEX_TIP] - b.xs[INDEX_TIP]) * aspect, a.ys[INDEX_TIP] - b.ys[INDEX_TIP])
            val size = (handSize(a, aspect) + handSize(b, aspect)) / 2f
            ratio = gap / max(size, 1e-4f)
            lastTwoHandsT = tMs
        } else {
            val h = hands[0]
            tx = h.xs[INDEX_TIP]
            ty = h.ys[INDEX_TIP]
        }

        // 한 손 ↔ 양손 전환 때는 커서가 튀므로 필터를 새로 시작
        if (two != wasTwoHands && !touching) { fx.reset(); fy.reset() }
        wasTwoHands = two

        val px = map(tx, REGION_X0, REGION_X1) * screenW
        val py = map(ty, REGION_Y0, REGION_Y1) * screenH
        cx = fx.filter(px, tMs)
        cy = fy.filter(py, tMs)

        var action: Action? = null

        if (!touching) {
            onCount = if (two && ratio < TOUCH_ON) onCount + 1 else 0
            if (onCount >= ON_FRAMES) {
                touching = true
                offCount = 0
                downX = cx; downY = cy; downT = tMs
                maxMove = 0f
            }
        } else {
            maxMove = max(maxMove, hypot(cx - downX, cy - downY))
            // 한 손이 잠깐 안 잡히는 건 '떨어짐'으로 치지 않음 (여유 시간 안에서)
            val apart = if (two) ratio > TOUCH_OFF else tMs - lastTwoHandsT > LOST_GRACE_MS
            offCount = if (apart) offCount + 1 else 0
            if (offCount >= OFF_FRAMES) {
                touching = false
                onCount = 0
                action = if (maxMove < SWIPE_MIN_PX) {
                    Action.Tap(downX, downY)
                } else {
                    Action.Swipe(downX, downY, cx, cy, (tMs - downT).coerceIn(150L, 600L))
                }
            }
        }

        // 누르고 있는 동안은 커서를 누른 자리에 고정해서 보여 줌 (스와이프 중이면 따라감)
        val showX = if (touching && maxMove < SWIPE_MIN_PX) downX else cx
        val showY = if (touching && maxMove < SWIPE_MIN_PX) downY else cy
        return Output(showX, showY, true, two, touching, action, ratio)
    }

    /** 카메라 좌표(0~1) → 화면 좌표. 가상 손 그리기용이라 화면 밖으로 넘쳐도 자르지 않음 */
    fun toScreenX(x: Float) = (x - REGION_X0) / (REGION_X1 - REGION_X0) * screenW
    fun toScreenY(y: Float) = (y - REGION_Y0) / (REGION_Y1 - REGION_Y0) * screenH

    private fun handSize(h: Hand, aspect: Float): Float =
        hypot((h.xs[0] - h.xs[9]) * aspect, h.ys[0] - h.ys[9])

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
