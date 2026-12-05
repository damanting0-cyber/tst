package com.daman.brawlready

import android.os.SystemClock
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot

/**
 * 친선전 설명용 자동 이동 두뇌.
 *  - 내 캐릭터는 항상 게임 화면 가운데 (카메라가 따라다님)
 *  - 부쉬는 정사각형 타일의 모임 → 맵을 반 타일 크기의 칸으로 나눠 '부쉬 칸'을 기억
 *  - 카메라 추적: 움직이지 않는 부쉬 덩어리가 화면에서 밀린 양 = 카메라(=내 캐릭터) 이동량
 *  - 판단 순서: 독구름 피하기 > 상대와 거리 유지 > 부쉬 깊숙한 칸으로 이동 > 부쉬 안에서 대기
 */
class Autopilot {

    // 카메라 위치(맵 좌표 = 화면 좌표 + cam)
    var camX = 0f; private set
    var camY = 0f; private set
    private var camVx = 0f; private var camVy = 0f        // 화면 px/초 (내 이동 속도 추정)

    // 칸 크기: 타일(가로 ≈ 0.0665H, 세로 ≈ 0.055H — 비스듬한 시점이라 세로가 짧음)의 절반
    var cellW = 0f; private set
    var cellH = 0f; private set

    private class Cell(var hit: Int = 0, var seen: Int = 0)
    private val cells = HashMap<Long, Cell>()
    private fun key(i: Int, j: Int) = (i.toLong() shl 32) or (j.toLong() and 0xffffffffL)
    private fun isBushCell(i: Int, j: Int): Boolean {
        val c = cells[key(i, j)] ?: return false
        return c.seen >= 2 && c.hit * 2 >= c.seen
    }

    private var prevBush: List<Detector.Bush> = emptyList()
    private var prevThumb: IntArray? = null
    private var lastShift = 0 to 0
    private var prevEnemy: Pair<Float, Float>? = null
    private var enemyVx = 0f; private var enemyVy = 0f
    private var lastT = 0L

    private var lastMoveCheck = 0L
    private var camAtCheck = 0f to 0f
    private var detourUntil = 0L
    private var detourSign = 1

    // 설명용
    var mode = "대기"; private set
    var target: Pair<Float, Float>? = null; private set
    var self: Pair<Float, Float> = 0f to 0f; private set
    var dir: Double? = null; private set
    var keepDist = 0f; private set
    var inBush = false; private set
    var correction = 0f to 0f; private set
    val bushCount get() = cells.count { (k, c) -> c.seen >= 2 && c.hit * 2 >= c.seen }

    fun reset() {
        camX = 0f; camY = 0f; camVx = 0f; camVy = 0f; cells.clear(); prevBush = emptyList(); prevThumb = null; lastShift = 0 to 0
        prevEnemy = null; enemyVx = 0f; enemyVy = 0f; lastT = 0L; mode = "대기"; target = null; dir = null
    }

    /** 화면에 보이는 부쉬 칸들 (화면 좌표의 사각형: 왼, 위, 오른, 아래) */
    fun visibleBushCells(W: Int, H: Int, viewL: Int = 0, viewR: Int = W): List<FloatArray> {
        val out = ArrayList<FloatArray>()
        if (cellW <= 0f) return out
        val i0 = floor(camX / cellW).toInt() - 1; val i1 = floor((camX + W) / cellW).toInt() + 1
        val j0 = floor(camY / cellH).toInt() - 1; val j1 = floor((camY + H) / cellH).toInt() + 1
        for (i in i0..i1) for (j in j0..j1) if (isBushCell(i, j)) {
            val l = i * cellW - camX; val t = j * cellH - camY
            if (l >= viewL && l + cellW <= viewR) out.add(floatArrayOf(l, t, l + cellW, t + cellH))
        }
        return out
    }

    /** 예상 경로: 지금 방향으로 1.5초 갔을 때 지나갈 점들 (목표가 있으면 목표까지) */
    fun predictedPath(H: Int): List<Pair<Float, Float>> {
        val d = dir ?: return emptyList()
        val (sx, sy) = self
        val speed = maxOf(hypot(camVx, camVy), H * 0.25f)        // 모르면 대략 초당 화면 높이의 1/4
        var len = speed * 1.5f
        target?.let { (tx, ty) -> if (mode.contains("부쉬로")) len = minOf(len, hypot(tx - sx, ty - sy)) }
        val n = 10
        return (1..n).map { k ->
            val s = len * k / n
            (sx + s * Math.cos(d).toFloat()) to (sy + s * Math.sin(d).toFloat())
        }
    }

    fun update(
        W: Int, H: Int, viewL: Int, viewR: Int, enemies: List<Pair<Int, Int>>,
        bushNow: List<Detector.Bush>, bushPts: List<Long>, ptStep: Int, thumb: IntArray?, inBushNow: Boolean,
        gas: List<Pair<Int, Int>>, keepRatio: Float
    ): Double? {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastT == 0L) 0f else ((now - lastT) / 1000f).coerceIn(0.01f, 0.5f)
        lastT = now
        cellW = H * 0.0665f / 2; cellH = H * 0.055f / 2
        val sx = (viewL + viewR) / 2f
        val sy = H * 0.5f
        self = sx to sy
        keepDist = H * keepRatio

        // 카메라 이동: 화면 전체(축소본)를 이전 화면과 겹쳐 보며 가장 잘 맞는 밀림을 찾음. 실패하면 부쉬 짝짓기
        val (dx, dy) = thumb?.let { trackByImage(it, (viewR - viewL).toFloat() / Detector.TW, (H * 0.92f) / Detector.TH) }
            ?: trackCamera(bushNow, W)
        // 기억한 부쉬 지도와 지금 화면을 맞춰 보며 오차를 계속 바로잡음
        val (cx0, cy0) = correctWithMap(viewL, viewR, H, bushPts, ptStep)
        if (dt > 0f) { camVx = camVx * 0.7f + (dx + cx0) / dt * 0.3f; camVy = camVy * 0.7f + (dy + cy0) / dt * 0.3f }
        rememberCells(viewL, viewR, H, sx, sy, bushPts, ptStep)
        inBush = inBushNow
        if (inBush) {
            // 지금 서 있는 칸과 주변 칸은 부쉬로 확인
            val si = floor((sx + camX) / cellW).toInt(); val sj = floor((sy + camY) / cellH).toInt()
            for (di in -1..1) for (dj in -1..1) cells.getOrPut(key(si + di, sj + dj)) { Cell() }.let { it.hit += 2; it.seen += 2 }
        }
        // 부쉬 안이면 상대에게 덜 보이므로 거리 유지 범위를 좁힘
        if (inBush) keepDist *= 0.6f

        // ── 1) 독구름
        val danger = H * 0.24f
        val nearGas = gas.filter { hypot(it.first - sx, it.second - sy) < danger }
        if (nearGas.size >= 2) {
            val gx = nearGas.map { it.first }.average().toFloat()
            val gy = nearGas.map { it.second }.average().toFloat()
            mode = "독구름 피하는 중"
            target = (sx + (sx - gx)) to (sy + (sy - gy))
            return finish(atan2((sy - gy).toDouble(), (sx - gx).toDouble()), now)
        }

        // ── 2) 상대와 거리 유지
        val foe = enemies.minByOrNull { hypot(it.first - sx, it.second - sy) }
        if (foe != null) {
            val fx = foe.first.toFloat(); val fy = foe.second.toFloat()
            val mx = fx + camX; val my = fy + camY
            prevEnemy?.let { (px, py) ->
                if (dt > 0f) {
                    enemyVx = enemyVx * 0.6f + (mx - px) / dt * 0.4f
                    enemyVy = enemyVy * 0.6f + (my - py) / dt * 0.4f
                }
            }
            prevEnemy = mx to my
            val d = hypot(fx - sx, fy - sy)
            target = fx to fy
            if (d < keepDist) {
                var ax = (sx - fx) / d.coerceAtLeast(1f)
                var ay = (sy - fy) / d.coerceAtLeast(1f)
                val v = hypot(enemyVx, enemyVy)
                if (v > H * 0.05f) { ax += enemyVx / v * 0.6f; ay += enemyVy / v * 0.6f }
                mode = "상대와 거리 벌리는 중"
                return finish(atan2(ay.toDouble(), ax.toDouble()), now)
            }
            if (d < keepDist * 1.25f) { mode = "상대와 거리 유지"; return finish(null, now) }
        } else { prevEnemy = null; enemyVx = 0f; enemyVy = 0f }

        // ── 3) 부쉬: 내가 서 있는 칸이 부쉬면 대기, 아니면 가장 가까운 '깊숙한' 부쉬 칸으로
        val si = floor((sx + camX) / cellW).toInt(); val sj = floor((sy + camY) / cellH).toInt()
        if (inBush || isBushCell(si, sj)) { mode = "부쉬 안에서 대기"; target = null; return finish(null, now) }
        var best: Pair<Int, Int>? = null; var bestD = Float.MAX_VALUE
        for ((k, c) in cells) {
            if (!(c.seen >= 2 && c.hit * 2 >= c.seen)) continue
            val i = (k shr 32).toInt(); val j = k.toInt()
            // 이웃 4칸 중 3칸 이상이 부쉬인 칸 = 가장자리가 아닌 깊숙한 칸
            val deep = listOf(isBushCell(i + 1, j), isBushCell(i - 1, j), isBushCell(i, j + 1), isBushCell(i, j - 1)).count { it } >= 3
            val cx = (i + 0.5f) * cellW - camX; val cy = (j + 0.5f) * cellH - camY
            val dd = hypot(cx - sx, cy - sy) * (if (deep) 1f else 1.4f)
            if (dd < bestD) { bestD = dd; best = i to j }
        }
        best?.let { (i, j) ->
            val bx = (i + 0.5f) * cellW - camX; val by = (j + 0.5f) * cellH - camY
            target = bx to by
            mode = "부쉬로 이동 중"
            return finish(atan2((by - sy).toDouble(), (bx - sx).toDouble()), now)
        }
        mode = "부쉬 찾는 중"; target = null
        return finish(null, now)
    }

    private fun finish(a: Double?, now: Long): Double? {
        var out = a
        if (a != null) {
            if (now < detourUntil) out = a + detourSign * Math.PI / 2
            else if (now - lastMoveCheck > 800) {
                val moved = hypot(camX - camAtCheck.first, camY - camAtCheck.second)
                if (lastMoveCheck != 0L && moved < 3f) {
                    detourUntil = now + 600; detourSign = -detourSign
                    out = a + detourSign * Math.PI / 2
                }
                lastMoveCheck = now; camAtCheck = camX to camY
            }
        } else lastMoveCheck = 0L
        dir = out
        return out
    }

    /**
     * 이전 축소 화면과 지금 화면을 칸 단위로 밀어 보며 차이가 가장 작은 밀림을 고름.
     * 지난번 밀림 근처(±8칸)를 먼저 보고, 잘 안 맞으면 넓게(±16칸, 2칸 간격) 다시 봄.
     */
    private fun trackByImage(cur: IntArray, cw: Float, ch: Float): Pair<Float, Float> {
        val prev = prevThumb
        prevThumb = cur
        if (prev == null) return 0f to 0f
        // 부쉬 지도끼리 겹쳐 보며 '부쉬/아님'이 어긋난 칸의 비율(0~1000)
        fun cost(sx: Int, sy: Int): Int {
            var bad = 0; var n = 0; var bushN = 0
            val tw = Detector.TW; val th = Detector.TH
            for (j in maxOf(0, -sy) until minOf(th, th - sy)) {
                val r0 = j * tw; val r1 = (j + sy) * tw
                for (i in maxOf(0, -sx) until minOf(tw, tw - sx)) {
                    val p = prev[r1 + i + sx]; val c = cur[r0 + i]
                    if (p < 0 || c < 0) continue
                    n++; if (p != c) bad++; if (c == 1) bushN++
                }
            }
            if (n < tw * th / 4 || bushN < 15) return Int.MAX_VALUE
            return bad * 1000 / n
        }
        var best = lastShift; var bestC = Int.MAX_VALUE
        for (sy in lastShift.second - 8..lastShift.second + 8) for (sx in lastShift.first - 8..lastShift.first + 8) {
            val c = cost(sx, sy); if (c < bestC) { bestC = c; best = sx to sy }
        }
        if (bestC == Int.MAX_VALUE) { lastShift = 0 to 0; return 0f to 0f }   // 부쉬가 거의 없으면 추적 보류
        if (bestC > 60) {
            for (sy in -16..16 step 2) for (sx in -16..16 step 2) {
                val c = cost(sx, sy); if (c < bestC) { bestC = c; best = sx to sy }
            }
        }
        lastShift = best
        // 화면 내용이 (sx, sy)칸만큼 밀렸다 = 카메라는 반대로 움직임
        val dx = -best.first * cw; val dy = -best.second * ch
        camX += dx; camY += dy
        return dx to dy
    }

    /** 프레임 사이 같은 부쉬끼리 짝지어 화면에서 밀린 양의 중간값 = 카메라 이동량 */
    private fun trackCamera(now: List<Detector.Bush>, W: Int): Pair<Float, Float> {
        val cur = now.filter { !it.edge }
        val prev = prevBush.filter { !it.edge }
        prevBush = now
        if (cur.isEmpty() || prev.isEmpty()) return 0f to 0f
        val dxs = ArrayList<Float>(); val dys = ArrayList<Float>()
        for (c in cur) {
            val p = prev.minByOrNull { hypot((it.x - c.x).toFloat(), (it.y - c.y).toFloat()) } ?: continue
            if (hypot((p.x - c.x).toFloat(), (p.y - c.y).toFloat()) < W * 0.06f && kotlin.math.abs(p.r - c.r) < c.r * 0.3f) {
                dxs.add((p.x - c.x).toFloat()); dys.add((p.y - c.y).toFloat())
            }
        }
        if (dxs.isEmpty()) return 0f to 0f
        dxs.sort(); dys.sort()
        val dx = dxs[dxs.size / 2]; val dy = dys[dys.size / 2]
        camX += dx; camY += dy
        return dx to dy
    }

    /**
     * 지도 맞추기: 기억한 '확실한 부쉬 칸'들이 지금 화면의 부쉬 점과 가장 잘 겹치도록
     * 카메라 위치를 반 칸 단위(±1칸)로 살짝 옮겨 봄. 확실히 더 잘 맞으면 그만큼 보정.
     */
    private fun correctWithMap(viewL: Int, viewR: Int, H: Int, pts: List<Long>, step: Int): Pair<Float, Float> {
        if (cellW <= 0f || step <= 0 || pts.isEmpty()) return 0f to 0f
        // 지금 화면 부쉬 점의 누적합 격자 (사각형 안 점 개수를 바로 구함)
        val gw = (viewR / step) + 2; val gh = (H / step) + 2
        val grid = IntArray(gw * gh)
        for (p in pts) {
            val gx = ((p shr 32).toInt() / step).coerceIn(0, gw - 1); val gy = (p.toInt() / step).coerceIn(0, gh - 1)
            grid[gy * gw + gx]++
        }
        val sum = IntArray((gw + 1) * (gh + 1))
        for (y in 0 until gh) for (x in 0 until gw)
            sum[(y + 1) * (gw + 1) + x + 1] = grid[y * gw + x] + sum[y * (gw + 1) + x + 1] + sum[(y + 1) * (gw + 1) + x] - sum[y * (gw + 1) + x]
        fun rect(l: Float, t: Float, r: Float, b: Float): Int {
            val x0 = (l / step).toInt().coerceIn(0, gw); val x1 = (r / step).toInt().coerceIn(0, gw)
            val y0 = (t / step).toInt().coerceIn(0, gh); val y1 = (b / step).toInt().coerceIn(0, gh)
            if (x1 <= x0 || y1 <= y0) return 0
            return sum[y1 * (gw + 1) + x1] - sum[y0 * (gw + 1) + x1] - sum[y1 * (gw + 1) + x0] + sum[y0 * (gw + 1) + x0]
        }
        val sure = cells.filter { (_, c) -> c.seen >= 4 && c.hit * 3 >= c.seen * 2 }.keys.map { (it shr 32).toInt() to it.toInt() }
        val expected = (cellW / step) * (cellH / step)
        fun score(ox: Float, oy: Float): Pair<Float, Int> {
            var s = 0f; var n = 0
            for ((i, j) in sure) {
                val l = i * cellW - camX - ox; val t = j * cellH - camY - oy
                if (l < viewL || l + cellW > viewR || t < H * 0.10f || t + cellH > H) continue
                s += (rect(l, t, l + cellW, t + cellH) / expected).coerceAtMost(1f); n++
            }
            return (if (n == 0) 0f else s / n) to n
        }
        val (base, n0) = score(0f, 0f)
        if (n0 < 12) return 0f to 0f
        var best = 0f to 0f; var bestS = base
        for (a in -2..2) for (b in -2..2) {
            if (a == 0 && b == 0) continue
            val ox = a * cellW / 2; val oy = b * cellH / 2
            val (s, n) = score(ox, oy)
            if (n >= 12 && s > bestS) { bestS = s; best = ox to oy }
        }
        if (bestS - base < 0.06f) return 0f to 0f
        camX += best.first; camY += best.second
        correction = best
        return best
    }

    /** 화면 안에 온전히 보이는 칸마다: 부쉬 점이 절반 넘게 차 있으면 '부쉬' 1표 */
    private fun rememberCells(viewL: Int, viewR: Int, H: Int, sx: Float, sy: Float, pts: List<Long>, step: Int) {
        if (cellW <= 0f || step <= 0) return
        val counts = HashMap<Long, Int>()
        for (p in pts) {
            val x = (p shr 32).toInt(); val y = p.toInt()
            val k = key(floor((x + camX) / cellW).toInt(), floor((y + camY) / cellH).toInt())
            counts[k] = (counts[k] ?: 0) + 1
        }
        val expected = (cellW / step) * (cellH / step)
        val i0 = floor((viewL + camX) / cellW).toInt() + 1; val i1 = floor((viewR + camX) / cellW).toInt() - 1
        val j0 = floor((H * 0.08f + camY) / cellH).toInt() + 1; val j1 = floor((H + camY) / cellH).toInt() - 1
        val ex = H * 0.045f + cellW
        for (i in i0..i1) for (j in j0..j1) {
            val cx = (i + 0.5f) * cellW - camX; val cy = (j + 0.5f) * cellH - camY
            if (hypot(cx - sx, cy - sy) < ex) continue          // 내 캐릭터에 가려진 칸은 판단 안 함
            val k = key(i, j)
            val c = cells.getOrPut(k) { Cell() }
            c.seen++
            if ((counts[k] ?: 0) >= expected * 0.5f) c.hit++
            if (c.seen > 40) { c.seen /= 2; c.hit /= 2 }     // 오래된 표는 줄여서 변화에 따라가게
        }
        if (cells.size > 20000) cells.entries.removeIf { it.value.hit == 0 }
    }
}
