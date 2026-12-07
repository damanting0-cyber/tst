package com.daman.boxstack

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * 접근성 서비스: 플로팅 패널 + 탭 위치 표시 + 정확한 시각에 탭.
 */
class AutoService : AccessibilityService() {

    companion object {
        @Volatile var instance: AutoService? = null
        const val PREFS = "boxstack"
    }

    /** 자동쌓기 켜짐 여부 */
    @Volatile var active = false
        private set

    private val main = Handler(Looper.getMainLooper())
    private lateinit var tapThread: HandlerThread
    private lateinit var tapHandler: Handler
    private lateinit var wm: WindowManager

    private var panel: LinearLayout? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private var marker: View? = null
    private var markerLp: WindowManager.LayoutParams? = null
    private var guide: GuideView? = null
    private var startBtn: Button? = null
    private var statusTv: TextView? = null

    private var tapX = 0f
    private var tapY = 0f
    private var lastTapShownAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        tapThread = HandlerThread("tap", Process.THREAD_PRIORITY_URGENT_DISPLAY).also { it.start() }
        tapHandler = Handler(tapThread.looper)
        val p = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val dm = resources.displayMetrics
        tapX = p.getFloat("tapX", dm.widthPixels / 2f)
        tapY = p.getFloat("tapY", dm.heightPixels * 0.88f)
        loadBrainSettings()
        showOverlay()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        stopAuto()
        hideOverlay()
        instance = null
        if (::tapThread.isInitialized) tapThread.quitSafely()
        super.onDestroy()
    }

    fun loadBrainSettings() {
        val p = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        CaptureService.brain.latencyMs = p.getFloat("latency", 60f)
        CaptureService.brain.autoLearn = p.getBoolean("autoLearn", true)
        CaptureService.brain.cooldownMs = p.getLong("cooldown", 300L)
        CaptureService.rec.enabled = p.getBoolean("debugRec", true)
    }

    private fun saveLatency() {
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat("latency", CaptureService.brain.latencyMs).apply()
    }

    fun toast(msg: String) = main.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    // ───────────────── 플로팅 ─────────────────

    @SuppressLint("ClickableViewAccessibility")
    fun showOverlay() {
        if (panel != null) return
        val type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY

        // 1) 탭/박스 위치 안내선 (터치 통과)
        val g = GuideView(this)
        guide = g
        wm.addView(g, WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START })

        // 2) 탭 위치 표시 (멈춰 있을 때 끌어서 옮김)
        val size = dp(56f).toInt()
        val mk = TextView(this).apply {
            text = "탭"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 13f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(150, 49, 130, 246))
                setStroke(dp(2f).toInt(), Color.WHITE)
            }
        }
        val mlp = WindowManager.LayoutParams(
            size, size, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (tapX - size / 2).toInt(); y = (tapY - size / 2).toInt()
        }
        var dX = 0f; var dY = 0f
        mk.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dX = mlp.x - e.rawX; dY = mlp.y - e.rawY }
                MotionEvent.ACTION_MOVE -> {
                    mlp.x = (e.rawX + dX).toInt(); mlp.y = (e.rawY + dY).toInt()
                    wm.updateViewLayout(v, mlp)
                }
                MotionEvent.ACTION_UP -> {
                    tapX = mlp.x + size / 2f; tapY = mlp.y + size / 2f
                    getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putFloat("tapX", tapX).putFloat("tapY", tapY).apply()
                }
            }
            true
        }
        marker = mk; markerLp = mlp
        wm.addView(mk, mlp)

        // 3) 조작 패널
        val pn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(8f).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = dp(14f); setColor(Color.argb(225, 25, 31, 40))
            }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val sb = Button(this).apply {
            text = "▶ 시작"; isAllCaps = false; textSize = 13f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { cornerRadius = dp(10f); setColor(Color.rgb(49, 130, 246)) }
            setOnClickListener { if (active) stopAuto() else startAuto() }
        }
        val close = Button(this).apply {
            text = "✕"; textSize = 13f; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { cornerRadius = dp(10f); setColor(Color.rgb(78, 89, 104)) }
            setOnClickListener { stopAuto(); hideOverlay() }
        }
        row.addView(sb, LinearLayout.LayoutParams(dp(92f).toInt(), dp(40f).toInt()))
        row.addView(close, LinearLayout.LayoutParams(dp(40f).toInt(), dp(40f).toInt()).apply { leftMargin = dp(6f).toInt() })
        val st = TextView(this).apply {
            setTextColor(Color.rgb(230, 232, 235)); textSize = 11f
            text = "파란 '탭' 원을 게임 버튼 위로 옮기고\n시작을 누르세요"
            setPadding(0, dp(6f).toInt(), 0, 0)
        }
        // 타이밍 즉석 조절: 더 일찍(=보정 +10ms) / 더 늦게(=보정 -10ms)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6f).toInt(), 0, 0) }
        fun adj(label: String, d: Float) = Button(this).apply {
            text = label; isAllCaps = false; textSize = 12f; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { cornerRadius = dp(10f); setColor(Color.rgb(78, 89, 104)) }
            setOnClickListener {
                val b = CaptureService.brain
                b.latencyMs = (b.latencyMs + d).coerceIn(0f, 400f)
                saveLatency()
                if (!active) statusTv?.text = "보정 ${"%.0f".format(b.latencyMs)}ms"
            }
        }
        row2.addView(adj("◀ 더 일찍", 10f), LinearLayout.LayoutParams(dp(66f).toInt(), dp(36f).toInt()))
        row2.addView(adj("더 늦게 ▶", -10f), LinearLayout.LayoutParams(dp(66f).toInt(), dp(36f).toInt()).apply { leftMargin = dp(6f).toInt() })
        pn.addView(row); pn.addView(row2); pn.addView(st)
        val plp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(8f).toInt(); y = dp(40f).toInt() }
        // 상태 글씨를 끌면 패널 이동
        var pX = 0f; var pY = 0f
        st.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { pX = plp.x - e.rawX; pY = plp.y - e.rawY }
                MotionEvent.ACTION_MOVE -> { plp.x = (e.rawX + pX).toInt(); plp.y = (e.rawY + pY).toInt(); wm.updateViewLayout(pn, plp) }
                MotionEvent.ACTION_UP -> main.postDelayed({ updateSkips() }, 50)
            }
            true
        }
        panel = pn; panelLp = plp; startBtn = sb; statusTv = st
        wm.addView(pn, plp)
        main.post(ticker)
    }

    fun hideOverlay() {
        main.removeCallbacks(ticker)
        listOf<View?>(panel, marker, guide).forEach { v -> if (v != null) runCatching { wm.removeView(v) } }
        panel = null; marker = null; guide = null; startBtn = null; statusTv = null
    }

    // ───────────────── 시작/정지 ─────────────────

    private fun startAuto() {
        loadBrainSettings()
        if (!CaptureService.running) {
            startBtn?.text = "허용 대기…"
            startActivity(Intent(this, CaptureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        setActive(true)
    }

    fun onCaptureStarted() = setActive(true)

    fun onCaptureEnded() { setActive(false) }

    private fun stopAuto() {
        setActive(false)
        if (CaptureService.running) stopService(Intent(this, CaptureService::class.java))
    }

    /** 우리 플로팅(패널·탭 표시)이 있는 곳은 두뇌가 무시하도록 알려줌 */
    private fun updateSkips() {
        val sc = CaptureService.scale
        val rects = ArrayList<FloatArray>()
        for (v in listOf<View?>(panel, marker)) {
            if (v == null || v.width == 0) continue
            val loc = IntArray(2); v.getLocationOnScreen(loc)
            rects.add(floatArrayOf(loc[0] / sc, loc[1] / sc, (loc[0] + v.width) / sc, (loc[1] + v.height) / sc))
        }
        CaptureService.brain.setSkips(rects)
    }

    private fun setActive(on: Boolean) {
        if (!on && active) saveLatency()
        active = on
        if (on) { CaptureService.brain.reset(); CaptureService.rec.reset(); main.postDelayed({ updateSkips() }, 100) }
        tapHandler.removeCallbacksAndMessages(null)
        startBtn?.text = if (on) "■ 정지" else "▶ 시작"
        (startBtn?.background as? GradientDrawable)?.setColor(if (on) Color.rgb(240, 68, 82) else Color.rgb(49, 130, 246))
        // 켜져 있는 동안 탭 표시는 터치를 통과시켜야 우리가 보낸 탭이 게임에 닿음
        val mk = marker; val lp = markerLp
        if (mk != null && lp != null) {
            lp.flags = if (on) lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                       else lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            mk.alpha = if (on) 0.45f else 1f
            runCatching { wm.updateViewLayout(mk, lp) }
        }
    }

    // ───────────────── 탭 ─────────────────

    /** uptime 기준 atMs에 정확히 탭 (캡처 스레드에서 호출) */
    fun scheduleTap(atMs: Long) {
        tapHandler.removeCallbacksAndMessages(null)
        tapHandler.postAtTime({ doTap() }, atMs)
    }

    private fun doTap() {
        if (!active) return
        val path = Path().apply { moveTo(tapX, tapY) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 5))
            .build()
        dispatchGesture(g, null, null)
        lastTapShownAt = SystemClock.uptimeMillis()
    }

    // ───────────────── 화면 표시 갱신 ─────────────────

    private val ticker = object : Runnable {
        override fun run() {
            val b = CaptureService.brain
            val s = CaptureService.scale
            guide?.let {
                it.show = active
                it.moverX = if (b.moverX >= 0) b.moverX * s else -1f
                it.targetX = if (b.targetX >= 0) b.targetX * s else -1f
                it.invalidate()
            }
            if (active) {
                val err = if (b.lastErrPx.isNaN()) "-" else "%+.1fpx".format(b.lastErrPx * s)
                statusTv?.text = "${b.state}\n탭 ${b.taps}회 · 보정 ${"%.0f".format(b.latencyMs)}ms\n" +
                    "마지막 오차 $err · ${CaptureService.fps}fps"
            }
            main.postDelayed(this, 16)
        }
    }

    /** 움직이는 박스(하늘색)·목표(초록) 중심선과 탭 순간 표시. 터치 통과 */
    class GuideView(c: Context) : View(c) {
        var show = false
        var moverX = -1f
        var targetX = -1f
        private val pM = Paint().apply { color = Color.argb(200, 0, 200, 255); strokeWidth = 4f }
        private val pT = Paint().apply { color = Color.argb(200, 0, 170, 80); strokeWidth = 4f }
        override fun onDraw(canvas: Canvas) {
            if (!show) return
            val h = height.toFloat()
            // 박스 영역에 겹치지 않게 화면 맨 위/아래 짧게만 그림 (탐지를 방해하지 않게)
            if (targetX >= 0) { canvas.drawLine(targetX, 0f, targetX, h * 0.2f, pT) }
            if (moverX >= 0) { canvas.drawLine(moverX, h * 0.05f, moverX, h * 0.22f, pM) }
        }
    }
}
