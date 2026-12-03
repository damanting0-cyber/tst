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
        if (loading || f != null || ripples.isNotEmpty()) postInvalidateOnAnimation()
    }
}
