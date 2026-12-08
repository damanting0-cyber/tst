package com.handmouse

import kotlin.math.max
import kotlin.math.min

/**
 * 눈 모드 두뇌.
 *
 * - 평소(양쪽 눈 뜸) → 아무것도 안 함
 * - 한쪽 눈을 감으면 → 눈 포인터 켜짐. 뜬 눈의 시선으로 커서 이동
 * - 그 상태에서 뜬 눈마저 감았다 뜨면 → 클릭 (감기 직전 보던 자리)
 * - 양쪽 눈을 다 뜨면 → 포인터 꺼짐
 * - 평소의 자연스러운 깜빡임(두 눈 동시에)은 포인터가 꺼져 있을 땐 무시됨
 */
class EyeEngine(private val model: GazeModel, var screenW: Int, var screenH: Int) {

    companion object {
        const val CLOSED = 0.30f       // 이 아래면 감음
        const val OPEN = 0.55f         // 이 위면 뜸
        const val ACTIVATE_MS = 220L   // 한쪽 눈을 이만큼 감고 있어야 켜짐
        const val RELEASE_MS = 350L    // 양쪽 다 이만큼 뜨면 꺼짐
        const val CLICK_MAX_MS = 900L  // 뜬 눈을 이보다 오래 감으면 클릭 취소
        const val LOOKBACK_MS = 180L
    }

    private enum class State { IDLE, ACTIVE, PRESSED }

    private var state = State.IDLE
    private var eye = 0               // 시선에 쓰는(뜬) 눈
    private var winkSince = 0L
    private var bothOpenSince = 0L
    private var pressT = 0L
    private var downX = 0f
    private var downY = 0f
    private var cx = 0f
    private var cy = 0f
    private var lastSeen = 0L
    private val fx = GestureEngine.OneEuro(minCutoff = 0.35f, beta = 0.0025f)
    private val fy = GestureEngine.OneEuro(minCutoff = 0.35f, beta = 0.0025f)

    private val histT = LongArray(48)
    private val histX = FloatArray(48)
    private val histY = FloatArray(48)
    private var histN = 0
    private var histI = 0

    fun update(face: FaceFeatures.Face?, tMs: Long): GestureEngine.Output {
        if (face == null) {
            if (tMs - lastSeen > 500) reset()
            return out(false, 0f, null)
        }
        lastSeen = tMs
        val oa = model.openness(face, 0)
        val ob = model.openness(face, 1)
        var action: GestureEngine.Action? = null

        when (state) {
            State.IDLE -> {
                val wink = when {
                    oa < CLOSED && ob > OPEN -> 1   // A 감음 → B로 봄
                    ob < CLOSED && oa > OPEN -> 0
                    else -> -1
                }
                if (wink >= 0) {
                    if (winkSince == 0L || eye != wink) { winkSince = tMs; eye = wink }
                    if (tMs - winkSince >= ACTIVATE_MS) {
                        state = State.ACTIVE
                        fx.reset(); fy.reset(); histN = 0
                        bothOpenSince = 0L
                    }
                } else winkSince = 0L
            }
            State.ACTIVE -> {
                val o = if (eye == 0) oa else ob
                val other = if (eye == 0) ob else oa
                // 뜬 눈이 충분히 떠 있을 때만 시선 갱신 (감기 시작하면 홍채가 가려져 부정확)
                if (o > OPEN) move(face, tMs)
                if (o < CLOSED) {
                    state = State.PRESSED
                    pressT = tMs
                    val (bx, by) = lookback(tMs - LOOKBACK_MS)
                    downX = bx; downY = by
                } else if (other > OPEN) {
                    if (bothOpenSince == 0L) bothOpenSince = tMs
                    if (tMs - bothOpenSince > RELEASE_MS) reset()
                } else bothOpenSince = 0L
            }
            State.PRESSED -> {
                val o = if (eye == 0) oa else ob
                val other = if (eye == 0) ob else oa
                if (o > OPEN) {
                    if (tMs - pressT <= CLICK_MAX_MS) action = GestureEngine.Action.Tap(downX, downY)
                    // 다른 눈을 아직 감고 있으면 계속 포인터 모드
                    if (other < OPEN) {
                        state = State.ACTIVE; bothOpenSince = 0L
                    } else reset()
                } else if (tMs - pressT > 2500) {
                    reset() // 두 눈을 오래 감고 쉬는 중
                }
            }
        }

        val pressed = state == State.PRESSED
        val closing = if (state == State.ACTIVE) {
            val o = if (eye == 0) oa else ob
            ((1f - o) / (1f - CLOSED)).coerceIn(0f, 1f)
        } else if (pressed) 1f else 0f
        return out(state != State.IDLE, closing, action)
    }

    private fun move(face: FaceFeatures.Face, tMs: Long) {
        val (px, py) = model.predict(face, eye)
        // 학습 때 화면 크기와 다르면 비율로 맞춤 (폰 회전 등)
        val sx = px / model.screenW * screenW
        val sy = py / model.screenH * screenH
        cx = fx.filter(max(0f, min(screenW - 1f, sx)), tMs)
        cy = fy.filter(max(0f, min(screenH - 1f, sy)), tMs)
        histT[histI] = tMs; histX[histI] = cx; histY[histI] = cy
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

    private fun reset() {
        state = State.IDLE
        winkSince = 0L
        bothOpenSince = 0L
        histN = 0
    }

    private fun out(visible: Boolean, bend: Float, action: GestureEngine.Action?): GestureEngine.Output {
        val pressed = state == State.PRESSED
        return GestureEngine.Output(
            if (pressed) downX else cx, if (pressed) downY else cy,
            visible && histN > 0, pressed, bend, action
        )
    }
}
