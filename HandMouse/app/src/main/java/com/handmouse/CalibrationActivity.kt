package com.handmouse

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Size
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 손 학습 화면. 터치 없이 자동으로 진행된다.
 * 1) 손이 보이면 3초 카운트다운
 * 2) 떠다니는 점을 엄지·검지 사이(집게 끝)로 따라가는 동안 손 위치·거리 ↔ 화면 위치를 모음
 * 3) 엄지·검지를 5번 맞대며 '닿았을 때'와 '벌렸을 때' 거리를 잼
 * 4) 학습해 저장하고 손마우스 시작
 */
class CalibrationActivity : ComponentActivity() {

    companion object {
        const val RUN_MS = 18000L
        const val INTRO_MS = 3200L
        const val LAG_MS = 90L
        const val MIN_SAMPLES = 150
    }

    private enum class Phase { WAIT, INTRO, RUN, PINCH, FITTING, DONE, FAIL }

    @Volatile private var phase = Phase.WAIT
    @Volatile private var phaseT = 0L
    private var frames: CameraFrames? = null
    private var tracker: HandTracker? = null
    private val samples = ArrayList<HandModel.Sample>()
    private val dists = ArrayList<Float>()
    private val tool = GestureEngine(1, 1)
    @Volatile private var seenT = 0L
    @Volatile private var closeNow = 0f
    @Volatile private var pinches = 0
    private var closedState = false
    private lateinit var view: CalibView
    private val loc = IntArray(2)
    private var resultText = ""
    private var finishing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        // 손 인식 서비스가 카메라를 쓰고 있으면 잠시 멈춤 (켜 둔 상태는 유지)
        if (HandTrackService.running) HandTrackService.pause(this)

        view = CalibView(this)
        val root = FrameLayout(this)
        root.addView(BlobBackground(this).apply { alpha = 0.45f }, FrameLayout.LayoutParams(-1, -1))
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        hideBars()

        view.postDelayed({ startTracking() }, 600)
    }

    private fun hideBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    private fun startTracking() {
        if (isFinishing) return
        tracker = HandTracker(this) { hs, _, ts -> onHand(hs.firstOrNull(), ts) }
        frames = CameraFrames(this, this, Size(640, 480)) { bmp, ts ->
            tracker?.feed(bmp, ts)
        }.also { it.start() }
    }

    override fun onDestroy() {
        val t = tracker; tracker = null
        val f = frames; frames = null
        if (f != null) f.stop { t?.close() } else t?.close()
        // 켜 둔 상태였다면 다시 켬 (학습 중 나간 경우 포함)
        if (!finishing && HandTrackService.wanted(this)) HandTrackService.start(applicationContext)
        super.onDestroy()
    }

    /** 시각 t(uptime ms)에서 점의 위치 (뷰 좌표). 리사주 곡선으로 화면 전체를 고르게 훑음 */
    fun dotAt(t: Long): Pair<Float, Float> {
        val s = (t - phaseT) / 1000.0
        val w = view.width.toFloat(); val h = view.height.toFloat()
        val mx = 0.08f; val my = 0.07f
        val warm = min(1.0, s / 1.5)
        val x = 0.5 + 0.5 * warm * sin(2 * PI * s / 7.3)
        val y = 0.5 + 0.5 * warm * sin(2 * PI * s / 10.1 + 0.9)
        return (mx * w + (1 - 2 * mx) * w * x.toFloat()) to (my * h + (1 - 2 * my) * h * y.toFloat())
    }

    private fun setPhase(p: Phase) {
        phase = p
        phaseT = SystemClock.uptimeMillis()
    }

    private fun onHand(h: GestureEngine.Hand?, ts: Long) {
        if (h != null) seenT = ts
        val aspect = frames?.aspect ?: 0.75f
        when (phase) {
            Phase.WAIT -> if (h != null) runOnUiThread { if (phase == Phase.WAIT) setPhase(Phase.INTRO) }
            Phase.RUN -> {
                if (h == null || ts - phaseT < 1200) return
                // 집게를 벌린 상태에서만 (맞대면 손 모양이 달라짐)
                if (tool.pinchDistance(h, aspect) < GestureEngine.PINCH_OFF_M) return
                val (x, y) = dotAt(ts - LAG_MS)
                val mx = (h.xs[4] + h.xs[8]) / 2f
                val my = (h.ys[4] + h.ys[8]) / 2f
                synchronized(samples) {
                    samples += HandModel.Sample(mx, my, HandModel.handSize(h, aspect), x + loc[0], y + loc[1])
                }
            }
            Phase.PINCH -> {
                if (h == null) return
                val d = tool.pinchDistance(h, aspect)
                synchronized(dists) { dists += d }
                closeNow = ((0.07f - d) / 0.05f).coerceIn(0f, 1f)
                // 화면 표시용 횟수 세기 (기본 기준)
                if (!closedState && d < GestureEngine.PINCH_ON_M * 1.15f) closedState = true
                else if (closedState && d > GestureEngine.PINCH_OFF_M) { closedState = false; pinches++ }
            }
            else -> {}
        }
    }

    /** 화면 그리기 루프에서 단계 전환 */
    fun tick(now: Long) {
        when (phase) {
            Phase.INTRO -> if (now - phaseT > INTRO_MS) {
                view.getLocationOnScreen(loc)
                synchronized(samples) { samples.clear() }
                synchronized(dists) { dists.clear() }
                pinches = 0
                setPhase(Phase.RUN)
            }
            Phase.RUN -> if (now - phaseT > RUN_MS) setPhase(Phase.PINCH)
            Phase.PINCH -> if (now - phaseT > 12000 || (pinches >= 5 && now - phaseT > 2500)) {
                setPhase(Phase.FITTING)
                fit()
            }
            Phase.DONE -> if (now - phaseT > 2800 && !finishing) { finishing = true; finishAndStart() }
            Phase.FAIL -> if (now - phaseT > 2800) setPhase(Phase.WAIT)
            else -> {}
        }
    }

    private fun fit() {
        val data = synchronized(samples) { ArrayList(samples) }
        val ds = synchronized(dists) { ArrayList(dists) }
        Thread {
            if (data.size < MIN_SAMPLES) {
                resultText = "손이 잘 안 보였어요\n다시 해 볼게요"
                runOnUiThread { setPhase(Phase.FAIL) }
                return@Thread
            }
            val model = HandModel.fit(data, ds, view.width + loc[0], view.height + loc[1])
            model.save(this)
            val mm = model.errorPx / (resources.displayMetrics.ydpi / 25.4f)
            resultText = "학습 완료\n평균 오차 약 ${"%.0f".format(mm)}mm"
            runOnUiThread { setPhase(Phase.DONE) }
        }.start()
    }

    private fun finishAndStart() {
        val t = tracker; tracker = null
        val f = frames; frames = null
        f?.stop { t?.close() }
        view.postDelayed({
            if (checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                HandTrackService.start(applicationContext)
            finish()
        }, 500)
    }

    /** 학습 화면 그림: 안내 글자, 카운트다운, 떠다니는 점, 진행 막대 */
    inner class CalibView(ctx: Context) : View(ctx) {
        private val dp = ctx.resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Ui.TEXT
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Ui.SUB
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
            addUpdateListener { invalidate() }
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
        override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

        private fun lines(c: Canvas, s: String, y: Float, paint: Paint, size: Float, alpha: Float = 1f) {
            paint.textSize = size
            paint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
            s.split("\n").forEachIndexed { i, line ->
                c.drawText(line, width / 2f, y + i * size * 1.4f, paint)
            }
        }

        private fun glowDot(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
            p.shader = RadialGradient(x, y, r, color, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
            c.drawCircle(x, y, r, p)
            p.shader = null
        }

        override fun onDraw(c: Canvas) {
            val now = SystemClock.uptimeMillis()
            tick(now)
            val cx = width / 2f; val cy = height / 2f
            val el = now - phaseT
            val fade = min(1f, el / 400f)

            when (phase) {
                Phase.WAIT -> {
                    lines(c, "카메라 앞에 손을 들어 주세요", cy - 20 * dp, text, 22 * dp, fade)
                    lines(c, "손바닥이 화면 쪽, 엄지와 검지를 살짝 벌리고", cy + 20 * dp, sub, 15 * dp, fade)
                }
                Phase.INTRO -> {
                    lines(c, "점을 엄지·검지 사이로\n가리키며 따라가 주세요", cy - 140 * dp, text, 24 * dp, fade)
                    lines(c, "손가락은 벌린 채로, 편한 거리에서", cy - 50 * dp, sub, 15 * dp, fade)
                    val left = INTRO_MS - el
                    val n = ((left + 999) / 1000).coerceAtLeast(1)
                    val k = 1f - (left % 1000) / 1000f
                    lines(c, n.toString(), cy + 100 * dp, text, (56 + 20 * (1 - k)) * dp, 1f - k * 0.7f)
                    glowDot(c, cx, cy + 20 * dp, 26 * dp, Color.argb(200, 76, 141, 255))
                    p.color = Color.WHITE
                    c.drawCircle(cx, cy + 20 * dp, 6 * dp, p)
                }
                Phase.RUN -> {
                    val prog = (el.toFloat() / RUN_MS).coerceIn(0f, 1f)
                    p.color = Color.argb(40, 255, 255, 255)
                    c.drawRoundRect(24 * dp, 28 * dp, width - 24 * dp, 32 * dp, 2 * dp, 2 * dp, p)
                    p.color = Ui.BLUE
                    c.drawRoundRect(24 * dp, 28 * dp, 24 * dp + (width - 48 * dp) * prog, 32 * dp, 2 * dp, 2 * dp, p)

                    for (i in 6 downTo 1) {
                        val (tx, ty) = dotAt(now - i * 45L)
                        glowDot(c, tx, ty, (14 - i) * dp, Color.argb(90 - i * 12, 120, 180, 255))
                    }
                    val (x, y) = dotAt(now)
                    val pulse = 0.5f + 0.5f * sin(now / 160.0).toFloat()
                    glowDot(c, x, y, (30 + 6 * pulse) * dp, Color.argb(190, 76, 141, 255))
                    p.color = Color.WHITE
                    c.drawCircle(x, y, 7 * dp, p)
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = 1.5f * dp
                    p.color = Color.argb(160, 255, 255, 255)
                    c.drawCircle(x, y, (14 + 4 * pulse) * dp, p)
                    p.style = Paint.Style.FILL

                    if (now - seenT > 600) lines(c, "손이 안 보여요", height - 60 * dp, sub, 14 * dp)
                }
                Phase.PINCH -> {
                    lines(c, "이제 엄지와 검지를\n5번 맞대 주세요", cy - 170 * dp, text, 24 * dp, fade)
                    lines(c, "톡 닿았다가 다시 벌리기", cy - 85 * dp, sub, 15 * dp, fade)
                    val bw = width * 0.6f; val bx = (width - bw) / 2; val by = cy
                    p.color = Color.argb(40, 255, 255, 255)
                    c.drawRoundRect(bx, by, bx + bw, by + 10 * dp, 5 * dp, 5 * dp, p)
                    p.color = Ui.BLUE
                    c.drawRoundRect(bx, by, bx + bw * closeNow, by + 10 * dp, 5 * dp, 5 * dp, p)
                    for (i in 0 until 5) {
                        val dx = cx + (i - 2) * 34 * dp
                        val on = i < pinches
                        if (on) glowDot(c, dx, cy + 70 * dp, 18 * dp, Color.argb(200, 61, 220, 132))
                        p.color = if (on) Color.WHITE else Color.argb(70, 255, 255, 255)
                        c.drawCircle(dx, cy + 70 * dp, 7 * dp, p)
                    }
                }
                Phase.FITTING -> lines(c, "학습 중…", cy, text, 22 * dp)
                Phase.DONE, Phase.FAIL -> {
                    val ok = phase == Phase.DONE
                    val k = Ui.SPRING.getInterpolation(min(1f, el / 600f))
                    glowDot(c, cx, cy - 70 * dp, 70 * dp * k,
                        if (ok) Color.argb(180, 61, 220, 132) else Color.argb(160, 255, 182, 72))
                    lines(c, if (ok) "✓" else "!", cy - 52 * dp, text, 48 * dp * max(0.01f, k))
                    lines(c, resultText, cy + 40 * dp, text, 20 * dp, fade)
                    if (ok) lines(c, "엄지·검지를 맞대면 눌러져요", cy + 110 * dp, sub, 14 * dp, fade)
                }
            }
        }
    }
}
