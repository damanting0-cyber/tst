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
    private val drawer = Drawer(dp).apply { compact = true; hints = false; corner = 14f * dp }
    private var core: Core? = null
    private var frame: Frame? = null
    private var t0 = 0L
    private var step = 0
    var theme: Theme
        get() = drawer.theme
        set(v) { drawer.theme = v; invalidate() }
    /** 지금 단계 설명이 바뀔 때 */
    var onCaption: ((String) -> Unit)? = null
    var dim = false

    private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(28, 31, 40) }
    private val frameP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(60, 64, 76); style = Paint.Style.STROKE; strokeWidth = 2f * dp }
    private val block = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(44, 48, 60) }
    private val dimP = Paint().apply { color = Color.argb(150, 11, 13, 18) }
    private val r = RectF()

    // 가짜 앱 화면(목록 칸)
    private val rows = 6

    // 순서: (시작 후 ms, 키, 누름/뗌, 설명)
    private val script = listOf(
        Triple(600L, Core.KEY_UP, "① 위 키 → 세로선이 지나가요"),
        Triple(1900L, Core.KEY_UP, "② 원하는 곳에서 위 키 → 가로선 출발"),
        Triple(3300L, Core.KEY_UP, "③ 한 번 더 위 키 → 그 지점을 눌러요"),
        Triple(5000L, Core.KEY_DOWN, "④ 아래 키 → 메뉴 (스크롤·뒤로·홈…)"),
        Triple(5900L, Core.KEY_DOWN, "④ 아래 키 → 다음 항목"),
        Triple(6800L, Core.KEY_UP, "⑤ 위 키 → 실행 (위로 스크롤)"),
    )
    private val cycle = 8600L

    private fun area(): RectF {
        val h = height - 8 * dp
        val w = h * 0.46f
        return RectF((width - w) / 2, 4 * dp, (width + w) / 2, 4 * dp + h)
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); core?.free(); core = null }

    override fun onDraw(c: Canvas) {
        val a = area()
        if (a.width() <= 0) return
        val now = SystemClock.uptimeMillis()
        val cc = core ?: Core(a.width(), a.height()).also { core = it; it.config(1700f, 450); t0 = now; step = 0 }
        cc.resize(a.width(), a.height())
        val el = now - t0
        if (el > cycle) { t0 = now; step = 0; cc.reset(); onCaption?.invoke("① 위 키 → 세로선이 지나가요") }
        while (step < script.size && el >= script[step].first) {
            val (_, k, cap) = script[step]
            cc.key(k, true, now); cc.key(k, false, now + 60)
            onCaption?.invoke(cap)
            step++
        }
        frame = cc.tick(now) ?: frame

        // 폰 몸체
        r.set(a.left - 5 * dp, a.top - 3 * dp, a.right + 5 * dp, a.bottom + 3 * dp)
        c.drawRoundRect(r, 18 * dp, 18 * dp, body)
        c.drawRoundRect(r, 18 * dp, 18 * dp, frameP)
        c.save()
        c.translate(a.left, a.top)
        // 가짜 화면 내용
        val pad = 8 * dp; val rh = (a.height() - pad * 2) / rows
        for (i in 0 until rows) {
            r.set(pad, pad + i * rh + 3 * dp, a.width() - pad, pad + (i + 1) * rh - 3 * dp)
            c.drawRoundRect(r, 6 * dp, 6 * dp, block)
        }
        frame?.let { drawer.draw(c, it, a.width(), a.height(), now) }
        // 접힌 자국
        c.drawLine(0f, a.height() / 2, a.width(), a.height() / 2, frameP.apply { alpha = 70 })
        frameP.alpha = 255
        if (dim) c.drawRect(0f, 0f, a.width(), a.height(), dimP)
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
    val drawer = Drawer(dp).apply { compact = true; corner = 16f * dp; bottomInset = 8f * dp }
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

    fun config(sweep: Int, long: Int) { core?.config(sweep.toFloat(), long); pendingCfg = sweep to long }
    private var pendingCfg: Pair<Int, Int>? = null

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
        val cc = core ?: Core(w, h).also { core = it; pendingCfg?.let { p -> it.config(p.first.toFloat(), p.second) } }
        c.drawRoundRect(0f, 0f, w, h, 16 * dp, 16 * dp, bg)
        var gx = 24 * dp
        while (gx < w) { c.drawLine(gx, 0f, gx, h, grid); gx += 24 * dp }
        var gy = 24 * dp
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
        frame?.let { drawer.draw(c, it, w, h, now) }
        txt.textSize = 12 * dp; txt.color = Color.WHITE
        c.drawText("점수 $score", w - 34 * dp, 22 * dp, txt)
        if (now - msgT < 1600 && msg.isNotEmpty()) {
            txt.textSize = 12.5f * dp; txt.color = Color.argb((255 * (1 - (now - msgT) / 1600f)).toInt().coerceIn(0, 255), 255, 255, 255)
            c.drawText(msg, w / 2, 44 * dp, txt)
        }
        postInvalidateOnAnimation()
    }
}
