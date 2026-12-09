package com.handmouse

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** 앱 화면에서 쓰는 색·모양·애니메이션 모음 */
object Ui {
    const val BG = 0xFF0A0C12.toInt()
    const val TEXT = 0xFFF4F6FB.toInt()
    const val SUB = 0xFF9AA3B5.toInt()
    const val BLUE = 0xFF4C8DFF.toInt()
    const val VIOLET = 0xFF8C6BFF.toInt()
    const val MINT = 0xFF2FD8C4.toInt()
    const val GREEN = 0xFF3DDC84.toInt()

    val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)          // 부드럽게 멈춤
    val SPRING = PathInterpolator(0.34f, 1.56f, 0.64f, 1f)  // 살짝 튕김

    fun Context.dp(v: Float) = v * resources.displayMetrics.density
    fun Context.dpi(v: Float) = dp(v).toInt()

    /** 반투명 유리 카드 배경 */
    fun glass(ctx: Context, radiusDp: Float = 28f, alpha: Int = 0x16): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = ctx.dp(radiusDp)
            setColor(Color.argb(alpha, 255, 255, 255))
            setStroke(ctx.dpi(1f), Color.argb(0x22, 255, 255, 255))
        }

    /** 눌렀을 때 살짝 작아졌다 돌아오는 반응 */
    @SuppressLint("ClickableViewAccessibility")
    fun View.pressable() {
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(120).setInterpolator(EASE).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(SPRING).start()
            }
            false
        }
    }

    /** 아래에서 떠오르며 나타나기 (순서대로) */
    fun View.enter(order: Int) {
        alpha = 0f
        translationY = context.dp(28f)
        animate().alpha(1f).translationY(0f)
            .setStartDelay(80L + order * 70L).setDuration(650).setInterpolator(EASE).start()
    }
}

/** 뒤에서 천천히 떠다니는 흐릿한 빛 덩어리 (안드로이드 12+는 진짜 블러) */
class BlobBackground(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var t = 0f
    private val anim = ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
        duration = 16000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }

    init {
        if (Build.VERSION.SDK_INT >= 31) {
            val r = ctx.resources.displayMetrics.density * 70
            setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    private fun blob(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        p.shader = RadialGradient(x, y, r, color, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, p)
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(Ui.BG)
        val w = width.toFloat(); val h = height.toFloat()
        val r = min(w, h) * 0.75f
        blob(c, w * (0.2f + 0.12f * cos(t)), h * (0.12f + 0.05f * sin(t * 2)), r, Color.argb(150, 76, 141, 255))
        blob(c, w * (0.85f + 0.1f * sin(t)), h * (0.32f + 0.06f * cos(t)), r * 0.85f, Color.argb(120, 140, 107, 255))
        blob(c, w * (0.4f + 0.15f * sin(t + 1.5f)), h * (0.78f + 0.05f * cos(t * 2)), r * 0.9f, Color.argb(90, 47, 216, 196))
    }
}

/** 가운데 큰 전원 구슬. 켜지면 빛나는 링이 돌고 파동이 퍼짐 */
class PowerOrb(ctx: Context) : View(ctx) {
    var on = false
        set(v) {
            if (field == v) return
            field = v
            ValueAnimator.ofFloat(level, if (v) 1f else 0f).apply {
                duration = 700; interpolator = Ui.EASE
                addUpdateListener { level = it.animatedValue as Float; invalidate() }
            }.start()
        }
    private var level = 0f
    private var spin = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2600; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { spin = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    private fun mix(a: Int, b: Int, k: Float): Int = Color.argb(
        (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * k).toInt(),
        (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt(),
    )

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val R = min(width, height) / 2f
        val core = R * 0.56f
        val k = level

        // 퍼지는 파동 (켜졌을 때만)
        if (k > 0.01f) {
            for (i in 0..1) {
                val ph = (spin + i * 0.5f) % 1f
                ring.strokeWidth = R * 0.03f
                ring.shader = null
                ring.color = Color.argb((90 * (1 - ph) * k).toInt(), 120, 180, 255)
                c.drawCircle(cx, cy, core + (R - core) * ph, ring)
            }
        }

        // 후광
        p.shader = RadialGradient(cx, cy, R,
            intArrayOf(mix(0x40FFFFFF, 0xAA4C8DFF.toInt(), k), 0x00000000), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, R, p)

        // 구슬 본체
        p.shader = LinearGradient(cx - core, cy - core, cx + core, cy + core,
            mix(0xFF2A2F3D.toInt(), Ui.BLUE, k), mix(0xFF181B24.toInt(), Ui.VIOLET, k), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, core, p)
        // 윗부분 하이라이트 (유리 느낌)
        p.shader = LinearGradient(cx, cy - core, cx, cy, 0x55FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawOval(cx - core * 0.72f, cy - core * 0.92f, cx + core * 0.72f, cy - core * 0.05f, p)

        // 도는 빛 링
        ring.strokeWidth = R * 0.045f
        ring.color = Color.WHITE
        ring.shader = SweepGradient(cx, cy,
            intArrayOf(0x00FFFFFF, mix(0x33FFFFFF, 0xFFFFFFFF.toInt(), k), 0x00FFFFFF), floatArrayOf(0f, 0.5f, 1f))
        c.save()
        c.rotate(spin * 360f * (0.3f + 0.7f * k), cx, cy)
        c.drawCircle(cx, cy, core + R * 0.1f, ring)
        c.restore()

        // 전원 아이콘
        ring.shader = null
        ring.color = mix(0xFF9AA3B5.toInt(), Color.WHITE, k)
        ring.strokeWidth = R * 0.055f
        val ir = core * 0.36f
        c.drawArc(cx - ir, cy - ir, cx + ir, cy + ir, -60f, 300f, false, ring)
        c.drawLine(cx, cy - ir * 1.25f, cx, cy - ir * 0.25f, ring)
    }
}

/** 사용법 카드의 작은 애니메이션: 엄지와 검지가 다가와 닿으면 효과가 터지고, 붙인 채 잠깐 유지했다 벌어짐 */
class PinchDemo(ctx: Context) : View(ctx) {
    private var t = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val f = Paint(Paint.ANTI_ALIAS_FLAG)
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2600; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    private fun seg(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, s: Float) {
        p.strokeWidth = s * 0.15f; p.color = 0x334C8DFF
        c.drawLine(x1, y1, x2, y2, p)
        p.strokeWidth = s * 0.085f; p.color = 0xE6EAF2FF.toInt()
        c.drawLine(x1, y1, x2, y2, p)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val s = min(w, h)
        // 0.2~0.35 오므림, 0.35~0.7 붙인 채 유지, 0.7~0.82 벌림
        val close = when {
            t < 0.2f -> 0f
            t < 0.35f -> Ui.EASE.getInterpolation((t - 0.2f) / 0.15f)
            t < 0.7f -> 1f
            t < 0.82f -> 1f - Ui.EASE.getInterpolation((t - 0.7f) / 0.12f)
            else -> 0f
        }
        val tipX = w * 0.5f; val tipY = h * 0.42f
        val gap = s * 0.2f * (1f - close)
        // 검지 (위) : 손등 쪽에서 끝으로
        val ix = tipX + s * 0.02f; val iy = tipY - gap / 2
        seg(c, w * 0.5f - s * 0.42f, h * 0.15f, w * 0.5f - s * 0.12f, iy - s * 0.06f, s)
        seg(c, w * 0.5f - s * 0.12f, iy - s * 0.06f, ix, iy, s)
        // 엄지 (아래)
        val tx = tipX + s * 0.02f; val ty = tipY + gap / 2
        seg(c, w * 0.5f - s * 0.4f, h * 0.85f, w * 0.5f - s * 0.1f, ty + s * 0.08f, s)
        seg(c, w * 0.5f - s * 0.1f, ty + s * 0.08f, tx, ty, s)

        // 조준 링
        val rx = tipX + s * 0.12f
        p.strokeWidth = s * 0.018f
        p.color = Color.argb((120 + 135 * close).toInt(), 255, 255, 255)
        c.drawCircle(rx, tipY, s * (0.11f - 0.04f * close), p)
        // 붙인 동안 파란 빛 (누르고 있음)
        if (close > 0.99f) {
            val pulse = 0.5f + 0.5f * sin(t * 40f)
            f.shader = RadialGradient(rx, tipY, s * (0.18f + 0.03f * pulse),
                Color.argb(170, 30, 136, 229), 0x001E88E5, Shader.TileMode.CLAMP)
            c.drawCircle(rx, tipY, s * (0.18f + 0.03f * pulse), f)
        }
        // 닿는 순간 효과
        if (t in 0.35f..0.6f) {
            val k = (t - 0.35f) / 0.25f
            val e = 1f - (1f - k) * (1f - k)
            f.shader = RadialGradient(rx, tipY, s * 0.22f * (0.4f + e),
                Color.argb((230 * (1 - k)).toInt(), 255, 220, 90), 0x00FFDC5A, Shader.TileMode.CLAMP)
            c.drawCircle(rx, tipY, s * 0.22f * (0.4f + e), f)
            p.color = Color.argb((255 * (1 - k)).toInt(), 255, 255, 255)
            c.drawCircle(rx, tipY, s * (0.08f + 0.22f * e), p)
        }
        f.shader = null
        f.color = Color.WHITE
        c.drawCircle(rx, tipY, s * 0.02f, f)
    }
}
