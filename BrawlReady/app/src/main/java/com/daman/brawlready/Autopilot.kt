package com.daman.brawlready

import android.os.SystemClock
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * 친선전 설명용 자동 이동 두뇌.
 *  1) 카메라 추적: 부쉬는 움직이지 않으므로, 프레임 사이 부쉬가 화면에서 밀린 만큼 = 카메라가 움직인 만큼
 *  2) 부쉬 기억: 화면 위치 + 카메라 위치 = 맵 위치로 바꿔 저장 (화면 밖으로 나가도 기억)
 *  3) 판단 순서: 독구름 피하기 > 상대와 거리 유지 > 부쉬로 이동 > 부쉬 안에서 대기
 * 결과는 조이스틱 방향(라디안) 또는 null(멈춤).
 */
class Autopilot {

    class MapBush(var x: Float, var y: Float, var r: Float, var seen: Int)

    // 카메라 위치(맵 좌표 = 화면 좌표 + cam)
    var camX = 0f; private set
    var camY = 0f; private set
    val bushes = ArrayList<MapBush>()

    private var prevBush: List<Detector.Bush> = emptyList()
    private var prevEnemy: Pair<Float, Float>? = null      // 맵 좌표
    private var enemyVx = 0f; private var enemyVy = 0f
    private var lastT = 0L

    // 막힘 감지
    private var lastMoveCheck = 0L
    private var camAtCheck = 0f to 0f
    private var detourUntil = 0L
    private var detourSign = 1

    // 설명용 표시값
    var mode = "대기"; private set
    var target: Pair<Float, Float>? = null; private set     // 화면 좌표
    var self: Pair<Float, Float> = 0f to 0f; private set
    var dir: Double? = null; private set
    var keepDist = 0f; private set

    fun reset() {
        camX = 0f; camY = 0f; bushes.clear(); prevBush = emptyList(); prevEnemy = null
        enemyVx = 0f; enemyVy = 0f; lastT = 0L; mode = "대기"; target = null; dir = null
    }

    /**
     * @param W,H 화면 크기, keepRatio 상대와 유지할 거리(화면 높이 비율)
     */
    fun update(
        W: Int, H: Int, selfPos: Pair<Int, Int>?, enemies: List<Pair<Int, Int>>,
        bushNow: List<Detector.Bush>, gas: List<Pair<Int, Int>>, keepRatio: Float
    ): Double? {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastT == 0L) 0f else ((now - lastT) / 1000f).coerceIn(0.01f, 0.5f)
        lastT = now
        val sx = selfPos?.first?.toFloat() ?: W * 0.5f
        val sy = selfPos?.second?.toFloat() ?: H * 0.55f
        self = sx to sy
        keepDist = H * keepRatio

        trackCamera(bushNow, W)
        rememberBushes(bushNow)

        // ── 1) 독구름: 가까운 독 점들의 무게중심 반대쪽으로
        val danger = H * 0.24f
        val nearGas = gas.filter { hypot(it.first - sx, it.second - sy) < danger }
        if (nearGas.size >= 2) {
            val gx = nearGas.map { it.first }.average().toFloat()
            val gy = nearGas.map { it.second }.average().toFloat()
            mode = "독구름 피하는 중"
            target = (sx + (sx - gx)) to (sy + (sy - gy))
            return finish(atan2((sy - gy).toDouble(), (sx - gx).toDouble()), now)
        }

        // ── 2) 상대: 가장 가까운 상대와 거리 유지
        val foe = enemies.minByOrNull { hypot(it.first - sx, it.second - sy) }
        if (foe != null) {
            val fx = foe.first.toFloat(); val fy = foe.second.toFloat()
            // 상대 이동 속도 (맵 좌표로 계산해야 카메라 움직임이 섞이지 않음)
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
                // 상대에게서 멀어지는 방향 + 상대가 다가오는 방향(같은 쪽으로 물러남)
                var ax = (sx - fx) / d.coerceAtLeast(1f)
                var ay = (sy - fy) / d.coerceAtLeast(1f)
                val v = hypot(enemyVx, enemyVy)
                if (v > H * 0.05f) { ax += enemyVx / v * 0.6f; ay += enemyVy / v * 0.6f }
                mode = "상대와 거리 벌리는 중"
                return finish(atan2(ay.toDouble(), ax.toDouble()), now)
            }
            if (d < keepDist * 1.25f) { mode = "상대와 거리 유지"; return finish(null, now) }
            // 충분히 멀면 아래(부쉬)로 이어감
        } else {
            prevEnemy = null; enemyVx = 0f; enemyVy = 0f
        }

        // ── 3) 부쉬로 이동 (기억한 부쉬 중 가장 가까운 것)
        val best = bushes.minByOrNull { hypot(it.x - camX - sx, it.y - camY - sy) }
        if (best != null) {
            val bx = best.x - camX; val by = best.y - camY
            target = bx to by
            val d = hypot(bx - sx, by - sy)
            if (d < maxOf(best.r * 0.45f, H * 0.03f)) { mode = "부쉬 안에서 대기"; return finish(null, now) }
            mode = "부쉬로 이동 중"
            return finish(atan2((by - sy).toDouble(), (bx - sx).toDouble()), now)
        }
        mode = "부쉬 찾는 중"; target = null
        return finish(null, now)
    }

    /** 움직이라고 했는데 0.8초 동안 카메라가 거의 안 움직였으면 벽에 막힌 것 → 0.6초 옆으로 돌아감 */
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
        } else { lastMoveCheck = 0L }
        dir = out
        return out
    }

    /** 프레임 사이 같은 부쉬끼리 짝지어 화면에서 밀린 양의 중간값 = 카메라 이동량 */
    private fun trackCamera(now: List<Detector.Bush>, W: Int) {
        val cur = now.filter { !it.edge }
        val prev = prevBush.filter { !it.edge }
        prevBush = now
        if (cur.isEmpty() || prev.isEmpty()) return
        val dxs = ArrayList<Float>(); val dys = ArrayList<Float>()
        for (c in cur) {
            val p = prev.minByOrNull { hypot((it.x - c.x).toFloat(), (it.y - c.y).toFloat()) } ?: continue
            if (hypot((p.x - c.x).toFloat(), (p.y - c.y).toFloat()) < W * 0.06f && kotlin.math.abs(p.r - c.r) < c.r * 0.3f) {
                dxs.add((p.x - c.x).toFloat()); dys.add((p.y - c.y).toFloat())
            }
        }
        if (dxs.isEmpty()) return
        dxs.sort(); dys.sort()
        camX += dxs[dxs.size / 2]; camY += dys[dys.size / 2]
    }

    private fun rememberBushes(now: List<Detector.Bush>) {
        for (b in now) {
            if (b.edge) continue
            val mx = b.x + camX; val my = b.y + camY
            val near = bushes.firstOrNull { hypot(it.x - mx, it.y - my) < maxOf(it.r, b.r.toFloat()) * 0.8f }
            if (near != null) {
                val k = 1f / (near.seen + 1).coerceAtMost(10)
                near.x += (mx - near.x) * k; near.y += (my - near.y) * k
                near.r += (b.r - near.r) * k; near.seen++
            } else if (bushes.size < 60) bushes.add(MapBush(mx, my, b.r.toFloat(), 1))
        }
    }
}
