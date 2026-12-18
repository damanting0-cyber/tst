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
    private lateinit var tapSection: View
    private lateinit var tapCard: View
    private lateinit var tiltSection: View
    private lateinit var tiltCard: View
    private lateinit var tiltMeter: TiltMeter
    private lateinit var tiltInfo: TextView
    private lateinit var modeTilt: TextView
    private lateinit var modeTap: TextView
    private val tilt = TiltDetector()
    private var ups = 0
    private var downs = 0

    private lateinit var sm: SensorManager
    private val detector = TapDetector().apply { instantTaps = true }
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
        col.addView(text("X를 보다가 폰을 오른쪽으로 기울이면 내려가고\n왼쪽으로 기울이면 올라가요", 13f, SUB).apply {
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

        // ── 조작 방식 ──
        col.addView(section("조작 방식"), lp(top = 20f))
        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            modeTilt = button("기울이기") { setMode(true) }
            modeTap = button("뒷면 두드림") { setMode(false) }
            addView(modeTilt, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dpi(6f) })
            addView(modeTap, LinearLayout.LayoutParams(0, -2, 1f))
        }, lp(top = 8f))

        // ── 기울이기 ──
        tiltSection = section("기울이기 테스트")
        col.addView(tiltSection, lp(top = 20f))
        tiltCard = card().apply {
            addView(text("폰을 좌우로 기울여 보세요. 바늘이 주황 선을 넘으면 넘어가요.\n평소 쥐는 각도는 자동으로 가운데로 맞춰져요.", 12.5f, SUB).apply {
                setLineSpacing(0f, 1.2f)
            })
            tiltMeter = TiltMeter(context)
            addView(tiltMeter, lp(top = 10f, h = dpi(54f)))
            tiltInfo = text("올리기 0 · 내리기 0", 14f, TEXT, true)
            addView(tiltInfo, lp(top = 8f))
            addView(slider("넘어가는 기울기", 8, 35, Prefs.tiltAngle(context).toInt(), { "${it}°" }) {
                Prefs.setTiltAngle(context, it.toFloat()); Prefs.applyTilt(context, tilt)
            }, lp(top = 12f))
            addView(switch("기울인 채 있으면 계속 넘기기", Prefs.tiltRepeat(context)) {
                Prefs.setTiltRepeat(context, it); Prefs.applyTilt(context, tilt)
            }, lp(top = 8f))
            addView(switch("좌우 바꾸기 (오른쪽=올리기)", Prefs.tiltFlip(context)) {
                Prefs.setTiltFlip(context, it); Prefs.applyTilt(context, tilt)
            }, lp(top = 4f))
        }
        col.addView(tiltCard, lp(top = 8f))

        // ── 설정 ──
        col.addView(section("스크롤"), lp(top = 20f))
        col.addView(card().apply {
            addView(slider("한 번에 움직일 길이", 2, 14, (Prefs.distance(context) * 20).toInt().coerceIn(2, 14),
                { "화면의 ${it * 5}%" }) { Prefs.setDistance(context, it / 20f) })
            addView(switch("X(트위터)에서만 작동", Prefs.onlyX(context)) { Prefs.setOnlyX(context, it) }, lp(top = 12f))
            addView(switch("넘어갈 때 짧은 진동", Prefs.vibrate(context)) { Prefs.setVibrate(context, it) }, lp(top = 4f))
        }, lp(top = 8f))

        // ── 두드림 테스트 ──
        tapSection = section("두드림 테스트")
        col.addView(tapSection, lp(top = 20f))
        tapCard = card().apply {
            addView(text("뒷면을 두드려 보세요. 막대가 선을 넘으면 두드림으로 잡혀요.", 12.5f, SUB).apply {
                setLineSpacing(0f, 1.2f)
            })
            meter = Meter(context)
            addView(meter, lp(top = 10f, h = dpi(44f)))
            testInfo = text("두드림 0회", 14f, TEXT, true)
            addView(testInfo, lp(top = 8f))
            addView(slider("민감도", 2, 14, (17 - Prefs.threshold(context) * 2.5f).toInt().coerceIn(2, 14),
                { if (it >= 12) "아주 예민" else if (it >= 8) "보통" else "둔감" }) {
                Prefs.setThreshold(context, (17 - it) / 2.5f)
                detector.threshold = Prefs.threshold(context)
            }, lp(top = 12f))
            dirInfo = text("", 12.5f, SUB).apply { setLineSpacing(0f, 1.2f) }
            addView(dirInfo, lp(top = 12f))
            addView(button("뒷면 방향 학습 (뒷면 5번 두드리기)") {
                learning = 5
                learnSigns.clear()
                detector.direction = 0
                refresh()
            }, lp(top = 8f))
        }
        col.addView(tapCard, lp(top = 8f))
        showMode()
    }

    private fun setMode(t: Boolean) {
        Prefs.setTiltMode(this, t)
        ScrollService.instance?.reloadSettings()
        showMode()
    }

    private fun showMode() {
        val t = Prefs.tiltMode(this)
        for (v in listOf(tiltSection, tiltCard)) v.visibility = if (t) View.VISIBLE else View.GONE
        for (v in listOf(tapSection, tapCard)) v.visibility = if (t) View.GONE else View.VISIBLE
        fun style(b: TextView, on: Boolean) {
            b.background = GradientDrawable().apply {
                cornerRadius = dp(14f)
                if (on) setColor(BLUE) else { setColor(Color.TRANSPARENT); setStroke(dpi(1f), Color.argb(80, 255, 255, 255)) }
            }
            b.setTextColor(if (on) Color.WHITE else SUB)
        }
        style(modeTilt, t); style(modeTap, !t)
    }

    override fun onResume() {
        super.onResume()
        detector.threshold = Prefs.threshold(this)
        detector.direction = Prefs.direction(this)
        detector.reset()
        Prefs.applyTilt(this, tilt)
        tilt.reset()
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
        val tv = tilt.feed(e.values[0], e.values[1], e.values[2], e.timestamp / 1_000_000L)
        tiltMeter.set(tilt.current, tilt.angle, tv != null)
        if (tv != null) {
            if (tv == TiltDetector.Event.UP) ups++ else downs++
            tiltInfo.text = "올리기 $ups · 내리기 $downs"
        }
        val ev = detector.feed(e.values[0], e.values[1], e.values[2], e.timestamp / 1_000_000L)
        meter.push(detector.level, detector.threshold)
        if (ev == TapDetector.Event.TAP) {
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
            SystemClock.uptimeMillis() - ScrollService.lastScrollT < 1500 -> "● 움직이는 중" to Color.rgb(61, 220, 132)
            ScrollService.targetSeen -> (if (Prefs.tiltMode(this)) "● X 감지됨 · 기울이면 움직여요" else "● X 감지됨 · 뒷면을 톡 두드리면 내려가요") to BLUE
            else -> "● 대기 중 · X를 열면 작동" to SUB
        }
        status.text = t
        status.setTextColor(c)
        status.background = GradientDrawable().apply {
            cornerRadius = dp(100f)
            setColor(Color.argb(0x22, Color.red(c), Color.green(c), Color.blue(c)))
        }
        a11yBtn.visibility = if (on) View.GONE else View.VISIBLE
        testInfo.text = "두드림 ${doubles}회"
        dirInfo.text = when {
            learning > 0 -> "학습 중… 뒷면을 ${learning}번 더 두드려 주세요"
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
    /** 기울기 게이지: 가운데=평소 각도, 주황 선=넘어가는 기울기, 바늘=지금 각도 */
    private inner class TiltMeter(ctx: Context) : View(ctx) {
        private var cur = 0f
        private var thr = 18f
        private var flashT = 0L
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()

        fun set(c: Float, t: Float, fired: Boolean) {
            cur = c; thr = t
            if (fired) flashT = SystemClock.uptimeMillis()
            postInvalidateOnAnimation()
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val flash = SystemClock.uptimeMillis() - flashT < 250
            p.style = Paint.Style.FILL
            p.color = if (flash) Color.argb(60, 61, 220, 132) else Color.argb(18, 255, 255, 255)
            r.set(0f, 0f, w, h)
            c.drawRoundRect(r, dp(10f), dp(10f), p)
            val l = dp(14f); val rr = w - dp(14f); val gy = h * 0.62f
            val range = thr * 1.8f
            fun xOf(v: Float) = l + (rr - l) * ((v.coerceIn(-range, range) + range) / (2 * range))
            p.strokeCap = Paint.Cap.ROUND
            p.strokeWidth = dp(6f)
            p.color = Color.argb(70, 255, 255, 255)
            c.drawLine(xOf(-thr), gy, xOf(thr), gy, p)
            p.color = Color.argb(160, 29, 155, 240)
            c.drawLine(l, gy, xOf(-thr), gy, p)
            c.drawLine(xOf(thr), gy, rr, gy, p)
            p.strokeWidth = dp(2f)
            p.color = Color.rgb(255, 182, 72)
            c.drawLine(xOf(-thr), gy - dp(9f), xOf(-thr), gy + dp(9f), p)
            c.drawLine(xOf(thr), gy - dp(9f), xOf(thr), gy + dp(9f), p)
            p.color = Color.argb(120, 255, 255, 255)
            c.drawLine(xOf(0f), gy - dp(4f), xOf(0f), gy + dp(4f), p)
            val over = abs(cur) > thr
            p.color = if (over) Color.rgb(61, 220, 132) else Color.WHITE
            c.drawCircle(xOf(cur), gy, dp(if (over) 8f else 6f), p)
            p.textSize = dp(11f)
            p.color = SUB
            c.drawText("▲ 올리기", l - dp(4f), dp(16f), p)
            val rt = "내리기 ▼"
            c.drawText(rt, rr + dp(4f) - p.measureText(rt), dp(16f), p)
            p.color = TEXT
            val mid = "${if (cur >= 0) "+" else ""}${cur.toInt()}°"
            c.drawText(mid, w / 2 - p.measureText(mid) / 2, dp(16f), p)
        }
    }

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
