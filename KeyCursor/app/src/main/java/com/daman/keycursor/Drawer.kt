package com.daman.keycursor

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 오버레이(펼친 화면)와 앱 안 연습 화면이 같이 쓰는 그리기.
 *  - 베젤 그라데이션: 상태마다 색·밝기·회전 속도가 다름
 *  - 세로선/가로선, 고른 지점, 클릭 물결, 메뉴, 안내 문구
 */
class Drawer(private val dp: Float) {
    var theme: Theme = Theme.ALL[0]
    var hints = true
    /** 작은 화면(연습 화면)용 */
    var compact = false
    var corner = 30f * dp
    /** 안내 문구를 화면 아래에서 얼마나 띄울지 */
    var bottomInset = 56f * dp

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var glowBand = -1f
    private val mat = Matrix()

    private val lineShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(110, 0, 0, 0); strokeCap = Paint.Cap.ROUND }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeCap = Paint.Cap.ROUND }
    private val band = Paint(Paint.ANTI_ALIAS_FLAG)
    private val faint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 255, 255, 255); style = Paint.Style.STROKE }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    private val rect = RectF()

    private fun modeTheme(m: Mode) = when (m) { Mode.MENU -> Theme.MENU; Mode.PAUSED -> Theme.PAUSED; else -> theme }

    /** 화면 가장자리를 따라 빛나는 그라데이션 */
    fun glow(c: Canvas, w: Float, h: Float, mode: Mode, t: Long, scale: Float = 1f) {
        val th = modeTheme(mode)
        val b = (if (compact) 14f else 24f) * dp * scale
        if (b != glowBand) {
            glowBand = b
            glowPaint.strokeWidth = b
            glowPaint.maskFilter = BlurMaskFilter(b * 0.9f, BlurMaskFilter.Blur.NORMAL)
            rimPaint.strokeWidth = max(1.5f, b * 0.16f)
        }
        val secs = t / 1000.0
        val (speed, alpha) = when (mode) {
            Mode.IDLE -> 45.0 to (0.70 + 0.22 * sin(secs * 2 * PI / 3.2)).toFloat()
            Mode.SWEEP_X, Mode.SWEEP_Y -> 140.0 to 1f
            Mode.MENU -> 90.0 to 0.95f
            Mode.PAUSED -> 0.0 to 0.38f
        }
        val cx = w / 2; val cy = h / 2
        val sg = SweepGradient(cx, cy, intArrayOf(th.a, th.b, th.a, th.b, th.a), null)
        mat.setRotate(((secs * speed) % 360).toFloat(), cx, cy)
        sg.setLocalMatrix(mat)
        glowPaint.shader = sg; rimPaint.shader = sg
        glowPaint.alpha = (255 * alpha).toInt()
        rimPaint.alpha = (230 * alpha).toInt()
        c.drawRoundRect(0f, 0f, w, h, corner, corner, glowPaint)
        val ri = rimPaint.strokeWidth / 2
        c.drawRoundRect(ri, ri, w - ri, h - ri, corner, corner, rimPaint)
    }

    fun draw(c: Canvas, f: Frame, w: Float, h: Float, t: Long) {
        glow(c, w, h, f.mode, t)
        val th = theme
        val lw = (if (compact) 1.6f else 2.4f) * dp
        line.strokeWidth = lw
        lineShadow.strokeWidth = lw * 3f
        val tr = (if (compact) 9f else 15f) * dp

        when (f.mode) {
            Mode.IDLE -> if (f.tilt) pointer(c, f, tr, th, t, w) else {
                ring.color = Color.argb(150, 255, 255, 255); ring.strokeWidth = 1.5f * dp
                c.drawCircle(f.curX, f.curY, tr * 0.7f, ring)
            }
            Mode.SWEEP_X -> {
                vBand(c, f.lineX, h, th)
                c.drawLine(f.lineX, 0f, f.lineX, h, lineShadow)
                c.drawLine(f.lineX, 0f, f.lineX, h, line)
            }
            Mode.SWEEP_Y -> {
                faint.strokeWidth = 1.2f * dp
                faint.pathEffect = DashPathEffect(floatArrayOf(6 * dp, 6 * dp), 0f)
                c.drawLine(f.curX, 0f, f.curX, h, faint)
                hBand(c, f.lineY, w, th)
                c.drawLine(0f, f.lineY, w, f.lineY, lineShadow)
                c.drawLine(0f, f.lineY, w, f.lineY, line)
                target(c, f.curX, f.lineY, tr, th, t)
            }
            else -> {}
        }

        // 끌기 시작점
        if (!f.tilt && f.drag == 2) {
            fill.color = th.b; fill.alpha = 230
            c.drawCircle(f.dragX, f.dragY, tr * 0.45f, fill)
            if (f.mode == Mode.SWEEP_Y) {
                faint.pathEffect = DashPathEffect(floatArrayOf(8 * dp, 6 * dp), 0f)
                faint.strokeWidth = 2f * dp
                c.drawLine(f.dragX, f.dragY, f.curX, f.lineY, faint)
            }
        }
        if (!f.tilt && (f.mode == Mode.SWEEP_X || f.mode == Mode.SWEEP_Y) && (f.holdNext || f.drag > 0)) {
            val label = when { f.holdNext -> "길게 누르기"; f.drag == 1 -> "끌기 · 시작점"; else -> "끌기 · 끝점" }
            val px = if (f.mode == Mode.SWEEP_X) f.lineX else f.curX
            val py = if (f.mode == Mode.SWEEP_Y) f.lineY else h * 0.18f
            pill(c, label, px, py - tr * 2.6f, w, if (compact) 10f else 14f, th.a)
        }

        // 클릭 물결
        if (f.hitAgo in 0f..520f) {
            val p = f.hitAgo / 520f
            ring.color = th.b; ring.alpha = (255 * (1 - p)).toInt(); ring.strokeWidth = (3f - 2f * p) * dp
            c.drawCircle(f.hitX, f.hitY, tr * (0.6f + 2.6f * p), ring)
            fill.color = Color.WHITE; fill.alpha = (200 * (1 - p)).toInt()
            c.drawCircle(f.hitX, f.hitY, tr * 0.35f, fill)
        }

        if (f.mode == Mode.MENU) menu(c, f.menuIdx, w, h)
        if (hints) hint(c, f, w, h)
    }

    private val tail = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    /** [기울기] 커서: 움직이면 꼬리, 누르는 중이면 채워짐, 스크롤 중이면 손가락 점 */
    private fun pointer(c: Canvas, f: Frame, tr: Float, th: Theme, t: Long, w: Float) {
        val x = f.curX; val y = f.curY
        // 움직임 꼬리 (속도 방향 반대로)
        val sp = kotlin.math.hypot(f.vx, f.vy)
        if (sp > 1f && f.finger != 3) {
            val k = min(0.12f, 90f * dp / sp)
            val x0 = x - f.vx * k; val y0 = y - f.vy * k
            tail.shader = LinearGradient(x0, y0, x, y, th.a and 0x00FFFFFF, th.a, Shader.TileMode.CLAMP)
            tail.strokeWidth = tr * 0.9f
            c.drawLine(x0, y0, x, y, tail)
        }
        if (f.finger == 3) {
            // 스크롤: 커서는 흐리게, 손가락 점과 화살표
            ring.color = Color.argb(110, 255, 255, 255); ring.strokeWidth = 1.5f * dp
            c.drawCircle(x, y, tr * 0.8f, ring)
            fill.color = th.b; fill.alpha = 200
            c.drawCircle(f.fx, f.fy, tr * 0.75f, fill)
            text.textSize = tr * 1.1f; text.color = Color.WHITE
            val s = "⇅"; c.drawText(s, f.fx - text.measureText(s) / 2, f.fy + tr * 0.4f, text)
            pill(c, "스크롤", f.fx, f.fy - tr * 2.4f, w, if (compact) 10f else 14f, th.a)
            return
        }
        val pressed = f.finger == 1 || f.finger == 2
        ring.color = Color.argb(120, 0, 0, 0); ring.strokeWidth = 5f * dp
        c.drawCircle(x, y, tr, ring)
        if (pressed) {
            fill.color = th.a; fill.alpha = 150
            c.drawCircle(x, y, tr, fill)
        }
        ring.color = th.b; ring.alpha = 255; ring.strokeWidth = 2.6f * dp
        c.drawCircle(x, y, if (pressed) tr * 0.82f else tr, ring)
        fill.color = Color.WHITE; fill.alpha = 255
        c.drawCircle(x, y, 3.4f * dp, fill)
        val label = when {
            f.finger == 2 -> "끌기 잠금 · ▲로 놓기"
            f.finger == 1 -> "누르는 중"
            f.drag == 1 -> "▲로 잡기 (끌기)"
            f.holdNext -> "다음 ▲ = 길게 누르기"
            else -> null
        }
        if (label != null) pill(c, label, x, y - tr * 2.6f, w, if (compact) 10f else 14f, th.a)
    }

    private fun vBand(c: Canvas, x: Float, h: Float, th: Theme) {
        val bw = (if (compact) 10f else 22f) * dp
        band.shader = LinearGradient(x - bw, 0f, x + bw, 0f, intArrayOf(0, th.b and 0x55FFFFFF, 0), null, Shader.TileMode.CLAMP)
        c.drawRect(x - bw, 0f, x + bw, h, band)
    }

    private fun hBand(c: Canvas, y: Float, w: Float, th: Theme) {
        val bw = (if (compact) 10f else 22f) * dp
        band.shader = LinearGradient(0f, y - bw, 0f, y + bw, intArrayOf(0, th.b and 0x55FFFFFF, 0), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, y - bw, w, y + bw, band)
    }

    private fun target(c: Canvas, x: Float, y: Float, r: Float, th: Theme, t: Long) {
        val pulse = 1f + 0.12f * sin(t / 1000.0 * 2 * PI * 1.6).toFloat()
        ring.color = Color.argb(120, 0, 0, 0); ring.strokeWidth = 5f * dp
        c.drawCircle(x, y, r * pulse, ring)
        ring.color = th.b; ring.alpha = 255; ring.strokeWidth = 2.6f * dp
        c.drawCircle(x, y, r * pulse, ring)
        fill.color = Color.WHITE; fill.alpha = 255
        c.drawCircle(x, y, 3.2f * dp, fill)
    }

    private fun pill(c: Canvas, s: String, cx: Float, cy: Float, w: Float, sp: Float, color: Int) {
        text.textSize = sp * dp
        val tw = text.measureText(s)
        val padX = sp * 0.8f * dp; val ph = sp * 2f * dp
        var l = cx - tw / 2 - padX
        l = l.coerceIn(4 * dp, w - tw - padX * 2 - 4 * dp)
        val top = max(4 * dp, cy - ph / 2)
        rect.set(l, top, l + tw + padX * 2, top + ph)
        fill.color = color; fill.alpha = 235
        c.drawRoundRect(rect, ph / 2, ph / 2, fill)
        text.color = Color.WHITE
        c.drawText(s, rect.left + padX, rect.centerY() + text.textSize * 0.36f, text)
    }

    private fun menu(c: Canvas, idx: Int, w: Float, h: Float) {
        val n = Core.MENU.size
        val rowH = (if (compact) 26f else 50f) * dp
        val fs = (if (compact) 11.5f else 18f) * dp
        val visible = min(n, max(3, ((h * 0.78f) / rowH).toInt()))
        var start = idx - visible / 2
        start = start.coerceIn(0, n - visible)
        val pw = min(w * 0.82f, (if (compact) 190f else 320f) * dp)
        val ph = rowH * visible + 12 * dp
        val left = (w - pw) / 2; val top = (h - ph) / 2
        rect.set(left, top, left + pw, top + ph)
        fill.shader = null; fill.color = Color.argb(225, 16, 18, 26)
        c.drawRoundRect(rect, 20 * dp, 20 * dp, fill)
        ring.color = Color.argb(60, 255, 255, 255); ring.strokeWidth = 1f * dp
        c.drawRoundRect(rect, 20 * dp, 20 * dp, ring)
        text.textSize = fs
        for (k in 0 until visible) {
            val i = start + k
            val y0 = top + 6 * dp + k * rowH
            if (i == idx) {
                rect.set(left + 6 * dp, y0 + 2 * dp, left + pw - 6 * dp, y0 + rowH - 2 * dp)
                fill.shader = LinearGradient(rect.left, 0f, rect.right, 0f, Theme.MENU.a, Theme.MENU.b, Shader.TileMode.CLAMP)
                c.drawRoundRect(rect, 14 * dp, 14 * dp, fill)
                fill.shader = null
            }
            text.color = if (i == idx) Color.WHITE else Color.argb(190, 255, 255, 255)
            val by = y0 + rowH / 2 + fs * 0.36f
            c.drawText(Core.MENU_ICON[i], left + 20 * dp, by, text)
            c.drawText(Core.MENU[i], left + 20 * dp + fs * 1.9f, by, text)
        }
        // 위·아래에 더 있음 표시
        text.color = Color.argb(120, 255, 255, 255)
        if (start > 0) c.drawText("⌃", w / 2 - fs * 0.3f, top - 2 * dp, text)
        if (start + visible < n) c.drawText("⌄", w / 2 - fs * 0.3f, top + ph + fs, text)
    }

    private fun hint(c: Canvas, f: Frame, w: Float, h: Float) {
        val s = hintText(f)
        var sp = if (compact) 10.5f else 14.5f
        text.textSize = sp * dp
        while (text.measureText(s) > w - 40 * dp && sp > 8f) { sp -= 0.5f; text.textSize = sp * dp }
        val y = h - bottomInset
        val tw = text.measureText(s)
        val padX = 14 * dp; val ph = sp * 2.3f * dp
        rect.set(w / 2 - tw / 2 - padX, y - ph, w / 2 + tw / 2 + padX, y)
        fill.shader = null; fill.color = Color.argb(185, 10, 12, 18)
        c.drawRoundRect(rect, ph / 2, ph / 2, fill)
        text.color = Color.argb(235, 255, 255, 255)
        c.drawText(s, w / 2 - tw / 2, rect.centerY() + text.textSize * 0.36f, text)
    }

    fun hintText(f: Frame): String = if (f.tilt && f.mode == Mode.IDLE) when (f.finger) {
        1 -> "기울여 끌기 · ▲ 떼면 놓기 (가만히 있으면 길게 누르기)"
        2 -> "기울여 끌기 · ▲ 누르면 놓기"
        3 -> "기울여 스크롤 · ▼ 떼면 멈춤"
        else -> "기울여 이동   ▲ 클릭·누른 채 끌기   ▼ 메뉴·누른 채 스크롤"
    } else when (f.mode) {
        Mode.IDLE -> "▲ 위치 고르기   ▼ 메뉴   길게 ▲ 뒤로 · ▼ 홈"
        Mode.SWEEP_X -> "▲ 이 세로줄로!   ▼ 방향 바꾸기   길게 = 취소"
        Mode.SWEEP_Y -> if (f.holdNext) "▲ 여기 길게 누르기   ▼ 방향 바꾸기" else "▲ 여기 누르기   길게 ▲ 길게 누르기   ▼ 방향"
        Mode.MENU -> "▼ 다음 항목   ▲ 실행   길게 = 닫기"
        Mode.PAUSED -> "일시정지 · 볼륨키 원래대로 — ▲▼ 같이 누르면 다시 시작"
    }
}
