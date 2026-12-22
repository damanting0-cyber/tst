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
    /** 안내·자원 표시를 화면 위에서 얼마나 띄울지 (상태 표시줄 아래) */
    var topInset = 34f * dp
    var showStats = false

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

    private var sweep: SweepGradient? = null
    private var sweepKey = 0L

    private fun mix(a: Int, b: Int, t: Float): Int {
        if (t <= 0f) return a
        if (t >= 1f) return b
        val u = 1f - t
        return Color.argb(
            (Color.alpha(a) * u + Color.alpha(b) * t).toInt(), (Color.red(a) * u + Color.red(b) * t).toInt(),
            (Color.green(a) * u + Color.green(b) * t).toInt(), (Color.blue(a) * u + Color.blue(b) * t).toInt()
        )
    }

    /** 화면 가장자리를 따라 흐르는 가는 그라데이션. 색·밝기·회전은 Rust가 부드럽게 바꿔 줌 */
    fun glow(c: Canvas, w: Float, h: Float, a: AnimState, scale: Float = 1f) {
        val ca = mix(mix(theme.a, Theme.MENU.a, a.toMenu), Theme.PAUSED.a, a.toPaused)
        val cb = mix(mix(theme.b, Theme.MENU.b, a.toMenu), Theme.PAUSED.b, a.toPaused)
        val b = (if (compact) 7f else 11f) * dp * scale
        if (b != glowBand) {
            glowBand = b
            glowPaint.strokeWidth = b
            glowPaint.maskFilter = BlurMaskFilter(b * 0.75f, BlurMaskFilter.Blur.NORMAL)
            rimPaint.strokeWidth = max(1.2f * dp, b * 0.13f)
            sweepKey = 0
        }
        val cx = w / 2; val cy = h / 2
        val key = (ca.toLong() * 31 + cb) * 31 + (w.toInt() * 7 + h.toInt())
        if (sweep == null || key != sweepKey) {
            sweep = SweepGradient(cx, cy, intArrayOf(ca, cb, ca, cb, ca), null)
            sweepKey = key
        }
        val sg = sweep!!
        mat.setRotate(a.phase, cx, cy)
        sg.setLocalMatrix(mat)
        glowPaint.shader = sg; rimPaint.shader = sg
        glowPaint.alpha = (235 * a.glowAlpha).toInt().coerceIn(0, 255)
        rimPaint.alpha = (210 * a.glowAlpha).toInt().coerceIn(0, 255)
        c.drawRoundRect(0f, 0f, w, h, corner, corner, glowPaint)
        val ri = rimPaint.strokeWidth / 2
        c.drawRoundRect(ri, ri, w - ri, h - ri, corner, corner, rimPaint)
    }

    fun draw(c: Canvas, f: Frame, w: Float, h: Float, t: Long, a: AnimState) {
        glow(c, w, h, a)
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

        menu(c, a, w, h)
        var y = topInset
        if (showStats) y = stats(c, a, w, y) + 6 * dp
        if (hints) hint(c, f, a, w, y)
        toast(c, w, h, t)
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

    private val soft = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipP = android.graphics.Path()
    private val blurs = arrayOf(null, BlurMaskFilter(1.2f * dp, BlurMaskFilter.Blur.NORMAL),
        BlurMaskFilter(2.6f * dp, BlurMaskFilter.Blur.NORMAL), BlurMaskFilter(4.5f * dp, BlurMaskFilter.Blur.NORMAL))
    private var shadowBlur: BlurMaskFilter? = null
    private var hiBlur: BlurMaskFilter? = null

    /** 메뉴: 열릴 때 살짝 커지며 나타나고, 선택 칸이 미끄러지고, 목록은 부드럽게 스크롤 */
    private fun menu(c: Canvas, a: AnimState, w: Float, h: Float) {
        val e = a.menuOpen
        if (e <= 0.003f) return
        val n = Core.MENU.size
        val rowH = (if (compact) 26f else 50f) * dp
        val fs = (if (compact) 11.5f else 18f) * dp
        val visible = min(n, max(3, ((h * 0.78f) / rowH).toInt()))
        val pos = a.menuPos
        val startF = (pos - (visible - 1) / 2f).coerceIn(0f, (n - visible).toFloat())
        val pw = min(w * 0.82f, (if (compact) 190f else 320f) * dp)
        val ph = rowH * visible + 12 * dp
        val left = (w - pw) / 2; val top = (h - ph) / 2
        val r = 22 * dp

        // 배경을 살짝 어둡게
        fill.shader = null; fill.maskFilter = null
        fill.color = Color.argb((120 * e).toInt(), 8, 4, 14)
        c.drawRect(0f, 0f, w, h, fill)

        c.save()
        val sc = 0.93f + 0.07f * e
        c.scale(sc, sc, w / 2, h / 2)
        c.translate(0f, (1f - e) * 14 * dp)

        // 패널 그림자(번짐) + 본체
        if (shadowBlur == null) shadowBlur = BlurMaskFilter(18 * dp, BlurMaskFilter.Blur.NORMAL)
        soft.maskFilter = shadowBlur; soft.color = theme.a; soft.alpha = (90 * e).toInt()
        rect.set(left, top + 6 * dp, left + pw, top + ph + 6 * dp)
        c.drawRoundRect(rect, r, r, soft)
        rect.set(left, top, left + pw, top + ph)
        fill.color = Color.argb((232 * e).toInt(), 14, 12, 22)
        c.drawRoundRect(rect, r, r, fill)
        ring.color = Color.argb((70 * e).toInt(), 255, 255, 255); ring.strokeWidth = 1f * dp
        c.drawRoundRect(rect, r, r, ring)

        // 안쪽만 보이게 자르기
        clipP.reset(); clipP.addRoundRect(rect, r, r, android.graphics.Path.Direction.CW)
        c.save(); c.clipPath(clipP)
        val y0 = top + 6 * dp
        // 선택 칸 (번짐 + 그라데이션)
        val hy = y0 + (pos - startF) * rowH
        rect.set(left + 7 * dp, hy + 2 * dp, left + pw - 7 * dp, hy + rowH - 2 * dp)
        if (hiBlur == null) hiBlur = BlurMaskFilter(9 * dp, BlurMaskFilter.Blur.NORMAL)
        soft.maskFilter = hiBlur; soft.color = theme.a; soft.alpha = (150 * e).toInt()
        c.drawRoundRect(rect, 15 * dp, 15 * dp, soft)
        fill.shader = LinearGradient(rect.left, 0f, rect.right, 0f, theme.a, theme.b, Shader.TileMode.CLAMP)
        fill.alpha = (255 * e).toInt()
        c.drawRoundRect(rect, 15 * dp, 15 * dp, fill)
        fill.shader = null

        text.textSize = fs
        val first = max(0, startF.toInt() - 1)
        val last = min(n - 1, (startF + visible).toInt() + 1)
        for (i in first..last) {
            val by = y0 + (i - startF) * rowH + rowH / 2 + fs * 0.36f
            val near = (1f - kotlin.math.abs(i - pos)).coerceIn(0f, 1f)
            // 위·아래 끝에 가까울수록 흐려짐
            val edge = min(1f, min((by - top) / (rowH * 0.8f), (top + ph - by) / (rowH * 0.8f))).coerceIn(0f, 1f)
            val al = ((170 + 85 * near) * e * edge).toInt().coerceIn(0, 255)
            text.color = Color.argb(al, 255, 255, 255)
            c.drawText(Core.MENU_ICON[i], left + 22 * dp, by, text)
            c.drawText(Core.MENU[i], left + 22 * dp + fs * 1.9f, by, text)
        }
        c.restore()
        c.restore()
    }

    private var toastText = ""
    private var toastT0 = -100_000L
    /** 화면 아래쪽에 잠깐 띄우는 알림 (음성 인식 상태 등) */
    fun say(s: String, t: Long) { toastText = s; toastT0 = t }
    fun toastActive(t: Long) = t - toastT0 < 3200

    private fun toast(c: Canvas, w: Float, h: Float, t: Long) {
        val age = t - toastT0
        if (age > 3200) return
        val al = (if (age < 160) age / 160f else if (age > 2700) (3200 - age) / 500f else 1f).coerceIn(0f, 1f)
        val sp = if (compact) 10.5f else 15f
        text.textSize = sp * dp; text.typeface = bold; text.maskFilter = null
        val tw = min(text.measureText(toastText), w - 60 * dp)
        val padX = 16 * dp; val ph = sp * 2.7f * dp
        val y = h - bottomInset - ph
        rect.set(w / 2 - tw / 2 - padX, y, w / 2 + tw / 2 + padX, y + ph)
        fill.shader = null; fill.maskFilter = null; fill.color = Color.argb((215 * al).toInt(), 10, 8, 16)
        c.drawRoundRect(rect, ph / 2, ph / 2, fill)
        ring.color = Color.argb((120 * al).toInt(), 255, 91, 225); ring.strokeWidth = 1.2f * dp
        c.drawRoundRect(rect, ph / 2, ph / 2, ring)
        text.color = Color.argb((255 * al).toInt(), 255, 255, 255)
        c.save(); c.clipRect(rect)
        c.drawText(toastText, w / 2 - tw / 2, rect.centerY() + text.textSize * 0.36f, text)
        c.restore()
    }

    private var statsKey = -1
    private var statsText = ""

    /** 위쪽 자원 표시: CPU(한 코어 기준)·메모리·그리는 프레임 */
    private fun stats(c: Canvas, a: AnimState, w: Float, y: Float): Float {
        val k = (a.cpu * 10).toInt() * 1_000_000 + a.memMb.toInt() * 1000 + a.fps.toInt()
        if (k != statsKey) {
            statsKey = k
            statsText = String.format(java.util.Locale.US, "CPU %.1f%%  ·  RAM %.0fMB  ·  %.0ffps", a.cpu, a.memMb, a.fps)
        }
        val s = statsText
        val sp = 10f
        text.textSize = sp * dp; text.typeface = mono; text.maskFilter = null
        val tw = text.measureText(s)
        val padX = 10 * dp; val ph = sp * 2.1f * dp
        rect.set(w / 2 - tw / 2 - padX, y, w / 2 + tw / 2 + padX, y + ph)
        fill.shader = null; fill.maskFilter = null; fill.color = Color.argb(150, 8, 8, 14)
        c.drawRoundRect(rect, ph / 2, ph / 2, fill)
        text.color = Color.argb(225, 255, 255, 255)
        c.drawText(s, rect.left + padX, rect.centerY() + text.textSize * 0.36f, text)
        text.typeface = bold
        return rect.bottom
    }

    // ── 안내: 위쪽에 [키] 동작 칩으로. 바뀔 땐 새 문구가 번짐이 풀리며 올라오고 옛 문구는 흐려지며 사라짐
    private var curItems: List<Pair<String, String>> = emptyList()
    private var prevItems: List<Pair<String, String>> = emptyList()
    private var curId = Int.MIN_VALUE

    private fun rowWidth(items: List<Pair<String, String>>, sp: Float): Float {
        text.textSize = sp * dp
        var w = 0f
        for ((i, it) in items.withIndex()) {
            if (i > 0) w += 12 * dp
            w += text.measureText(it.first) + 11 * dp + 6 * dp + text.measureText(it.second)
        }
        return w
    }

    private fun drawRow(c: Canvas, items: List<Pair<String, String>>, x0: Float, cy: Float, sp: Float, alpha: Float, blur: Int) {
        if (alpha <= 0.01f) return
        val mf = blurs[blur.coerceIn(0, 3)]
        text.textSize = sp * dp; text.maskFilter = mf; fill.maskFilter = mf
        var x = x0
        val chipH = sp * 1.7f * dp
        for ((i, it) in items.withIndex()) {
            if (i > 0) x += 12 * dp
            val kw = text.measureText(it.first)
            rect.set(x, cy - chipH / 2, x + kw + 11 * dp, cy + chipH / 2)
            fill.shader = null; fill.color = theme.a; fill.alpha = (210 * alpha).toInt()
            c.drawRoundRect(rect, chipH * 0.32f, chipH * 0.32f, fill)
            text.color = Color.argb((255 * alpha).toInt(), 255, 255, 255)
            c.drawText(it.first, x + 5.5f * dp, cy + text.textSize * 0.36f, text)
            x += kw + 11 * dp + 6 * dp
            text.color = Color.argb((235 * alpha).toInt(), 255, 255, 255)
            c.drawText(it.second, x, cy + text.textSize * 0.36f, text)
            x += text.measureText(it.second)
        }
        text.maskFilter = null; fill.maskFilter = null
    }

    private fun hint(c: Canvas, f: Frame, a: AnimState, w: Float, y: Float) {
        val items = hintItems(f)
        val id = hintId(f)
        if (id != curId) { prevItems = curItems; curItems = items; curId = id }
        val p = a.hintP

        var sp = if (compact) 10f else 12.5f
        val maxW = w - 40 * dp
        text.typeface = bold
        while (max(rowWidth(curItems, sp), if (p < 1f) rowWidth(prevItems, sp) else 0f) > maxW && sp > 7.5f) sp -= 0.5f
        val wc = rowWidth(curItems, sp)
        val wp = if (p < 1f && prevItems.isNotEmpty()) rowWidth(prevItems, sp) else wc
        val tw = wp + (wc - wp) * p          // 알약 너비도 부드럽게
        val padX = 14 * dp; val ph = sp * 2.7f * dp
        val cx = w / 2
        rect.set(cx - tw / 2 - padX, y, cx + tw / 2 + padX, y + ph)
        fill.shader = null; fill.maskFilter = null; fill.color = Color.argb(185, 10, 8, 16)
        c.drawRoundRect(rect, ph / 2, ph / 2, fill)
        ring.color = Color.argb(46, 255, 255, 255); ring.strokeWidth = 1f * dp
        c.drawRoundRect(rect, ph / 2, ph / 2, ring)

        val cy = rect.centerY()
        val slide = 7 * dp
        if (p < 1f && prevItems.isNotEmpty()) drawRow(c, prevItems, cx - wp / 2, cy - slide * p, sp, 1f - p, (p * 3.2f).toInt())
        drawRow(c, curItems, cx - wc / 2, cy + slide * (1f - p), sp, p, ((1f - p) * 3.2f).toInt())
    }

    private val mono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

    /** [키, 동작] 칩 목록 — 뭘 누르면 뭐가 되는지 */
    private val hintCache = HashMap<Int, List<Pair<String, String>>>()
    fun hintItems(f: Frame): List<Pair<String, String>> = hintCache.getOrPut(hintId(f)) { buildHints(f) }

    private fun buildHints(f: Frame): List<Pair<String, String>> = if (f.tilt && f.mode == Mode.IDLE) when (f.finger) {
        1 -> listOf("기울이기" to "끌기", "▲ 떼기" to "놓기", "가만히" to "길게 누르기")
        2 -> listOf("기울이기" to "끌기", "▲" to "놓기")
        3 -> listOf("기울이기" to "스크롤", "▼ 떼기" to "멈춤")
        else -> when {
            f.holdNext -> listOf("▲" to "길게 누르기")
            else -> listOf("▲" to "클릭", "▲ 꾹" to "끌기", "▼" to "메뉴", "▼ 꾹" to "스크롤")
        }
    } else when (f.mode) {
        Mode.IDLE -> listOf("▲" to "위치 고르기", "▼" to "메뉴", "▲ 꾹" to "뒤로", "▼ 꾹" to "홈")
        Mode.SWEEP_X -> listOf("▲" to "이 세로줄", "▼" to "방향 바꾸기", "꾹" to "취소")
        Mode.SWEEP_Y -> if (f.holdNext) listOf("▲" to "길게 누르기", "▼" to "방향 바꾸기")
            else listOf("▲" to "누르기", "▲ 꾹" to "길게 누르기", "▼" to "방향")
        Mode.MENU -> listOf("▼" to "다음", "▲" to "실행", "▲▼" to "닫기")
        Mode.PAUSED -> listOf("▲▼ 같이" to "다시 시작")
    }

    /** Rust에 넘길 안내 번호 (문구가 바뀌면 전환 시작) */
    fun hintId(f: Frame): Int = (if (f.tilt) 1 else 0) or (f.mode.ordinal shl 1) or (f.finger shl 4) or ((if (f.holdNext) 1 else 0) shl 6)
}
