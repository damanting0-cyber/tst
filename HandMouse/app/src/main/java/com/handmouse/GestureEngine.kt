package com.handmouse

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * 손 랜드마크(21개 점)를 받아 커서 위치와 클릭/스와이프 동작으로 바꾸는 두뇌.
 * 안드로이드에 의존하지 않아서 그대로 테스트할 수 있다.
 *
 * - 커서: 엄지 끝(4)과 검지 끝(8)의 가운데. 집게를 오므려도 커서가 튀지 않는다.
 * - 집게(핀치): 엄지 끝~검지 끝 거리 ÷ 손 크기(손목 0 ~ 중지 뿌리 9).
 *   PINCH_ON 아래로 내려가면 '누름', PINCH_OFF 위로 올라가면 '뗌' (사이 구간은 유지 → 떨림 방지).
 * - 짧게 맞댔다 떼기 → 클릭, 오래 맞대고 있기 → 길게 누르기, 맞댄 채로 움직이기 → 스와이프(스크롤).
 */
class GestureEngine(
    var screenW: Int,
    var screenH: Int,
) {
    sealed class Action {
        data class Tap(val x: Float, val y: Float) : Action()
        data class LongPress(val x: Float, val y: Float) : Action()
        data class Swipe(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val durationMs: Long) : Action()
    }

    data class Output(
        val cursorX: Float,
        val cursorY: Float,
        val pinching: Boolean,
        val action: Action?,
    )

    companion object {
        const val PINCH_ON = 0.28f
        const val PINCH_OFF = 0.42f
        const val TAP_MAX_MS = 400L
        const val LONG_PRESS_MS = 700L
        const val MOVE_SLOP_PX = 45f

        // 카메라 화면 중 이 범위를 화면 전체에 대응시킴 (팔을 크게 안 움직여도 끝까지 닿게)
        const val REGION_X0 = 0.18f
        const val REGION_X1 = 0.82f
        const val REGION_Y0 = 0.15f
        const val REGION_Y1 = 0.70f

        // 커서 떨림 줄이기 (1에 가까울수록 빠르게 따라감)
        const val SMOOTH_SLOW = 0.25f
        const val SMOOTH_FAST = 0.7f
    }

    private var sx = Float.NaN
    private var sy = Float.NaN
    private var pinching = false
    private var downX = 0f
    private var downY = 0f
    private var downT = 0L
    private var maxMove = 0f
    private var longFired = false

    fun reset() {
        sx = Float.NaN; sy = Float.NaN
        pinching = false
        longFired = false
    }

    /**
     * @param xs 랜드마크 x (0~1, 이미 화면 방향으로 돌리고 좌우 반전한 좌표)
     * @param ys 랜드마크 y (0~1)
     * @param aspect 이미지 가로/세로 비율 (거리 계산 보정용)
     * @param tMs 프레임 시각(ms)
     */
    fun update(xs: FloatArray, ys: FloatArray, aspect: Float, tMs: Long): Output {
        // 거리 비교는 가로세로 비율을 맞춘 좌표로
        fun d(a: Int, b: Int) = hypot((xs[a] - xs[b]) * aspect, ys[a] - ys[b])

        val handSize = max(d(0, 9), 1e-4f)
        val ratio = d(4, 8) / handSize

        val mx = (xs[4] + xs[8]) / 2f
        val my = (ys[4] + ys[8]) / 2f
        val tx = map(mx, REGION_X0, REGION_X1) * screenW
        val ty = map(my, REGION_Y0, REGION_Y1) * screenH

        if (sx.isNaN()) {
            sx = tx; sy = ty
        } else {
            // 크게 움직이면 빠르게, 조금 움직이면 천천히 따라가서 떨림만 걸러냄
            val dist = hypot(tx - sx, ty - sy)
            val a = if (dist > 120f) SMOOTH_FAST else SMOOTH_SLOW
            sx += (tx - sx) * a
            sy += (ty - sy) * a
        }

        var action: Action? = null

        if (!pinching && ratio < PINCH_ON) {
            pinching = true
            downX = sx; downY = sy; downT = tMs
            maxMove = 0f
            longFired = false
        } else if (pinching) {
            maxMove = max(maxMove, hypot(sx - downX, sy - downY))
            val held = tMs - downT
            if (ratio > PINCH_OFF) {
                pinching = false
                if (!longFired) {
                    action = when {
                        maxMove < MOVE_SLOP_PX && held <= TAP_MAX_MS -> Action.Tap(downX, downY)
                        maxMove < MOVE_SLOP_PX -> Action.LongPress(downX, downY)
                        else -> Action.Swipe(downX, downY, sx, sy, held.coerceIn(120L, 600L))
                    }
                }
            } else if (!longFired && maxMove < MOVE_SLOP_PX && held >= LONG_PRESS_MS) {
                // 가만히 오래 맞대고 있으면 떼기 전에 바로 길게 누르기
                longFired = true
                action = Action.LongPress(downX, downY)
            }
        }

        return Output(sx, sy, pinching, action)
    }

    private fun map(v: Float, lo: Float, hi: Float): Float =
        min(1f, max(0f, (v - lo) / (hi - lo)))
}
