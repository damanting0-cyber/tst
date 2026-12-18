package com.backscroll

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo

/**
 * 접근성 서비스.
 * - X(트위터)가 화면에 떠 있을 때만 가속도 센서를 켜서 뒷면 두드림을 기다림 (배터리 절약)
 * - 두 번 두드리면 자동 스크롤 켜기/끄기
 * - 자동 스크롤: 정한 간격마다 X 창 안에서 위로 쓸어올림. 바깥(커버) 화면에서 보고 있으면 그 화면에 넣음
 * - 켜져 있는 동안 X 창 위에 작은 표시(다음 스크롤까지 남은 시간)를 띄움
 */
class ScrollService : AccessibilityService(), SensorEventListener {

    companion object {
        @Volatile var instance: ScrollService? = null
            private set
        @Volatile var autoOn = false
            private set
        @Volatile var targetSeen = false
            private set

        fun isEnabled(ctx: Context): Boolean {
            val list = android.provider.Settings.Secure.getString(
                ctx.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return list.split(':').any { it.startsWith(ctx.packageName + "/") }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var sm: SensorManager
    private var accel: Sensor? = null
    private var listening = false
    private val detector = TapDetector()

    // 스크롤할 창
    private var targetDisplay = 0
    private val targetBounds = Rect()
    private var screenOn = true

    private var overlay: Pill? = null
    private var overlayDisplay = -1
    private var nextAt = 0L
    private var lostSince = 0L

    // 접었다 펴면 화면 꺼짐/켜짐 신호가 섞여 오기도 해서, 신호를 믿지 않고 매번 실제 상태를 확인
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            main.removeCallbacks(refreshRunnable)
            main.postDelayed(refreshRunnable, 300)
        }
    }

    /** 접기/펴기(화면 바뀜)를 감지해서 다시 확인 */
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {
            main.removeCallbacks(refreshRunnable)
            main.postDelayed(refreshRunnable, 400)
        }
    }

    private var lastOpen: Boolean? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        sm = getSystemService(SensorManager::class.java)
        accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
        }, RECEIVER_NOT_EXPORTED)
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, main)
        refresh()
    }

    override fun onDestroy() {
        setAuto(false)
        stopSensor()
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener) }
        instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 창이 바뀔 때마다 X가 보이는지 다시 확인
        main.removeCallbacks(refreshRunnable)
        main.postDelayed(refreshRunnable, 150)
    }

    private val refreshRunnable = Runnable { refresh() }

    /** 설정이 바뀌었을 때 (앱 화면에서 호출) */
    fun reloadSettings() {
        detector.threshold = Prefs.threshold(this)
        detector.direction = Prefs.direction(this, Prefs.isOpen(this))
        refresh()
    }

    /** X(또는 모든 앱 모드에선 지금 앱)가 보이는지 확인하고, 센서·자동 스크롤을 맞춤 */
    fun refresh() {
        screenOn = getSystemService(android.os.PowerManager::class.java).isInteractive
        // 접힘/펼침이 바뀌면 그 자세의 두드림 방향으로 바꾸고 센서 기준 초기화
        val open = Prefs.isOpen(this)
        if (open != lastOpen) {
            lastOpen = open
            detector.direction = Prefs.direction(this, open)
            detector.reset()
            // 자세가 바뀌는 동안 창 위치가 달라지므로 표시도 새로
            if (autoOn) { hidePill(); main.postDelayed({ if (autoOn) showPill() }, 500) }
        }
        val found = findTarget()
        targetSeen = found
        if (found && screenOn) startSensor() else {
            stopSensor()
            // 화면이 꺼졌을 때만 바로 멈춤 (창이 잠깐 안 보이는 건 자동 스크롤 루프가 판단)
            if (autoOn && !screenOn) setAuto(false)
        }
    }

    private fun findTarget(): Boolean {
        val onlyX = Prefs.onlyX(this)
        val all = runCatching { windowsOnAllDisplays }.getOrNull() ?: return false
        var best: AccessibilityWindowInfo? = null
        var bestDisplay = 0
        for (i in 0 until all.size()) {
            val displayId = all.keyAt(i)
            for (w in all.valueAt(i)) {
                if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val pkg = runCatching { w.root?.packageName?.toString() }.getOrNull() ?: continue
                if (pkg == packageName) continue
                val ok = if (onlyX) pkg == Prefs.X_PACKAGE else (w.isActive || w.isFocused)
                if (!ok) continue
                // 여러 개면 지금 활성 창 우선
                if (best == null || w.isActive) { best = w; bestDisplay = displayId }
            }
        }
        val b = best ?: return false
        b.getBoundsInScreen(targetBounds)
        targetDisplay = bestDisplay
        return targetBounds.height() > 100
    }

    // ───────── 센서 ─────────

    private fun startSensor() {
        if (listening) return
        val a = accel ?: return
        detector.threshold = Prefs.threshold(this)
        detector.direction = Prefs.direction(this, Prefs.isOpen(this))
        detector.reset()
        listening = sm.registerListener(this, a, SensorManager.SENSOR_DELAY_FASTEST, main)
    }

    private fun stopSensor() {
        if (!listening) return
        sm.unregisterListener(this)
        listening = false
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        val t = e.timestamp / 1_000_000L
        val ev = detector.feed(e.values[0], e.values[1], e.values[2], t) ?: return
        if (ev == TapDetector.Event.DOUBLE) {
            // 두드리는 사이 창이 바뀌었을 수 있으니 다시 확인
            if (findTarget()) setAuto(!autoOn)
        }
    }

    // ───────── 자동 스크롤 ─────────

    private fun setAuto(on: Boolean) {
        if (autoOn == on) return
        autoOn = on
        main.removeCallbacks(tick)
        if (on) {
            buzz(true)
            // 켜자마자 한 번 넘기고 시작
            nextAt = SystemClock.uptimeMillis()
            main.post(tick)
            showPill()
        } else {
            buzz(false)
            hidePill()
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!autoOn) return
            // X가 사라졌으면 멈춤 (접고 펴는 동안 잠깐 안 보이는 건 1.5초 기다려 줌)
            if (!findTarget()) {
                if (lostSince == 0L) lostSince = SystemClock.uptimeMillis()
                if (SystemClock.uptimeMillis() - lostSince > 1500) { setAuto(false); return }
                main.postDelayed(this, 100); return
            }
            lostSince = 0L
            val now = SystemClock.uptimeMillis()
            if (now >= nextAt) {
                swipe()
                nextAt = now + (Prefs.interval(this@ScrollService) * 1000).toLong()
            }
            overlay?.let { p ->
                val total = Prefs.interval(this@ScrollService) * 1000
                p.progress = ((nextAt - now) / total).coerceIn(0f, 1f)
                p.seconds = Prefs.interval(this@ScrollService)
                p.invalidate()
                if (overlayDisplay != targetDisplay) { hidePill(); showPill() }
            }
            main.postDelayed(this, 50)
        }
    }

    /** X 창 안에서 위로 쓸어올리기 (화면 아래→위, 천천히 → 관성 없이 정한 만큼만) */
    private fun swipe() {
        val b = targetBounds
        val d = Prefs.distance(this)
        val x = b.exactCenterX() + b.width() * 0.15f   // 가운데보다 살짝 오른쪽 (영상·이미지 탭 피하기)
        val y1 = b.top + b.height() * (0.5f + d / 2f)
        val y2 = b.top + b.height() * (0.5f - d / 2f)
        val path = Path().apply { moveTo(x, y1); lineTo(x, y2) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 420))
            .setDisplayId(targetDisplay)
            .build()
        dispatchGesture(g, null, null)
    }

    private fun buzz(on: Boolean) {
        if (!Prefs.vibrate(this)) return
        val v = getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
        val eff = if (on) VibrationEffect.createWaveform(longArrayOf(0, 30, 70, 30), -1)
        else VibrationEffect.createOneShot(90, VibrationEffect.DEFAULT_AMPLITUDE)
        runCatching { v.vibrate(eff) }
    }

    // ───────── 켜짐 표시 ─────────

    private fun showPill() {
        if (overlay != null) return
        val dm = getSystemService(DisplayManager::class.java)
        val disp = dm.getDisplay(targetDisplay) ?: return
        val ctx = createDisplayContext(disp)
            .createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
        val wm = ctx.getSystemService(WindowManager::class.java)
        val v = Pill(ctx)
        val dp = ctx.resources.displayMetrics.density
        val lp = WindowManager.LayoutParams(
            (150 * dp).toInt(), (34 * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = targetBounds.top + (40 * dp).toInt()
        }
        runCatching { wm.addView(v, lp) }.onSuccess {
            overlay = v
            overlayDisplay = targetDisplay
            v.alpha = 0f
            v.animate().alpha(1f).setDuration(200).start()
        }
    }

    private fun hidePill() {
        val v = overlay ?: return
        overlay = null
        overlayDisplay = -1
        val wm = v.context.getSystemService(WindowManager::class.java)
        runCatching { wm.removeView(v) }
    }

    /** 알약 모양 표시: '▼ 자동 스크롤 4초' + 다음 스크롤까지 줄어드는 막대 */
    private class Pill(ctx: Context) : View(ctx) {
        var progress = 1f
        var seconds = 4f
        private val dp = ctx.resources.displayMetrics.density
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 15, 20, 28) }
        private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(29, 155, 240) }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 12.5f * dp
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        private val r = RectF()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            r.set(0f, 0f, w, h)
            c.drawRoundRect(r, h / 2, h / 2, bg)
            // 아래쪽 진행 막대
            val m = h / 2
            r.set(m, h - 4 * dp, m + (w - 2 * m) * progress, h - 2.5f * dp)
            c.drawRoundRect(r, 2 * dp, 2 * dp, bar)
            val s = if (seconds % 1f == 0f) seconds.toInt().toString() else "%.1f".format(seconds)
            c.drawText("▼ 자동 스크롤 · ${s}초", w / 2, h / 2 + txt.textSize * 0.32f, txt)
        }
    }
}
