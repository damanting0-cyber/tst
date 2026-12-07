package com.daman.boxstack

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * 박스 쌓기 두뇌 (색깔 무관 버전).
 *
 * 박스 색이 바뀌고(금색·은색…) 배경도 바뀌므로 색으로 찾지 않는다.
 *  - 움직이는 박스: 직전 화면과 달라진 픽셀(움직임)로 찾음. 화면에서 좌우로 움직이는 건 이 박스뿐.
 *    두 화면의 차이 범위 = [이전 왼쪽 끝, 지금 오른쪽 끝] 이라서 그 중앙 = 두 화면 시각 중간의 박스 중심.
 *  - 아래 박스(목표): 움직이는 박스 바로 아래 줄들에서 "위아래로 곧게 이어진 테두리"를 찾음.
 *    하늘·언덕·별은 세로로 곧은 선이 없어서 걸러지고, 박스의 좌우 옆면만 남는다.
 *  - 예측: 최근 위치들로 직선을 맞춰 두 중심이 정확히 겹치는 시각을 ms 단위로 계산 → 그 시각에 탭 예약.
 *  - 자동보정: 다음 판에서 새로 찾은 아래 박스(=방금 떨어진 박스) 중심과 원래 목표의 차이로 지연을 고침.
 * 좌표는 모두 캡처 이미지(화면 절반 크기) 픽셀.
 */
class Brain {

    @Volatile var latencyMs = 60f
    @Volatile var autoLearn = true
    @Volatile var cooldownMs = 300L

    // ── 화면 표시용 ──
    @Volatile var moverX = -1f; private set
    @Volatile var targetX = -1f; private set
    @Volatile var boxW = 0f; private set
    @Volatile var lastErrPx = Float.NaN; private set
    @Volatile var taps = 0; private set
    @Volatile var state = "찾는 중"; private set
    @Volatile var lastInfo = ""; private set

    // 플로팅 패널/탭 표시 영역(캡처 좌표 [l,t,r,b]) — 이 안은 안 봄
    @Volatile private var skipRects: List<FloatArray> = emptyList()
    @Volatile private var skipDirty = true
    fun setSkips(r: List<FloatArray>) { skipRects = r; skipDirty = true }

    // ── 격자 (가로·세로 2픽셀 간격) ──
    private var imgW = 0; private var imgH = 0
    private var gw = 0; private var gh = 0; private var y0 = 0
    private var cur = IntArray(0); private var prev = IntArray(0)
    private var hasPrev = false
    private var prevT = 0.0
    private var skip = BooleanArray(0)
    private var rCnt = IntArray(0); private var rL = IntArray(0); private var rR = IntArray(0)
    private var colCnt = IntArray(0)

    // ── 움직이는 박스 ──
    private var wM = 0f
    private var lastMid = Float.NaN
    private var lastMidT = 0.0
    private var shift = 0f          // 한 화면당 이동량(px)

    // ── 목표 (중앙값으로 흔들림 제거) ──
    private val tBuf = FloatArray(7); private var tN = 0; private var tI = 0
    private var tOff = -1f

    // ── 위치 기록 ──
    private val N = 24
    private val hT = DoubleArray(N); private val hX = FloatArray(N); private var hn = 0

    // ── 탭 후 ──
    private var firedAt = -1.0
    private var firedV = 0f
    private var firedTarget = 0f
    private var calibrated = true

    fun reset() {
        hasPrev = false; hn = 0; firedAt = -1.0; calibrated = true
        wM = 0f; lastMid = Float.NaN; shift = 0f; tN = 0; tI = 0; tOff = -1f
        moverX = -1f; targetX = -1f; state = "찾는 중"
    }

    class Tap(val atMs: Long)

    private fun dist(a: Int, b: Int): Int =
        abs((a shr 16 and 0xff) - (b shr 16 and 0xff)) +
        abs((a shr 8 and 0xff) - (b shr 8 and 0xff)) +
        abs((a and 0xff) - (b and 0xff))

    fun process(
        buf: ByteBuffer, w: Int, h: Int, rowStride: Int, pxStride: Int,
        tMs: Double, nowMs: Double, frameMs: Double
    ): Tap? {
        if (w != imgW || h != imgH) setup(w, h)
        if (skipDirty) buildSkip()

        // 격자 읽기
        var k = 0
        for (gy in 0 until gh) {
            val base = (y0 + gy * 2) * rowStride
            var o = base
            val step = 2 * pxStride
            for (gx in 0 until gw) {
                cur[k++] = ((buf.get(o).toInt() and 0xff) shl 16) or
                           ((buf.get(o + 1).toInt() and 0xff) shl 8) or
                           (buf.get(o + 2).toInt() and 0xff)
                o += step
            }
        }
        val tPrev = prevT
        val had = hasPrev
        val r = if (had) analyze(tPrev, tMs, nowMs, frameMs) else null
        // 지금 화면을 '직전 화면'으로
        val t = prev; prev = cur; cur = t
        prevT = tMs; hasPrev = true
        return r
    }

    private fun setup(w: Int, h: Int) {
        imgW = w; imgH = h
        y0 = (h * 0.25f).toInt()
        val y1 = (h * 0.97f).toInt()
        gw = w / 2; gh = (y1 - y0) / 2
        cur = IntArray(gw * gh); prev = IntArray(gw * gh); skip = BooleanArray(gw * gh)
        rCnt = IntArray(gh); rL = IntArray(gh); rR = IntArray(gh); colCnt = IntArray(gw)
        hasPrev = false; skipDirty = true
    }

    private fun buildSkip() {
        skipDirty = false
        java.util.Arrays.fill(skip, false)
        val rs = skipRects
        if (rs.isEmpty()) return
        for (gy in 0 until gh) {
            val y = (y0 + gy * 2).toFloat()
            for (gx in 0 until gw) {
                val x = (gx * 2).toFloat()
                for (rc in rs) if (x >= rc[0] - 4 && x <= rc[2] + 4 && y >= rc[1] - 4 && y <= rc[3] + 4) { skip[gy * gw + gx] = true; break }
            }
        }
    }

    private fun analyze(tPrev: Double, tMs: Double, nowMs: Double, frameMs: Double): Tap? {
        val w = imgW

        // ── 1. 움직임: 직전 화면과 달라진 곳 ──
        var changed = 0
        for (gy in 0 until gh) {
            var c = 0; var l = -1; var r = -1
            var i = gy * gw
            for (gx in 0 until gw) {
                if (!skip[i] && dist(cur[i], prev[i]) > 48) { c++; if (l < 0) l = gx; r = gx }
                i++
            }
            rCnt[gy] = c; rL[gy] = l; rR[gy] = r; changed += c
        }
        if (changed > 0.15f * gw * gh) { scrolling(); return null }

        // 움직이는 덩어리 중 맨 위 (별 반짝임 같은 작은 건 무시)
        var mTop = -1; var mBot = -1; var mL = 0; var mR = 0
        var gy = 0
        while (gy < gh) {
            if (rCnt[gy] < 2) { gy++; continue }
            var a = gy; var b = gy; var l = rL[gy]; var r = rR[gy]; var tot = rCnt[gy]
            var j = gy + 1
            while (j < gh && j - b <= 4) {
                if (rCnt[j] >= 2) { b = j; if (rL[j] < l) l = rL[j]; if (rR[j] > r) r = rR[j]; tot += rCnt[j] }
                j++
            }
            if ((b - a) * 2 >= 0.05f * w && (r - l) * 2 >= 0.08f * w && tot >= 10) {
                if ((b - a) * 2 > 0.6f * w) { scrolling(); return null }
                mTop = a; mBot = b; mL = l; mR = r; break
            }
            gy = j
        }
        if (mTop < 0) { afterTapIdle(tMs); if (firedAt < 0) state = "박스 멈춤"; lastMid = Float.NaN; return null }

        val L = mL * 2f; val R = mR * 2f + 1f
        val bot = y0 + mBot * 2
        val tMid = (tPrev + tMs) / 2.0
        val clipL = L <= 3f; val clipR = R >= w - 4f
        if (!clipL && !clipR) {
            val ww = (R - L) - shift
            if (ww > 0.05f * w) wM = if (wM <= 0f) ww else wM * 0.5f + ww * 0.5f
        }
        if (wM <= 0f) { state = "박스 크기 재는 중"; return null }
        val mid = when {
            clipL && !clipR -> R - wM / 2f - shift / 2f
            clipR && !clipL -> L + wM / 2f + shift / 2f
            else -> (L + R) / 2f
        }
        if (!lastMid.isNaN() && tMid - lastMidT < 80) shift = shift * 0.5f + abs(mid - lastMid) * 0.5f
        val horizMoving = !lastMid.isNaN() && abs(mid - lastMid) > 0.004f * w
        lastMid = mid; lastMidT = tMid
        moverX = mid; boxW = wM

        // ── 2. 아래 박스 (움직이는 박스가 좌우로 움직일 때만 측정 — 떨어지는 중엔 안 잼) ──
        if (horizMoving && (firedAt < 0 || tMs >= firedAt + cooldownMs)) findTarget(bot)?.let { pushTarget(it) }
        val tc = targetMedian()
        targetX = tc

        // ── 3. 탭 직후 ──
        if (firedAt > 0) {
            if (tMs < firedAt + cooldownMs) { state = "쌓는 중"; return null }
            if (!calibrated) {
                // 새 판의 아래 박스 = 방금 떨어진 박스 → 원래 목표와의 차이가 오차
                if (tN >= 3 && horizMoving) {
                    val err = tc - firedTarget
                    if (abs(err) < wM * 0.6f) {
                        lastErrPx = err
                        if (autoLearn && abs(firedV) > 0.01f) {
                            val lateMs = err * sign(firedV) / abs(firedV)
                            latencyMs = (latencyMs + 0.7f * lateMs).coerceIn(0f, 400f)
                        }
                    }
                    calibrated = true
                } else if (tMs < firedAt + 2500) { state = "다음 박스 기다리는 중"; return null }
                calibrated = true
            }
            firedAt = -1.0; hn = 0
        }
        if (tc < 0 || tN < 3) { state = "아래 박스 찾는 중"; return null }

        // ── 4. 위치 기록 + 직선 맞춤 ──
        if (hn > 0 && abs(hX[hn - 1] - mid) < 0.3f) {
            // 변화 없음
        } else {
            if (hn == N) { System.arraycopy(hT, 1, hT, 0, N - 1); System.arraycopy(hX, 1, hX, 0, N - 1); hn-- }
            if (hn >= 2) {
                val d1 = hX[hn - 1] - hX[hn - 2]; val d2 = mid - hX[hn - 1]
                if (d1 * d2 < 0) { hT[0] = hT[hn - 1]; hX[0] = hX[hn - 1]; hn = 1 }   // 벽에서 튕김
            }
            hT[hn] = tMid; hX[hn] = mid; hn++
        }
        var s = 0
        while (s < hn && tMid - hT[s] > 150) s++
        if (s > 0) { System.arraycopy(hT, s, hT, 0, hn - s); System.arraycopy(hX, s, hX, 0, hn - s); hn -= s }
        if (hn < 3 || hT[hn - 1] - hT[0] < 20) { state = "따라가는 중"; return null }

        val t0 = hT[0]
        var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0
        for (i in 0 until hn) { val x = hT[i] - t0; val y = hX[i].toDouble(); sx += x; sy += y; sxx += x * x; sxy += x * y }
        val den = hn * sxx - sx * sx
        if (den <= 0) return null
        val v = (hn * sxy - sx * sy) / den
        val b = (sy - v * sx) / hn
        var res = 0.0
        for (i in 0 until hn) { val e = hX[i] - (b + v * (hT[i] - t0)); res += e * e }
        res = sqrt(res / hn)
        if (abs(v) < 0.01 || res > max(2.5, 0.015 * w)) { state = "따라가는 중"; return null }

        // ── 5. 겹치는 시각 → 탭 예약 ──
        val xNow = b + v * (tMs - t0)
        val dx = xNow - tc
        if (dx * v >= 0) { state = "지나감, 되돌아오길 대기"; return null }
        val tCross = tMs + (-dx / v)
        val tapAt = tCross - latencyMs
        state = "조준 중 (${"%.0f".format(tCross - nowMs)}ms 후)"
        if (tapAt <= nowMs + frameMs * 1.5 + 3) {
            if (tapAt < nowMs - 6) { state = "놓침, 되돌아오길 대기"; hn = 0; return null }
            firedAt = tapAt; firedV = v.toFloat(); firedTarget = tc
            calibrated = false
            tN = 0; tI = 0; tOff = -1f            // 다음 판 아래 박스는 새로 잼
            lastMid = Float.NaN; shift = 0f
            taps++
            lastInfo = "탭 #$taps  보정 ${"%.0f".format(latencyMs)}ms  속도 ${"%.2f".format(v)}px/ms  프레임 ${"%.1f".format(frameMs)}ms\n" +
                "박스폭 ${"%.0f".format(wM)}  목표 ${"%.0f".format(tc)}  지난 오차 ${if (lastErrPx.isNaN()) "-" else "%+.1f".format(lastErrPx)}px\n" +
                "빨간 테두리 = 탭한 순간 / 하늘색 = 위 박스 중심 / 초록 = 아래 박스 중심"
            state = "탭!"
            return Tap(Math.round(tapAt).coerceAtLeast(nowMs.toLong()))
        }
        return null
    }

    private fun scrolling() { state = "화면 이동 중"; hn = 0; lastMid = Float.NaN }

    private fun afterTapIdle(tMs: Double) {
        if (firedAt > 0 && tMs > firedAt + 2500) { firedAt = -1.0; calibrated = true; hn = 0 }
    }

    /** 움직이는 박스 아래에서 세로로 곧은 테두리 두 개(박스 양옆)를 찾아 중심 반환 */
    private fun findTarget(bot: Int): Float? {
        val bh = max(8f, 0.22f * wM)
        if (tOff >= 0) evalBand(bot + tOff, bh)?.let { return it }
        var off = 0.02f * wM
        while (off < 1.6f * wM) {
            val c = evalBand(bot + off, bh)
            if (c != null) { tOff = off; return c }
            off += 0.08f * wM
        }
        return null
    }

    private fun evalBand(ys: Float, bh: Float): Float? {
        val ga = ((ys - y0) / 2).toInt(); val gb = ((ys + bh - y0) / 2).toInt()
        if (ga < 0 || gb >= gh || gb - ga < 3) return null
        java.util.Arrays.fill(colCnt, 0)
        for (gy in ga until gb) {
            var i = gy * gw
            for (gx in 0 until gw - 1) {
                if (!skip[i] && !skip[i + 1] && dist(cur[i], cur[i + 1]) > 60) colCnt[gx]++
                i++
            }
        }
        val rows = gb - ga
        val thr = max(3f, rows * 0.7f)
        var l = -1; var r = -1
        for (gx in 0 until gw - 1) {
            val s = colCnt[gx] + (if (gx > 0) colCnt[gx - 1] else 0) + colCnt[gx + 1]
            if (s >= thr) { if (l < 0) l = gx; r = gx }
        }
        if (l < 0) return null
        val span = (r - l) * 2f
        if (span < 0.25f * wM || span > 2.5f * wM) return null
        return (l + r + 1).toFloat()
    }

    private fun pushTarget(x: Float) { tBuf[tI] = x; tI = (tI + 1) % tBuf.size; if (tN < tBuf.size) tN++ }

    private fun targetMedian(): Float {
        if (tN == 0) return -1f
        val a = tBuf.copyOf(tN); a.sort(); return a[tN / 2]
    }
}
