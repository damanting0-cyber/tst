package com.handmouse

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * 접근성 서비스: 화면 위에 커서를 그리고, 클릭/길게 누르기/스와이프를 실제 터치처럼 넣는다.
 * 커서 창은 터치를 막지 않는다(FLAG_NOT_TOUCHABLE) — 그래서 넣은 터치가 아래 앱에 그대로 전달된다.
 */
class CursorService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: CursorService? = null
            private set

        fun isEnabled(ctx: Context): Boolean {
            val list = android.provider.Settings.Secure.getString(
                ctx.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return list.split(':').any { it.startsWith(ctx.packageName + "/") }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var cursor: CursorView? = null
    private var lp: WindowManager.LayoutParams? = null
    private val hideRunnable = Runnable { cursor?.visibility = View.GONE }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        addCursor()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        cursor?.let { runCatching { wm.removeView(it) } }
        cursor = null
        super.onDestroy()
    }

    fun screenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun addCursor() {
        val size = (resources.displayMetrics.density * 36).toInt()
        val v = CursorView(this)
        val p = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        v.visibility = View.GONE
        wm.addView(v, p)
        cursor = v
        lp = p
    }

    /** 손 추적 스레드에서 불러도 됨 */
    fun showCursor(x: Float, y: Float, twoHands: Boolean, touching: Boolean) = main.post {
        val v = cursor ?: return@post
        val p = lp ?: return@post
        p.x = (x - p.width / 2f).toInt()
        p.y = (y - p.height / 2f).toInt()
        v.twoHands = twoHands
        v.pinching = touching
        v.visibility = View.VISIBLE
        runCatching { wm.updateViewLayout(v, p) }
        v.invalidate()
        main.removeCallbacks(hideRunnable)
        main.postDelayed(hideRunnable, 600)
    }

    fun hideCursor() = main.post { cursor?.visibility = View.GONE }

    fun perform(action: GestureEngine.Action) = main.post {
        when (action) {
            is GestureEngine.Action.Tap -> {
                cursor?.flash()
                stroke(action.x, action.y, action.x, action.y, 60)
            }
            is GestureEngine.Action.Swipe ->
                stroke(action.x1, action.y1, action.x2, action.y2, action.durationMs)
        }
    }

    private fun stroke(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) {
        val (w, h) = screenSize()
        val path = Path().apply {
            moveTo(x1.coerceIn(0f, w - 1f), y1.coerceIn(0f, h - 1f))
            lineTo(x2.coerceIn(0f, w - 1f), y2.coerceIn(0f, h - 1f))
        }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, ms.coerceAtLeast(1)))
            .build()
        dispatchGesture(g, null, null)
    }

    /** 동그란 커서: 한 손이면 흐리게, 양손이면 진하게, 검지끼리 닿으면 파랗게, 클릭 순간 노랗게 */
    private class CursorView(ctx: Context) : View(ctx) {
        var pinching = false
        var twoHands = false
        private var flashUntil = 0L
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = ctx.resources.displayMetrics.density * 3
            color = Color.WHITE
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

        init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

        fun flash() {
            flashUntil = System.currentTimeMillis() + 180
            invalidate()
            postDelayed({ invalidate() }, 200)
        }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = width / 2f - ring.strokeWidth * 2
            val flashing = System.currentTimeMillis() < flashUntil
            fill.color = when {
                flashing -> Color.argb(230, 255, 200, 0)
                pinching -> Color.argb(200, 30, 136, 229)
                twoHands -> Color.argb(90, 0, 0, 0)
                else -> Color.argb(30, 0, 0, 0)
            }
            c.drawCircle(cx, cy, r, fill)
            ring.alpha = if (twoHands || pinching) 255 else 110
            c.drawCircle(cx, cy, r, ring)
            c.drawCircle(cx, cy, ring.strokeWidth, dot)
        }
    }
}
