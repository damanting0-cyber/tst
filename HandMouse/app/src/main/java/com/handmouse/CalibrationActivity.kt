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
 * 눈 학습 화면. 터치 없이 자동으로 진행된다.
 * 1) 얼굴이 보이면 3초 카운트다운
 * 2) 화면 곳곳을 천천히 떠다니는 점을 눈으로 따라가는 동안 (홍채 위치, 얼굴 거리, 고개 방향) ↔ 점 위치를 모음
 * 3) 눈마다 모델을 학습해 저장하고, 눈 모드로 시작
 */
class CalibrationActivity : ComponentActivity() {

    companion object {
        const val RUN_MS = 22000L
        const val INTRO_MS = 3200L
        const val LAG_MS = 120L     // 눈이 점을 따라가는 지연
        const val MIN_SAMPLES = 180
    }

    private enum class Phase { WAIT_FACE, INTRO, RUN, FITTING, DONE, FAIL }

    @Volatile private var phase = Phase.WAIT_FACE
    private var phaseT = 0L
    private var frames: CameraFrames? = null
    private var tracker: FaceTracker? = null
    private val samples = ArrayList<GazeModel.Sample>()
    @Volatile private var faceSeenT = 0L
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
        // 손/눈 서비스가 카메라를 쓰고 있으면 잠시 끔
        if (HandTrackService.running) HandTrackService.stop(this)

        view = CalibView(this)
        val root = FrameLayout(this)
        root.addView(BlobBackground(this).apply { alpha = 0.45f }, FrameLayout.LayoutParams(-1, -1))
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        hideBars()

        // 서비스가 카메라를 놓을 시간을 조금 줌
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
        tracker = FaceTracker(this) { f, ts -> onFace(f, ts) }
        @Suppress("DEPRECATION")
        val rot = windowManager.defaultDisplay.rotation
        frames = CameraFrames(this, this, Size(1280, 960), rot) { bmp, ts ->
            tracker?.feed(bmp, ts, frames?.aspect ?: 0.75f)
        }.also { it.start() }
    }

    override fun onDestroy() {
        val t = tracker; tracker = null
        frames?.stop { t?.close() } ?: t?.close()
        frames = null
        super.onDestroy()
    }

    /** 시각 t(uptime ms)에서 점의 위치 (뷰 좌표). 리사주 곡선으로 화면 전체를 고르게 훑음 */
    fun dotAt(t: Long): Pair<Float, Float> {
        val s = (t - phaseT) / 1000.0
        val w = view.width.toFloat(); val h = view.height.toFloat()
        val mx = 0.08f; val my = 0.07f
        // 처음엔 가운데에서 천천히 출발
        val warm = min(1.0, s / 1.5)
        val x = 0.5 + 0.5 * warm * sin(2 * PI * s / 7.3)
        val y = 0.5 + 0.5 * warm * sin(2 * PI * s / 10.1 + 0.9)
        return (mx * w + (1 - 2 * mx) * w * x.toFloat()) to (my * h + (1 - 2 * my) * h * y.toFloat())
    }

    private fun setPhase(p: Phase) {
        phase = p
        phaseT = SystemClock.uptimeMillis()
    }

    private fun onFace(f: FaceFeatures.Face?, ts: Long) {
        if (f != null) faceSeenT = ts
        when (phase) {
            Phase.WAIT_FACE -> if (f != null) runOnUiThread { if (phase == Phase.WAIT_FACE) setPhase(Phase.INTRO) }
            Phase.RUN -> {
                if (f == null) return
                if (f.a.ear < 0.12f || f.b.ear < 0.12f) return // 깜빡이는 순간은 버림
                if (ts - phaseT < 1200) return                 // 출발 직후는 버림
                val (x, y) = dotAt(ts - LAG_MS)
                synchronized(samples) {
                    samples += GazeModel.Sample(f, x + loc[0], y + loc[1])
                }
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
                setPhase(Phase.RUN)
            }
            Phase.RUN -> if (now - phaseT > RUN_MS) {
                setPhase(Phase.FITTING)
                fit()
            }
            Phase.DONE -> if (now - phaseT > 2800 && !finishing) { finishing = true; finishAndStart() }
            Phase.FAIL -> if (now - phaseT > 2800) setPhase(Phase.WAIT_FACE)
            else -> {}
        }
    }

    private fun fit() {
        val data = synchronized(samples) { ArrayList(samples) }
        Thread {
            if (data.size < MIN_SAMPLES) {
                resultText = "얼굴이 잘 안 보였어요\n다시 해 볼게요"
                runOnUiThread { setPhase(Phase.FAIL) }
                return@Thread
            }
            val sw = view.width + loc[0]
            val sh = view.height + loc[1]
            val model = GazeModel.fit(data, sw, sh)
            model.save(this)
            val mm = model.errorPx.min() / (resources.displayMetrics.ydpi / 25.4f)
            resultText = "학습 완료\n평균 오차 약 ${"%.0f".format(mm)}mm"
            runOnUiThread { setPhase(Phase.DONE) }
        }.start()
    }

    private fun finishAndStart() {
        HandTrackService.setMode(this, HandTrackService.MODE_EYE)
        if (checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            // 카메라를 놓은 뒤 서비스 시작
            val t = tracker; tracker = null
            val f = frames; frames = null
            f?.stop { t?.close() }
            view.postDelayed({ HandTrackService.start(applicationContext); finish() }, 500)
        } else finish()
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
                Phase.WAIT_FACE -> {
                    lines(c, "얼굴을 화면 쪽으로 향해 주세요", cy - 20 * dp, text, 22 * dp, fade)
                    lines(c, "안쪽 화면 위 카메라에 얼굴이 보여야 해요", cy + 20 * dp, sub, 15 * dp, fade)
                }
                Phase.INTRO -> {
                    lines(c, "가운데 점을 눈으로만\n따라가 주세요", cy - 140 * dp, text, 24 * dp, fade)
                    lines(c, "머리는 편하게 두고, 눈은 깜빡여도 괜찮아요", cy - 50 * dp, sub, 15 * dp, fade)
                    val left = INTRO_MS - el
                    val n = ((left + 999) / 1000).coerceAtLeast(1)
                    val k = 1f - (left % 1000) / 1000f
                    lines(c, n.toString(), cy + 100 * dp, text, (56 + 20 * (1 - k)) * dp, 1f - k * 0.7f)
                    glowDot(c, cx, cy + 20 * dp, 26 * dp, Color.argb(200, 76, 141, 255))
                    p.color = Color.WHITE
                    c.drawCircle(cx, cy + 20 * dp, 6 * dp, p)
                }
                Phase.RUN -> {
                    // 진행 막대
                    val prog = (el.toFloat() / RUN_MS).coerceIn(0f, 1f)
                    p.color = Color.argb(40, 255, 255, 255)
                    c.drawRoundRect(24 * dp, 28 * dp, width - 24 * dp, 32 * dp, 2 * dp, 2 * dp, p)
                    p.color = Ui.BLUE
                    c.drawRoundRect(24 * dp, 28 * dp, 24 * dp + (width - 48 * dp) * prog, 32 * dp, 2 * dp, 2 * dp, p)

                    // 지나온 꼬리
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

                    if (now - faceSeenT > 600) {
                        lines(c, "얼굴이 안 보여요", height - 60 * dp, sub, 14 * dp)
                    }
                }
                Phase.FITTING -> {
                    lines(c, "학습 중…", cy, text, 22 * dp)
                }
                Phase.DONE, Phase.FAIL -> {
                    val ok = phase == Phase.DONE
                    val k = Ui.SPRING.getInterpolation(min(1f, el / 600f))
                    glowDot(c, cx, cy - 70 * dp, 70 * dp * k,
                        if (ok) Color.argb(180, 61, 220, 132) else Color.argb(160, 255, 182, 72))
                    lines(c, if (ok) "✓" else "!", cy - 52 * dp, text, 48 * dp * max(0.01f, k))
                    lines(c, resultText, cy + 40 * dp, text, 20 * dp, fade)
                    if (ok) lines(c, "한쪽 눈을 감고 보면 포인터가 나와요", cy + 110 * dp, sub, 14 * dp, fade)
                }
            }
        }
    }
}
