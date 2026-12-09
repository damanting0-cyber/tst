package com.daman.coverbrowser

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.OvalShape
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** 색 모음. 테마(어둡게/밝게/시스템)와 강조색 설정을 따름. */
class Pal(val dark: Boolean, val accent: Int) {
    val bg = if (dark) 0xFF0E0E0E.toInt() else 0xFFF4F4F4.toInt()
    val surface = if (dark) 0xFF1B1B1B.toInt() else 0xFFFFFFFF.toInt()
    val text = if (dark) 0xFFEDEDED.toInt() else 0xFF111111.toInt()
    val sub = if (dark) 0xFF8E8E8E.toInt() else 0xFF777777.toInt()
    val line = if (dark) 0xFF2C2C2C.toInt() else 0xFFE2E2E2.toInt()

    companion object {
        fun from(ctx: Context): Pal {
            val e = Prefs.eff()
            val dark = when (e.optString("theme", "dark")) {
                "dark" -> true
                "light" -> false
                else -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            }
            val a = e.optString("accent", "mono")
            val acc = if (a.startsWith("#")) {
                try { Color.parseColor(a) } catch (ex: Exception) { if (dark) 0xFFEDEDED.toInt() else 0xFF111111.toInt() }
            } else if (dark) 0xFFEDEDED.toInt() else 0xFF111111.toInt()
            return Pal(dark, acc)
        }
    }
}

fun Context.dp(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dp(v: Int): Int = dp(v.toFloat())

fun roundBg(color: Int, radiusPx: Float, strokeColor: Int = 0, strokePx: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(color); cornerRadius = radiusPx
        if (strokePx > 0) setStroke(strokePx, strokeColor)
    }

fun ripple(color: Int = 0x33808080): RippleDrawable =
    RippleDrawable(ColorStateList.valueOf(color), null, ShapeDrawable(OvalShape()))

/** 바에 쓰는 아이콘 (직접 그림: 글꼴·이모지에 안 휘둘리게) */
class IconView(ctx: Context, private val kind: Int, private val pal: Pal) : View(ctx) {
    var badge: String = ""
        set(v) { field = v; invalidate() }
    var kindNow = kind
        set(v) { field = v; invalidate() }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val f = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = true }

    init { isClickable = true; background = ripple() }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2; val cy = h / 2; val u = min(w, h) / 24f
        p.color = pal.text; p.strokeWidth = 2.2f * u; f.color = pal.text
        when (kindNow) {
            BACK -> { c.drawLine(cx + 2.5f * u, cy - 6 * u, cx - 3.5f * u, cy, p); c.drawLine(cx - 3.5f * u, cy, cx + 2.5f * u, cy + 6 * u, p) }
            RELOAD -> {
                val r = 6.5f * u
                c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -60f, 290f, false, p)
                val a = Math.toRadians(230.0)
                val ex = cx + r * cos(a).toFloat(); val ey = cy + r * sin(a).toFloat()
                val tx = -sin(a).toFloat(); val ty = cos(a).toFloat()      // 진행 방향
                val nx = cos(a).toFloat(); val ny = sin(a).toFloat()       // 바깥 방향
                val path = Path()
                path.moveTo(ex + tx * 4 * u, ey + ty * 4 * u)
                path.lineTo(ex + nx * 3.6f * u, ey + ny * 3.6f * u)
                path.lineTo(ex - nx * 3.6f * u, ey - ny * 3.6f * u)
                path.close(); c.drawPath(path, f)
            }
            STOP -> { c.drawLine(cx - 5 * u, cy - 5 * u, cx + 5 * u, cy + 5 * u, p); c.drawLine(cx + 5 * u, cy - 5 * u, cx - 5 * u, cy + 5 * u, p) }
            TABS -> {
                val r = RectF(cx - 7 * u, cy - 6.5f * u, cx + 7 * u, cy + 6.5f * u)
                c.drawRoundRect(r, 3 * u, 3 * u, p)
                t.color = pal.text; t.textSize = 8.5f * u
                c.drawText(badge, cx, cy + 3f * u, t)
            }
            MENU -> { for (i in -1..1) c.drawCircle(cx, cy + i * 5.5f * u, 1.7f * u, f) }
            else -> {}
        }
    }

    companion object { const val BACK = 0; const val RELOAD = 1; const val STOP = 2; const val TABS = 3; const val MENU = 4 }
}

fun alphaColor(color: Int, pct: Int): Int = (color and 0x00FFFFFF) or ((pct.coerceIn(0, 100) * 255 / 100) shl 24)
