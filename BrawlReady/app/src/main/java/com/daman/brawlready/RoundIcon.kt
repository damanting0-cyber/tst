package com.daman.brawlready

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/** 동그란 박스 안에 단순한 선 아이콘. 켜지면 흰 바탕 + 검은 아이콘 */
class RoundIcon(ctx: Context, private val kind: Kind) : View(ctx) {

    enum class Kind { PLAY, SPIN, TARGET, ROUTE, SLIDERS, CLOSE }

    var active = false
        set(v) { field = v; invalidate() }

    private val d = ctx.resources.displayMetrics.density
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.2f * d
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2; val cy = h / 2; val R = minOf(w, h) / 2
        bg.color = if (active) Color.WHITE else 0xFF2C2C2E.toInt()
        c.drawCircle(cx, cy, R, bg)
        val col = if (active) Color.BLACK else Color.WHITE
        ink.color = col; fill.color = col
        val s = R * 0.42f   // 아이콘 반 크기

        when (kind) {
            Kind.PLAY -> {
                val p = Path().apply {
                    moveTo(cx - s * 0.6f, cy - s); lineTo(cx + s, cy); lineTo(cx - s * 0.6f, cy + s); close()
                }
                c.drawPath(p, fill)
            }
            Kind.SPIN -> {
                val r = RectF(cx - s, cy - s, cx + s, cy + s)
                c.drawArc(r, -60f, 290f, false, ink)
                // 화살촉 (호 끝 -60도 지점)
                val ax = cx + s * Math.cos(Math.toRadians(-60.0)).toFloat()
                val ay = cy + s * Math.sin(Math.toRadians(-60.0)).toFloat()
                val p = Path().apply {
                    moveTo(ax + s * 0.45f, ay - s * 0.05f)
                    lineTo(ax - s * 0.1f, ay - s * 0.45f)
                    lineTo(ax - s * 0.05f, ay + s * 0.3f)
                    close()
                }
                c.drawPath(p, fill)
            }
            Kind.TARGET -> {
                c.drawCircle(cx, cy, s * 0.8f, ink)
                c.drawLine(cx, cy - s * 1.15f, cx, cy - s * 0.4f, ink)
                c.drawLine(cx, cy + s * 0.4f, cx, cy + s * 1.15f, ink)
                c.drawLine(cx - s * 1.15f, cy, cx - s * 0.4f, cy, ink)
                c.drawLine(cx + s * 0.4f, cy, cx + s * 1.15f, cy, ink)
            }
            Kind.ROUTE -> {
                // 점 → 굽은 길 → 화살표 (자동 이동)
                c.drawCircle(cx - s * 0.75f, cy + s * 0.75f, s * 0.22f, fill)
                val p = Path().apply {
                    moveTo(cx - s * 0.75f, cy + s * 0.75f)
                    cubicTo(cx - s * 0.2f, cy + s * 0.75f, cx - s * 0.6f, cy - s * 0.3f, cx + s * 0.55f, cy - s * 0.55f)
                }
                c.drawPath(p, ink)
                val h = Path().apply {
                    moveTo(cx + s * 0.95f, cy - s * 0.75f)
                    lineTo(cx + s * 0.25f, cy - s * 0.85f)
                    lineTo(cx + s * 0.6f, cy - s * 0.2f)
                    close()
                }
                c.drawPath(h, fill)
            }
            Kind.SLIDERS -> {
                c.drawLine(cx - s, cy - s * 0.5f, cx + s, cy - s * 0.5f, ink)
                c.drawLine(cx - s, cy + s * 0.5f, cx + s, cy + s * 0.5f, ink)
                c.drawCircle(cx + s * 0.35f, cy - s * 0.5f, s * 0.28f, fill)
                c.drawCircle(cx - s * 0.35f, cy + s * 0.5f, s * 0.28f, fill)
            }
            Kind.CLOSE -> {
                val k = s * 0.7f
                c.drawLine(cx - k, cy - k, cx + k, cy + k, ink)
                c.drawLine(cx + k, cy - k, cx - k, cy + k, ink)
            }
        }
    }
}
