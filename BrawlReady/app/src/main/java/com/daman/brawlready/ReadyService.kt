package com.daman.brawlready

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 접근성 서비스 하나로 모든 일을 처리한다.
 *  - 브롤스타즈가 앞에 있을 때만 작은 동그라미 버튼 표시 → 누르면 패널이 펼쳐짐
 *  - [자동 플레이] 화면에서 노란 플레이/다시 플레이 버튼을 스스로 찾아 탭
 *  - [빙글] 파란 조이스틱을 스스로 찾아 제자리 회전 (반지름·속도 슬라이더)
 */
class ReadyService : AccessibilityService() {

    companion object {
        const val GAME_PKG = "com.supercell.brawlstars"
        const val PREFS = "brawl_ready"

        const val KEY_RADIUS = "spin_radius_dp"
        const val KEY_SPEED = "spin_speed_x10"      // 초당 바퀴 수 × 10
        const val RADIUS_MIN = 5
        const val RADIUS_MAX = 800
        const val RADIUS_DEFAULT = 55
        const val SPEED_MIN = 1                      // 초당 0.1바퀴
        const val SPEED_MAX = 80                     // 초당 8바퀴 (이보다 빠르면 게임이 방향을 못 따라감)
        const val SPEED_DEFAULT = 15                 // 초당 1.5바퀴

        private const val INTERVAL_MS = 700L
        private const val COOLDOWN_MS = 3000L
        private const val SPIN_SEG_MS = 200L

        @Volatile
        var instance: ReadyService? = null

        fun speedLabel(v: Int) = "초당 %.1f바퀴".format(v.coerceIn(SPEED_MIN, SPEED_MAX) / 10.0)
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences

    // 오버레이
    private var bubble: TextView? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var panel: View? = null
    private var panelLp: WindowManager.LayoutParams? = null
    private var expanded = false
    private var autoBtn: TextView? = null
    private var autoStatus: TextView? = null
    private var spinBtn: TextView? = null
    private var radiusLabel: TextView? = null
    private var speedLabelView: TextView? = null

    // 자동 플레이
    private var inGame = false
    private var running = false
    private var busy = false
    private var lastTap = 0L
    private var tapCount = 0
    private var tapDone = 0
    private var tapCancel = 0
    private var lastSeen: Pair<Int, Int>? = null
    private var foundNow = false

    // 회전
    private var spinning = false
    private var spinGen = 0
    private var spinStroke: GestureDescription.StrokeDescription? = null
    private var spinAngle = 0.0
    private var spinFails = 0
    private var lastX = 0f
    private var lastY = 0f
    private var jx = -1
    private var jy = -1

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
            jx = prefs.getInt("jx", -1); jy = prefs.getInt("jy", -1)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) = safe("이벤트") {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return@safe
        val pkg = event.packageName?.toString() ?: return@safe
        if (pkg == GAME_PKG) {
            if (!inGame) {
                inGame = true; showOverlay()
                // 테스트용: 앱에서 예약해 둔 경우 자동 플레이 바로 켜기
                if (prefs.getBoolean("test_auto", false)) {
                    prefs.edit().remove("test_auto").apply()
                    if (!running) toggleRunning()
                }
            }
            return@safe
        }
        val cls = event.className?.toString() ?: return@safe
        val isActivity = try {
            packageManager.getActivityInfo(ComponentName(pkg, cls), 0); true
        } catch (e: Exception) { false }
        if (!isActivity) return@safe
        if (inGame) {
            inGame = false
            spinning = false
            hideOverlay()
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        running = false
        spinning = false; spinGen++
        main.removeCallbacksAndMessages(null)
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

    private fun rounded(color: Int, radius: Int, stroke: Int = 0) = GradientDrawable().apply {
        cornerRadius = radius.toFloat(); setColor(color)
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    private fun makeDraggable(
        touchTarget: View, window: View, lp: WindowManager.LayoutParams,
        onTap: (() -> Unit)? = null, onDrop: ((Int, Int) -> Unit)? = null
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
                    safe("끌기") { if (moved) onDrop?.invoke(lp.x, lp.y) else onTap?.invoke() }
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

    private fun screenSize(): Pair<Int, Int> {
        val b = wm.currentWindowMetrics.bounds
        return b.width() to b.height()
    }

    // ───────────────────────── 접힌 버튼 / 패널 ─────────────────────────

    private fun showOverlay() {
        if (bubble == null) createBubble()
        if (panel == null) createPanel()
        applyExpanded()
        updateUi()
    }

    private fun hideOverlay() {
        bubble?.visibility = View.GONE
        panel?.visibility = View.GONE
    }

    private fun applyExpanded() {
        if (!inGame) { hideOverlay(); return }
        val x = prefs.getInt("panel_x", dp(16)); val y = prefs.getInt("panel_y", dp(16))
        val b = bubble; val bl = bubbleLp
        if (b != null && bl != null) { bl.x = x; bl.y = y; runCatching { wm.updateViewLayout(b, bl) } }
        val p = panel; val pl = panelLp
        if (p != null && pl != null) { pl.x = x; pl.y = y; runCatching { wm.updateViewLayout(p, pl) } }
        bubble?.visibility = if (expanded) View.GONE else View.VISIBLE
        panel?.visibility = if (expanded) View.VISIBLE else View.GONE
    }

    private fun createBubble() {
        val size = dp(46)
        val b = TextView(this).apply {
            text = "BR"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(0xE6181818.toInt())
                setStroke(dp(2), 0xFF5A5A5A.toInt())
            }
        }
        val lp = overlayParams(size, size)
        makeDraggable(b, b, lp, onTap = { expanded = true; applyExpanded() }, onDrop = ::savePos)
        wm.addView(b, lp)
        bubble = b; bubbleLp = lp
    }

    private fun label(s: String, size: Float, color: Int) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        maxLines = 1; isSingleLine = true
    }

    private fun wideButton(onClick: () -> Unit) = TextView(this).apply {
        gravity = Gravity.CENTER
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(10), 0, dp(10))
        setOnClickListener { safe("버튼") { onClick() } }
    }

    private fun styleButton(v: TextView?, active: Boolean, text: String) {
        v ?: return
        v.text = text
        v.setTextColor(if (active) Color.BLACK else Color.WHITE)
        v.background = rounded(if (active) Color.WHITE else 0xFF2C2C2E.toInt(), dp(10))
    }

    private fun slider(min: Int, max: Int, value: Int, onChange: (Int) -> Unit) = SeekBar(this).apply {
        this.max = max - min
        progress = value - min
        progressTintList = ColorStateList.valueOf(Color.WHITE)
        thumbTintList = ColorStateList.valueOf(Color.WHITE)
        progressBackgroundTintList = ColorStateList.valueOf(0xFF555555.toInt())
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) =
                safe("슬라이더") { onChange(p + min) }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }

    private fun createPanel() {
        val lpRow = { LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT) }

        val title = label("⠿  브롤 준비", 14f, Color.WHITE).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4), dp(6), dp(4), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val fold = label("접기", 13f, 0xFFBBBBBB.toInt()).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = rounded(0xFF2C2C2E.toInt(), dp(8))
            setOnClickListener { expanded = false; applyExpanded() }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(title); addView(fold)
        }

        autoBtn = wideButton { toggleRunning() }
        autoStatus = label("", 11f, 0xFF9A9A9A.toInt()).apply { setPadding(dp(2), dp(4), 0, dp(10)) }
        spinBtn = wideButton { toggleSpin() }

        val r0 = prefs.getInt(KEY_RADIUS, RADIUS_DEFAULT)
        val s0 = prefs.getInt(KEY_SPEED, SPEED_DEFAULT).coerceIn(SPEED_MIN, SPEED_MAX)
        radiusLabel = label("", 12f, 0xFFDDDDDD.toInt()).apply { setPadding(dp(2), dp(12), 0, 0) }
        speedLabelView = label("", 12f, 0xFFDDDDDD.toInt()).apply { setPadding(dp(2), dp(8), 0, 0) }
        val radiusBar = slider(RADIUS_MIN, RADIUS_MAX, r0) {
            prefs.edit().putInt(KEY_RADIUS, it).apply(); updateUi()
        }
        val speedBar = slider(SPEED_MIN, SPEED_MAX, s0) {
            prefs.edit().putInt(KEY_SPEED, it).apply(); updateUi()
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(12))
            background = rounded(0xF0161616.toInt(), dp(16), 0xFF333333.toInt())
            addView(header, lpRow())
            addView(View(context).apply { setBackgroundColor(0xFF2E2E2E.toInt()) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(6); bottomMargin = dp(10)
                })
            addView(autoBtn, lpRow())
            addView(autoStatus, lpRow())
            addView(spinBtn, lpRow())
            addView(radiusLabel, lpRow())
            addView(radiusBar, lpRow())
            addView(speedLabelView, lpRow())
            addView(speedBar, lpRow())
        }
        // 가로 화면에서도 깨지지 않게 폭을 고정
        val lp = overlayParams(dp(248), WindowManager.LayoutParams.WRAP_CONTENT)
        makeDraggable(title, root, lp, onDrop = ::savePos)
        wm.addView(root, lp)
        panel = root; panelLp = lp
    }

    private fun updateUi() {
        styleButton(autoBtn, running, if (running) "자동 플레이 끄기" else "자동 플레이 켜기")
        autoStatus?.text = when {
            !running -> "플레이 · 다시 플레이 버튼을 찾아 자동으로 누름"
            foundNow -> "버튼 발견 · 누름 ${tapDone}회" + (if (tapCancel > 0) " · 막힘 ${tapCancel}" else "")
            else -> "버튼 찾는 중 · 누름 ${tapDone}회" + (if (tapCancel > 0) " · 막힘 ${tapCancel}" else "")
        }
        styleButton(spinBtn, spinning, if (spinning) "빙글 멈추기" else "빙글 시작")
        radiusLabel?.text = "반지름  ${prefs.getInt(KEY_RADIUS, RADIUS_DEFAULT)}"
        speedLabelView?.text = "속도  ${speedLabel(prefs.getInt(KEY_SPEED, SPEED_DEFAULT))}"
        (bubble?.background as? GradientDrawable)?.setStroke(
            dp(2), if (running || spinning) Color.WHITE else 0xFF5A5A5A.toInt()
        )
    }

    // ───────────────────────── 화면 캡처 ─────────────────────────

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
        } catch (e: Throwable) { cb(null) }
    }

    // ───────────────────────── 자동 플레이 ─────────────────────────

    private fun toggleRunning() {
        running = !running
        lastSeen = null; foundNow = false
        if (running) main.post(tick) else main.removeCallbacks(tick)
        updateUi()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            safe("감시") {
                if (inGame && !busy) {
                    busy = true
                    capture { bmp ->
                        var found: Pair<Int, Int>? = null
                        try {
                            if (bmp != null) found = Detector.findPlayButton(bmp)
                        } catch (e: Throwable) {
                            CrashLog.write(this@ReadyService, "오류(버튼찾기)", e)
                        } finally { bmp?.recycle() }
                        main.post { busy = false; safe("감시2") { onFound(found) } }
                    }
                }
            }
            main.postDelayed(this, INTERVAL_MS)
        }
    }

    /** 두 번 연속으로 보이면 탭 (화면 전환 중 잘못 누르기 방지) */
    private fun onFound(p: Pair<Int, Int>?) {
        val prev = lastSeen
        lastSeen = p
        foundNow = p != null
        val now = SystemClock.elapsedRealtime()
        Log.i("BR", "found=$p prev=$prev running=$running inGame=$inGame spinning=$spinning cool=${now - lastTap}")
        if (p != null && prev != null && running && inGame && now - lastTap > COOLDOWN_MS) {
            if (spinning) spinning = false      // 회전 중이면 멈추고 누름
            lastTap = now
            tapCount++
            Log.i("BR", "tap ${p.first},${p.second}")
            tap(p.first, p.second)
            lastSeen = null
        }
        updateUi()
    }

    /** 게임이 확실히 '누름'으로 받도록 120ms 동안 누르고, 결과를 셈 + 누른 자리에 잠깐 표시 */
    private fun tap(x: Int, y: Int) {
        if (x < 0 || y < 0) return
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()); lineTo(x + 1f, y.toFloat()) }
        val ok = dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 120)).build(),
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) = safe("탭") { tapDone++; Log.i("BR", "tap done"); updateUi() }
                override fun onCancelled(g: GestureDescription?) = safe("탭취소") { tapCancel++; Log.i("BR", "tap cancelled"); updateUi() }
            }, main
        )
        if (!ok) { tapCancel++; updateUi() }
        showMarker(x, y)
    }

    /** 누른 자리에 흰 고리를 0.6초 표시 (터치는 통과) */
    private fun showMarker(x: Int, y: Int) {
        val size = dp(44)
        val v = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(0x33FFFFFF); setStroke(dp(3), Color.WHITE)
            }
        }
        val lp = overlayParams(size, size).apply {
            this.x = x - size / 2; this.y = y - size / 2
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        runCatching { wm.addView(v, lp) }
        main.postDelayed({ runCatching { wm.removeView(v) } }, 600)
    }

    // ───────────────────────── 빙글빙글 ─────────────────────────

    private fun toggleSpin() {
        if (spinning) { spinning = false; updateUi(); return }   // 현재 조각이 끝나면 손을 뗌
        spinning = true
        spinFails = 0
        updateUi()
        // 조이스틱 위치를 화면에서 찾은 뒤 시작
        main.postDelayed({
            capture { bmp ->
                var joy: Pair<Int, Int>? = null
                try { if (bmp != null) joy = Detector.findJoystick(bmp) }
                catch (e: Throwable) { CrashLog.write(this@ReadyService, "오류(조이찾기)", e) }
                finally { bmp?.recycle() }
                main.post {
                    safe("회전시작") {
                        val j = joy
                        if (j != null) {
                            jx = j.first; jy = j.second
                            prefs.edit().putInt("jx", jx).putInt("jy", jy).apply()
                        } else {
                            toast("조이스틱을 못 찾아서 ${if (jx >= 0) "지난번" else "기본"} 위치로 돌려요")
                        }
                        if (spinning) startSpin()
                    }
                }
            }
        }, 200)
    }

    private fun joyCenter(): Pair<Int, Int> {
        if (jx >= 0) return jx to jy
        val (w, h) = screenSize()
        return (w * 0.115).toInt() to (h * 0.87).toInt()
    }

    private fun spinPoint(a: Double): Pair<Float, Float> {
        val (cx, cy) = joyCenter()
        val r = dp(prefs.getInt(KEY_RADIUS, RADIUS_DEFAULT))
        val (w, h) = screenSize()
        val x = (cx + r * cos(a)).coerceIn(1.0, w - 2.0)
        val y = (cy + r * sin(a)).coerceIn(1.0, h - 2.0)
        return x.toFloat() to y.toFloat()
    }

    /** 1) 조이스틱을 꾹 누르고  2) 바깥으로 끌어낸 뒤  3) 손을 떼지 않고 계속 원 그리기 */
    private fun startSpin() {
        val gen = ++spinGen
        val (cx, cy) = joyCenter()
        spinAngle = 0.0
        val path = Path().apply { moveTo(cx.toFloat(), cy.toFloat()); lineTo(cx + 1f, cy.toFloat()) }
        lastX = cx + 1f; lastY = cy.toFloat()
        sendSpin(gen, GestureDescription.StrokeDescription(path, 0, 150, true), phase = 0)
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
                    if (spinning && inGame && ++spinFails < 20) {
                        main.postDelayed({ safe("회전재시작") { if (spinning) startSpin() } }, 250)
                    } else if (spinning) {
                        spinning = false; updateUi()
                    }
                }
            }, main
        )
        if (!ok) { spinning = false; spinStroke = null; updateUi() }
    }

    private fun nextSpin(gen: Int, phase: Int) {
        val prev = spinStroke ?: return
        val path = Path().apply { moveTo(lastX, lastY) }

        if (!spinning || !inGame) {
            path.lineTo(lastX + 1f, lastY)
            sendSpin(gen, prev.continueStroke(path, 0, 30, false), phase = 9)
            updateUi()
            return
        }

        if (phase == 0) {
            val (ex, ey) = spinPoint(0.0)
            path.lineTo(ex, ey)
            lastX = ex; lastY = ey
            sendSpin(gen, prev.continueStroke(path, 0, 100, true), phase = 1)
            return
        }

        // 속도(초당 바퀴 수)에 맞춰 한 조각에 돌 각도를 정함
        val revPerSec = prefs.getInt(KEY_SPEED, SPEED_DEFAULT).coerceIn(SPEED_MIN, SPEED_MAX) / 10.0
        val segRad = 2 * Math.PI * revPerSec * SPIN_SEG_MS / 1000.0
        val n = maxOf(4, ceil(segRad / (Math.PI / 18)).toInt()).coerceAtMost(400)
        val a0 = spinAngle
        for (i in 1..n) {
            val (px, py) = spinPoint(a0 + segRad * i / n)
            path.lineTo(px, py)
            lastX = px; lastY = py
        }
        spinAngle = (a0 + segRad) % (2 * Math.PI)
        sendSpin(gen, prev.continueStroke(path, 0, SPIN_SEG_MS, true), phase = 1)
    }
}
