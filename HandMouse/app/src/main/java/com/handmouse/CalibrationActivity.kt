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
 * 3) 엄지·검지를 '살짝 뗀 채'로 유지 → 안 붙음 예시
 * 4) '꼭 붙인 채'로 유지 → 붙음 예시
 * 5) 붙음 판정 분류기를 학습
 * 6) 맞댐 학습: 과녁 5개를 '톡' 맞대서 클릭 → 내 맞대기 시간·흔들림·클릭 위치 차이를 재서 보정
 * 7) 저장하고 손마우스 시작
 * ("mode"="tap"으로 열면 6번 맞댐 학습만)
 */
class CalibrationActivity : ComponentActivity() {

    companion object {
        /** 학습 중에는 손마우스 서비스가 카메라를 쓰지 않게 */
        @Volatile var active = false
        const val RUN_MS = 18000L
        const val INTRO_MS = 3200L
        const val LAG_MS = 90L
        const val MIN_SAMPLES = 150
    }

    private enum class Phase { WAIT, INTRO, RUN, NEAR, HOLD, FITTING, TAPS, DONE, FAIL }

    @Volatile private var phase = Phase.WAIT
    @Volatile private var phaseT = 0L
    private var frames: CameraFrames? = null
    private var tracker: HandTracker? = null
    private val samples = ArrayList<HandModel.Sample>()
    private val pos = ArrayList<FloatArray>()
    private val neg = ArrayList<FloatArray>()
    @Volatile private var testEngine: GestureEngine? = null
    @Volatile private var lamp = 0f
    private val tapOnly by lazy { intent.getStringExtra("mode") == "tap" }

    // ── 맞댐 학습 ──
    private val targets = listOf(0.25f to 0.3f, 0.75f to 0.3f, 0.5f to 0.5f, 0.25f to 0.72f, 0.75f to 0.72f)
    @Volatile private var targetI = 0
    @Volatile private var curX = -1f
    @Volatile private var curY = -1f
    @Volatile private var curPinched = false
    @Volatile private var missT = 0L
    @Volatile private var hitT = 0L
    private var wasPinched = false
    private var pinchStartT = 0L
    private var pDownX = 0f
    private var pDownY = 0f
    private var pMaxMove = 0f
    private val durs = ArrayList<Float>()
    private val moves = ArrayList<Float>()
    private val offs = ArrayList<Pair<Float, Float>>()
    @Volatile private var seenT = 0L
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
        active = true
        if (HandTrackService.running) HandTrackService.pause(this)

        view = CalibView(this)
        val root = FrameLayout(this)
        root.addView(BlobBackground(this).apply { alpha = 0.45f }, FrameLayout.LayoutParams(-1, -1))
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        hideBars()

        waitThenStart(0)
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

    /** 서비스가 카메라를 완전히 놓을 때까지 기다렸다가 시작 */
    private fun waitThenStart(tries: Int) {
        view.postDelayed({
            if (HandTrackService.running && tries < 20) waitThenStart(tries + 1)
            else startTracking()
        }, if (tries == 0) 400 else 150)
    }

    private fun startTracking() {
        if (isFinishing) return
        tracker = HandTracker(this) { hs, _, ts -> onHand(hs.firstOrNull(), ts) }
        frames = CameraFrames(this, this, Size(640, 480)) { bmp, ts ->
            tracker?.feed(bmp, ts)
        }.also { it.wantPreview = true; it.start() }
    }

    override fun onDestroy() {
        val t = tracker; tracker = null
        val f = frames; frames = null
        if (f != null) f.stop { t?.close() } else t?.close()
        active = false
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

    @Volatile private var edgeT = 0L

    @Volatile private var lastHand: GestureEngine.Hand? = null

    private fun onHand(h: GestureEngine.Hand?, ts: Long) {
        lastHand = h
        if (h != null) {
            seenT = ts
            // 손가락이 카메라 위쪽 끝에 걸리면 곧 인식이 끊기니 미리 알려 줌
            if (h.ys.minOrNull() ?: 1f < 0.05f) edgeT = ts
        }
        val aspect = frames?.aspect ?: 0.75f
        when (phase) {
            Phase.WAIT -> if (h != null) runOnUiThread {
                if (phase == Phase.WAIT) {
                    if (tapOnly) startTaps(HandModel.load(this)) else setPhase(Phase.INTRO)
                }
            }
            Phase.RUN -> {
                if (h == null || ts - phaseT < 1200) return
                val f = GestureEngine.pinchFeatures(h, aspect)
                // 확실히 벌린 상태만 (맞대면 손 모양이 달라짐)
                if (GestureEngine.defaultProb(f) > 0.3f) return
                val (x, y) = dotAt(ts - LAG_MS)
                val mx = (h.xs[4] + h.xs[8]) / 2f
                val my = (h.ys[4] + h.ys[8]) / 2f
                synchronized(samples) {
                    samples += HandModel.Sample(mx, my, HandModel.handSize(h, aspect), x + loc[0], y + loc[1])
                    neg += f
                }
            }
            Phase.NEAR -> {
                if (h == null || ts - phaseT < 1000) return
                synchronized(samples) { neg += GestureEngine.pinchFeatures(h, aspect) }
            }
            Phase.HOLD -> {
                if (h == null || ts - phaseT < 1000) return
                synchronized(samples) { pos += GestureEngine.pinchFeatures(h, aspect) }
            }
            Phase.TAPS -> {
                val e = testEngine ?: return
                val out = e.update(listOfNotNull(h), aspect, ts)
                curX = out.cursorX - loc[0]; curY = out.cursorY - loc[1]
                curPinched = out.pressed
                lamp = out.bend
                if (out.pressed && !wasPinched) {
                    pinchStartT = ts; pDownX = out.cursorX; pDownY = out.cursorY; pMaxMove = 0f
                }
                if (out.pressed) pMaxMove = max(pMaxMove, kotlin.math.hypot(out.rawX - pDownX, out.rawY - pDownY))
                wasPinched = out.pressed
                for (a in out.actions) if (a is GestureEngine.Action.Tap) {
                    val dur = (ts - pinchStartT).toFloat()
                    synchronized(durs) { durs += dur; moves += pMaxMove }
                    val (fx, fy) = targets[targetI.coerceAtMost(targets.size - 1)]
                    val tx = fx * view.width + loc[0]; val ty = fy * view.height + loc[1]
                    val dist = kotlin.math.hypot(tx - a.x, ty - a.y)
                    if (dist < view.height * 0.12f) {
                        synchronized(durs) { offs += (tx - a.x) to (ty - a.y) }
                        hitT = SystemClock.uptimeMillis()
                        targetI++
                    } else missT = SystemClock.uptimeMillis()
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
                synchronized(samples) { samples.clear(); pos.clear(); neg.clear() }
                pinches = 0
                setPhase(Phase.RUN)
            }
            Phase.RUN -> if (now - phaseT > RUN_MS) setPhase(Phase.NEAR)
            Phase.NEAR -> if (now - phaseT > 5000) setPhase(Phase.HOLD)
            Phase.HOLD -> if (now - phaseT > 5000) { setPhase(Phase.FITTING); fit() }
            Phase.TAPS -> if ((targetI >= targets.size && now - hitT > 500) || now - phaseT > 45000) finishTaps()
            Phase.DONE -> if (now - phaseT > 2800 && !finishing) { finishing = true; finishAndStart() }
            Phase.FAIL -> if (now - phaseT > 2800) setPhase(Phase.WAIT)
            else -> {}
        }
    }

    private fun fit() {
        val data: List<HandModel.Sample>; val ps: List<FloatArray>; val ns: List<FloatArray>
        synchronized(samples) { data = ArrayList(samples); ps = ArrayList(pos); ns = ArrayList(neg) }
        Thread {
            if (data.size < MIN_SAMPLES || ps.size < 20 || ns.size < 40) {
                resultText = "손이 잘 안 보였어요\n다시 해 볼게요"
                runOnUiThread { setPhase(Phase.FAIL) }
                return@Thread
            }
            val model = HandModel.fit(data, ps, ns, view.width + loc[0], view.height + loc[1])
            model.save(this)
            val mm = model.errorPx / (resources.displayMetrics.ydpi / 25.4f)
            resultText = "학습 완료\n위치 오차 약 ${"%.0f".format(mm)}mm · 붙임 판정 ${"%.0f".format(model.pinchAcc * 100)}%"
            runOnUiThread { startTaps(model) }
        }.start()
    }

    /** 맞댐 학습 시작: 길게 누르기로 안 넘어가게(시간 측정용) 아주 긴 홀드 시간으로 */
    private fun startTaps(model: HandModel?) {
        view.getLocationOnScreen(loc)
        testEngine = GestureEngine(view.width + loc[0], view.height + loc[1], model,
            GestureEngine.Tuning(holdMs = 60_000L, slopPx = 1e9f))
        targetI = 0
        wasPinched = false
        synchronized(durs) { durs.clear(); moves.clear(); offs.clear() }
        setPhase(Phase.TAPS)
    }

    private fun pct(v: List<Float>, q: Float): Float = v.sorted()[((v.size - 1) * q).toInt()]

    private fun finishTaps() {
        val d: List<Float>; val m: List<Float>; val o: List<Pair<Float, Float>>
        synchronized(durs) { d = ArrayList(durs); m = ArrayList(moves); o = ArrayList(offs) }
        if (d.size < 3) {
            resultText = "맞댐이 잘 안 잡혔어요\n다시 해 볼게요"
            setPhase(Phase.FAIL)
            return
        }
        // 내 '톡' 맞대기가 걸리는 시간의 넉넉한 위쪽 + 여유 → 이보다 길면 홀드
        val hold = (pct(d, 0.9f) * 1.4f + 120f).coerceIn(400f, 1200f).toLong()
        // 맞대는 동안 커서가 흔들린 정도 + 여유 → 이보다 크게 움직여야 끌기
        val slop = (pct(m, 0.9f) * 1.5f + 40f).coerceIn(80f, 350f)
        val dx = if (o.size >= 2) pct(o.map { it.first }, 0.5f).coerceIn(-250f, 250f) else 0f
        val dy = if (o.size >= 2) pct(o.map { it.second }, 0.5f).coerceIn(-250f, 250f) else 0f
        GestureEngine.Tuning(hold, slop, dx, dy).save(this)
        val head = if (tapOnly) "맞댐 학습 완료" else resultText.substringBefore("\n").ifBlank { "학습 완료" }
        resultText = "$head\n클릭 판정 ${"%.1f".format(hold / 1000f)}초 · 흔들림 허용 ${slop.toInt()}px"
        setPhase(Phase.DONE)
    }

    private fun finishAndStart() {
        val t = tracker; tracker = null
        val f = frames; frames = null
        f?.stop { t?.close() }
        active = false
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

        /** 오른쪽 위 작은 카메라 미리보기 + 손 뼈대 (손이 화면 안에 잘 들어와 있는지 확인용) */
        private fun drawPreview(c: Canvas) {
            if (phase == Phase.FITTING || phase == Phase.DONE || phase == Phase.FAIL) return
            val bmp = frames?.preview ?: return
            val w = 110 * dp
            val h = w * bmp.height / bmp.width
            val l = width - w - 16 * dp; val t = 48 * dp
            val dst = android.graphics.RectF(l, t, l + w, t + h)
            c.save()
            val clip = android.graphics.Path().apply { addRoundRect(dst, 14 * dp, 14 * dp, android.graphics.Path.Direction.CW) }
            c.clipPath(clip)
            p.alpha = 220
            c.drawBitmap(bmp, null, dst, p)
            p.alpha = 255
            // 손 관절
            lastHand?.let { hd ->
                p.color = Color.argb(230, 90, 200, 255)
                for (i in 0 until 21) c.drawCircle(l + hd.xs[i] * w, t + hd.ys[i] * h, 2.2f * dp, p)
                p.color = Color.WHITE
                c.drawCircle(l + hd.xs[4] * w, t + hd.ys[4] * h, 3.5f * dp, p)
                c.drawCircle(l + hd.xs[8] * w, t + hd.ys[8] * h, 3.5f * dp, p)
            }
            c.restore()
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * dp
            p.color = if (lastHand != null) Color.argb(200, 61, 220, 132) else Color.argb(200, 255, 120, 90)
            c.drawRoundRect(dst, 14 * dp, 14 * dp, p)
            p.style = Paint.Style.FILL
        }

        override fun onDraw(c: Canvas) {
            val now = SystemClock.uptimeMillis()
            tick(now)
            drawPreview(c)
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
                    lines(c, "손을 크게 들 필요 없어요 · 가슴 앞에서 조금씩만", cy - 50 * dp, sub, 15 * dp, fade)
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
                    else if (now - edgeT < 700) lines(c, "손이 카메라 위로 벗어나요 · 손을 조금 내려 주세요", height - 60 * dp, text, 15 * dp)
                }
                Phase.NEAR, Phase.HOLD -> {
                    val near = phase == Phase.NEAR
                    lines(c, if (near) "엄지와 검지를 살짝 떼고\n그대로 있어 주세요" else "이번엔 엄지와 검지를\n꼭 붙이고 있어 주세요",
                        cy - 170 * dp, text, 24 * dp, fade)
                    lines(c, if (near) "닿을 듯 말 듯, 1cm 정도 · 손은 조금씩 움직여도 돼요" else "붙인 채로 손을 천천히 이리저리 움직여 주세요",
                        cy - 85 * dp, sub, 14 * dp, fade)
                    // 손가락 그림: 떨어진 두 점 / 붙은 두 점
                    val gap = if (near) 26 * dp else 0f
                    glowDot(c, cx, cy + 10 * dp, 46 * dp, if (near) Color.argb(120, 255, 182, 72) else Color.argb(150, 30, 136, 229))
                    p.color = Color.WHITE
                    c.drawCircle(cx - 9 * dp - gap / 2, cy + 10 * dp, 9 * dp, p)
                    c.drawCircle(cx + 9 * dp + gap / 2, cy + 10 * dp, 9 * dp, p)
                    // 남은 시간 원호
                    val k = ((now - phaseT) / 5000f).coerceIn(0f, 1f)
                    p.style = Paint.Style.STROKE; p.strokeWidth = 3 * dp; p.strokeCap = Paint.Cap.ROUND
                    p.color = Color.argb(60, 255, 255, 255)
                    c.drawCircle(cx, cy + 10 * dp, 64 * dp, p)
                    p.color = Ui.BLUE
                    c.drawArc(cx - 64 * dp, cy - 54 * dp, cx + 64 * dp, cy + 74 * dp, -90f, 360f * k, false, p)
                    p.style = Paint.Style.FILL
                    if (now - seenT > 600) lines(c, "손이 안 보여요", height - 60 * dp, sub, 14 * dp)
                }
                Phase.TAPS -> {
                    val done = targetI.coerceAtMost(targets.size)
                    lines(c, "과녁을 겨누고\n엄지·검지를 '톡' 맞대 주세요", 70 * dp, text, 20 * dp, fade)
                    lines(c, "평소 클릭하듯 짧게 · ${done}/${targets.size}", 70 * dp + 64 * dp, sub, 14 * dp, fade)
                    if (targetI < targets.size) {
                        val (fx, fy) = targets[targetI]
                        val tx = fx * width; val ty = fy * height
                        val pulse = 0.5f + 0.5f * sin(now / 200.0).toFloat()
                        glowDot(c, tx, ty, (54 + 8 * pulse) * dp, Color.argb(120, 255, 182, 72))
                        p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f * dp
                        p.color = Color.WHITE
                        c.drawCircle(tx, ty, 30 * dp, p)
                        c.drawCircle(tx, ty, 14 * dp, p)
                        p.style = Paint.Style.FILL
                    }
                    if (now - hitT < 500) {
                        val k = (now - hitT) / 500f
                        val (fx, fy) = targets[(targetI - 1).coerceIn(0, targets.size - 1)]
                        glowDot(c, fx * width, fy * height, (30 + 70 * k) * dp, Color.argb((220 * (1 - k)).toInt(), 61, 220, 132))
                    }
                    if (now - missT < 900) lines(c, "조금 빗나갔어요, 다시 한 번", height - 90 * dp, text, 16 * dp)
                    // 내 커서
                    if (curX >= 0) {
                        glowDot(c, curX, curY, 30 * dp,
                            if (curPinched) Color.argb(220, 30, 136, 229) else Color.argb((80 + 120 * lamp).toInt(), 160, 210, 255))
                        p.color = Color.WHITE
                        c.drawCircle(curX, curY, 5 * dp, p)
                    }
                    if (now - seenT > 600) lines(c, "손이 안 보여요", height - 60 * dp, sub, 14 * dp)
                }
                Phase.FITTING -> lines(c, "학습 중…", cy, text, 22 * dp)
                Phase.DONE, Phase.FAIL -> {
                    val ok = phase == Phase.DONE
                    val k = Ui.SPRING.getInterpolation(min(1f, el / 600f))
                    glowDot(c, cx, cy - 70 * dp, 70 * dp * k,
                        if (ok) Color.argb(180, 61, 220, 132) else Color.argb(160, 255, 182, 72))
                    lines(c, if (ok) "✓" else "!", cy - 52 * dp, text, 48 * dp * max(0.01f, k))
                    lines(c, resultText, cy + 40 * dp, text, 20 * dp, fade)
                    if (ok) lines(c, "톡 맞대면 클릭, 붙이고 있으면 길게 누르기", cy + 110 * dp, sub, 14 * dp, fade)
                }
            }
        }
    }
}
