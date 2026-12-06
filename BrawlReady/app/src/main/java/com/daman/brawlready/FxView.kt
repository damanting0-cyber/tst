package com.daman.brawlready

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View

/**
 * 화면 전체를 덮는 '터치 통과' 표시층.
 *  - 감지한 조이스틱 크기의 원
 *  - 앱이 지금 누르고 있는 손가락 위치(작은 정사각형, 실시간)
 *  - 누를 때 퍼지는 클릭 효과
 */
class FxView(ctx: Context) : View(ctx) {

    private val density = ctx.resources.displayMetrics.density

    /** 조이스틱 원 (없으면 r <= 0) */
    var joyX = 0f; var joyY = 0f; var joyR = 0f

    /** 손가락 위치를 알려주는 함수. null이면 표시 안 함 */
    var fingerAt: (() -> Pair<Float, Float>?)? = null

    /** 조이스틱 찾는 중: 화면 전체 점들이 물결처럼 커졌다 작아짐 */
    var loading = false
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    // 상대 표시: 속도를 추정해 감지 사이를 앞질러 예측하고, 매 화면마다 부드럽게 따라감
    private class Foe(var tx: Float, var ty: Float, var t0: Long) {
        var dx = tx; var dy = ty          // 화면에 그리는 위치
        var vx = 0f; var vy = 0f          // 초당 픽셀
        var miss = 0; var hits = 1
    }
    private val foes = ArrayList<Foe>()
    private var foeSize = 0f
    private var minHits = 2
    private var predictMs = 120f
    private val foeEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.rgb(255, 50, 120); strokeWidth = 3f * density   // 파랑을 섞어 체력바로 오인되지 않게
    }
    private val foeFill = Paint().apply { color = Color.argb(40, 255, 50, 120) }

    /** 상대 범위 원: 반지름 = 상대와 유지할 거리. 내가 그 안이면 빨강(위험), 밖이면 흰색 */
    var foeRange = 0f
    var selfX = -1f
    var selfY = -1f
    private val rangeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3.5f * density }
    private val rangeFill = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun foePos(f: Foe, now: Long): Pair<Float, Float> = f.dx to f.dy

    /** 새 감지 결과: 가까운 기존 표시와 짝지어 속도 갱신 */
    fun setEnemies(pts: List<Pair<Int, Int>>, size: Float, lerpMs: Float = 330f, missLimit: Int = 2, needHits: Int = 2) {
        minHits = needHits
        predictMs = (lerpMs * 2.5f).coerceIn(60f, 400f)
        val now = SystemClock.uptimeMillis()
        if (size > 0f) foeSize = size
        val used = HashSet<Foe>()
        for ((x, y) in pts) {
            val near = foes.filter { it !in used }.minByOrNull { Math.hypot((it.tx - x).toDouble(), (it.ty - y).toDouble()) }
            val d = near?.let { Math.hypot((it.tx - x).toDouble(), (it.ty - y).toDouble()) }
            if (near != null && d != null && d < width * 0.15) {
                val dt = ((now - near.t0) / 1000f).coerceIn(0.016f, 0.5f)
                near.vx = near.vx * 0.55f + (x - near.tx) / dt * 0.45f
                near.vy = near.vy * 0.55f + (y - near.ty) / dt * 0.45f
                near.tx = x.toFloat(); near.ty = y.toFloat(); near.t0 = now; near.miss = 0; near.hits++
                used.add(near)
            } else {
                val nf = Foe(x.toFloat(), y.toFloat(), now)
                foes.add(nf); used.add(nf)
            }
        }
        val it = foes.iterator()
        while (it.hasNext()) { val fo = it.next(); if (fo !in used && ++fo.miss >= missLimit) it.remove() }
        postInvalidateOnAnimation()
    }

    // ───── 자동 이동 설명 화면 ─────
    class AutoViz(
        val selfX: Float, val selfY: Float, val keep: Float,
        val dir: Double?, val target: Pair<Float, Float>?,
        val cells: List<FloatArray>, val gasCells: List<FloatArray>, val mode: String,
        val path: List<Pair<Float, Float>>,
        val edges: List<FloatArray> = emptyList(),
        /** 지나온 길 (화면 좌표, 오래된 것부터) */
        val trail: List<Pair<Float, Float>> = emptyList()
    )
    var auto: AutoViz? = null
        set(v) { field = v; postInvalidateOnAnimation() }
    private val autoLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 2f * density
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(8f * density, 6f * density), 0f)
    }
    private val bushPaint = Paint().apply {
        style = Paint.Style.STROKE; color = Color.argb(230, 220, 255, 220); strokeWidth = 2f * density
    }
    private val pathDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 230, 90) }
    private val bushFill = Paint().apply { color = Color.argb(45, 200, 255, 200) }
    private val selfRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 3f * density
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 4f * density; strokeCap = Paint.Cap.ROUND
    }
    private val gasPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 190, 80, 255) }
    private val modeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 0, 0, 0) }
    private val modeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 12f * density; textAlign = Paint.Align.CENTER; isFakeBoldText = true
    }

    private val pathLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.rgb(255, 230, 90); strokeWidth = 3.5f * density
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val pathGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.argb(70, 255, 230, 90); strokeWidth = 12f * density
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val trailLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 3f * density; strokeCap = Paint.Cap.ROUND
    }
    private val gasCell = Paint().apply { color = Color.argb(70, 190, 80, 255) }

    private fun drawAuto(c: Canvas, a: AutoViz) {
        for (r in a.gasCells) c.drawRect(r[0], r[1], r[2], r[3], gasCell)                  // 기억한 독구름 칸
        // 부쉬: 칸은 연하게 채우고, 붙어 있는 칸끼리는 하나로 보이게 바깥 테두리만 그림
        for (r in a.cells) c.drawRect(r[0], r[1], r[2], r[3], bushFill)
        for (e in a.edges) c.drawLine(e[0], e[1], e[2], e[3], bushPaint)
        // 지나온 길: 오래될수록 흐려지는 흰 선
        if (a.trail.size >= 2) {
            val n = a.trail.size
            for (k in 1 until n) {
                trailLine.alpha = (30 + 170 * k / n)
                c.drawLine(a.trail[k - 1].first, a.trail[k - 1].second, a.trail[k].first, a.trail[k].second, trailLine)
            }
        }
        // 미리 짠 경로: 내 위치에서 시작하는 부드러운 곡선 (칸 꺾임을 둥글게), 바깥에 은은한 빛
        if (a.path.isNotEmpty()) {
            val pts = ArrayList<Pair<Float, Float>>(a.path.size + 1)
            pts.add(a.selfX to a.selfY); pts.addAll(a.path)
            val p = android.graphics.Path()
            p.moveTo(pts[0].first, pts[0].second)
            if (pts.size == 2) p.lineTo(pts[1].first, pts[1].second) else {
                for (k in 1 until pts.size - 1) {
                    val mx = (pts[k].first + pts[k + 1].first) / 2f; val my = (pts[k].second + pts[k + 1].second) / 2f
                    p.quadTo(pts[k].first, pts[k].second, mx, my)
                }
                p.lineTo(pts.last().first, pts.last().second)
            }
            c.drawPath(p, pathGlow)
            c.drawPath(p, pathLine)
        }
        a.target?.let { (tx, ty) -> c.drawCircle(tx, ty, 12f * density, selfRing) }
        c.drawCircle(a.selfX, a.selfY, 10f * density, selfRing)                              // 내 위치 (화면 가운데)
        c.drawCircle(a.selfX, a.selfY, a.keep, autoLine)                                      // 상대와 유지할 거리
        a.dir?.let { d ->
            val L = 50f * density
            val ex = a.selfX + (L * Math.cos(d)).toFloat(); val ey = a.selfY + (L * Math.sin(d)).toFloat()
            c.drawLine(a.selfX, a.selfY, ex, ey, arrowPaint)
            val h = 12f * density
            c.drawLine(ex, ey, ex - (h * Math.cos(d - 0.5)).toFloat(), ey - (h * Math.sin(d - 0.5)).toFloat(), arrowPaint)
            c.drawLine(ex, ey, ex - (h * Math.cos(d + 0.5)).toFloat(), ey - (h * Math.sin(d + 0.5)).toFloat(), arrowPaint)
        }
        val w = modeText.measureText(a.mode) + 16f * density
        val top = a.selfY + 30f * density
        c.drawRoundRect(a.selfX - w / 2, top, a.selfX + w / 2, top + 22f * density, 8f * density, 8f * density, modeBg)
        c.drawText(a.mode, a.selfX, top + 15.5f * density, modeText)
    }

    /** 초상화 아래 브롤러 이름표 */
    class Tag(val x: Float, val y: Float, val text: String, val enemy: Boolean)
    var tags: List<Tag> = emptyList()
        set(v) { field = v; postInvalidateOnAnimation() }
    private val tagBg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tagText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 11f * density; textAlign = Paint.Align.CENTER; isFakeBoldText = true
    }

    private class Ripple(val x: Float, val y: Float, val start: Long, val big: Boolean)
    private val ripples = ArrayList<Ripple>()

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 2.5f * density
        alpha = 200
    }
    private val ringShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.BLACK; strokeWidth = 4.5f * density
        alpha = 90
    }
    private val sqFill = Paint().apply { color = Color.WHITE }
    private val sqEdge = Paint().apply {
        style = Paint.Style.STROKE; color = Color.BLACK; strokeWidth = 1.5f * density
    }
    private val rip = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.WHITE
    }
    private val ripDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    /** 클릭 효과 추가. big = 버튼 누름(크게), 아니면 조이스틱 터치(작게) */
    fun ripple(x: Float, y: Float, big: Boolean) {
        ripples.add(Ripple(x, y, SystemClock.uptimeMillis(), big))
        postInvalidateOnAnimation()
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()

        if (loading) {
            val gap = 34f * density
            val cx = width / 2f; val cy = height / 2f
            val t = now / 1000.0
            var y = gap / 2
            while (y < height) {
                var x = gap / 2
                while (x < width) {
                    val d = Math.hypot((x - cx).toDouble(), (y - cy).toDouble()) / (gap * 6)
                    val w = (Math.sin(t * 3.2 - d * 2.2) + 1) / 2          // 0~1, 가운데서 바깥으로 퍼지는 물결
                    dot.alpha = (25 + 55 * w).toInt()
                    c.drawCircle(x, y, (1.2f + 2.8f * w.toFloat()) * density, dot)
                    x += gap
                }
                y += gap
            }
        }

        if (foes.isNotEmpty() && foeSize > 0f) {
            val h = foeSize / 2
            for (fo in foes) {
                val el = minOf(now - fo.t0, predictMs.toLong()) / 1000f
                val px = fo.tx + fo.vx * el; val py = fo.ty + fo.vy * el
                fo.dx += (px - fo.dx) * 0.45f; fo.dy += (py - fo.dy) * 0.45f
                if (fo.hits < minHits) continue   // 여러 번 연속 보인 것만 표시 (순간 오인식 무시)
                val x = fo.dx; val y = fo.dy
                if (foeRange > 0f) {
                    val inside = selfX >= 0f && Math.hypot((selfX - x).toDouble(), (selfY - y).toDouble()) < foeRange
                    rangeStroke.color = if (inside) Color.rgb(255, 70, 170) else Color.argb(235, 255, 255, 255)
                    rangeFill.color = if (inside) Color.argb(45, 255, 70, 170) else Color.argb(22, 255, 255, 255)
                    c.drawCircle(x, y, foeRange, rangeFill)      // 필: 연하게
                    c.drawCircle(x, y, foeRange, rangeStroke)    // 스트로크: 진하게
                }
                c.drawRect(x - h, y - h, x + h, y + h, foeFill)
                c.drawRect(x - h, y - h, x + h, y + h, foeEdge)
            }
        }

        auto?.let { drawAuto(c, it) }

        for (t in tags) {
            val w = tagText.measureText(t.text) + 12f * density
            val h = 18f * density
            tagBg.color = if (t.enemy) Color.argb(220, 150, 20, 60) else Color.argb(220, 30, 60, 150)
            c.drawRoundRect(t.x - w / 2, t.y, t.x + w / 2, t.y + h, 6f * density, 6f * density, tagBg)
            c.drawText(t.text, t.x, t.y + h * 0.7f, tagText)
        }

        if (joyR > 0f) {
            c.drawCircle(joyX, joyY, joyR, ringShadow)
            c.drawCircle(joyX, joyY, joyR, ring)
        }

        val f = fingerAt?.invoke()
        if (f != null) {
            val h = 6f * density
            c.drawRect(f.first - h, f.second - h, f.first + h, f.second + h, sqFill)
            c.drawRect(f.first - h, f.second - h, f.first + h, f.second + h, sqEdge)
        }

        val it = ripples.iterator()
        while (it.hasNext()) {
            val r = it.next()
            val dur = if (r.big) 550f else 380f
            val t = (now - r.start) / dur
            if (t >= 1f) { it.remove(); continue }
            val maxR = (if (r.big) 46f else 26f) * density
            val a = ((1f - t) * 255).toInt()
            rip.alpha = a
            rip.strokeWidth = (if (r.big) 5f else 3.5f) * density * (1f - t * 0.6f)
            c.drawCircle(r.x, r.y, 8f * density + maxR * t, rip)
            if (t < 0.35f) {
                ripDot.alpha = ((0.35f - t) / 0.35f * 160).toInt()
                c.drawCircle(r.x, r.y, (if (r.big) 14f else 9f) * density, ripDot)
            }
        }

        // 움직이는 게 있으면 다음 프레임도 그림
        if (loading || f != null || ripples.isNotEmpty() || foes.isNotEmpty() || auto != null) postInvalidateOnAnimation()
    }
}
