package com.handmouse

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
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
 * 접근성 서비스: 화면 위에 가상의 손을 그리고, 클릭/길게 누르기/스와이프를 실제 터치처럼 넣는다.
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
    private var overlay: HandOverlayView? = null
    private val hideRunnable = Runnable { overlay?.clear(); overlay?.visibility = View.GONE }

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
        overlay?.let { runCatching { wm.removeView(it) } }
        overlay = null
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
        val v = HandOverlayView(this)
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0; y = 0
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        }
        v.visibility = View.GONE
        wm.addView(v, p)
        overlay = v
    }

    /** 손 추적 스레드에서 불러도 됨: 가상 손 그리기 */
    fun showHands(hands: List<HandOverlayView.HandPts>, out: GestureEngine.Output) = main.post {
        val v = overlay ?: return@post
        v.visibility = View.VISIBLE
        v.update(hands, out)
        main.removeCallbacks(hideRunnable)
        main.postDelayed(hideRunnable, 600)
    }

    /** 눈 모드 포인터 그리기 */
    fun showGaze(out: GestureEngine.Output) = main.post {
        val v = overlay ?: return@post
        v.visibility = View.VISIBLE
        v.update(emptyList(), out, gazeMode = true)
        main.removeCallbacks(hideRunnable)
        main.postDelayed(hideRunnable, 600)
    }

    fun hideCursor() = main.post { overlay?.clear(); overlay?.visibility = View.GONE }

    fun perform(action: GestureEngine.Action) = main.post {
        when (action) {
            is GestureEngine.Action.Tap -> {
                overlay?.burst(action.x, action.y, big = true)
                stroke(action.x, action.y, action.x, action.y, 60)
            }
            is GestureEngine.Action.Swipe -> {
                overlay?.burst(action.x2, action.y2, big = false)
                stroke(action.x1, action.y1, action.x2, action.y2, action.durationMs)
            }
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
}
