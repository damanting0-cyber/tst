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

/** 사용법 카드의 작은 애니메이션: 검지가 까딱하면 끝에서 효과가 터짐 */
class FlickDemo(ctx: Context) : View(ctx) {
    private var t = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val f = Paint(Paint.ANTI_ALIAS_FLAG)
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2200; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val s = min(w, h)
        // 0.35~0.5 구부림, 0.5~0.6 펴기
        val bend = when {
            t < 0.35f -> 0f
            t < 0.47f -> Ui.EASE.getInterpolation((t - 0.35f) / 0.12f)
            t < 0.58f -> 1f - Ui.EASE.getInterpolation((t - 0.47f) / 0.11f)
            else -> 0f
        }
        val bx = w * 0.5f; val by = h * 0.88f                 // 손등 쪽
        val l1 = s * 0.32f; val l2 = s * 0.26f
        val a1 = -90f + 20f * bend                              // 첫 마디 각도
        val a2 = a1 + 75f * bend                                // 끝 마디 각도
        fun rad(d: Float) = Math.toRadians(d.toDouble())
        val jx = bx + (cos(rad(a1)) * l1).toFloat(); val jy = by + (sin(rad(a1)) * l1).toFloat()
        val tx = jx + (cos(rad(a2)) * l2).toFloat(); val ty = jy + (sin(rad(a2)) * l2).toFloat()

        // 손가락: 빛 → 몸통
        p.strokeWidth = s * 0.16f; p.color = 0x334C8DFF
        c.drawLine(bx, by, jx, jy, p); c.drawLine(jx, jy, tx, ty, p)
        p.strokeWidth = s * 0.09f; p.color = 0xE6EAF2FF.toInt()
        c.drawLine(bx, by, jx, jy, p); c.drawLine(jx, jy, tx, ty, p)

        // 조준 링 (원래 끝 자리 고정)
        val ox = bx; val oy = by - l1 - l2
        p.strokeWidth = s * 0.018f
        p.color = Color.argb((120 + 135 * bend).toInt(), 255, 255, 255)
        val rr = s * (0.12f - 0.05f * bend)
        c.drawCircle(ox, oy, rr, p)

        // 클릭 효과
        if (t in 0.55f..0.85f) {
            val k = (t - 0.55f) / 0.3f
            val e = 1f - (1f - k) * (1f - k)
            f.shader = RadialGradient(ox, oy, s * 0.22f * (0.4f + e),
                Color.argb((230 * (1 - k)).toInt(), 255, 220, 90), 0x00FFDC5A, Shader.TileMode.CLAMP)
            c.drawCircle(ox, oy, s * 0.22f * (0.4f + e), f)
            p.color = Color.argb((255 * (1 - k)).toInt(), 255, 255, 255)
            c.drawCircle(ox, oy, s * (0.08f + 0.22f * e), p)
        }
        f.shader = null
        f.color = Color.WHITE
        c.drawCircle(tx, ty, s * 0.028f, f)
    }
}

/** 눈 모드 사용법 애니메이션: 왼눈 감기 → 오른눈으로 둘러보기 → 오른눈 깜빡 → 클릭 */
class WinkDemo(ctx: Context) : View(ctx) {
    private var t = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val f = Paint(Paint.ANTI_ALIAS_FLAG)
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 3600; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    private fun ramp(a: Float, b: Float) = Ui.EASE.getInterpolation(((t - a) / (b - a)).coerceIn(0f, 1f))

    /** open: 0(감음)~1(뜸), look: 홍채 좌우 위치 -1~1 */
    private fun eye(c: Canvas, x: Float, y: Float, w: Float, open: Float, look: Float) {
        val h = w * 0.42f * open
        p.strokeWidth = w * 0.06f
        p.color = 0xE6EAF2FF.toInt()
        if (open < 0.08f) {
            c.drawArc(x - w / 2, y - w * 0.12f, x + w / 2, y + w * 0.12f, 20f, 140f, false, p)
            return
        }
        c.drawOval(x - w / 2, y - h / 2, x + w / 2, y + h / 2, p)
        c.save()
        c.clipRect(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        f.shader = null
        f.color = Ui.BLUE
        c.drawCircle(x + look * w * 0.22f, y, w * 0.18f, f)
        f.color = Color.WHITE
        c.drawCircle(x + look * w * 0.22f - w * 0.05f, y - w * 0.05f, w * 0.045f, f)
        c.restore()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val ew = min(w * 0.22f, h * 0.5f)
        val cy = h * 0.38f
        // 0.08~0.18 왼눈 감기, 0.2~0.55 둘러보기, 0.6~0.7 오른눈 깜빡, 0.9~ 왼눈 뜨기
        val leftOpen = 1f - ramp(0.08f, 0.16f) + ramp(0.88f, 0.96f)
        val look = when {
            t < 0.2f -> 0f
            t < 0.55f -> sin((t - 0.2f) / 0.35f * 2 * Math.PI).toFloat() * 0.9f
            else -> 0f
        }
        val blink = if (t in 0.6f..0.72f) 1f - sin(((t - 0.6f) / 0.12f) * Math.PI).toFloat() else 1f
        eye(c, w * 0.5f - ew * 0.75f, cy, ew, leftOpen, look)
        eye(c, w * 0.5f + ew * 0.75f, cy, ew, blink, look)

        // 화면 위 포인터
        val active = t in 0.18f..0.9f
        if (active) {
            val px = w * 0.5f + look * w * 0.28f
            val py = h * 0.78f
            f.shader = RadialGradient(px, py, h * 0.16f, Color.argb(120, 90, 170, 255), 0x005AAAFF, Shader.TileMode.CLAMP)
            c.drawCircle(px, py, h * 0.16f, f)
            p.strokeWidth = h * 0.012f
            p.color = Color.WHITE
            c.drawCircle(px, py, h * 0.07f, p)
            if (t in 0.66f..0.88f) {
                val k = (t - 0.66f) / 0.22f
                val e = 1f - (1f - k) * (1f - k)
                p.color = Color.argb((255 * (1 - k)).toInt(), 255, 220, 90)
                c.drawCircle(px, py, h * (0.06f + 0.18f * e), p)
            }
        }
    }
}
