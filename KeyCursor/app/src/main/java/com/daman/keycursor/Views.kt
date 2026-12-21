package com.daman.keycursor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import kotlin.math.hypot
import kotlin.random.Random

/**
 * 맨 위 미리보기: 작은 펼친 폰 그림 안에서 실제 두뇌(Rust)를 정해진 순서로 눌러
 * "펴면 이렇게 동작해요"를 자동으로 보여줌. 테두리 그라데이션도 실제와 같은 코드.
 */
class PreviewView(ctx: Context) : View(ctx) {
    private val dp = ctx.resources.displayMetrics.density
    // 실제 펼친 화면(1080×2640, 밀도 2.625) 크기로 그린 뒤 축소 → 진짜 화면의 축소판
    private val vw = 1080f; private val vh = 2640f; private val vdp = 2.625f
    private val drawer = Drawer(vdp).apply { hints = true; corner = 34f * vdp; bottomInset = 40f * vdp; topInset = 70f * vdp }
    private var core: Core? = null
    private var frame: Frame? = null
    private var t0 = 0L
    private var step = 0
    private var gx = 0f; private var gy = 6f
    private var scrollY = 0f; private var lastFy = 0f
    var method = 0
        set(v) { if (field != v) { field = v; core?.free(); core = null } }
    var theme: Theme
        get() = drawer.theme
        set(v) { drawer.theme = v; invalidate() }
    /** 지금 단계 설명이 바뀔 때 */
    var onCaption: ((String) -> Unit)? = null
    var dim = false

    private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(8, 9, 12) }
    private val frameP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(70, 74, 88); style = Paint.Style.STROKE; strokeWidth = 1.5f * dp }
    private val screen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(24, 27, 36) }
    private val block = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(40, 44, 56) }
    private val block2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(58, 63, 78) }
    private val dimP = Paint().apply { color = Color.argb(160, 11, 13, 18) }
    private val r = RectF()

    /** 시간(ms), 할 일, 설명 */
    private class Ev(val at: Long, val cap: String?, val run: (Core) -> Unit)
    private fun key(c: Core, k: Int, d: Boolean) = c.key(k, d, SystemClock.uptimeMillis())

    private val scanScript = listOf(
        Ev(700, "① 위 키 → 세로선이 지나가요") { key(it, Core.KEY_UP, true); key(it, Core.KEY_UP, false) },
        Ev(2100, "② 원하는 곳에서 위 키 → 가로선 출발") { key(it, Core.KEY_UP, true); key(it, Core.KEY_UP, false) },
        Ev(3600, "③ 한 번 더 위 키 → 그 지점을 눌러요") { key(it, Core.KEY_UP, true); key(it, Core.KEY_UP, false) },
        Ev(5300, "④ 아래 키 → 메뉴 (첫 칸 = 뒤로)") { key(it, Core.KEY_DOWN, true); key(it, Core.KEY_DOWN, false) },
        Ev(6600, "⑤ 위 키 → 실행") { key(it, Core.KEY_UP, true); key(it, Core.KEY_UP, false) },
    )
    private val tiltScript = listOf(
        Ev(0, "① 폰을 기울이면 커서가 굴러가요") { gx = 0f; gy = 6f },
        Ev(500, null) { gx = -2.4f; gy = 5.0f },
        Ev(1500, null) { gx = 0f; gy = 6f },
        Ev(1800, "② ▲ 짧게 → 그 자리 클릭") { key(it, Core.KEY_UP, true) },
        Ev(1880, null) { key(it, Core.KEY_UP, false) },
        Ev(2900, "③ ▼ 누른 채 앞으로 기울이면 스크롤") { key(it, Core.KEY_DOWN, true) },
        Ev(3200, null) { gy = 3.4f },
        Ev(4700, null) { gy = 6f },
        Ev(4900, null) { key(it, Core.KEY_DOWN, false) },
        Ev(5600, "④ ▲ 누른 채 기울이면 끌기") { key(it, Core.KEY_UP, true) },
        Ev(5950, null) { gx = 2.2f; gy = 6.8f },
        Ev(6900, null) { gx = 0f; gy = 6f },
        Ev(7050, null) { key(it, Core.KEY_UP, false) },
        Ev(7800, "⑤ ▼ 짧게 → 메뉴 (첫 칸 = 뒤로)") { key(it, Core.KEY_DOWN, true) },
        Ev(7880, null) { key(it, Core.KEY_DOWN, false) },
        Ev(8900, "⑥ ▲ → 뒤로") { key(it, Core.KEY_UP, true) },
        Ev(8980, null) { key(it, Core.KEY_UP, false) },
    )

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); core?.free(); core = null }

    override fun onDraw(c: Canvas) {
        val ah = height - 10 * dp
        val aw = ah * vw / vh
        if (aw <= 0) return
        val left = (width - aw) / 2; val top = 5 * dp
        val now = SystemClock.uptimeMillis()
        val script = if (method == 0) tiltScript else scanScript
        val cycle = if (method == 0) 10_200L else 8_400L
        if (core != null && now - t0 > cycle) { core?.free(); core = null }
        val cc = core ?: Core(vw, vh).also {
            core = it; it.config(1500f, 450); it.tiltConfig(method, 1f, false)
            t0 = now; step = 0; gx = 0f; gy = 6f; scrollY = 0f
        }
        val el = now - t0
        while (step < script.size && el >= script[step].at) {
            script[step].cap?.let { onCaption?.invoke(it) }
            script[step].run(cc)
            step++
        }
        if (method == 0) cc.tilt(gx, gy, 7.8f)
        val f = cc.tick(now)
        if (f != null) {
            for (a in f.acts) when (a.type) {
                Act.DOWN -> lastFy = a.b
                Act.MOVE -> if (f.finger == 3) { scrollY += a.b - lastFy; lastFy = a.b } else lastFy = a.b
            }
            frame = f
        }

        // 폰 몸체
        r.set(left - 4 * dp, top - 4 * dp, left + aw + 4 * dp, top + ah + 4 * dp)
        c.drawRoundRect(r, 14 * dp, 14 * dp, body)
        c.drawRoundRect(r, 14 * dp, 14 * dp, frameP)
        c.save()
        c.translate(left, top)
        val s = aw / vw
        c.scale(s, s)
        c.clipRect(0f, 0f, vw, vh)
        c.drawRoundRect(0f, 0f, vw, vh, 34 * vdp, 34 * vdp, screen)
        // 가짜 앱 화면: 머리 + 목록 (스크롤되면 같이 움직임)
        r.set(60f, 160f, 620f, 260f); c.drawRoundRect(r, 30f, 30f, block2)
        val off = ((scrollY % 300f) + 300f) % 300f
        for (i in -1 until 9) {
            val y = 340f + i * 300f + off
            if (y < 300f || y > vh) continue
            r.set(60f, y, vw - 60f, y + 240f); c.drawRoundRect(r, 36f, 36f, block)
            r.set(100f, y + 50f, 240f, y + 190f); c.drawRoundRect(r, 30f, 30f, block2)
            r.set(280f, y + 70f, 760f, y + 110f); c.drawRoundRect(r, 20f, 20f, block2)
            r.set(280f, y + 140f, 600f, y + 175f); c.drawRoundRect(r, 18f, 18f, block2)
        }
        frame?.let { drawer.draw(c, it, vw, vh, now, cc.animate(now, drawer.hintId(it), true)) }
        if (dim) c.drawRect(0f, 0f, vw, vh, dimP)
        c.restore()
        postInvalidateOnAnimation()
    }
}

/**
 * 연습 화면: 폰을 접은 채(커버 화면)에서 볼륨키를 눌러 진짜와 똑같이 연습.
 * 동그라미 과녁을 맞히면 점수.
 */
class PracticeView(ctx: Context) : View(ctx) {
    private val dp = ctx.resources.displayMetrics.density
    val drawer = Drawer(dp).apply { compact = true; corner = 16f * dp; bottomInset = 8f * dp; topInset = 6f * dp }
    private var core: Core? = null
    private var frame: Frame? = null
    var running = false
        set(v) { field = v; if (v) { core?.reset(); newTarget() }; invalidate() }
    var score = 0
    var onEvent: ((String) -> Unit)? = null
    private var tx = -1f; private var ty = -1f
    private var msg = ""; private var msgT = 0L

    private val bg = Paint().apply { color = Color.rgb(20, 23, 31) }
    private val grid = Paint().apply { color = Color.rgb(32, 36, 47); strokeWidth = 1f }
    private val tgt = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }

    private var prefs: android.content.SharedPreferences? = null
    fun config(p: android.content.SharedPreferences) { prefs = p; core?.let { Prefs.apply(p, it) } }
    fun tilt(x: Float, y: Float, z: Float) { if (running) core?.tilt(x, y, z) }
    fun recenter() { core?.recenter() }
    private var gridOff = 0f; private var lastFy = 0f
    private var grabbed = false

    fun key(k: Int, down: Boolean): Boolean {
        if (!running) return false
        val c = core ?: return false
        c.key(k, down, SystemClock.uptimeMillis())
        invalidate()
        return true
    }

    private fun newTarget() {
        if (width <= 0) return
        tx = Random.nextFloat() * (width - 60 * dp) + 30 * dp
        ty = Random.nextFloat() * (height - 80 * dp) + 26 * dp
    }

    private fun say(s: String) { msg = s; msgT = SystemClock.uptimeMillis(); onEvent?.invoke(s) }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        core?.resize(w.toFloat(), h.toFloat())
        if (tx < 0 || tx > w || ty > h) newTarget()
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); core?.free(); core = null }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val now = SystemClock.uptimeMillis()
        val cc = core ?: Core(w, h).also { core = it; prefs?.let { p -> Prefs.apply(p, it) } }
        c.drawRoundRect(0f, 0f, w, h, 16 * dp, 16 * dp, bg)
        var gx = 24 * dp
        while (gx < w) { c.drawLine(gx, 0f, gx, h, grid); gx += 24 * dp }
        var gy = ((gridOff % (24 * dp)) + 24 * dp) % (24 * dp)
        while (gy < h) { c.drawLine(0f, gy, w, gy, grid); gy += 24 * dp }

        if (!running) {
            txt.textSize = 13 * dp; txt.color = Color.argb(170, 255, 255, 255)
            c.drawText("‘연습 시작’을 누르고", w / 2, h / 2 - 6 * dp, txt)
            c.drawText("볼륨키로 과녁을 맞혀 보세요", w / 2, h / 2 + 14 * dp, txt)
            return
        }
        val f = cc.tick(now)
        if (f != null) {
            frame = f
            for (a in f.acts) when (a.type) {
                Act.TAP, Act.LONG -> {
                    val d = hypot(a.a - tx, a.b - ty)
                    if (d < 26 * dp) { score++; say(if (a.type == Act.LONG) "길게 누르기 명중! +1" else "명중! +1"); newTarget() }
                    else say("빗나감 — ${(d / dp).toInt()}dp 차이")
                }
                Act.SWIPE -> say(if (f.mode == Mode.MENU) "스크롤했어요" else "끌었어요")
                Act.DOWN -> {
                    lastFy = a.b
                    grabbed = f.finger != 3 && hypot(a.a - tx, a.b - ty) < 30 * dp
                    if (f.finger == 3) say("스크롤 — 기울여 보세요") else if (grabbed) say("과녁을 잡았어요 — 기울여 옮겨 보세요")
                }
                Act.MOVE -> {
                    if (f.finger == 3) { gridOff += a.b - lastFy; ty = (ty + a.b - lastFy).coerceIn(-40 * dp, h + 40 * dp) }
                    else if (grabbed) { tx = a.a; ty = a.b }
                    lastFy = a.b
                }
                Act.UP -> {
                    if (grabbed) { score++; say("끌어서 옮기기 성공! +1"); grabbed = false; newTarget() }
                    else if (ty < 0 || ty > h) newTarget()
                }
                Act.GLOBAL -> say("‘${Core.MENU[a.a.toInt().coerceIn(0, Core.MENU.size - 1)]}’ 실행 (연습이라 실제론 안 함)")
            }
        }
        // 과녁
        if (tx >= 0) {
            tgt.style = Paint.Style.FILL; tgt.color = drawer.theme.a; tgt.alpha = 60
            c.drawCircle(tx, ty, 26 * dp, tgt)
            tgt.style = Paint.Style.STROKE; tgt.strokeWidth = 2 * dp; tgt.alpha = 255
            c.drawCircle(tx, ty, 26 * dp, tgt)
            c.drawCircle(tx, ty, 13 * dp, tgt)
        }
        frame?.let { drawer.draw(c, it, w, h, now, cc.animate(now, drawer.hintId(it), true)) }
        txt.textSize = 12 * dp; txt.color = Color.WHITE
        c.drawText("점수 $score", w - 34 * dp, 22 * dp, txt)
        if (now - msgT < 1600 && msg.isNotEmpty()) {
            txt.textSize = 12.5f * dp; txt.color = Color.argb((255 * (1 - (now - msgT) / 1600f)).toInt().coerceIn(0, 255), 255, 255, 255)
            c.drawText(msg, w / 2, 44 * dp, txt)
        }
        postInvalidateOnAnimation()
    }
}
