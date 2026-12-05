package com.daman.brawlready

import android.graphics.Bitmap
import android.graphics.Color

/**
 * 화면 캡처에서 색 덩어리를 찾아 위치를 알아낸다.
 *  - 노란 가로 버튼 ("플레이", "다시 플레이", "준비 완료" 등)
 *  - 파란 이동 조이스틱
 */
object Detector {

    /** 맵마다 다른 부쉬·벽 색: 사용자가 찍어서 배운 색들 (RGB). 기본 색과 함께 씀 */
    @Volatile var learnedBush: IntArray = IntArray(0)
    @Volatile var learnedWall: IntArray = IntArray(0)

    private fun nearAny(c: Int, list: IntArray, tol: Int): Boolean {
        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
        for (x in list) {
            if (kotlin.math.abs(r - Color.red(x)) + kotlin.math.abs(g - Color.green(x)) + kotlin.math.abs(b - Color.blue(x)) < tol) return true
        }
        return false
    }

    /** 찍은 자리 주변 9곳의 색 (질감이 있어 여러 색을 함께 배움) */
    fun sampleColors(bmp: Bitmap, cx: Int, cy: Int, r: Int): IntArray {
        val out = ArrayList<Int>()
        for (a in -1..1) for (b in -1..1) {
            val x = (cx + a * r).coerceIn(0, bmp.width - 1); val y = (cy + b * r).coerceIn(0, bmp.height - 1)
            out.add(bmp.getPixel(x, y) and 0xFFFFFF)
        }
        return out.toIntArray()
    }


    data class Blob(
        val minX: Int, val minY: Int, val maxX: Int, val maxY: Int,
        val count: Int, val step: Int
    ) {
        val w get() = (maxX - minX + 1) * step
        val h get() = (maxY - minY + 1) * step
        val cx get() = (minX + maxX + 1) * step / 2
        val cy get() = (minY + maxY + 1) * step / 2
        val fill get() = count.toDouble() / ((maxX - minX + 1) * (maxY - minY + 1))
    }

    private fun isYellow(c: Int): Boolean {
        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
        return r > 200 && g in 150..235 && b < 110 && r - b > 120
    }

    private fun isWhite(c: Int): Boolean =
        Color.red(c) > 225 && Color.green(c) > 225 && Color.blue(c) > 225

    /** 반투명 파란 조이스틱: 바닥색과 섞여도 '파랑이 빨강보다 확실히 큼'은 유지됨 */
    private fun isJoyBlue(c: Int): Boolean {
        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
        return b > 90 && b - r > 45 && b >= g - 8
    }

    /** 일정 간격으로 샘플링한 격자에서 조건에 맞는 칸들의 연결 덩어리를 구함 */
    private fun blobs(
        bmp: Bitmap, x0: Int, y0: Int, x1: Int, y1: Int, step: Int, pred: (Int) -> Boolean
    ): List<Blob> {
        val gx0 = x0 / step; val gy0 = y0 / step
        val gw = (x1 - x0) / step; val gh = (y1 - y0) / step
        if (gw <= 0 || gh <= 0) return emptyList()
        val mask = BooleanArray(gw * gh)
        val row = IntArray(bmp.width)
        for (gy in 0 until gh) {
            val y = (gy0 + gy) * step
            if (y >= bmp.height) break
            bmp.getPixels(row, 0, bmp.width, 0, y, bmp.width, 1)
            for (gx in 0 until gw) {
                val x = (gx0 + gx) * step
                if (x < bmp.width && pred(row[x])) mask[gy * gw + gx] = true
            }
        }
        val seen = BooleanArray(gw * gh)
        val queue = IntArray(gw * gh)
        val out = ArrayList<Blob>()
        for (start in mask.indices) {
            if (!mask[start] || seen[start]) continue
            var head = 0; var tail = 0
            queue[tail++] = start; seen[start] = true
            var minX = Int.MAX_VALUE; var minY = Int.MAX_VALUE; var maxX = -1; var maxY = -1
            while (head < tail) {
                val i = queue[head++]
                val x = i % gw; val y = i / gw
                if (x < minX) minX = x; if (x > maxX) maxX = x
                if (y < minY) minY = y; if (y > maxY) maxY = y
                if (x > 0) { val n = i - 1; if (mask[n] && !seen[n]) { seen[n] = true; queue[tail++] = n } }
                if (x < gw - 1) { val n = i + 1; if (mask[n] && !seen[n]) { seen[n] = true; queue[tail++] = n } }
                if (y > 0) { val n = i - gw; if (mask[n] && !seen[n]) { seen[n] = true; queue[tail++] = n } }
                if (y < gh - 1) { val n = i + gw; if (mask[n] && !seen[n]) { seen[n] = true; queue[tail++] = n } }
            }
            if (tail >= 6) out.add(Blob(minX + gx0, minY + gy0, maxX + gx0, maxY + gy0, tail, step))
        }
        return out
    }

    /** 노란 가로 버튼(플레이 계열)의 중심. 없으면 null */
    fun findPlayButton(bmp: Bitmap): Pair<Int, Int>? {
        val W = bmp.width; val H = bmp.height
        val step = maxOf(4, W / 400)
        val cands = blobs(bmp, 0, (H * 0.40).toInt(), W, H, step, ::isYellow).filter { b ->
            val aspect = b.w.toDouble() / b.h
            b.w >= W * 0.09 && b.h >= H * 0.05 && aspect in 1.8..7.0 && b.fill >= 0.45
        }
        // 안에 흰 글씨가 있는 것만
        val withText = cands.filter { b ->
            var white = 0; var total = 0
            var y = b.minY * step
            while (y <= b.maxY * step && y < H) {
                var x = b.minX * step
                while (x <= b.maxX * step && x < W) {
                    total++; if (isWhite(bmp.getPixel(x, y))) white++
                    x += step
                }
                y += step
            }
            total > 0 && white.toDouble() / total in 0.02..0.5
        }
        return withText.maxByOrNull { it.count }?.let { it.cx to it.cy }
    }

    /** 왼쪽 아래 파란 조이스틱의 (중심 x, 중심 y, 반지름). 없으면 null */
    fun findJoystick(bmp: Bitmap): Triple<Int, Int, Int>? {
        val W = bmp.width; val H = bmp.height
        val step = maxOf(3, W / 500)
        // 조이스틱은 항상 화면 왼쪽 아래 → 왼쪽 35%, 아래 60%만 탐색
        return blobs(bmp, 0, (H * 0.40).toInt(), (W * 0.35).toInt(), H, step, ::isJoyBlue)
            .filter { b ->
                val aspect = b.w.toDouble() / b.h
                aspect in 0.8..1.25 && b.fill in 0.55..0.92 &&
                    b.h >= H * 0.05 && b.h <= H * 0.22 &&
                    b.cx < W * 0.30 && b.cy > H * 0.62 &&
                    ringClear(bmp, b)
            }
            .maxByOrNull { it.count }
            ?.let { Triple(it.cx, it.cy, maxOf(it.w, it.h) / 2) }
    }

    /** 동그라미 바깥(반지름 1.7배)은 파랗지 않아야 함 → 물·파란 바닥 같은 넓은 파란 영역 제외 */
    private fun ringClear(bmp: Bitmap, b: Blob): Boolean {
        val r = maxOf(b.w, b.h) / 2.0 * 1.7
        var hit = 0; var tot = 0
        for (k in 0 until 24) {
            val a = 2 * Math.PI * k / 24
            val x = (b.cx + r * Math.cos(a)).toInt(); val y = (b.cy + r * Math.sin(a)).toInt()
            if (x in 0 until bmp.width && y in 0 until bmp.height) {
                tot++; if (isJoyBlue(bmp.getPixel(x, y))) hit++
            }
        }
        return tot == 0 || hit.toDouble() / tot < 0.35
    }

    /** 상대 체력바: 진한 빨강 가는 가로 막대 */
    private fun isEnemyRed(c: Int): Boolean {
        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
        return r > 195 && g < 75 && b < 95 && r - g > 140
    }

    /** 체력바 전체(남은 빨강 + 깎인 어두운 빨강). 체력이 줄어도 막대 가운데가 흔들리지 않게 */
    private fun isEnemyBar(c: Int): Boolean {
        if (isEnemyRed(c)) return true
        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
        return r in 100..195 && g < 45 && b < 70 && r - g > 70
    }

    /** 상대 브롤러 위치들 (체력바 바로 아래 몸통 중심). 위쪽 상대 초상화·오른쪽 아래 공격 버튼 영역은 제외 */
    fun findEnemies(bmp: Bitmap): List<Pair<Int, Int>> {
        val W = bmp.width; val H = bmp.height
        val step = maxOf(1, W / 1300)
        return blobs(bmp, 0, (H * 0.03).toInt(), W, (H * 0.97).toInt(), step, ::isEnemyBar)
            .filter { b ->
                val aspect = b.w.toDouble() / b.h
                b.w >= W * 0.015 && b.h <= H * 0.03 && aspect >= 3.0 && b.fill >= 0.5 &&
                    !portraitFrame(bmp, b) &&                       // 3대3 위쪽 초상화 테두리
                    !(b.cx > W * 0.86 && b.cy > H * 0.68) &&       // 공격 버튼
                    whiteAbove(bmp, b) >= 0.03 &&                   // 체력 숫자
                    !crateBelow(bmp, b)
            }
            .sortedByDescending { it.count }
            .take(5)
            .map { it.cx to (it.cy + H * 0.075).toInt() }
    }

    /** 기억해 둔 자리에 조이스틱(반투명 파랑)이 있는지: 손잡이 안쪽 점들의 절반 이상이 파랑이면 있음 */
    fun joyAt(bmp: Bitmap, cx: Int, cy: Int, r: Int): Boolean {
        val rr = r * 0.6
        var hit = 0; var tot = 0
        for (iy in -3..3) for (ix in -3..3) {
            if (ix * ix + iy * iy > 9) continue
            val x = (cx + rr * ix / 3).toInt(); val y = (cy + rr * iy / 3).toInt()
            if (x in 0 until bmp.width && y in 0 until bmp.height) {
                tot++; if (isJoyBlue(bmp.getPixel(x, y))) hit++
            }
        }
        return tot > 0 && hit.toDouble() / tot >= 0.45
    }

    /** 돌고 있는 동안: 손잡이가 손가락을 따라 움직이므로 기억한 자리 주변(반경 R)에서만 찾음 */
    /** 누른 뒤 가운데에 남는 어두운 남색 받침 (9, 47, 86) */
    private fun isJoyBase(c: Int): Boolean {
        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
        return r < 40 && g in 30..80 && b in 65..140 && b - r > 50 && b - g > 20
    }

    /**
     * 기억한 자리 주변(반경 R)에 조이스틱이 있는지. 누르면 손잡이는 밀려나고 가운데엔 어두운 받침이 남으므로
     * 모양은 보지 않고 '손잡이 파랑 + 받침 남색' 점 개수만 셈.
     */
    fun joyNear(bmp: Bitmap, cx: Int, cy: Int, R: Int, jr: Int): Boolean {
        val step = maxOf(3, bmp.width / 500)
        val x0 = (cx - R).coerceAtLeast(0); val y0 = (cy - R).coerceAtLeast(0)
        val x1 = (cx + R).coerceAtMost(bmp.width); val y1 = (cy + R).coerceAtMost(bmp.height)
        var hit = 0
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val c = bmp.getPixel(x, y)
                if (isJoyBlue(c) || isJoyBase(c)) hit++
                x += step
            }
            y += step
        }
        val knobCells = Math.PI * jr * jr / (step * step)
        return hit >= knobCells * 0.3
    }

    /**
     * 카메라 추적용 축소 '부쉬 지도' (게임 영역만, 가로 96칸 x 세로 40칸): 1 = 부쉬, 0 = 아님, -1 = 판단 안 함.
     * 앱이 그린 원·화살표·패널은 부쉬 색이 아니라 영향을 주지 않고,
     * 내 캐릭터 주변(같이 움직이는 반투명 부쉬)과 위쪽 패널 자리는 빼서 '화면에 고정된 것'이 섞이지 않게 함.
     */
    const val TW = 96
    const val TH = 40
    fun thumb(bmp: Bitmap, vl: Int, vr: Int): IntArray {
        val H = bmp.height
        val y0 = (H * 0.08).toInt()
        val cw = (vr - vl).toFloat() / TW; val ch = (H - y0).toFloat() / TH
        val sx = (vl + vr) / 2f; val sy = H / 2f
        val out = IntArray(TW * TH)
        for (j in 0 until TH) for (i in 0 until TW) {
            val x = vl + (i + 0.5f) * cw; val y = y0 + (j + 0.5f) * ch
            out[j * TW + i] = when {
                Math.hypot((x - sx).toDouble(), (y - sy).toDouble()) < H * 0.13 -> -1
                y < H * 0.22 && x < vl + (vr - vl) * 0.35f -> -1
                isBush(bmp.getPixel(x.toInt().coerceIn(0, bmp.width - 1), y.toInt().coerceIn(0, H - 1))) -> 1
                else -> 0
            }
        }
        return out
    }

    /** 내가 부쉬 안인지: 캐릭터 둘레(고리 모양)에 부쉬(반투명 포함)가 충분히 있으면 안 */
    fun selfInBush(bmp: Bitmap, sx: Int, sy: Int): Boolean {
        val H = bmp.height
        var hit = 0; var tot = 0
        for (k in 0 until 32) {
            val a = 2 * Math.PI * k / 32
            for (rr in doubleArrayOf(0.06, 0.085, 0.11)) {
                val x = (sx + H * rr * 1.2 * Math.cos(a)).toInt(); val y = (sy + H * rr * Math.sin(a)).toInt()
                if (x in 0 until bmp.width && y in 0 until H) { tot++; if (isBush(bmp.getPixel(x, y))) hit++ }
            }
        }
        // 실제 화면 시험: 부쉬 안 0.30·0.44, 맨바닥 0.02·0.04 → 0.2를 기준으로
        return tot > 0 && hit.toDouble() / tot >= 0.2
    }

    /** 진짜 상대 체력바 위에는 흰 글씨(이름·체력 숫자)가 있음 */
    private fun whiteAbove(bmp: Bitmap, b: Blob): Double {
        val H = bmp.height
        val y0 = (b.cy - H * 0.055).toInt().coerceAtLeast(0)
        val y1 = (b.cy - b.h).coerceAtLeast(0)
        val x0 = (b.minX * b.step).coerceAtLeast(0); val x1 = ((b.maxX + 1) * b.step).coerceAtMost(bmp.width)
        var hit = 0; var tot = 0
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                tot++; if (isWhite(bmp.getPixel(x, y))) hit++
                x += 2
            }
            y += 2
        }
        return if (tot == 0) 0.0 else hit.toDouble() / tot
    }

    /** 위쪽 초상화 6칸 위치 (왼쪽 3 = 우리 팀, 오른쪽 3 = 상대 팀). 화면 높이 기준 비율 */
    fun portraitBoxes(W: Int, H: Int): List<Pair<Boolean, android.graphics.Rect>> {
        val size = (H * 0.071).toInt(); val gap = H * 0.0975; val top = (H * 0.017).toInt()
        val out = ArrayList<Pair<Boolean, android.graphics.Rect>>()
        for (i in 0 until 3) {
            val l = (H * 0.133 + gap * i).toInt()
            out.add(false to android.graphics.Rect(l, top, l + size, top + size))
        }
        for (i in 0 until 3) {
            val r = (W - H * 0.031 - gap * (2 - i)).toInt()
            out.add(true to android.graphics.Rect(r - size, top, r, top + size))
        }
        return out
    }

    // ───────── 자동 이동용 ─────────

    /** 내 브롤러 발밑 초록 고리 (화면 가운데 부근). 못 찾으면 null */
    private fun isSelfGreen(c: Int): Boolean {
        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
        return g > 150 && r < 140 && g - r > 60 && g - b > 40
    }

    fun findSelf(bmp: Bitmap): Pair<Int, Int>? {
        val W = bmp.width; val H = bmp.height
        val step = maxOf(2, W / 600)
        return blobs(bmp, (W * 0.2).toInt(), (H * 0.2).toInt(), (W * 0.8).toInt(), (H * 0.9).toInt(), step, ::isSelfGreen)
            .filter { b -> b.w in (H * 0.04).toInt()..(H * 0.25).toInt() && b.w >= b.h }
            .maxByOrNull { it.count }
            ?.let { it.cx to it.cy }
    }

    /** 부쉬: 청록 부쉬(유령 맵 등) 또는 진한 초록 부쉬 */
    private fun isBush(c: Int): Boolean {
        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
        val teal = r < 45 && g in 110..180 && b in 140..205 && b > g
        val green = r < 70 && g in 115..215 && b < 70 && g - r > 90 && g - b > 90   // 쇼다운 맵 부쉬 (0~10, 157~196, 0~13)
        // 내가 들어가 있는 부쉬는 반투명해짐: 어두운 청록 (40~53, 80~113, 88~121)
        val faded = r < 65 && g in 70..130 && b in 55..130 && g - r > 40 && kotlin.math.abs(g - b) < 60
        return teal || green || faded || nearAny(c, learnedBush, 60)
    }

    /** 화면 속 부쉬 덩어리들 (중심 x, y, 반지름, 화면 가장자리에 걸쳤는지) */
    data class Bush(val x: Int, val y: Int, val r: Int, val edge: Boolean)

    fun findBushes(bmp: Bitmap): List<Bush> {
        val W = bmp.width; val H = bmp.height
        val step = maxOf(3, W / 330)
        val minCells = ((W / step) * (H / step) * 0.0025).toInt().coerceAtLeast(8)
        return blobs(bmp, 0, (H * 0.10).toInt(), W, H, step, ::isBush)
            .filter { b ->
                b.count >= minCells &&
                    !(b.cx < W * 0.30 && b.cy > H * 0.62) &&   // 조이스틱 자리
                    !(b.cx > W * 0.72 && b.cy > H * 0.60)      // 공격 버튼 자리
            }
            .map { b ->
                val edge = b.minX * step <= step * 2 || (b.maxX + 1) * step >= W - step * 2 ||
                    b.minY * step <= H * 0.10 + step * 2 || (b.maxY + 1) * step >= H - step * 2
                Bush(b.cx, b.cy, maxOf(b.w, b.h) / 2, edge)
            }
    }

    /** 독구름: 연한 초록 구름 (148, 229, 134). 작은 구름 조각들이 흩어져 있음 */
    private fun isGas(c: Int): Boolean {
        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
        return g > 195 && r in 110..200 && b in 95..185 && g - r > 40 && g - b > 35
    }

    /** 벽: 분홍 상자 윗면(200~240, 15~60, 114~150)과 어두운 옆면(105, 21, 80) */
    private fun isWall(c: Int): Boolean {
        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
        return (r > 170 && g < 80 && b in 95..175 && r - b > 45) || (r in 90..135 && g < 40 && b in 60..105) ||
            nearAny(c, learnedWall, 60)
    }

    /** 화면을 훑어 조건에 맞는 점들 (게임 영역만, 내 캐릭터·위쪽 패널 자리 제외) */
    fun points(bmp: Bitmap, vl: Int, vr: Int, sx: Int, sy: Int, step: Int, kind: Int): List<Long> {
        val H = bmp.height
        val out = ArrayList<Long>()
        val ex = H * 0.06
        val row = IntArray(bmp.width)
        var y = (H * 0.08).toInt()
        while (y < H) {
            bmp.getPixels(row, 0, bmp.width, 0, y, bmp.width, 1)
            var x = vl
            while (x < vr) {
                val c = row[x]
                val ok = when (kind) { 0 -> isGas(c); else -> isWall(c) }
                if (ok && Math.hypot((x - sx).toDouble(), (y - sy).toDouble()) > ex &&
                    !(y < H * 0.22 && x < vl + (vr - vl) * 0.35)) out.add((x.toLong() shl 32) or y.toLong())
                x += step
            }
            y += step
        }
        return out
    }

    /** 파워 큐브 상자: 체력바 아래에 주황 상자 면이 넓게 있음 (상대는 거의 없음) */
    private fun crateBelow(bmp: Bitmap, b: Blob): Boolean {
        val H = bmp.height
        val y0 = (b.cy + H * 0.02).toInt(); val y1 = (b.cy + H * 0.08).toInt().coerceAtMost(H)
        val x0 = (b.minX * b.step).coerceAtLeast(0); val x1 = ((b.maxX + 1) * b.step).coerceAtMost(bmp.width)
        var hit = 0; var tot = 0
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val c = bmp.getPixel(x, y)
                tot++
                if (Color.red(c) > 200 && Color.green(c) in 110..185 && Color.blue(c) < 140) hit++
                x += 3
            }
            y += 3
        }
        return tot > 0 && hit.toDouble() / tot >= 0.10
    }

    /** 초상화 테두리: 가로 빨간 선 양 끝 아래로 빨간 세로선이 이어짐 */
    private fun portraitFrame(bmp: Bitmap, b: Blob): Boolean {
        val H = bmp.height
        if (b.cy > H * 0.15) return false
        val y = (b.cy + H * 0.035).toInt().coerceAtMost(H - 1)
        val l = (b.minX * b.step + 2).coerceIn(0, bmp.width - 1)
        val r = ((b.maxX + 1) * b.step - 3).coerceIn(0, bmp.width - 1)
        return isEnemyBar(bmp.getPixel(l, y)) && isEnemyBar(bmp.getPixel(r, y))
    }

    /** 게임 화면 영역 (양옆 검은 띠 제외). 조이스틱이 있는 아래쪽은 빼고 위·가운데 줄로 판단 */
    fun viewport(bmp: Bitmap): Pair<Int, Int> {
        val W = bmp.width; val H = bmp.height
        fun lit(x: Int): Boolean {
            var s = 0; var n = 0
            var y = (H * 0.12).toInt()
            while (y < H * 0.6) { val c = bmp.getPixel(x, y); s += Color.red(c) + Color.green(c) + Color.blue(c); n++; y += H / 25 }
            return s / maxOf(n, 1) > 60
        }
        var l = 0; while (l < W / 3 && !lit(l)) l += 4
        var r = W - 1; while (r > W * 2 / 3 && !lit(r)) r -= 4
        return l to r
    }

    /** 부쉬 칸 판정용 점들: 화면을 촘촘히 훑어 부쉬 색인 점만 (내 캐릭터 주변·HUD 제외) */
    fun bushPoints(bmp: Bitmap, vx0: Int, vx1: Int, selfX: Int, selfY: Int, step: Int): List<Long> {
        val H = bmp.height
        val out = ArrayList<Long>()
        val ex = H * 0.045      // 캐릭터 몸만 빼고 (주변 반투명 부쉬는 포함)
        val row = IntArray(bmp.width)
        var y = (H * 0.08).toInt()
        while (y < H) {
            bmp.getPixels(row, 0, bmp.width, 0, y, bmp.width, 1)
            var x = vx0
            while (x < vx1) {
                if (isBush(row[x]) && Math.hypot((x - selfX).toDouble(), (y - selfY).toDouble()) > ex)
                    out.add((x.toLong() shl 32) or y.toLong())
                x += step
            }
            y += step
        }
        return out
    }
}
