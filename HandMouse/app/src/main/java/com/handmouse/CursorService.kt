package com.handmouse

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * 접근성 서비스.
 * 1) 화면 위에 가상의 손을 그림 (터치는 통과)
 * 2) 실제 터치를 넣음: 누름 → (누르고 있는 동안 이어지는 획) → 뗌
 *    → 집게를 붙이고 있으면 진짜로 '계속 누르고 있는' 상태라 길게 누르기·끌기가 그대로 됨
 * 3) 재부팅·화면 켜짐 때 손 인식이 꺼져 있으면 다시 켬
 *    (접근성 서비스는 시스템이 부팅 때 자동으로 켜 주고, 화면을 띄워 카메라 서비스를 시작할 수 있음)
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

        private const val SEG_MS = 40L
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var overlay: HandOverlayView? = null
    private val hideRunnable = Runnable { overlay?.clear(); overlay?.visibility = View.GONE }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_OFF) {
                forceUp()
                return
            }
            // 화면 켜짐 / 잠금 해제: 켜 둔 상태였는데 서비스가 죽어 있으면 다시 켬
            main.postDelayed({ ensureRunning() }, 600)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        addOverlay()
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, f, RECEIVER_NOT_EXPORTED)
        else registerReceiver(screenReceiver, f)
        // 부팅 직후 등: 켜 둔 상태였다면 자동 시작
        main.postDelayed({ ensureRunning() }, 1500)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenReceiver) }
        instance = null
        overlay?.let { runCatching { wm.removeView(it) } }
        overlay = null
        super.onDestroy()
    }

    /** 사용자가 켜 둔 상태인데 손 인식 서비스가 꺼져 있으면, 투명 화면을 잠깐 띄워 다시 시작 */
    fun ensureRunning() {
        if (!HandTrackService.wanted(this) || HandTrackService.running || CalibrationActivity.active) return
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        runCatching {
            startActivity(Intent(this, StartActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            ))
        }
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

    private fun addOverlay() {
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

    /** 손 추적 스레드에서 불러도 됨: 가상 손 그리기 + 터치 */
    fun showHands(hands: List<HandOverlayView.HandPts>, out: GestureEngine.Output) = main.post {
        val v = overlay ?: return@post
        v.visibility = View.VISIBLE
        v.update(hands, out)
        main.removeCallbacks(hideRunnable)
        main.postDelayed(hideRunnable, 600)
        for (a in out.actions) handle(a)
    }

    fun hideCursor() = main.post {
        forceUp()
        overlay?.clear(); overlay?.visibility = View.GONE
    }

    // ───────── 이어지는 터치 (누름 → 유지/이동 → 뗌) ─────────

    private var stroke: GestureDescription.StrokeDescription? = null
    private var inFlight = false
    private var pendingUp = false
    private var lastSendT = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var tgtX = 0f
    private var tgtY = 0f

    private fun handle(a: GestureEngine.Action) {
        when (a) {
            is GestureEngine.Action.Tap -> {
                // 짧은 클릭: 누르고 있는 중이 아니면 60ms짜리 탭 한 번
                overlay?.burst(a.x, a.y, big = true)
                // 이전 누르기가 끝나지 않고 걸려 있으면 정리하고 탭 (클릭이 막히지 않게)
                if (stroke != null || inFlight) {
                    if (SystemClock.uptimeMillis() - lastSendT < 400) return
                    stroke = null; inFlight = false; pendingUp = false
                }
                val path = Path().apply { moveTo(clampX(a.x), clampY(a.y)); lineTo(clampX(a.x), clampY(a.y)) }
                dispatchGesture(GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build(), null, null)
            }
            is GestureEngine.Action.Down -> {
                overlay?.burst(a.x, a.y, big = false)
                if (stroke != null || inFlight) {
                    if (SystemClock.uptimeMillis() - lastSendT < 400) { pendingUp = true; return }
                    stroke = null; inFlight = false
                }
                lastX = clampX(a.x); lastY = clampY(a.y)
                tgtX = lastX; tgtY = lastY
                pendingUp = false
                send()
            }
            is GestureEngine.Action.Move -> { tgtX = clampX(a.x); tgtY = clampY(a.y) }
            is GestureEngine.Action.Up -> {
                tgtX = clampX(a.x); tgtY = clampY(a.y)
                pendingUp = true
                if (!inFlight && stroke != null) send()
            }
        }
    }

    /** 화면이 꺼지는 등 갑자기 멈춰야 할 때 */
    private fun forceUp() {
        if (stroke != null) { pendingUp = true; if (!inFlight) send() }
    }

    private fun clampX(x: Float): Float { val (w, _) = screenSize(); return x.coerceIn(0f, w - 1f) }
    private fun clampY(y: Float): Float { val (_, h) = screenSize(); return y.coerceIn(0f, h - 1f) }

    /**
     * 짧은 획을 이어 붙여 '누르고 있는' 상태를 유지.
     * 한 획이 끝나면(onCompleted) 바로 다음 획을 이어 보냄 → 집게를 뗄 때까지 손가락이 화면에 붙어 있음.
     */
    private fun send() {
        val path = Path().apply {
            moveTo(lastX, lastY)
            lineTo(tgtX, tgtY)
        }
        val keep = !pendingUp
        val sd = stroke?.continueStroke(path, 0, SEG_MS, keep)
            ?: GestureDescription.StrokeDescription(path, 0, SEG_MS, keep)
        stroke = if (keep) sd else null
        lastX = tgtX; lastY = tgtY
        inFlight = true
        lastSendT = SystemClock.uptimeMillis()
        val ok = dispatchGesture(GestureDescription.Builder().addStroke(sd).build(),
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) {
                    inFlight = false
                    if (stroke != null) send() // 계속 누르고 있음 (뗌 요청이 있으면 이번에 뗌)
                }

                override fun onCancelled(g: GestureDescription?) {
                    // 실제 손가락 터치 등으로 끊김
                    inFlight = false
                    stroke = null
                    pendingUp = false
                }
            }, main)
        if (!ok) { inFlight = false; stroke = null; pendingUp = false }
    }
}
