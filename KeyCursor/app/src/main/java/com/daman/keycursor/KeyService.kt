package com.daman.keycursor

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.Choreographer
import android.view.Display
import android.view.KeyEvent
import android.view.RoundedCorner
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlin.math.max
import kotlin.math.min

/**
 * 키커서 본체.
 *  - 폰이 펼쳐져 있고(세로로 긴 화면) 화면이 켜져 있으면 자동으로 켜짐 → 베젤 그라데이션 + 볼륨키 가로채기
 *  - 접으면 꺼짐 → 볼륨키 원래대로 (커버 화면에서는 아무 영향 없음)
 *  - 판단은 Rust 두뇌가 하고, 여기선 키 전달·그리기·실제 동작(터치 흉내, 뒤로/홈, 볼륨)만 함
 */
class KeyService : AccessibilityService(), Choreographer.FrameCallback,
    SharedPreferences.OnSharedPreferenceChangeListener {

    companion object {
        const val TAG = "KeyCursor"
        @Volatile var running = false
        @Volatile var activeNow = false
    }

    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences
    private val main = Handler(Looper.getMainLooper())
    private var core: Core? = null
    private var overlay: Overlay? = null
    private var active = false
    private var frameOn = false
    private var lastFrame: Frame? = null
    private var vib: Vibrator? = null
    private var frameCount = 0L
    private lateinit var tilt: TiltSensor
    private lateinit var touch: TouchStream
    private val voice by lazy { Voice(this, { s -> overlay?.drawer?.say(s, SystemClock.uptimeMillis()) }, { runVoice(it) }) }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = evaluate()
        override fun onDisplayRemoved(id: Int) = evaluate()
        override fun onDisplayChanged(id: Int) = evaluate()
    }

    private val hotspot by lazy { Hotspot(this) }
    private val hotspotReceiver = object : BroadcastReceiver() {
        // 알림창이 닫힐 틈을 조금 주고 시작
        override fun onReceive(c: Context, i: Intent) { main.postDelayed({ hotspot.toggle() }, 300) }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = evaluate()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        running = true
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = Prefs.get(this)
        prefs.registerOnSharedPreferenceChangeListener(this)
        vib = (getSystemService(VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        touch = TouchStream(this)
        tilt = TiltSensor(this,
            display = { (getSystemService(DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY) },
            onRotate = { core?.recenter() },
            onSample = { x, y, z -> core?.tilt(x, y, z) })
        (getSystemService(DISPLAY_SERVICE) as DisplayManager).registerDisplayListener(displayListener, main)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, filter, RECEIVER_EXPORTED)
        else registerReceiver(screenReceiver, filter)
        val hs = IntentFilter(Hotspot.ACTION)
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(hotspotReceiver, hs, RECEIVER_NOT_EXPORTED)
        else registerReceiver(hotspotReceiver, hs)
        Hotspot.showButton(this)
        evaluate()
    }

    /** 지금 앞에 있는 창의 앱 (설치·설정 창인지 볼 때만 씀) */
    private var frontPkg = ""

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val p = event?.packageName?.toString() ?: return
        if (p != packageName) frontPkg = p
    }
    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        main.post { evaluate() }
    }

    override fun onSharedPreferenceChanged(p: SharedPreferences?, key: String?) {
        applyPrefs()
        evaluate()
    }

    override fun onDestroy() {
        running = false
        deactivate()
        try { prefs.unregisterOnSharedPreferenceChangeListener(this) } catch (_: Throwable) {}
        try { (getSystemService(DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(displayListener) } catch (_: Throwable) {}
        try { unregisterReceiver(screenReceiver) } catch (_: Throwable) {}
        try { unregisterReceiver(hotspotReceiver) } catch (_: Throwable) {}
        hotspot.cancel()
        Hotspot.hideButton(this)
        try { voice.stop() } catch (_: Throwable) {}
        core?.free(); core = null
        super.onDestroy()
    }

    /** 펼친 화면이 켜져 있나? (커버 화면은 거의 정사각형, 펼친 화면은 세로로 김) */
    private fun innerScreenOn(): Boolean {
        val d = (getSystemService(DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY) ?: return false
        if (d.state != Display.STATE_ON) return false
        val b = wm.currentWindowMetrics.bounds
        val lo = min(b.width(), b.height()).toFloat(); val hi = max(b.width(), b.height()).toFloat()
        return lo > 0 && hi / lo > 1.4f
    }

    private fun evaluate() {
        if (!running) return
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val want = Prefs.enabled(prefs) && pm.isInteractive && innerScreenOn()
        if (want && !active) activate() else if (!want && active) deactivate()
        else if (active) resize()
    }

    private fun screenSize(): Pair<Float, Float> {
        val b = wm.currentWindowMetrics.bounds
        return b.width().toFloat() to b.height().toFloat()
    }

    private fun activate() {
        if (!Core.loaded) { Log.e(TAG, "Rust 라이브러리 없음"); return }
        val (w, h) = screenSize()
        val c = core ?: Core(w, h).also { core = it }
        c.resize(w, h); c.reset()
        touch.reset()
        applyPrefs()
        val v = Overlay(this)
        val lp = WindowManager.LayoutParams(
            w.toInt(), h.toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            x = 0; y = 0
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
            title = "KeyCursor"
        }
        try { wm.addView(v, lp) } catch (e: Throwable) { Log.e(TAG, "오버레이 실패", e); return }
        overlay = v
        blurLevel = -1
        active = true; activeNow = true
        sensorOnOff()
        Log.i(TAG, "켜짐 ${w}x$h 방식=${Prefs.method(prefs)}")
        if (!frameOn) { frameOn = true; Choreographer.getInstance().postFrameCallback(this) }
    }

    private fun deactivate() {
        active = false; activeNow = false
        if (::tilt.isInitialized) tilt.stop()
        if (::touch.isInitialized) touch.reset()
        overlay?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        overlay = null
        core?.reset()
        Log.i(TAG, "꺼짐")
    }

    private fun resize() {
        val (w, h) = screenSize()
        core?.resize(w, h)
        overlay?.let { v ->
            val lp = v.layoutParams as? WindowManager.LayoutParams ?: return
            if (lp.width != w.toInt() || lp.height != h.toInt()) {
                lp.width = w.toInt(); lp.height = h.toInt()
                try { wm.updateViewLayout(v, lp) } catch (_: Throwable) {}
            }
        }
    }

    private fun sensorOnOff() {
        if (!::tilt.isInitialized) return
        if (active && Prefs.method(prefs) == 0) tilt.start() else tilt.stop()
    }

    private fun applyPrefs() {
        core?.let { Prefs.apply(prefs, it) }
        sensorOnOff()
        overlay?.drawer?.apply { theme = Theme.ALL[Prefs.theme(prefs)]; hints = Prefs.hints(prefs); showStats = Prefs.stats(prefs) }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!active) return false
        val k = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> Core.KEY_UP
            KeyEvent.KEYCODE_VOLUME_DOWN -> Core.KEY_DOWN
            else -> return false
        }
        val c = core ?: return false
        val down = event.action == KeyEvent.ACTION_DOWN
        val eaten = c.key(k, down, SystemClock.uptimeMillis())
        Log.i(TAG, "키 ${if (k == 0) "위" else "아래"} ${if (down) "누름" else "뗌"} → ${if (eaten) "먹음" else "통과"}")
        pump()
        return eaten
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!active) { frameOn = false; return }
        pump()
        Choreographer.getInstance().postFrameCallback(this)
    }

    /** 두뇌 한 번 돌리고 → 동작 실행 → 그리기 */
    private fun pump() {
        val c = core ?: return
        val f = c.tick(SystemClock.uptimeMillis()) ?: return
        for (a in f.acts) run(a, f.mode)
        touch.pump()
        lastFrame = f
        frameCount++
        // 언제 다시 그릴지는 Rust가 정함 (움직이면 매 화면, 가만히 있으면 약 24fps, 일시정지는 8fps)
        val now = SystemClock.uptimeMillis()
        val busy = f.tilt && (f.vx != 0f || f.vy != 0f || f.finger != 0) || f.hitAgo < 600 || f.acts.isNotEmpty() ||
            overlay?.drawer?.toastActive(now) == true
        val a = c.animate(now, overlay?.drawer?.hintId(f) ?: 0, busy)
        if (a.draw) {
            overlay?.invalidate()
            blurBehind(a.menuOpen)
        }
    }

    private var blurLevel = -1

    /** 말한 명령을 차례로 실행 (이어서 말하면 0.8초 간격) */
    private fun runVoice(cmds: List<Voice.Cmd>) {
        cmds.forEachIndexed { n, c ->
            main.postDelayed({ if (active) voiceCmd(c) }, 150L + n * 800L)
        }
    }

    private fun voiceCmd(c: Voice.Cmd) {
        val f = lastFrame
        val x = f?.curX ?: 0f; val y = f?.curY ?: 0f
        val (w, h) = screenSize()
        val span = h * 0.22f
        val mid = y.coerceIn(h * 0.3f, h * 0.7f)
        when (c) {
            Voice.Cmd.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            Voice.Cmd.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            Voice.Cmd.RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            Voice.Cmd.NOTIF -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            Voice.Cmd.QUICK -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            Voice.Cmd.POWER -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
            Voice.Cmd.LOCK -> performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            Voice.Cmd.SHOT -> performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
            Voice.Cmd.VOL_UP, Voice.Cmd.VOL_DOWN -> {
                val am = getSystemService(AUDIO_SERVICE) as AudioManager
                am.adjustSuggestedStreamVolume(
                    if (c == Voice.Cmd.VOL_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                    AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI)
            }
            Voice.Cmd.SCROLL_DOWN -> gesture(Path().apply { moveTo(x.coerceIn(0f, w - 1), mid + span); lineTo(x.coerceIn(0f, w - 1), mid - span) }, 280)
            Voice.Cmd.SCROLL_UP -> gesture(Path().apply { moveTo(x.coerceIn(0f, w - 1), mid - span); lineTo(x.coerceIn(0f, w - 1), mid + span) }, 280)
            Voice.Cmd.CLICK -> tap(x, y)
            Voice.Cmd.LONG -> gesture(path(x, y), 750)
            Voice.Cmd.RECENTER -> core?.recenter()
        }
    }

    /** 메뉴가 열리면 뒤 화면도 같이 번짐 (안드로이드 12+, 기기가 허용할 때) */
    private fun blurBehind(open: Float) {
        if (android.os.Build.VERSION.SDK_INT < 31) return
        val level = if (open > 0.5f) 12 else 0   // 창 다시 배치는 열릴 때·닫힐 때 한 번씩만
        if (level == blurLevel) return
        blurLevel = level
        val v = overlay ?: return
        val lp = v.layoutParams as? WindowManager.LayoutParams ?: return
        lp.blurBehindRadius = level * 2
        lp.flags = if (level > 0) lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                   else lp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
        try { wm.updateViewLayout(v, lp) } catch (_: Throwable) {}
    }

    private fun run(a: Act, mode: Mode) {
        if (a.type != Act.HAPTIC && a.type != Act.MOVE) Log.i(TAG, "동작 ${a.type} (${a.a.toInt()}, ${a.b.toInt()}, ${a.c.toInt()}, ${a.d.toInt()}) 모드=$mode")
        when (a.type) {
            Act.DOWN -> touch.down(a.a, a.b)
            Act.MOVE -> touch.move(a.a, a.b)
            Act.UP -> touch.up(a.a, a.b)
            Act.TAP -> tap(a.a, a.b)
            Act.LONG -> gesture(path(a.a, a.b), 750)
            Act.SWIPE -> {
                val p = Path().apply { moveTo(a.a, a.b); lineTo(a.c, a.d) }
                // 메뉴 스크롤은 짧고 빠르게, 끌기는 천천히
                gesture(p, if (mode == Mode.MENU) 280 else 650)
            }
            Act.GLOBAL -> when (a.a.toInt()) {
                Core.ITEM_BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
                Core.ITEM_HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
                Core.ITEM_RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                Core.ITEM_NOTIF -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                Core.ITEM_QUICK -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                Core.ITEM_POWER -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
                Core.ITEM_LOCK -> performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                // 메뉴·테두리가 사라진 뒤에 찍히도록 잠깐 기다림
                Core.ITEM_SHOT -> main.postDelayed({ performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) }, 500)
                Core.ITEM_VOICE -> main.post { voice.start() }
                Core.ITEM_HOTSPOT -> main.postDelayed({ hotspot.toggle() }, 300)
                Core.ITEM_VOL_UP, Core.ITEM_VOL_DOWN -> {
                    val am = getSystemService(AUDIO_SERVICE) as AudioManager
                    am.adjustSuggestedStreamVolume(
                        if (a.a.toInt() == Core.ITEM_VOL_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                        AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI
                    )
                }
            }
            Act.HAPTIC -> if (Prefs.haptic(prefs)) {
                val e = when (a.a.toInt()) {
                    0 -> VibrationEffect.EFFECT_TICK
                    1 -> VibrationEffect.EFFECT_CLICK
                    else -> VibrationEffect.EFFECT_DOUBLE_CLICK
                }
                try { vib?.vibrate(VibrationEffect.createPredefined(e)) } catch (_: Throwable) {}
            }
        }
    }

    /** 클릭. 설치 확인·설정 창은 흉내 낸 터치를 무시할 수 있어서 그 자리의 버튼을 직접 누름 */
    private fun tap(x: Float, y: Float) {
        // 창 조회는 느려서 설치·권한·설정 창일 때만. 평소 클릭은 바로 보냄
        if (!(isSecurePkg(frontPkg) && clickSecure(x.toInt(), y.toInt()))) gesture(path(x, y), 30)
    }

    private fun isSecurePkg(p: String) =
        p.contains("packageinstaller") || p.contains("permissioncontroller") || p == "com.android.settings"

    private fun clickSecure(x: Int, y: Int): Boolean {
        val r = Rect()
        val win = windows
            .filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
            .sortedByDescending { it.layer }
            .firstOrNull { it.getBoundsInScreen(r); r.contains(x, y) } ?: return false
        val root = win.root ?: return false
        val pkg = root.packageName?.toString() ?: return false
        if (!isSecurePkg(pkg)) return false

        // 그 자리를 덮는 누를 수 있는 것 중 가장 작은(안쪽) 것
        var best: AccessibilityNodeInfo? = null
        var area = Long.MAX_VALUE
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var seen = 0
        while (queue.isNotEmpty() && seen++ < 2000) {
            val n = queue.removeFirst()
            n.getBoundsInScreen(r)
            if (n.isVisibleToUser && n.isClickable && n.isEnabled && r.contains(x, y)) {
                val a = r.width().toLong() * r.height()
                if (a < area) { area = a; best = n }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        val ok = best?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        if (ok) Log.i(TAG, "직접 누름 ($pkg)")
        return ok
    }

    private fun path(x: Float, y: Float) = Path().apply { moveTo(max(0f, x), max(0f, y)) }

    private fun gesture(p: Path, ms: Long) {
        try {
            val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, ms)).build()
            dispatchGesture(g, object : GestureResultCallback() {
                override fun onCompleted(d: GestureDescription?) { Log.i(TAG, "제스처 완료") }
                override fun onCancelled(d: GestureDescription?) { Log.w(TAG, "제스처 취소됨") }
            }, null)
        } catch (e: Throwable) { Log.e(TAG, "제스처 실패", e) }
    }

    /** 화면 전체를 덮는 '터치 통과' 그림층 */
    inner class Overlay(ctx: Context) : View(ctx) {
        val drawer = Drawer(ctx.resources.displayMetrics.density).apply {
            theme = Theme.ALL[Prefs.theme(prefs)]; hints = Prefs.hints(prefs); showStats = Prefs.stats(prefs)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            val r = rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
            if (r > 0) drawer.corner = r.toFloat()
            val nav = rootWindowInsets?.getInsets(android.view.WindowInsets.Type.navigationBars())?.bottom ?: 0
            drawer.bottomInset = nav + 28f * resources.displayMetrics.density
            // 상태 표시줄·카메라 구멍 아래에서 시작
            val top = rootWindowInsets?.getInsets(android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.displayCutout())?.top ?: 0
            drawer.topInset = (if (top > 0) top.toFloat() else 24f * resources.displayMetrics.density) + 6f * resources.displayMetrics.density
        }

        override fun onDraw(canvas: Canvas) {
            val f = lastFrame ?: return
            val a = core?.anim ?: return
            drawer.draw(canvas, f, width.toFloat(), height.toFloat(), SystemClock.uptimeMillis(), a)
        }
    }
}
