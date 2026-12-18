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
import android.os.PowerManager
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
 * - 뒷면을 한 번 두드릴 때마다 X 창을 조금 내림 (정한 길이만큼, 관성으로 더 미끄러지지 않게)
 * - 바깥(커버) 화면에서 보고 있으면 그 화면에서, 펼쳐서 보면 안쪽 화면에서
 */
class ScrollService : AccessibilityService(), SensorEventListener {

    companion object {
        @Volatile var instance: ScrollService? = null
            private set
        @Volatile var targetSeen = false
            private set
        @Volatile var lastScrollT = 0L
            private set

        fun isEnabled(ctx: Context): Boolean {
            val list = android.provider.Settings.Secure.getString(
                ctx.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return list.split(':').any { it.startsWith(ctx.packageName + "/") }
        }

        private const val MOVE_MS = 260L   // 내리는 동작
        private const val HOLD_MS = 120L   // 멈춘 채 잠깐 누르고 있기 → 손 뗄 때 관성(플링) 없음
        private const val MIN_GAP_MS = 250L
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var sm: SensorManager
    private var accel: Sensor? = null
    private var listening = false
    private val detector = TapDetector().apply { instantTaps = true }

    private var targetDisplay = 0
    private val targetBounds = Rect()
    private var lastOpen: Boolean? = null
    private var busy = false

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

    private val refreshRunnable = Runnable { refresh() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        sm = getSystemService(SensorManager::class.java)
        accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        }, RECEIVER_NOT_EXPORTED)
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, main)
        refresh()
    }

    override fun onDestroy() {
        stopSensor()
        hidePill()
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

    /** 설정이 바뀌었을 때 (앱 화면에서 호출) */
    fun reloadSettings() {
        lastOpen = null
        refresh()
    }

    /** X(또는 모든 앱 모드에선 지금 앱)가 보이는지 확인하고 센서를 켜고 끔 */
    fun refresh() {
        val screenOn = getSystemService(PowerManager::class.java).isInteractive
        // 접힘/펼침이 바뀌면 그 자세의 두드림 방향으로
        val open = Prefs.isOpen(this)
        if (open != lastOpen) {
            lastOpen = open
            detector.threshold = Prefs.threshold(this)
            detector.direction = Prefs.direction(this, open)
            detector.reset()
        }
        val found = findTarget()
        targetSeen = found
        if (found && screenOn) {
            startSensor()
            showPill()
        } else {
            stopSensor()
            hidePill()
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
        val ev = detector.feed(e.values[0], e.values[1], e.values[2], e.timestamp / 1_000_000L) ?: return
        if (ev != TapDetector.Event.TAP) return
        val now = SystemClock.uptimeMillis()
        if (busy || now - lastScrollT < MIN_GAP_MS) return
        if (!findTarget()) return
        lastScrollT = now
        overlay?.pulse()
        tick()
        scrollDown()
    }

    // ───────── 조금 내리기 ─────────

    /**
     * 화면을 손가락으로 천천히 끌어올리고, 멈춘 채 잠깐 있다가 떼는 동작.
     * 떼는 순간 속도가 0이라 관성으로 더 내려가지 않고 정한 길이만큼만 내려감.
     */
    private fun scrollDown() {
        val b = targetBounds
        val d = Prefs.distance(this)
        val x = b.exactCenterX() + b.width() * 0.15f   // 가운데보다 살짝 오른쪽 (영상·이미지 피하기)
        val y1 = b.top + b.height() * (0.5f + d / 2f)
        val y2 = b.top + b.height() * (0.5f - d / 2f)
        val move = Path().apply { moveTo(x, y1); lineTo(x, y2) }
        val first = GestureDescription.StrokeDescription(move, 0, MOVE_MS, true)
        busy = true
        val ok = dispatchGesture(
            GestureDescription.Builder().addStroke(first).setDisplayId(targetDisplay).build(),
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) {
                    // 같은 자리에 멈춘 채 잠깐 → 뗌
                    val stay = Path().apply { moveTo(x, y2); lineTo(x, y2) }
                    val last = first.continueStroke(stay, 0, HOLD_MS, false)
                    val ok2 = dispatchGesture(
                        GestureDescription.Builder().addStroke(last).setDisplayId(targetDisplay).build(),
                        object : GestureResultCallback() {
                            override fun onCompleted(g: GestureDescription?) { busy = false }
                            override fun onCancelled(g: GestureDescription?) { busy = false }
                        }, main)
                    if (!ok2) busy = false
                }

                override fun onCancelled(g: GestureDescription?) { busy = false }
            }, main)
        if (!ok) busy = false
    }

    private fun tick() {
        if (!Prefs.vibrate(this)) return
        val v = getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
        runCatching { v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)) }
    }

    // ───────── '작동 중' 표시 ─────────

    private var overlay: Pill? = null
    private var overlayDisplay = -1
    private var overlayTop = -1

    /** X 창 위쪽에 작은 '작동 중' 알약. 보고 있는 화면(바깥/안쪽)이 바뀌면 그 화면으로 옮김 */
    private fun showPill() {
        val dp = resources.displayMetrics.density
        if (overlay != null && overlayDisplay == targetDisplay && overlayTop == targetBounds.top) return
        hidePill()
        val dm = getSystemService(DisplayManager::class.java)
        val disp = dm.getDisplay(targetDisplay) ?: return
        val ctx = createDisplayContext(disp)
            .createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
        val wm = ctx.getSystemService(WindowManager::class.java)
        val v = Pill(ctx)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, (26 * dp).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = targetBounds.top + (6 * dp).toInt()
        }
        runCatching { wm.addView(v, lp) }.onSuccess {
            overlay = v
            overlayDisplay = targetDisplay
            overlayTop = targetBounds.top
            v.alpha = 0f
            v.animate().alpha(1f).setDuration(220).start()
        }
    }

    private fun hidePill() {
        val v = overlay ?: return
        overlay = null
        overlayDisplay = -1
        overlayTop = -1
        val wm = v.context.getSystemService(WindowManager::class.java)
        runCatching { wm.removeView(v) }
    }

    /** '● 뒷탭 작동 중' 알약. 두드려서 내려갈 때마다 ▼가 반짝 */
    private class Pill(ctx: Context) : View(ctx) {
        private val dp = ctx.resources.displayMetrics.density
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(185, 15, 20, 28) }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(61, 220, 132) }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 11.5f * dp
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        private val label = "뒷탭 작동 중"
        private val r = RectF()
        private var pulseT = 0L

        fun pulse() {
            pulseT = SystemClock.uptimeMillis()
            invalidate()
        }

        override fun onMeasure(w: Int, h: Int) {
            val width = (txt.measureText(label) + 40 * dp).toInt()
            setMeasuredDimension(width, MeasureSpec.getSize(h))
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val k = ((SystemClock.uptimeMillis() - pulseT) / 400f).coerceIn(0f, 1f)
            val active = k < 1f
            bg.color = if (active) Color.argb(220, 29, 155, 240) else Color.argb(185, 15, 20, 28)
            r.set(0f, 0f, w, h)
            c.drawRoundRect(r, h / 2, h / 2, bg)
            val cx = 13 * dp; val cy = h / 2
            if (active) {
                // 내려갈 때: ▼가 아래로 살짝 이동
                txt.color = Color.WHITE
                c.drawText("▼", cx - txt.measureText("▼") / 2, cy + txt.textSize * 0.35f + 3 * dp * k, txt)
                postInvalidateOnAnimation()
            } else {
                c.drawCircle(cx, cy, 3.5f * dp, dot)
            }
            txt.color = Color.WHITE
            c.drawText(label, 24 * dp, cy + txt.textSize * 0.35f, txt)
        }
    }
}
