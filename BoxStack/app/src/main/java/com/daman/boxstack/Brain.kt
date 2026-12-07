package com.daman.boxstack

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * 박스 쌓기 두뇌.
 *
 * 1) 탐지: 화면에서 주황색 박스 픽셀을 찾아, 맨 위 박스(움직이는 박스)와
 *    그 바로 아래 박스(목표)의 가로 중심을 구함.
 * 2) 예측: 최근 프레임들의 (시각, 위치)로 직선을 맞춰 속도를 구하고,
 *    두 중심이 정확히 겹치는 시각을 ms 단위로 계산.
 * 3) 탭: 겹치는 시각 - 지연보정(latency) 시점에 정확히 누르도록 예약.
 * 4) 자동보정: 누른 뒤 박스가 멈춘 위치의 오차로 latency를 스스로 고쳐 나감.
 *
 * 모든 좌표는 캡처 이미지(화면 절반 크기) 기준 픽셀.
 */
class Brain {

    /** 탭 지연 보정(ms). 겹치는 순간보다 이만큼 먼저 누름. 자동 학습됨 */
    @Volatile var latencyMs = 60f
    @Volatile var autoLearn = true
    /** 한 번 누른 뒤 다음 판단까지 최소 대기 */
    @Volatile var cooldownMs = 350L

    // ── 화면에 보여줄 상태 ──
    @Volatile var moverX = -1f; private set
    @Volatile var targetX = -1f; private set
    @Volatile var boxW = 0f; private set
    @Volatile var lastErrPx = Float.NaN; private set
    @Volatile var taps = 0; private set
    @Volatile var state = "찾는 중"; private set

    private var imgW = 0
    private var wEst = 0f
    private var wReady = false

    // 위치 기록 (시각 ms, 위치 px)
    private val N = 10
    private val hT = DoubleArray(N)
    private val hX = FloatArray(N)
    private var hn = 0

    // 탭 이후 상태
    private var firedAt = -1.0          // 예약한 탭 시각
    private var firedV = 0f             // 그때 속도 (px/ms)
    private var firedTarget = 0f        // 그때 목표 중심
    private var calibrated = true
    private var stillCount = 0
    private var lastMc = Float.NaN

    // 줄마다 박스 픽셀의 왼쪽/오른쪽 끝
    private var rowL = IntArray(0)
    private var rowR = IntArray(0)

    fun reset() {
        hn = 0; firedAt = -1.0; calibrated = true; stillCount = 0; lastMc = Float.NaN
        moverX = -1f; targetX = -1f; state = "찾는 중"; wReady = false
    }

    private fun isBox(r: Int, g: Int, b: Int) = r - b > 60 && r > g + 15

    /** 탭 예약 결과: 지금 시각(uptime ms) 기준 언제 누를지. 없으면 null */
    class Tap(val atMs: Long)

    /**
     * 한 프레임 처리.
     * @param tMs 이 화면이 표시된 시각 (SystemClock.uptimeMillis 기준, 소수 가능)
     * @param nowMs 지금 시각
     * @param frameMs 평균 프레임 간격
     */
    fun process(
        buf: ByteBuffer, w: Int, h: Int, rowStride: Int, pxStride: Int,
        tMs: Double, nowMs: Double, frameMs: Double
    ): Tap? {
        if (rowL.size != h) { rowL = IntArray(h); rowR = IntArray(h) }
        if (imgW != w) { imgW = w; wReady = false }
        if (!wReady && wEst <= 0f) wEst = 0.30f * w

        // ── 1. 줄마다 박스 픽셀 범위 ──
        val y0 = (h * 0.25f).toInt()
        val y1 = (h * 0.97f).toInt()
        var top = -1
        for (y in y0 until y1) {
            var l = -1; var r = -1; var cnt = 0
            val base = y * rowStride
            var x = 0
            while (x < w) {
                val o = base + x * pxStride
                val rr = buf.get(o).toInt() and 0xff
                val gg = buf.get(o + 1).toInt() and 0xff
                val bb = buf.get(o + 2).toInt() and 0xff
                if (isBox(rr, gg, bb)) { if (l < 0) l = x; r = x; cnt++ }
                x += 2
            }
            if (cnt >= 3) { rowL[y] = l; rowR[y] = r; if (top < 0) top = y }
            else { rowL[y] = -1; rowR[y] = -1 }
        }
        if (top < 0) { state = "박스 안 보임"; moverX = -1f; return null }

        // ── 2. 움직이는 박스 / 목표 박스 범위 ──
        val bw = wEst
        val mv = band(top + 0.10f * bw, top + 0.60f * bw, y1) ?: return null
        var tg = band(top + 1.00f * bw, top + 1.40f * bw, y1)
        if (tg == null) {
            // 위 박스와 아래 박스 사이가 떨어져 있는 경우: 그 다음 박스를 찾음
            var tt = -1
            var y = (top + 0.8f * bw).toInt()
            while (y < y1) { if (rowL[y] >= 0) { tt = y; break }; y++ }
            if (tt >= 0) tg = band(tt + 0.25f * bw, tt + 0.60f * bw, y1)
        }
        if (tg == null) { state = "아래 박스 안 보임"; return null }

        val ml = mv.first; val mr = mv.second
        val clipL = ml <= 2; val clipR = mr >= w - 3
        if (!clipL && !clipR) {
            val ww = (mr - ml).toFloat()
            wEst = if (wReady) wEst * 0.8f + ww * 0.2f else ww
            wReady = true
        }
        if (!wReady) { state = "박스 크기 재는 중"; return null }
        val mc = when {
            clipL && !clipR -> mr - wEst / 2f
            clipR && !clipL -> ml + wEst / 2f
            else -> (ml + mr) / 2f
        }
        val tc = (tg.first + tg.second) / 2f
        moverX = mc; targetX = tc; boxW = wEst

        // ── 3. 탭 이후: 박스가 멈춘 곳으로 오차 측정 → 지연 자동보정 ──
        if (firedAt > 0) {
            if (!calibrated && tMs > firedAt + 30) {
                if (!lastMc.isNaN() && abs(mc - lastMc) < 0.6f) stillCount++ else stillCount = 0
                if (stillCount >= 3) {
                    val err = mc - firedTarget              // + 면 오른쪽에 떨어짐
                    lastErrPx = err
                    if (autoLearn && abs(err) < wEst * 0.6f && abs(firedV) > 0.02f) {
                        // 진행 방향으로 더 갔으면(늦게 누름) 더 일찍 누르도록
                        val lateMs = err * sign(firedV) / abs(firedV)
                        latencyMs = (latencyMs + 0.7f * lateMs).coerceIn(0f, 400f)
                    }
                    calibrated = true
                }
            }
            lastMc = mc
            if (tMs < firedAt + cooldownMs) { state = "쌓는 중"; return null }
            if (!calibrated && tMs < firedAt + 1500) { state = "쌓는 중"; return null }
            calibrated = true
            firedAt = -1.0; hn = 0
        }

        // ── 4. 위치 기록 + 직선 맞춤 ──
        if (hn > 0 && abs(hX[hn - 1] - mc) < 0.3f) {
            // 같은 화면이 다시 들어옴(변화 없음) → 기록 안 함
        } else {
            if (hn == N) { System.arraycopy(hT, 1, hT, 0, N - 1); System.arraycopy(hX, 1, hX, 0, N - 1); hn-- }
            // 방향이 바뀌면(벽에서 튕김) 기록을 새로 시작
            if (hn >= 2) {
                val d1 = hX[hn - 1] - hX[hn - 2]; val d2 = mc - hX[hn - 1]
                if (d1 * d2 < 0) { hT[0] = hT[hn - 1]; hX[0] = hX[hn - 1]; hn = 1 }
            }
            hT[hn] = tMs; hX[hn] = mc; hn++
        }
        // 200ms보다 오래된 건 버림
        var s = 0
        while (s < hn && tMs - hT[s] > 200) s++
        if (s > 0) { System.arraycopy(hT, s, hT, 0, hn - s); System.arraycopy(hX, s, hX, 0, hn - s); hn -= s }
        if (hn < 4 || hT[hn - 1] - hT[0] < 40) { state = "따라가는 중"; return null }

        val t0 = hT[0]
        var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0
        for (i in 0 until hn) { val x = hT[i] - t0; val y = hX[i].toDouble(); sx += x; sy += y; sxx += x * x; sxy += x * y }
        val den = hn * sxx - sx * sx
        if (den <= 0) return null
        val v = (hn * sxy - sx * sy) / den          // px/ms
        val b = (sy - v * sx) / hn
        var res = 0.0
        for (i in 0 until hn) { val e = hX[i] - (b + v * (hT[i] - t0)); res += e * e }
        res = sqrt(res / hn)
        if (abs(v) < 0.02 || res > 2.5) { state = "따라가는 중"; return null }

        // ── 5. 겹치는 시각 계산 ──
        val xNow = b + v * (tMs - t0)
        val dx = xNow - tc
        if (dx * v >= 0) { state = "지나감, 다음 왕복 대기"; return null }
        val tCross = tMs + (-dx / v)
        val tapAt = tCross - latencyMs
        state = "조준 중 (${"%.0f".format(tCross - nowMs)}ms 후)"
        // 다음 화면을 기다리면 늦을 것 같으면 지금 예약
        if (tapAt <= nowMs + frameMs * 1.5 + 4) {
            if (tapAt < nowMs - 8) { state = "놓침, 다음 왕복 대기"; hn = 0; return null }
            firedAt = tapAt; firedV = v.toFloat(); firedTarget = tc
            calibrated = false; stillCount = 0; lastMc = Float.NaN
            taps++
            state = "탭!"
            return Tap(Math.round(tapAt).coerceAtLeast(nowMs.toLong()))
        }
        return null
    }

    /** y 구간의 박스 픽셀 왼쪽/오른쪽 끝. 줄이 3개 미만이면 null */
    private fun band(a: Float, b: Float, yMax: Int): Pair<Int, Int>? {
        val ya = a.toInt().coerceAtLeast(0); val yb = b.toInt().coerceAtMost(yMax)
        var l = Int.MAX_VALUE; var r = -1; var n = 0
        for (y in ya until yb) {
            if (y >= rowL.size) break
            if (rowL[y] >= 0) { if (rowL[y] < l) l = rowL[y]; if (rowR[y] > r) r = rowR[y]; n++ }
        }
        return if (n >= 3) l to r else null
    }
}
