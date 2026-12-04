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

    // 상대 표시: 감지 사이(약 0.35초)를 부드럽게 이어서 따라다니는 빨간 정사각형
    private class Foe(var fx: Float, var fy: Float, var tx: Float, var ty: Float, var t0: Long, var miss: Int = 0, var lerp: Float = 330f, var hits: Int = 1)
    private val foes = ArrayList<Foe>()
    private var foeSize = 0f
    private val foeEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.rgb(255, 50, 120); strokeWidth = 3f * density   // 파랑을 섞어 체력바로 오인되지 않게
    }
    private val foeFill = Paint().apply { color = Color.argb(40, 255, 50, 120) }

    private fun foePos(f: Foe, now: Long): Pair<Float, Float> {
        val t = ((now - f.t0) / f.lerp).coerceIn(0f, 1f)
        return (f.fx + (f.tx - f.fx) * t) to (f.fy + (f.ty - f.fy) * t)
    }

    /** 새 감지 결과: 가까운 기존 표시와 짝지어 그 자리에서 새 위치로 미끄러지게 */
    private var minHits = 2

    fun setEnemies(pts: List<Pair<Int, Int>>, size: Float, lerpMs: Float = 330f, missLimit: Int = 2, needHits: Int = 2) {
        minHits = needHits
        val now = SystemClock.uptimeMillis()
        if (size > 0f) foeSize = size
        val used = HashSet<Foe>()
        for ((x, y) in pts) {
            val near = foes.filter { it !in used }.minByOrNull {
                val (px, py) = foePos(it, now); Math.hypot((px - x).toDouble(), (py - y).toDouble())
            }
            val d = near?.let { val (px, py) = foePos(it, now); Math.hypot((px - x).toDouble(), (py - y).toDouble()) }
            if (near != null && d != null && d < width * 0.15) {
                val (px, py) = foePos(near, now)
                near.fx = px; near.fy = py; near.tx = x.toFloat(); near.ty = y.toFloat(); near.t0 = now; near.miss = 0; near.lerp = lerpMs; near.hits++
                used.add(near)
            } else {
                val f = Foe(x.toFloat(), y.toFloat(), x.toFloat(), y.toFloat(), now, 0, lerpMs)
                foes.add(f); used.add(f)
            }
        }
        // 두 번 연속 안 보이면 지움
        val it = foes.iterator()
        while (it.hasNext()) { val f = it.next(); if (f !in used && ++f.miss >= missLimit) it.remove() }
        postInvalidateOnAnimation()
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
                if (fo.hits < minHits) continue   // 여러 번 연속 보인 것만 표시 (순간 오인식 무시)
                val (x, y) = foePos(fo, now)
                c.drawRect(x - h, y - h, x + h, y + h, foeFill)
                c.drawRect(x - h, y - h, x + h, y + h, foeEdge)
            }
        }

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
        if (loading || f != null || ripples.isNotEmpty() || foes.isNotEmpty()) postInvalidateOnAnimation()
    }
}
