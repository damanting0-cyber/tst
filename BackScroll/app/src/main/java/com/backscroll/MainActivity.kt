package com.backscroll

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.min

/**
 * 설정 화면 (바깥 커버 화면에서도 쓰기 좋게 작게).
 * - 준비 상태, 접근성 켜기
 * - 간격·넘길 길이·민감도 조절, X에서만/모든 앱
 * - 두드림 테스트: 실시간 충격 막대 + 두 번 두드림 횟수 + 방향 학습(화면 터치와 구분)
 */
class MainActivity : Activity(), SensorEventListener {

    private val BLUE = Color.rgb(29, 155, 240)
    private val TEXT = Color.rgb(236, 240, 246)
    private val SUB = Color.rgb(139, 152, 165)

    private lateinit var status: TextView
    private lateinit var a11yBtn: TextView
    private lateinit var meter: Meter
    private lateinit var testInfo: TextView
    private lateinit var dirInfo: TextView

    private lateinit var sm: SensorManager
    private val detector = TapDetector()
    private var doubles = 0
    private var learning = 0          // 남은 학습 횟수
    private val learnSigns = ArrayList<Int>()

    private val ticker = object : Runnable {
        override fun run() { refresh(); status.postDelayed(this, 700) }
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density)
    private fun dpi(v: Float) = dp(v).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sm = getSystemService(SensorManager::class.java)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(16f), dpi(18f), dpi(16f), dpi(28f))
        }
        setContentView(ScrollView(this).apply { addView(col); isVerticalScrollBarEnabled = false })

        col.addView(text("뒷탭 스크롤", 24f, TEXT, true))
        col.addView(text("X를 보다가 폰 뒷면을 톡톡, 두 번 두드리면\n자동 스크롤이 켜지고 꺼져요", 13f, SUB).apply {
            setLineSpacing(0f, 1.25f)
        }, lp(top = 6f))

        status = text("", 13f, TEXT, true).apply {
            setPadding(dpi(12f), dpi(7f), dpi(12f), dpi(7f))
        }
        col.addView(status, lp(top = 12f, w = -2))

        a11yBtn = button("접근성에서 '뒷탭 스크롤' 켜기") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        col.addView(a11yBtn, lp(top = 10f))
        col.addView(text("스위치가 회색으로 막혀 있으면: 앱 정보 → ⋮ → 제한된 설정 허용", 11.5f, SUB).apply {
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        }, lp(top = 6f))

        // ── 설정 ──
        col.addView(section("자동 스크롤"), lp(top = 20f))
        col.addView(card().apply {
            addView(slider("넘기는 간격", 2, 30, (Prefs.interval(context) * 2).toInt(),
                { "%.1f초".format(it / 2f) }) { Prefs.setInterval(context, it / 2f) })
            addView(slider("한 번에 넘길 길이", 3, 9, (Prefs.distance(context) * 10).toInt(),
                { "화면의 ${it * 10}%" }) { Prefs.setDistance(context, it / 10f) }, lp(top = 12f))
            addView(switch("X(트위터)에서만 작동", Prefs.onlyX(context)) { Prefs.setOnlyX(context, it) }, lp(top = 12f))
            addView(switch("켜고 끌 때 진동", Prefs.vibrate(context)) { Prefs.setVibrate(context, it) }, lp(top = 4f))
        }, lp(top = 8f))

        // ── 두드림 테스트 ──
        col.addView(section("두드림 테스트"), lp(top = 20f))
        col.addView(card().apply {
            addView(text("뒷면을 두드려 보세요. 막대가 선을 넘으면 두드림으로 잡혀요.", 12.5f, SUB).apply {
                setLineSpacing(0f, 1.2f)
            })
            meter = Meter(context)
            addView(meter, lp(top = 10f, h = dpi(44f)))
            testInfo = text("두 번 두드림 0회", 14f, TEXT, true)
            addView(testInfo, lp(top = 8f))
            addView(slider("민감도", 2, 14, (17 - Prefs.threshold(context) * 2.5f).toInt().coerceIn(2, 14),
                { if (it >= 12) "아주 예민" else if (it >= 8) "보통" else "둔감" }) {
                Prefs.setThreshold(context, (17 - it) / 2.5f)
                detector.threshold = Prefs.threshold(context)
            }, lp(top = 12f))
            dirInfo = text("", 12.5f, SUB).apply { setLineSpacing(0f, 1.2f) }
            addView(dirInfo, lp(top = 12f))
            addView(button("뒷면 방향 학습 (두 번 두드림 3회)") {
                learning = 3
                learnSigns.clear()
                detector.direction = 0
                refresh()
            }, lp(top = 8f))
        }, lp(top = 8f))
    }

    override fun onResume() {
        super.onResume()
        detector.threshold = Prefs.threshold(this)
        detector.direction = Prefs.direction(this)
        detector.reset()
        sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sm.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST)
        }
        status.post(ticker)
    }

    override fun onPause() {
        sm.unregisterListener(this)
        status.removeCallbacks(ticker)
        // 바뀐 설정을 서비스에 반영
        ScrollService.instance?.reloadSettings()
        super.onPause()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        val ev = detector.feed(e.values[0], e.values[1], e.values[2], e.timestamp / 1_000_000L)
        meter.push(detector.level, detector.threshold)
        if (ev == TapDetector.Event.DOUBLE) {
            doubles++
            meter.flash()
            if (learning > 0) {
                learnSigns += detector.lastSign
                learning--
                if (learning == 0) {
                    // 많이 나온 방향을 '뒷면'으로
                    val s = if (learnSigns.sum() >= 0) 1 else -1
                    Prefs.setDirection(this, s)
                    detector.direction = s
                }
            }
            refresh()
        }
    }

    private var lastOpen: Boolean? = null

    private fun refresh() {
        val open = Prefs.isOpen(this)
        if (open != lastOpen) {
            lastOpen = open
            if (learning == 0) detector.direction = Prefs.direction(this, open)
            detector.reset()
        }
        val on = ScrollService.isEnabled(this)
        val (t, c) = when {
            !on -> "○ 접근성 꺼짐" to Color.rgb(255, 182, 72)
            ScrollService.autoOn -> "● 자동 스크롤 중" to Color.rgb(61, 220, 132)
            ScrollService.targetSeen -> "● X 감지됨 · 두 번 두드리면 시작" to BLUE
            else -> "● 대기 중 · X를 열면 작동" to SUB
        }
        status.text = t
        status.setTextColor(c)
        status.background = GradientDrawable().apply {
            cornerRadius = dp(100f)
            setColor(Color.argb(0x22, Color.red(c), Color.green(c), Color.blue(c)))
        }
        a11yBtn.visibility = if (on) View.GONE else View.VISIBLE
        testInfo.text = "두 번 두드림 ${doubles}회"
        dirInfo.text = when {
            learning > 0 -> "학습 중… 뒷면을 두 번 두드리기를 ${learning}번 더 해 주세요"
            else -> {
                val o = Prefs.direction(this, true) != 0
                val f = Prefs.direction(this, false) != 0
                val now = if (Prefs.isOpen(this)) "펼친 상태" else "접은 상태"
                "방향 학습 · 펼친 상태 ${if (o) "✓" else "안 함"} · 접은 상태 ${if (f) "✓" else "안 함"}\n" +
                    "지금은 $now — 접었을 때와 폈을 때 각각 한 번씩 학습해 주세요 (안 한 자세는 화면 터치와 구분 못 함)"
            }
        }
    }

    // ───────── 화면 부품 ─────────

    private fun lp(top: Float = 0f, w: Int = -1, h: Int = -2) =
        LinearLayout.LayoutParams(w, h).apply { topMargin = dpi(top) }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun section(s: String) = text(s, 12.5f, SUB, true).apply { letterSpacing = 0.05f }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpi(14f), dpi(14f), dpi(14f), dpi(14f))
        background = GradientDrawable().apply {
            cornerRadius = dp(18f)
            setColor(Color.argb(0x14, 255, 255, 255))
            setStroke(dpi(1f), Color.argb(0x1E, 255, 255, 255))
        }
    }

    private fun button(s: String, onClick: () -> Unit) = text(s, 14f, Color.WHITE, true).apply {
        gravity = Gravity.CENTER
        setPadding(dpi(12f), dpi(12f), dpi(12f), dpi(12f))
        background = GradientDrawable().apply { cornerRadius = dp(14f); setColor(BLUE) }
        setOnClickListener {
            animate().scaleX(0.96f).scaleY(0.96f).setDuration(80).withEndAction {
                animate().scaleX(1f).scaleY(1f).setDuration(160).start()
            }.start()
            onClick()
        }
    }

    private fun slider(label: String, min: Int, max: Int, value: Int, fmt: (Int) -> String, onChange: (Int) -> Unit) =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val head = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            head.addView(text(label, 14f, TEXT), LinearLayout.LayoutParams(0, -2, 1f))
            val v = text(fmt(value), 14f, BLUE, true)
            head.addView(v)
            addView(head)
            addView(SeekBar(context).apply {
                this.min = min; this.max = max; progress = value.coerceIn(min, max)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { v.text = fmt(p); onChange(p) }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            }, lp(top = 2f))
        }

    @Suppress("DEPRECATION")
    private fun switch(label: String, value: Boolean, onChange: (Boolean) -> Unit) = Switch(this).apply {
        text = label
        textSize = 14f
        setTextColor(TEXT)
        isChecked = value
        setOnCheckedChangeListener { _, c -> onChange(c) }
    }

    /** 실시간 충격 막대: 가운데 기준 위(+)/아래(-), 기준선, 감지되면 반짝 */
    private inner class Meter(ctx: Context) : View(ctx) {
        private val hist = FloatArray(120)
        private var i = 0
        private var thr = 2.5f
        private var flashT = 0L
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()

        fun push(v: Float, t: Float) {
            hist[i] = v; i = (i + 1) % hist.size; thr = t
            postInvalidateOnAnimation()
        }

        fun flash() { flashT = SystemClock.uptimeMillis() }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val flash = SystemClock.uptimeMillis() - flashT < 250
            p.color = if (flash) Color.argb(60, 61, 220, 132) else Color.argb(18, 255, 255, 255)
            r.set(0f, 0f, w, h)
            c.drawRoundRect(r, dp(10f), dp(10f), p)
            val scale = (h / 2 - dp(3f)) / (thr * 2.2f)
            // 기준선
            p.color = Color.argb(120, 255, 182, 72)
            p.strokeWidth = dp(1f)
            c.drawLine(0f, h / 2 - thr * scale, w, h / 2 - thr * scale, p)
            c.drawLine(0f, h / 2 + thr * scale, w, h / 2 + thr * scale, p)
            // 막대들
            val bw = w / hist.size
            for (k in hist.indices) {
                val v = hist[(i + k) % hist.size]
                val over = abs(v) > thr
                p.color = if (over) Color.rgb(61, 220, 132) else BLUE
                val y = min(abs(v) * scale, h / 2)
                if (v >= 0) c.drawRect(k * bw, h / 2 - y, k * bw + bw * 0.7f, h / 2, p)
                else c.drawRect(k * bw, h / 2, k * bw + bw * 0.7f, h / 2 + y, p)
            }
        }
    }
}
