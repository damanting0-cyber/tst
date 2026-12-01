package com.daman.brawlready

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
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
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 접근성 서비스 하나로 모든 일을 처리한다.
 *  - 브롤스타즈가 앞에 있을 때만 작은 동그라미 버튼 표시 → 누르면 조작 패널이 펼쳐짐
 *  - [위치] 십자선을 준비완료 버튼 위에 → [저장] → [시작]: 그 모양이 보이면 자동 탭
 *  - [조이] 파란 십자선을 이동 조이스틱 자리에 → [빙글]: 제자리 회전, [속도]로 빠르기 선택
 */
class ReadyService : AccessibilityService() {

    companion object {
        const val GAME_PKG = "com.supercell.brawlstars"
        const val PREFS = "brawl_ready"
        const val KEY_TOL = "tolerance"
        const val KEY_SPEED = "spin_speed"
        const val DEFAULT_TOL = 18
        const val DEFAULT_SPEED = 3

        /** 속도 단계별 한 바퀴 시간(ms) */
        val SPEED_REV_MS = intArrayOf(1600, 1100, 750, 500, 350)

        private const val INTERVAL_MS = 700L
        private const val COOLDOWN_MS = 3000L
        private const val HALF = 24
        private const val STEP = 4
        private const val SPIN_SEG_MS = 80L

        @Volatile
        var instance: ReadyService? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences

    // 오버레이
    private var bubble: TextView? = null
    private var panel: View? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var expanded = false
    private var statusView: TextView? = null
    private var toggleView: TextView? = null
    private var spinView: TextView? = null
    private var speedView: TextView? = null
    private var cross: View? = null
    private var joyCross: View? = null

    // 상태
    private var inGame = false
    private var running = false
    private var busy = false
    private var lastTap = 0L
    private var tapCount = 0
    private var lastDiff = -1.0

    // 회전
    private var spinning = false
    private var spinGen = 0                // 시작할 때마다 증가 → 이전 콜백 무시용
    private var spinStroke: GestureDescription.StrokeDescription? = null
    private var spinAngle = 0.0
    private var spinFails = 0
    private var jx = -1
    private var jy = -1

    // 저장된 준비완료 기준
    private var tx = -1
    private var ty = -1
    private var shotW = 0
    private var shotH = 0
    private var patch: IntArray? = null

    /** 모든 콜백을 감싸서, 오류가 나도 앱이 튕기지 않고 기록만 남김 */
    private inline fun safe(where: String, block: () -> Unit) {
        try { block() } catch (e: Throwable) { CrashLog.write(this, "오류($where)", e) }
    }

    // ───────────────────────── 생명주기 ─────────────────────────

    override fun onServiceConnected() {
        CrashLog.install(this)
        instance = this
        safe("시작") {
            wm = getSystemService(WINDOW_SERVICE) as WindowManager
            prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            loadTarget()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) = safe("이벤트") {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return@safe
        val pkg = event.packageName?.toString() ?: return@safe
        if (pkg == GAME_PKG) {
            if (!inGame) { inGame = true; showOverlay() }
            return@safe
        }
        val cls = event.className?.toString() ?: return@safe
        val isActivity = try {
            packageManager.getActivityInfo(ComponentName(pkg, cls), 0); true
        } catch (e: Exception) { false }
        if (!isActivity) return@safe
        if (inGame) {
            inGame = false
            spinning = false   // 진행 중인 조각이 끝나면 손을 떼고 멈춤
            hideOverlay()
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        running = false
        stopSpinNow()
        main.removeCallbacksAndMessages(null)
        removeCross(); removeJoyCross()
        listOf(panel, bubble).forEach { v -> v?.let { runCatching { wm.removeView(it) } } }
        panel = null; bubble = null
        worker.shutdownNow()
        instance = null
        super.onDestroy()
    }

    // ───────────────────────── 오버레이 공통 ─────────────────────────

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

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        cornerRadius = radius.toFloat(); setColor(color)
    }

    private fun chip(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 13f
        setPadding(dp(10), dp(7), dp(10), dp(7))
        background = rounded(0xFF3A3A3A.toInt(), dp(6))
        setOnClickListener { safe("버튼") { onClick() } }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(4) }
    }

    /**
     * 끌어서 이동. 거의 안 움직이고 떼면 onTap 호출.
     */
    private fun makeDraggable(
        touchTarget: View, window: View, lp: WindowManager.LayoutParams,
        onTap: (() -> Unit)? = null,
        onDrop: ((Int, Int) -> Unit)? = null
    ) {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        touchTarget.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (!moved && hypot(dx, dy) > slop) moved = true
                    if (moved) {
                        lp.x = ox + dx.toInt(); lp.y = oy + dy.toInt()
                        runCatching { wm.updateViewLayout(window, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    safe("끌기") {
                        if (moved) onDrop?.invoke(lp.x, lp.y) else onTap?.invoke()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun savePos(x: Int, y: Int) =
        prefs.edit().putInt("panel_x", x).putInt("panel_y", y).apply()

    private fun toast(msg: String) =
        main.post { runCatching { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() } }

    // ───────────────────────── 접힌 버튼 / 펼친 패널 ─────────────────────────

    private fun showOverlay() {
        if (bubble == null) createBubble()
        if (panel == null) createPanel()
        applyExpanded()
        updateStatus()
    }

    private fun hideOverlay() {
        bubble?.visibility = View.GONE
        panel?.visibility = View.GONE
        removeCross(); removeJoyCross()
    }

    private fun applyExpanded() {
        if (!inGame) { hideOverlay(); return }
        // 두 창이 같은 위치를 쓰도록 맞춤
        val x = prefs.getInt("panel_x", dp(16)); val y = prefs.getInt("panel_y", dp(16))
        val b = bubble; val bl = bubbleLp
        if (b != null && bl != null) { bl.x = x; bl.y = y; runCatching { wm.updateViewLayout(b, bl) } }
        val p = panel; val pl = panelLp
        if (p != null && pl != null) { pl.x = x; pl.y = y; runCatching { wm.updateViewLayout(p, pl) } }
        bubble?.visibility = if (expanded) View.GONE else View.VISIBLE
        panel?.visibility = if (expanded) View.VISIBLE else View.GONE
    }

    private fun createBubble() {
        val size = dp(44)
        val b = TextView(this).apply {
            text = "BR"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 13f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(0xCC000000.toInt())
                setStroke(dp(2), Color.GRAY)
            }
        }
        val lp = overlayParams(size, size)
        makeDraggable(b, b, lp, onTap = { expanded = true; applyExpanded() }, onDrop = ::savePos)
        wm.addView(b, lp)
        bubble = b; bubbleLp = lp
    }

    private fun createPanel() {
        val handle = TextView(this).apply {
            text = "⠿"
            setTextColor(Color.LTGRAY)
            textSize = 20f
            setPadding(dp(6), 0, dp(6), 0)
        }
        statusView = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 12f
            setPadding(dp(8), 0, dp(4), 0)
        }
        toggleView = chip("시작") { toggleRunning() }
        spinView = chip("빙글") { toggleSpin() }
        speedView = chip("속도") { cycleSpeed() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(6), dp(4))
            background = rounded(0xCC000000.toInt(), dp(10))
            addView(handle)
            addView(chip("위치") { toggleCross() })
            addView(chip("저장") { saveTarget() })
            addView(toggleView)
            addView(chip("조이") { toggleJoyCross() })
            addView(spinView)
            addView(speedView)
            addView(chip("접기") { expanded = false; removeCross(); removeJoyCross(); applyExpanded() })
            addView(statusView)
        }
        val lp = overlayParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT
        )
        makeDraggable(handle, root, lp, onDrop = ::savePos)
        wm.addView(root, lp)
        panel = root; panelLp = lp
    }

    private fun speed() = prefs.getInt(KEY_SPEED, DEFAULT_SPEED).coerceIn(1, SPEED_REV_MS.size)

    private fun cycleSpeed() {
        val next = speed() % SPEED_REV_MS.size + 1
        prefs.edit().putInt(KEY_SPEED, next).apply()
        updateStatus()
    }

    private fun updateStatus() {
        statusView?.text = when {
            patch == null -> "기준 없음"
            !running -> "대기"
            lastDiff < 0 -> "감시 중"
            else -> "감시 중 · ${tapCount}회 · 차이 ${lastDiff.toInt()}"
        }
        toggleView?.text = if (running) "정지" else "시작"
        (toggleView?.background as? GradientDrawable)
            ?.setColor(if (running) 0xFFB3261E.toInt() else 0xFF3A3A3A.toInt())
        spinView?.text = if (spinning) "멈춤" else "빙글"
        (spinView?.background as? GradientDrawable)
            ?.setColor(if (spinning) 0xFF1565C0.toInt() else 0xFF3A3A3A.toInt())
        speedView?.text = "속도 ${speed()}"
        // 접힌 버튼 테두리 색으로 상태 표시 (빨강: 자동탭, 파랑: 회전)
        (bubble?.background as? GradientDrawable)?.setStroke(
            dp(2),
            when {
                spinning -> 0xFF2196F3.toInt()
                running -> 0xFFE53935.toInt()
                else -> Color.GRAY
            }
        )
    }

    // ───────────────────────── 십자선 ─────────────────────────

    private class CrossView(ctx: Context, lineColor: Int) : View(ctx) {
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

    private fun screenSize(): Pair<Int, Int> {
        val b = wm.currentWindowMetrics.bounds
        return b.width() to b.height()
    }

    private fun toggleCross() {
        if (cross != null) { removeCross(); return }
        val size = dp(64)
        val v = CrossView(this, Color.RED)
        val (w, h) = screenSize()
        val lp = overlayParams(size, size).apply {
            x = (if (tx >= 0) tx else w / 2) - size / 2
            y = (if (ty >= 0) ty else h / 2) - size / 2
        }
        makeDraggable(v, v, lp)
        wm.addView(v, lp)
        cross = v
        toast("빨간 원을 준비완료 버튼 글자 위로 옮기고 [저장]")
    }

    private fun removeCross() {
        cross?.let { runCatching { wm.removeView(it) } }
        cross = null
    }

    private fun joyCenter(): Pair<Int, Int> {
        if (jx >= 0) return jx to jy
        val (w, h) = screenSize()
        return (w * 0.18).toInt() to (h * 0.72).toInt()
    }

    private fun toggleJoyCross() {
        if (joyCross != null) { removeJoyCross(); return }
        val size = dp(64)
        val v = CrossView(this, 0xFF2196F3.toInt())
        val (cx, cy) = joyCenter()
        val lp = overlayParams(size, size).apply { x = cx - size / 2; y = cy - size / 2 }
        makeDraggable(v, v, lp, onDrop = { _, _ ->
            val loc = IntArray(2)
            v.getLocationOnScreen(loc)
            jx = loc[0] + v.width / 2; jy = loc[1] + v.height / 2
            prefs.edit().putInt("jx", jx).putInt("jy", jy).apply()
        })
        wm.addView(v, lp)
        joyCross = v
        toast("파란 원을 이동 조이스틱 자리에 놓으세요 (놓으면 자동 저장)")
    }

    private fun removeJoyCross() {
        joyCross?.let { runCatching { wm.removeView(it) } }
        joyCross = null
    }

    // ───────────────────────── 준비완료 기준 저장 ─────────────────────────

    private fun saveTarget() {
        val c = cross ?: run { toast("먼저 [위치]를 눌러 십자선을 놓으세요"); return }
        if (c.width == 0) return
        val loc = IntArray(2)
        c.getLocationOnScreen(loc)
        val cx = loc[0] + c.width / 2
        val cy = loc[1] + c.height / 2

        c.visibility = View.INVISIBLE
        panel?.visibility = View.INVISIBLE
        main.postDelayed({
            capture { bmp ->
                val p = bmp?.let { readPatch(it, cx, cy) }
                val w = bmp?.width ?: 0
                val h = bmp?.height ?: 0
                bmp?.recycle()
                main.post {
                    safe("저장") {
                        applyExpanded()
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

    // ───────────────────────── 감시 & 자동 탭 ─────────────────────────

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
            safe("감시") {
                val target = patch
                if (inGame && target != null && !busy) {
                    busy = true
                    capture { bmp ->
                        var diff = Double.MAX_VALUE
                        try {
                            if (bmp != null && bmp.width == shotW && bmp.height == shotH) {
                                readPatch(bmp, tx, ty)?.let { diff = compare(it, target) }
                            }
                        } finally { bmp?.recycle() }
                        main.post {
                            busy = false
                            safe("감시2") {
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
                }
            }
            main.postDelayed(this, INTERVAL_MS)
        }
    }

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
        if (x < 0 || y < 0) return
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        dispatchGesture(g, null, null)
    }

    private fun capture(cb: (Bitmap?) -> Unit) {
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, worker, object : TakeScreenshotCallback {
                override fun onSuccess(r: ScreenshotResult) {
                    val hb = r.hardwareBuffer
                    val bmp = try {
                        val hw = Bitmap.wrapHardwareBuffer(hb, r.colorSpace)
                        val sw = hw?.copy(Bitmap.Config.ARGB_8888, false)
                        hw?.recycle(); sw
                    } catch (e: Throwable) { null } finally { runCatching { hb.close() } }
                    cb(bmp)
                }
                override fun onFailure(errorCode: Int) { cb(null) }
            })
        } catch (e: Throwable) {
            cb(null)
        }
    }

    // ───────────────────────── 빙글빙글 ─────────────────────────

    private fun toggleSpin() {
        if (spinning) { spinning = false; updateStatus(); return }  // 현재 조각이 끝나면 손을 뗌
        removeJoyCross()
        spinning = true
        spinFails = 0
        updateStatus()
        // [빙글]을 누른 손가락이 완전히 떨어진 뒤에 시작
        main.postDelayed({ safe("회전시작") { if (spinning) startSpin() } }, 200)
    }

    private fun stopSpinNow() {
        spinning = false
        spinGen++
        spinStroke = null
    }

    private fun spinPoint(a: Double): Pair<Float, Float> {
        val (cx, cy) = joyCenter()
        val r = dp(55)
        val (w, h) = screenSize()
        val x = (cx + r * cos(a)).coerceIn(1.0, w - 2.0)
        val y = (cy + r * sin(a)).coerceIn(1.0, h - 2.0)
        return x.toFloat() to y.toFloat()
    }

    /**
     * 1) 조이스틱 자리를 꾹 누르고 잠깐 유지 (게임이 조이스틱을 잡도록)
     * 2) 바깥으로 끌어내기
     * 3) 손을 떼지 않고 계속 원 그리기
     */
    private fun startSpin() {
        val gen = ++spinGen
        val (cx, cy) = joyCenter()
        spinAngle = 0.0
        val hold = Path().apply {
            moveTo(cx.toFloat(), cy.toFloat()); lineTo(cx + 1f, cy.toFloat())
        }
        sendSpin(gen, GestureDescription.StrokeDescription(hold, 0, 150, true), phase = 0)
    }

    private fun sendSpin(gen: Int, s: GestureDescription.StrokeDescription, phase: Int) {
        spinStroke = s
        val ok = dispatchGesture(
            GestureDescription.Builder().addStroke(s).build(),
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) = safe("회전") {
                    if (gen != spinGen) return@safe
                    spinFails = 0
                    if (s.willContinue()) nextSpin(gen, phase)
                }
                override fun onCancelled(g: GestureDescription?) = safe("회전취소") {
                    if (gen != spinGen) return@safe
                    spinStroke = null
                    // 자동 탭이나 화면 터치로 끊기면 잠깐 뒤 처음부터 다시
                    if (spinning && inGame && ++spinFails < 20) {
                        main.postDelayed({ safe("회전재시작") { if (spinning) startSpin() } }, 250)
                    } else if (spinning) {
                        spinning = false; updateStatus()
                    }
                }
            }, main
        )
        if (!ok) { spinning = false; spinStroke = null; updateStatus() }
    }

    private fun nextSpin(gen: Int, phase: Int) {
        val prev = spinStroke ?: return
        val (cx, cy) = joyCenter()

        if (!spinning || !inGame) {
            // 마지막 조각: 지금 위치에서 손 떼기
            val (sx, sy) = if (phase == 0) cx + 1f to cy.toFloat() else spinPoint(spinAngle)
            val path = Path().apply { moveTo(sx, sy); lineTo(sx + 1f, sy) }
            sendSpin(gen, prev.continueStroke(path, 0, 30, false), phase = 9)
            updateStatus()
            return
        }

        if (phase == 0) {
            // 바깥으로 끌어내기
            val (ex, ey) = spinPoint(0.0)
            val path = Path().apply { moveTo(cx + 1f, cy.toFloat()); lineTo(ex, ey) }
            sendSpin(gen, prev.continueStroke(path, 0, 100, true), phase = 1)
            return
        }

        // 원 그리기 (속도 단계에 따라 한 조각 각도 결정)
        val revMs = SPEED_REV_MS[speed() - 1]
        val segRad = 2 * Math.PI * SPIN_SEG_MS / revMs
        val a0 = spinAngle
        val (sx, sy) = spinPoint(a0)
        val path = Path().apply { moveTo(sx, sy) }
        for (i in 1..4) {
            val (px, py) = spinPoint(a0 + segRad * i / 4)
            path.lineTo(px, py)
        }
        spinAngle = (a0 + segRad) % (2 * Math.PI)
        sendSpin(gen, prev.continueStroke(path, 0, SPIN_SEG_MS, true), phase = 1)
    }
}
