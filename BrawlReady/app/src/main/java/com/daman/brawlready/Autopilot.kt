package com.daman.brawlready

import android.os.SystemClock
import java.util.PriorityQueue
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot

/**
 * 친선전 설명용 자동 이동 두뇌 (경로를 미리 짜고 그 길을 따라감).
 *  - 내 캐릭터는 항상 게임 화면 가운데, 카메라가 따라다님
 *  - 맵을 반 타일 크기의 칸으로 나눠 '부쉬 / 벽 / 독구름' 칸을 기억 (독구름은 한 번 보면 끝까지 위험)
 *  - 카메라 추적: 부쉬 모양을 이전 화면과 겹쳐 보고 + 기억한 지도와 맞춰 계속 보정
 *  - 목표: 독구름 근처면 안전한 칸 > 상대가 가까우면 멀리 떨어진 칸 > 깊숙한 부쉬 칸
 *  - 길 찾기: 벽·독구름은 못 지나가고 상대 근처는 비싸게 → 가장 싼 길을 미리 계산해 그리고 따라감
 *  - 부쉬에서 오래 서 있으면 잠수 경고가 뜨므로 부쉬 안에서 옆 칸으로 살짝살짝 움직임
 */
class Autopilot {

    var camX = 0f; private set
    var camY = 0f; private set
    private var camVx = 0f; private var camVy = 0f
    var cellW = 0f; private set
    var cellH = 0f; private set

    private class Cell(var bush: Int = 0, var wall: Int = 0, var seen: Int = 0, var gas: Boolean = false)
    private val cells = HashMap<Long, Cell>()
    private fun key(i: Int, j: Int) = (i.toLong() shl 32) or (j.toLong() and 0xffffffffL)
    private fun ci(k: Long) = (k shr 32).toInt()
    private fun cj(k: Long) = k.toInt()
    private fun cellOf(i: Int, j: Int) = cells[key(i, j)]
    private fun isBush(i: Int, j: Int) = cellOf(i, j)?.let { it.seen >= 2 && it.bush * 2 >= it.seen } ?: false
    private fun isWall(i: Int, j: Int) = cellOf(i, j)?.let { it.seen >= 2 && it.wall * 2 >= it.seen } ?: false
    private fun isGas(i: Int, j: Int) = cellOf(i, j)?.gas ?: false
    /** 독구름 칸에서 2칸 이내 = 위험 */
    private fun danger(i: Int, j: Int): Boolean {
        for (a in -2..2) for (b in -2..2) if (isGas(i + a, j + b)) return true
        return false
    }

    private var prevThumb: IntArray? = null
    private var lastShift = 0 to 0
    private var prevEnemy: Pair<Float, Float>? = null
    private var enemyVx = 0f; private var enemyVy = 0f
    private var lastT = 0L

    private var goal: Pair<Int, Int>? = null
    private var goalKind = ""
    private var path: List<Pair<Int, Int>> = emptyList()
    private var lastPlan = 0L
    private var lastMoveCheck = 0L
    private var camAtCheck = 0f to 0f
    private var waitSince = 0L
    private var wiggle = 0

    var mode = "대기"; private set
    var self: Pair<Float, Float> = 0f to 0f; private set
    var dir: Double? = null; private set
    var keepDist = 0f; private set
    var inBush = false; private set
    val bushCount get() = cells.count { (_, c) -> c.seen >= 2 && c.bush * 2 >= c.seen }

    fun reset() {
        camX = 0f; camY = 0f; camVx = 0f; camVy = 0f; cells.clear(); prevThumb = null; lastShift = 0 to 0
        prevEnemy = null; enemyVx = 0f; enemyVy = 0f; lastT = 0L; mode = "대기"; dir = null
        goal = null; goalKind = ""; path = emptyList(); lastPlan = 0L; waitSince = 0L
    }

    fun visibleCells(W: Int, H: Int, viewL: Int, viewR: Int, kind: Int): List<FloatArray> {
        val out = ArrayList<FloatArray>()
        if (cellW <= 0f) return out
        val i0 = floor((camX + viewL) / cellW).toInt(); val i1 = floor((camX + viewR) / cellW).toInt()
        val j0 = floor(camY / cellH).toInt(); val j1 = floor((camY + H) / cellH).toInt()
        for (i in i0..i1) for (j in j0..j1) {
            val hit = if (kind == 0) isBush(i, j) else isGas(i, j)
            if (!hit) continue
            val l = i * cellW - camX; val t = j * cellH - camY
            if (l >= viewL && l + cellW <= viewR) out.add(floatArrayOf(l, t, l + cellW, t + cellH))
        }
        return out
    }

    /** 미리 짠 경로 (화면 좌표, 내 위치부터) */
    fun pathOnScreen(): List<Pair<Float, Float>> =
        if (path.isEmpty()) emptyList()
        else listOf(self) + path.map { (i, j) -> ((i + 0.5f) * cellW - camX) to ((j + 0.5f) * cellH - camY) }

    fun goalOnScreen(): Pair<Float, Float>? = goal?.let { (i, j) -> ((i + 0.5f) * cellW - camX) to ((j + 0.5f) * cellH - camY) }

    fun update(
        W: Int, H: Int, viewL: Int, viewR: Int, enemies: List<Pair<Int, Int>>,
        bushPts: List<Long>, wallPts: List<Long>, gasPts: List<Long>, ptStep: Int,
        thumb: IntArray?, inBushNow: Boolean, keepRatio: Float
    ): Double? {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastT == 0L) 0f else ((now - lastT) / 1000f).coerceIn(0.01f, 0.5f)
        lastT = now
        cellW = H * 0.0665f / 2; cellH = H * 0.055f / 2
        val sx = (viewL + viewR) / 2f; val sy = H * 0.5f
        self = sx to sy

        val (dx, dy) = thumb?.let { trackByImage(it, (viewR - viewL).toFloat() / Detector.TW, (H * 0.92f) / Detector.TH) } ?: (0f to 0f)
        val (cx0, cy0) = correctWithMap(viewL, viewR, H, bushPts, ptStep)
        if (dt > 0f) { camVx = camVx * 0.7f + (dx + cx0) / dt * 0.3f; camVy = camVy * 0.7f + (dy + cy0) / dt * 0.3f }
        remember(viewL, viewR, H, sx, sy, bushPts, wallPts, gasPts, ptStep)

        val si = floor((sx + camX) / cellW).toInt(); val sj = floor((sy + camY) / cellH).toInt()
        inBush = inBushNow
        if (inBush) for (a in -1..1) for (b in -1..1) cells.getOrPut(key(si + a, sj + b)) { Cell() }.let { it.bush += 2; it.seen += 2 }
        keepDist = H * keepRatio * (if (inBush) 0.6f else 1f)

        val foe = enemies.minByOrNull { hypot(it.first - sx, it.second - sy) }
        var foeCell: Pair<Int, Int>? = null
        if (foe != null) {
            val mx = foe.first + camX; val my = foe.second + camY
            prevEnemy?.let { (px, py) -> if (dt > 0f) {
                enemyVx = enemyVx * 0.6f + (mx - px) / dt * 0.4f; enemyVy = enemyVy * 0.6f + (my - py) / dt * 0.4f } }
            prevEnemy = mx to my
            // 상대가 가는 쪽을 0.5초 앞서 예측한 자리를 기준으로 피함
            foeCell = floor((mx + enemyVx * 0.5f) / cellW).toInt() to floor((my + enemyVy * 0.5f) / cellH).toInt()
        } else { prevEnemy = null; enemyVx = 0f; enemyVy = 0f }
        val foeDist = foe?.let { hypot(it.first - sx, it.second - sy) } ?: Float.MAX_VALUE

        // ── 목표: 확실한 이유가 있을 때만 바꿈 (깔짝거림 방지)
        val inDanger = danger(si, sj)
        val g = goal
        val goalBad = g == null || danger(g.first, g.second) || isWall(g.first, g.second) ||
            (goalKind == "부쉬" && !isBush(g.first, g.second))
        when {
            inDanger && goalKind != "안전" -> { pickGoal(si, sj, "안전", foeCell); mode = "독구름 피하는 중" }
            foeDist < keepDist && goalKind != "도망" && !inDanger -> { pickGoal(si, sj, "도망", foeCell); mode = "상대와 거리 벌리는 중" }
            goalKind == "도망" && foeDist > keepDist * 1.3f -> { goal = null; goalKind = ""; path = emptyList() }
            goalKind == "안전" && !inDanger -> { goal = null; goalKind = ""; path = emptyList() }
            goalBad && !inBush && goalKind != "꼼지락" -> { pickGoal(si, sj, "부쉬", foeCell); mode = "부쉬로 이동 중" }
            now - lastPlan > 700 && g != null -> planTo(si, sj, g, foeCell)
        }

        // ── 부쉬 안: 기다리되 3.5초마다 옆 부쉬 칸으로 살짝 (잠수 경고 방지)
        if (inBush && !inDanger && foeDist >= keepDist) {
            if (waitSince == 0L) waitSince = now
            if (goalKind == "부쉬") { goal = null; path = emptyList(); goalKind = "" }
            if (now - waitSince > 3500 && goal == null) {
                val opts = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1).map { (a, b) -> si + a * 2 to sj + b * 2 }
                    .filter { (i, j) -> isBush(i, j) && !danger(i, j) && !isWall(i, j) }
                val pick = if (opts.isNotEmpty()) opts[wiggle++ % opts.size]
                           else listOf(si + 2 to sj, si - 2 to sj)[wiggle++ % 2]
                goal = pick; goalKind = "꼼지락"; path = listOf(pick)
                waitSince = now
            }
            if (goal == null) { mode = "부쉬 안에서 대기"; return finish(null, now) }
            if (goalKind == "꼼지락") mode = "부쉬 안에서 꼼지락 (잠수 방지)"
        } else waitSince = 0L

        // ── 경로 따라가기: 지나간 칸은 지우고, 2~3칸 앞 칸을 향해 감
        while (path.isNotEmpty()) {
            val (i, j) = path.first()
            val px = (i + 0.5f) * cellW - camX; val py = (j + 0.5f) * cellH - camY
            if (hypot(px - sx, py - sy) < cellW * 0.8f) path = path.drop(1) else break
        }
        if (path.isEmpty()) {
            if (goalKind == "꼼지락" || goalKind == "부쉬") { goal = null; goalKind = "" }
            if (!inBush && goal == null) mode = "부쉬 찾는 중"
            return finish(null, now)
        }
        val look = path[minOf(2, path.size - 1)]
        val lx = (look.first + 0.5f) * cellW - camX; val ly = (look.second + 0.5f) * cellH - camY
        return finish(atan2((ly - sy).toDouble(), (lx - sx).toDouble()), now)
    }

    /** 막힘 감지: 0.8초 동안 거의 못 움직였으면 다음 칸을 벽으로 기록하고 다시 계획 */
    private fun finish(a: Double?, now: Long): Double? {
        if (a != null) {
            if (now - lastMoveCheck > 800) {
                val moved = hypot(camX - camAtCheck.first, camY - camAtCheck.second)
                if (lastMoveCheck != 0L && moved < cellW * 0.3f && path.isNotEmpty()) {
                    val (i, j) = path.first()
                    cells.getOrPut(key(i, j)) { Cell() }.let { it.wall += 4; it.seen += 4 }
                    lastPlan = 0L
                }
                lastMoveCheck = now; camAtCheck = camX to camY
            }
        } else lastMoveCheck = 0L
        dir = a
        return a
    }

    private fun stepCost(i: Int, j: Int, foe: Pair<Int, Int>?, allowDanger: Boolean): Float {
        if (isWall(i, j)) return Float.MAX_VALUE
        if (!allowDanger && danger(i, j)) return Float.MAX_VALUE
        var c = if (cellOf(i, j) == null) 1.4f else 1f
        if (isBush(i, j)) c *= 0.8f
        foe?.let { (fi, fj) ->
            val d = hypot((i - fi).toFloat(), (j - fj).toFloat())
            if (d < 10f) c += (10f - d) * 0.6f
        }
        return c
    }

    private class Node(val k: Long, val d: Float) : Comparable<Node> { override fun compareTo(other: Node) = d.compareTo(other.d) }

    private fun neighbors(i: Int, j: Int, d: Float, foe: Pair<Int, Int>?, allowDanger: Boolean, f: (Long, Float) -> Unit) {
        for (a in -1..1) for (b in -1..1) {
            if (a == 0 && b == 0) continue
            if (a != 0 && b != 0 && (isWall(i + a, j) || isWall(i, j + b))) continue
            val c = stepCost(i + a, j + b, foe, allowDanger)
            if (c == Float.MAX_VALUE) continue
            f(key(i + a, j + b), d + c * (if (a != 0 && b != 0) 1.414f else 1f))
        }
    }

    /** 내 칸에서 퍼져 나가며 조건에 가장 맞는 칸을 목표로, 그 길을 저장 */
    private fun pickGoal(si: Int, sj: Int, kind: String, foe: Pair<Int, Int>?) {
        val start = key(si, sj)
        val allowDanger = kind == "안전"
        val dist = HashMap<Long, Float>(); val prev = HashMap<Long, Long>()
        val pq = PriorityQueue<Node>()
        dist[start] = 0f; pq.add(Node(start, 0f))
        var found: Long? = null; var bestScore = -Float.MAX_VALUE; var expanded = 0
        while (pq.isNotEmpty() && expanded < 5000) {
            val n = pq.poll()!!
            if (n.d > (dist[n.k] ?: Float.MAX_VALUE)) continue
            expanded++
            val i = ci(n.k); val j = cj(n.k)
            var stop = false
            when (kind) {
                "안전" -> if (!danger(i, j)) {
                    val s = -n.d + (if (isBush(i, j)) 3f else 0f)
                    if (s > bestScore) { bestScore = s; found = n.k }
                    if (n.d > (dist[found!!] ?: 0f) + 4f) stop = true
                }
                "도망" -> if (foe != null && n.d > 3f) {
                    val s = hypot((i - foe.first).toFloat(), (j - foe.second).toFloat()) - n.d * 0.5f + (if (isBush(i, j)) 3f else 0f)
                    if (s > bestScore) { bestScore = s; found = n.k }
                    if (n.d > 18f) stop = true
                }
                "부쉬" -> if (isBush(i, j)) {
                    val deep = listOf(isBush(i + 1, j), isBush(i - 1, j), isBush(i, j + 1), isBush(i, j - 1)).count { it } >= 3
                    val s = -n.d - (if (deep) 0f else 3f)
                    if (s > bestScore) { bestScore = s; found = n.k }
                    if (deep) stop = true
                }
            }
            if (stop) break
            neighbors(i, j, n.d, foe, allowDanger) { nk, nd ->
                if (nd < (dist[nk] ?: Float.MAX_VALUE)) { dist[nk] = nd; prev[nk] = n.k; pq.add(Node(nk, nd)) }
            }
        }
        val f = found
        if (f == null || f == start) { goal = null; path = emptyList(); goalKind = ""; lastPlan = SystemClock.uptimeMillis(); return }
        goal = ci(f) to cj(f); goalKind = kind
        path = trace(prev, start, f)
        lastPlan = SystemClock.uptimeMillis()
    }

    /** 목표는 그대로, 길만 다시 계산 (지도가 바뀌었을 수 있으니 0.7초마다) */
    private fun planTo(si: Int, sj: Int, g: Pair<Int, Int>, foe: Pair<Int, Int>?) {
        val start = key(si, sj); val target = key(g.first, g.second)
        val allowDanger = goalKind == "안전"
        val dist = HashMap<Long, Float>(); val prev = HashMap<Long, Long>()
        val pq = PriorityQueue<Node>()
        dist[start] = 0f; pq.add(Node(start, 0f))
        var expanded = 0
        while (pq.isNotEmpty() && expanded < 5000) {
            val n = pq.poll()!!
            if (n.k == target) break
            if (n.d > (dist[n.k] ?: Float.MAX_VALUE)) continue
            expanded++
            neighbors(ci(n.k), cj(n.k), n.d, foe, allowDanger) { nk, nd ->
                if (nd < (dist[nk] ?: Float.MAX_VALUE)) { dist[nk] = nd; prev[nk] = n.k; pq.add(Node(nk, nd)) }
            }
        }
        path = if (dist.containsKey(target)) trace(prev, start, target) else emptyList()
        if (path.isEmpty()) { goal = null; goalKind = "" }
        lastPlan = SystemClock.uptimeMillis()
    }

    private fun trace(prev: Map<Long, Long>, start: Long, end: Long): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        var k = end
        var guard = 0
        while (k != start && guard++ < 5000) { out.add(ci(k) to cj(k)); k = prev[k] ?: break }
        out.reverse()
        return out
    }

    private fun trackByImage(cur: IntArray, cw: Float, ch: Float): Pair<Float, Float> {
        val prev = prevThumb
        prevThumb = cur
        if (prev == null) return 0f to 0f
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
        if (bestC == Int.MAX_VALUE) { lastShift = 0 to 0; return 0f to 0f }
        if (bestC > 60) for (sy in -16..16 step 2) for (sx in -16..16 step 2) {
            val c = cost(sx, sy); if (c < bestC) { bestC = c; best = sx to sy }
        }
        lastShift = best
        val dx = -best.first * cw; val dy = -best.second * ch
        camX += dx; camY += dy
        return dx to dy
    }

    private fun correctWithMap(viewL: Int, viewR: Int, H: Int, pts: List<Long>, step: Int): Pair<Float, Float> {
        if (cellW <= 0f || step <= 0 || pts.isEmpty()) return 0f to 0f
        val gw = (viewR / step) + 2; val gh = (H / step) + 2
        val grid = IntArray(gw * gh)
        for (p in pts) grid[(p.toInt() / step).coerceIn(0, gh - 1) * gw + ((p shr 32).toInt() / step).coerceIn(0, gw - 1)]++
        val sum = IntArray((gw + 1) * (gh + 1))
        for (y in 0 until gh) for (x in 0 until gw)
            sum[(y + 1) * (gw + 1) + x + 1] = grid[y * gw + x] + sum[y * (gw + 1) + x + 1] + sum[(y + 1) * (gw + 1) + x] - sum[y * (gw + 1) + x]
        fun rect(l: Float, t: Float, r: Float, b: Float): Int {
            val x0 = (l / step).toInt().coerceIn(0, gw); val x1 = (r / step).toInt().coerceIn(0, gw)
            val y0 = (t / step).toInt().coerceIn(0, gh); val y1 = (b / step).toInt().coerceIn(0, gh)
            if (x1 <= x0 || y1 <= y0) return 0
            return sum[y1 * (gw + 1) + x1] - sum[y0 * (gw + 1) + x1] - sum[y1 * (gw + 1) + x0] + sum[y0 * (gw + 1) + x0]
        }
        val sure = cells.filter { (_, c) -> c.seen >= 4 && c.bush * 3 >= c.seen * 2 }.keys.map { ci(it) to cj(it) }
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
            val (s, n) = score(a * cellW / 2, b * cellH / 2)
            if (n >= 12 && s > bestS) { bestS = s; best = a * cellW / 2 to b * cellH / 2 }
        }
        if (bestS - base < 0.06f) return 0f to 0f
        camX += best.first; camY += best.second
        return best
    }

    private fun remember(viewL: Int, viewR: Int, H: Int, sx: Float, sy: Float,
                         bushPts: List<Long>, wallPts: List<Long>, gasPts: List<Long>, step: Int) {
        if (cellW <= 0f || step <= 0) return
        fun count(pts: List<Long>): HashMap<Long, Int> {
            val m = HashMap<Long, Int>()
            for (p in pts) {
                val k = key(floor(((p shr 32).toInt() + camX) / cellW).toInt(), floor((p.toInt() + camY) / cellH).toInt())
                m[k] = (m[k] ?: 0) + 1
            }
            return m
        }
        val b = count(bushPts); val w = count(wallPts); val g = count(gasPts)
        val expected = (cellW / step) * (cellH / step)
        val i0 = floor((viewL + camX) / cellW).toInt() + 1; val i1 = floor((viewR + camX) / cellW).toInt() - 1
        val j0 = floor((H * 0.08f + camY) / cellH).toInt() + 1; val j1 = floor((H + camY) / cellH).toInt() - 1
        val ex = H * 0.06f + cellW
        for (i in i0..i1) for (j in j0..j1) {
            val cx = (i + 0.5f) * cellW - camX; val cy = (j + 0.5f) * cellH - camY
            if (hypot(cx - sx, cy - sy) < ex) continue
            val k = key(i, j)
            val c = cells.getOrPut(k) { Cell() }
            c.seen++
            if ((b[k] ?: 0) >= expected * 0.5f) c.bush++
            if ((w[k] ?: 0) >= expected * 0.4f) c.wall++
            if ((g[k] ?: 0) >= expected * 0.25f) c.gas = true
            if (c.seen > 40) { c.seen /= 2; c.bush /= 2; c.wall /= 2 }
        }
        if (cells.size > 30000) cells.entries.removeIf { it.value.bush == 0 && it.value.wall == 0 && !it.value.gas }
    }
}
