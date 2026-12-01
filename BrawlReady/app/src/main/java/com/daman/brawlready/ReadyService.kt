package com.daman.brawlready

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.AccessibilityService.GestureResultCallback
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 접근성 서비스 하나로 모든 일을 처리한다.
 *  - 브롤스타즈가 앞에 있을 때만 떠 있는 조작 패널 표시
 *  - [위치] 십자선을 준비완료 버튼 위에 올리고 [저장] → 그 부분 화면 모양을 기억
 *  - [시작] → 0.7초마다 화면을 확인해 기억한 모양이 보이면 그 위치를 탭
 *  - [조이] 파란 십자선을 이동 조이스틱 자리에 놓기 → [빙글] 누르면 제자리에서 계속 회전
 */
class ReadyService : AccessibilityService() {

    companion object {
        const val GAME_PKG = "com.supercell.brawlstars"
        const val PREFS = "brawl_ready"
        const val KEY_TOL = "tolerance"
        const val DEFAULT_TOL = 18

        private const val INTERVAL_MS = 700L
        private const val COOLDOWN_MS = 3000L
        private const val HALF = 24      // 기준 영역: 중심에서 ±24px
        private const val STEP = 4       // 4px 간격으로 샘플링 (13x13 = 169점)

        private const val SPIN_SEG_MS = 90L               // 회전 한 조각 시간
        private const val SPIN_SEG_RAD = Math.PI / 4      // 한 조각에 45도 → 한 바퀴 약 0.7초

        @Volatile
        var instance: ReadyService? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences

    private var panel: View? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var statusView: TextView? = null
    private var toggleView: TextView? = null
    private var cross: View? = null
    private var joyCross: View? = null
    private var spinView: TextView? = null

    private var spinning = false
    private var spinStroke: GestureDescription.StrokeDescription? = null
    private var spinAngle = 0.0
    private var jx = -1
    private var jy = -1

    private var inGame = false
    private var running = false
    private var busy = false
    private var lastTap = 0L
    private var tapCount = 0
    private var lastDiff = -1.0

    // 저장된 기준
    private var tx = -1
    private var ty = -1
    private var shotW = 0
    private var shotH = 0
    private var patch: IntArray? = null

    // ───────────────────────── 생명주기 ─────────────────────────

    override fun onServiceConnected() {
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        loadTarget()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: return
        // 브롤스타즈 창이면 무조건 게임 중으로 판단
        if (pkg == GAME_PKG) { inGame = true; showPanel(); return }
        // 그 밖의 앱은 액티비티 전환만 '다른 앱으로 나감'으로 인정 (팝업·게임 도구 오버레이 등은 무시)
        val isActivity = try {
            packageManager.getActivityInfo(ComponentName(pkg, cls), 0); true
        } catch (e: Exception) { false }
        if (!isActivity) return
        inGame = pkg == GAME_PKG
        if (inGame) showPanel() else { spinning = false; hidePanel() }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        running = false
        spinning = false
        main.removeCallbacksAndMessages(null)
        removeCross()
        removeJoyCross()
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null
        worker.shutdownNow()
        instance = null
        super.onDestroy()
    }

    // ───────────────────────── 조작 패널 ─────────────────────────

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun overlayParams(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    private fun chip(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 13f
        setPadding(dp(10), dp(6), dp(10), dp(6))
        background = GradientDrawable().apply {
            cornerRadius = dp(6).toFloat(); setColor(0xFF3A3A3A.toInt())
        }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(4) }
    }

    private fun showPanel() {
        if (panel != null) { panel?.visibility = View.VISIBLE; return }

        val handle = TextView(this).apply {
            text = "⠿"
            setTextColor(Color.LTGRAY)
            textSize = 18f
            setPadding(dp(6), 0, dp(6), 0)
        }
        statusView = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 12f
            setPadding(dp(8), 0, dp(4), 0)
        }
        toggleView = chip("시작") { toggleRunning() }
        spinView = chip("빙글") { toggleSpin() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(6), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat(); setColor(0xCC000000.toInt())
            }
            addView(handle)
            addView(chip("위치") { toggleCross() })
            addView(chip("저장") { saveTarget() })
            addView(toggleView)
            addView(chip("조이") { toggleJoyCross() })
            addView(spinView)
            addView(statusView)
        }

        val lp = overlayParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT
        ).apply {
            x = prefs.getInt("panel_x", dp(16))
            y = prefs.getInt("panel_y", dp(16))
        }
        makeDraggable(handle, root, lp) { x, y ->
            prefs.edit().putInt("panel_x", x).putInt("panel_y", y).apply()
        }
        wm.addView(root, lp)
        panel = root
        panelParams = lp
        updateStatus()
    }

    private fun hidePanel() {
        panel?.visibility = View.GONE
        removeCross()
        removeJoyCross()
    }

    private fun makeDraggable(
        touchTarget: View, window: View, lp: WindowManager.LayoutParams,
        onDrop: ((Int, Int) -> Unit)? = null
    ) {
        touchTarget.isClickable = true
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
        touchTarget.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = ox + (e.rawX - sx).toInt()
                    lp.y = oy + (e.rawY - sy).toInt()
                    runCatching { wm.updateViewLayout(window, lp) }; true
                }
                MotionEvent.ACTION_UP -> { onDrop?.invoke(lp.x, lp.y); true }
                else -> false
            }
        }
    }

    private fun updateStatus() {
        val s = when {
            patch == null -> "기준 없음"
            !running -> "대기"
            lastDiff < 0 -> "감시 중"
            else -> "감시 중 · ${tapCount}회 · 차이 ${lastDiff.toInt()}"
        }
        statusView?.text = s
        toggleView?.text = if (running) "정지" else "시작"
        (toggleView?.background as? GradientDrawable)
            ?.setColor(if (running) 0xFFB3261E.toInt() else 0xFF3A3A3A.toInt())
        spinView?.text = if (spinning) "멈춤" else "빙글"
        (spinView?.background as? GradientDrawable)
            ?.setColor(if (spinning) 0xFF1565C0.toInt() else 0xFF3A3A3A.toInt())
    }

    private fun toast(msg: String) =
        main.post { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }

    // ───────────────────────── 십자선 ─────────────────────────

    private class CrossView(ctx: Context, lineColor: Int = Color.RED) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = lineColor
            strokeWidth = 3f * ctx.resources.displayMetrics.density
        }
        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f
            c.drawCircle(cx, cy, width / 2f - p.strokeWidth, p)
            c.drawLine(cx, 0f, cx, height.toFloat(), p)
            c.drawLine(0f, cy, width.toFloat(), cy, p)
        }
    }

    private fun toggleCross() {
        if (cross != null) { removeCross(); return }
        val size = dp(64)
        val v = CrossView(this)
        val dm = resources.displayMetrics
        val lp = overlayParams(size, size).apply {
            // 저장된 위치가 있으면 거기, 없으면 화면 가운데
            x = (if (tx >= 0) tx else dm.widthPixels / 2) - size / 2
            y = (if (ty >= 0) ty else dm.heightPixels / 2) - size / 2
        }
        makeDraggable(v, v, lp)
        wm.addView(v, lp)
        cross = v
        toast("빨간 원을 준비완료 버튼 위로 끌어다 놓고 [저장]")
    }

    private fun removeCross() {
        cross?.let { runCatching { wm.removeView(it) } }
        cross = null
    }

    // ───────────────────────── 기준 저장 ─────────────────────────

    private fun saveTarget() {
        val c = cross ?: run { toast("먼저 [위치]를 눌러 십자선을 놓으세요"); return }
        if (c.width == 0) return
        val loc = IntArray(2)
        c.getLocationOnScreen(loc)
        val cx = loc[0] + c.width / 2
        val cy = loc[1] + c.height / 2

        // 십자선과 패널이 찍히지 않게 잠시 숨긴 뒤 캡처
        c.visibility = View.INVISIBLE
        panel?.visibility = View.INVISIBLE
        main.postDelayed({
            capture { bmp ->
                val p = bmp?.let { readPatch(it, cx, cy) }
                val w = bmp?.width ?: 0
                val h = bmp?.height ?: 0
                bmp?.recycle()
                main.post {
                    panel?.visibility = View.VISIBLE
                    removeCross()
                    if (p == null) {
                        toast("화면 캡처 실패 — 다시 시도하세요")
                    } else {
                        tx = cx; ty = cy; shotW = w; shotH = h; patch = p
                        storeTarget()
                        lastDiff = -1.0
                        toast("준비완료 버튼 기준 저장됨")
                    }
                    updateStatus()
                }
            }
        }, 300)
    }

    private fun readPatch(b: Bitmap, cx: Int, cy: Int): IntArray? {
        if (cx - HALF < 0 || cy - HALF < 0 || cx + HALF >= b.width || cy + HALF >= b.height) return null
        val out = ArrayList<Int>()
        var y = -HALF
        while (y <= HALF) {
            var x = -HALF
            while (x <= HALF) {
                out.add(b.getPixel(cx + x, cy + y) and 0xFFFFFF); x += STEP
            }
            y += STEP
        }
        return out.toIntArray()
    }

    // ───────────────────────── 빙글빙글 ─────────────────────────

    private fun joyCenter(): Pair<Int, Int> {
        val dm = resources.displayMetrics
        val w = maxOf(dm.widthPixels, dm.heightPixels)   // 게임은 가로 화면
        val h = minOf(dm.widthPixels, dm.heightPixels)
        return if (jx >= 0) jx to jy else (w * 0.18).toInt() to (h * 0.72).toInt()
    }

    private fun toggleJoyCross() {
        if (joyCross != null) { removeJoyCross(); return }
        val size = dp(64)
        val v = CrossView(this, 0xFF2196F3.toInt())
        val (cx, cy) = joyCenter()
        val lp = overlayParams(size, size).apply { x = cx - size / 2; y = cy - size / 2 }
        makeDraggable(v, v, lp) { _, _ ->
            val loc = IntArray(2)
            v.getLocationOnScreen(loc)
            jx = loc[0] + v.width / 2; jy = loc[1] + v.height / 2
            prefs.edit().putInt("jx", jx).putInt("jy", jy).apply()
        }
        wm.addView(v, lp)
        joyCross = v
        toast("파란 원을 이동 조이스틱 자리에 놓으세요 (놓으면 자동 저장)")
    }

    private fun removeJoyCross() {
        joyCross?.let { runCatching { wm.removeView(it) } }
        joyCross = null
    }

    private fun toggleSpin() {
        if (spinning) { spinning = false; updateStatus(); return }   // 현재 조각이 끝나면 손을 뗌
        removeJoyCross()
        spinning = true
        updateStatus()
        startSpin()
    }

    private fun spinPoint(a: Double): Pair<Float, Float> {
        val (cx, cy) = joyCenter()
        val r = dp(55)
        return (cx + r * cos(a)).toFloat() to (cy + r * sin(a)).toFloat()
    }

    /** 조이스틱 중심을 누르고 바깥으로 끌어낸 뒤, 손을 떼지 않고 계속 원을 그림 */
    private fun startSpin() {
        val (cx, cy) = joyCenter()
        spinAngle = 0.0
        val (ex, ey) = spinPoint(0.0)
        val path = Path().apply { moveTo(cx.toFloat(), cy.toFloat()); lineTo(ex, ey) }
        sendSpin(GestureDescription.StrokeDescription(path, 0, 60, true))
    }

    private fun sendSpin(s: GestureDescription.StrokeDescription) {
        spinStroke = s
        val ok = dispatchGesture(
            GestureDescription.Builder().addStroke(s).build(),
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) {
                    if (s.willContinue()) nextSpin()
                }
                override fun onCancelled(g: GestureDescription?) {
                    // 자동 탭 등으로 끊기면 잠깐 뒤 다시 시작
                    spinStroke = null
                    if (spinning) main.postDelayed({ if (spinning) startSpin() }, 150)
                }
            }, main
        )
        if (!ok) { spinning = false; spinStroke = null; updateStatus() }
    }

    private fun nextSpin() {
        val prev = spinStroke ?: return
        val (sx, sy) = spinPoint(spinAngle)
        val path = Path().apply { moveTo(sx, sy) }
        if (!spinning || !inGame) {
            // 마지막 조각: 제자리에서 손 떼기
            path.lineTo(sx + 1f, sy)
            sendSpin(prev.continueStroke(path, 0, 30, false))
            spinning = false
            updateStatus()
            return
        }
        val a0 = spinAngle
        for (i in 1..3) {
            val (px, py) = spinPoint(a0 + SPIN_SEG_RAD * i / 3)
            path.lineTo(px, py)
        }
        spinAngle = (a0 + SPIN_SEG_RAD) % (2 * Math.PI)
        sendSpin(prev.continueStroke(path, 0, SPIN_SEG_MS, true))
    }

    private fun storeTarget() {
        prefs.edit()
            .putInt("tx", tx).putInt("ty", ty)
            .putInt("sw", shotW).putInt("sh", shotH)
            .putString("patch", patch?.joinToString(","))
            .apply()
    }

    private fun loadTarget() {
        tx = prefs.getInt("tx", -1); ty = prefs.getInt("ty", -1)
        jx = prefs.getInt("jx", -1); jy = prefs.getInt("jy", -1)
        shotW = prefs.getInt("sw", 0); shotH = prefs.getInt("sh", 0)
        patch = prefs.getString("patch", null)
            ?.split(",")?.mapNotNull { it.toIntOrNull() }?.toIntArray()
            ?.takeIf { it.isNotEmpty() }
    }

    // ───────────────────────── 감시 & 탭 ─────────────────────────

    private fun toggleRunning() {
        if (!running && patch == null) { toast("먼저 [위치] → [저장]으로 버튼을 등록하세요"); return }
        running = !running
        lastDiff = -1.0
        if (running) { removeCross(); main.post(tick) } else main.removeCallbacks(tick)
        updateStatus()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            val target = patch
            if (inGame && target != null && !busy) {
                busy = true
                capture { bmp ->
                    val diff = if (bmp != null && bmp.width == shotW && bmp.height == shotH) {
                        readPatch(bmp, tx, ty)?.let { compare(it, target) } ?: Double.MAX_VALUE
                    } else Double.MAX_VALUE   // 화면 크기·방향이 다르면 판단하지 않음
                    bmp?.recycle()
                    main.post {
                        busy = false
                        lastDiff = if (diff == Double.MAX_VALUE) -1.0 else diff
                        val tol = prefs.getInt(KEY_TOL, DEFAULT_TOL)
                        val now = SystemClock.elapsedRealtime()
                        if (running && inGame && diff <= tol && now - lastTap > COOLDOWN_MS) {
                            lastTap = now
                            tapCount++
                            tap(tx, ty)
                        }
                        updateStatus()
                    }
                }
            }
            main.postDelayed(this, INTERVAL_MS)
        }
    }

    /** 두 영역의 픽셀당 평균 색 차이 (0~255) */
    private fun compare(a: IntArray, b: IntArray): Double {
        if (a.size != b.size) return Double.MAX_VALUE
        var sum = 0L
        for (i in a.indices) {
            val p = a[i]; val q = b[i]
            sum += abs((p shr 16 and 0xFF) - (q shr 16 and 0xFF)) +
                abs((p shr 8 and 0xFF) - (q shr 8 and 0xFF)) +
                abs((p and 0xFF) - (q and 0xFF))
        }
        return sum / (a.size * 3.0)
    }

    private fun tap(x: Int, y: Int) {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        dispatchGesture(g, null, null)
    }

    /** 접근성 스크린샷 → 소프트웨어 비트맵 (작업 스레드에서 콜백) */
    private fun capture(cb: (Bitmap?) -> Unit) {
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, worker, object : TakeScreenshotCallback {
                override fun onSuccess(r: ScreenshotResult) {
                    val hb = r.hardwareBuffer
                    val bmp = try {
                        val hw = Bitmap.wrapHardwareBuffer(hb, r.colorSpace)
                        val sw = hw?.copy(Bitmap.Config.ARGB_8888, false)
                        hw?.recycle(); sw
                    } catch (e: Exception) { null } finally { hb.close() }
                    cb(bmp)
                }
                override fun onFailure(errorCode: Int) { cb(null) }
            })
        } catch (e: Exception) {
            cb(null)
        }
    }

    fun setTolerance(v: Int) = prefs.edit().putInt(KEY_TOL, v).apply()
}
