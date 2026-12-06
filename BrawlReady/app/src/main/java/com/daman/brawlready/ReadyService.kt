package com.daman.brawlready

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.os.Build
import android.view.InputDevice
import android.content.ComponentName
import android.content.Context
import android.content.Intent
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
        /** 앱의 '브롤스타즈 실행' 버튼으로 실행했을 때만 켜짐 → 그때만 플로팅 표시. 홈 화면으로 나가면 꺼짐 */
        const val KEY_ARMED = "armed"
        const val MAPS_URL = "https://github.com/damanting0-cyber/tst/releases/download/brawlready-maps/grids.txt"
        const val PREFS = "brawl_ready"

        const val KEY_RADIUS = "spin_radius_dp"
        const val KEY_SPEED = "spin_speed_x10"      // 초당 바퀴 수 × 10
        const val RADIUS_MIN = 0                     // 0 = 자동 (조이스틱 크기에 맞춤)
        const val RADIUS_MAX = 800
        const val RADIUS_DEFAULT = 0
        const val SPEED_MIN = 1                      // 초당 0.1바퀴
        const val SPEED_MAX = 80                     // 초당 8바퀴 (이보다 빠르면 게임이 방향을 못 따라감)
        const val SPEED_DEFAULT = 15                 // 초당 1.5바퀴
        const val KEY_KEEP = "auto_keep_pct"          // 상대와 유지할 거리 (화면 높이 %)
        const val KEEP_DEFAULT = 30
        private const val AUTO_SEG_MS = 90L

        private const val INTERVAL_MS = 700L
        private const val COOLDOWN_MS = 3000L
        private const val SPIN_SEG_MS = 200L

        @Volatile
        var instance: ReadyService? = null

        fun radiusLabel(v: Int) = if (v <= 0) "자동 (조이스틱 안쪽)" else "$v"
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
    /** 펼친 패널은 창 배경 블러를 쓰려고 대화상자 창에 담음 */
    private var panelDialog: android.app.Dialog? = null
    private var panelShown = false
    private var blurAnim: android.animation.ValueAnimator? = null
    private var expanded = false
    private var icAuto: RoundIcon? = null
    private var icSpin: RoundIcon? = null
    private var icEnemy: RoundIcon? = null
    private var icSet: RoundIcon? = null
    private var settingsBox: View? = null
    private var enemyOn = false
    // 자동 이동 (친선전 설명용)
    var autoOn = false
        private set
    private var autoDir: Double? = null
    private var lastAutoLog = 0L
    private var coreMode = "대기"
    /** Rust 두뇌가 본 게임 상태 (모든 기능의 기준) */
    private var coreState = Core.State.UNKNOWN
    private var coreAt = 0L
    /** 지금 실제 게임 중인지: 두뇌가 최근(2초 안)에 '게임 중'이라고 했을 때만 */
    private val playing get() = coreState == Core.State.BATTLE && SystemClock.uptimeMillis() - coreAt < 2000
    private var coreBushCells = 0
    private var icRoute: RoundIcon? = null
    private var keepLabel: TextView? = null
    // 접힌 버튼: 프레임·핑
    private var fpsNow = 0
    private var pingMs = -1
    private var choreoFrames = 0
    private var choreoT0 = 0L
    private var enemyCount = 0
    private var lastBrawlerScan = 0L
    private var foeNames = ""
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
    private var spinOn = false            // 사용자가 켠 상태
    private var spinActive = false        // 지금 실제로 누르고 도는 중
    private var wantRelease = false
    private var spinGen = 0
    private var spinStroke: GestureDescription.StrokeDescription? = null
    private var lastX = 0f
    private var lastY = 0f
    private var joyMiss = 0
    /** 게임(전투) 중인지: 조이스틱이 보이면 시작, 플레이 버튼이 보이거나 조이스틱이 한참 안 보이면 끝 */
    private var battle = false
    private var lastAutoFrame = 0L
    private var joySeen = 0
    private var joyStatus = "조이스틱 찾는 중"
    private var resumeAngle = 0.0
    // 사용자 터치 감지 (공격 등) → 몇 초간 '짧게 끊어 새로 누르기' 모드
    private var watcher: View? = null
    private var lastUserDown = 0L
    private var lastTickLog = 0L
    private var coreEnemyAt = 0L
    private var lastCapAsk = 0L
    private var lastDirAt = 0L
    private var dirStreak = 0
    private var coreGas = -1f
    private var corePlan = ""
    @Volatile private var coreMap = ""
    private var lastMapName = 0L
    private var gestOk = 0; private var gestCut = 0   // 조이스틱 조작 완료·끊김 횟수 (화면에 표시해 원인 확인용)
    private var lastOwnDown = 0L
    private var lastCancel = 0L
    private var strokeStart = 0L
    private var restartAfterEnd = false
    // 안드로이드 15+: 실제 손가락을 '지켜보기'만 함 (게임에는 그대로 전달)
    var observeTouches = false
        private set
    private var userTouching = false
    private var jx = -1
    private var jy = -1
    private var jr = 0
    private var joySaved = false     // 한 번 찾은 조이스틱 자리를 기억함
    // 손가락 위치 실시간 계산용 (현재 조각 정보)
    private var segT0 = 0L
    private var segA0 = 0.0
    private var segA1 = 0.0
    private var segDur = 0L
    private var spinPhase = 0               // 0 누르고 유지, 1 끌어내기, 2 회전

    // 표시층
    private var fx: FxView? = null

    /** 조이스틱을 앱이 잡고 움직이는 기능(빙글 또는 자동 이동)이 켜져 있는지 */
    private val driving get() = autoOn   // 빙글 기능은 없앰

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
            loadJoy()
        }
        safe("터치관찰") { observeTouches = tryObserveTouches() }
        safe("색불러오기") { loadPalette() }
        loadMaps()
        Vision.load(this)
        Log.i("BR", "observeTouches=$observeTouches")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) = safe("이벤트") {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return@safe
        val pkg = event.packageName?.toString() ?: return@safe
        if (pkg == GAME_PKG) {
            if (!prefs.getBoolean(KEY_ARMED, false)) return@safe   // 앱에서 실행한 게 아니면 아무것도 안 띄움
            if (!inGame) {
                inGame = true; showOverlay()
                // 테스트용: 앱에서 예약해 둔 경우 자동 플레이 바로 켜기
                if (prefs.getBoolean("test_auto", false)) {
                    prefs.edit().remove("test_auto").apply()
                    if (!running) toggleRunning()
                }
                if (prefs.getBoolean("test_auto_move", false)) {
                    prefs.edit().remove("test_auto_move").apply()
                    if (!autoOn) toggleAuto()
                }
                if (prefs.getBoolean("test_enemy", false)) {
                    prefs.edit().remove("test_enemy").apply()
                    if (!enemyOn) toggleEnemy()
                }
                prefs.edit().remove("test_spin").apply()
                ensureLoop()
            }
            return@safe
        }
        val cls = event.className?.toString() ?: return@safe
        val isActivity = try {
            packageManager.getActivityInfo(ComponentName(pkg, cls), 0); true
        } catch (e: Exception) { false }
        if (!isActivity) return@safe
        // 홈 화면(런처)으로 나가면 '앱에서 실행' 상태 해제 → 다음에 브롤을 그냥 켜면 플로팅 안 나옴
        val home = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        if (pkg == home) prefs.edit().putBoolean(KEY_ARMED, false).apply()
        if (inGame) {
            inGame = false
            wantRelease = true
            hideOverlay()
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        running = false
        spinOn = false; spinActive = false; spinGen++
        main.removeCallbacksAndMessages(null)
        runCatching { panelDialog?.dismiss() }; panelDialog = null
        listOf(bubble, fx, watcher).forEach { v -> v?.let { runCatching { wm.removeView(it) } } }
        panel = null; bubble = null; fx = null; watcher = null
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
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_SPLIT_TOUCH,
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
                        runCatching { if (window === panel) panelDialog?.window?.attributes = lp else wm.updateViewLayout(window, lp) }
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
        if (fx == null) createFx()
        if (watcher == null && !observeTouches) createWatcher()
        fx?.visibility = View.VISIBLE
        if (bubble == null) createBubble() else startStats()
        if (panel == null) createPanel()
        applyExpanded()
        updateUi()
    }

    private fun hideOverlay() {
        fx?.visibility = View.GONE
        bubble?.visibility = View.GONE
        closePanel(animated = false)
    }

    private fun applyExpanded() {
        if (!inGame) { hideOverlay(); return }
        val x = prefs.getInt("panel_x", dp(16)); val y = prefs.getInt("panel_y", dp(16))
        val b = bubble; val bl = bubbleLp
        if (b != null && bl != null) { bl.x = x; bl.y = y; runCatching { wm.updateViewLayout(b, bl) } }
        val pl = panelLp
        if (pl != null) { pl.x = x; pl.y = y; runCatching { panelDialog?.window?.attributes = pl } }
        if (expanded) openPanel() else closePanel(animated = true)
    }

    // ───────── 패널 열기·닫기 애니메이션 + 블러 ─────────

    private fun setBlur(px: Int) {
        if (android.os.Build.VERSION.SDK_INT >= 31) runCatching { panelDialog?.window?.setBackgroundBlurRadius(px) }
    }

    private fun animateBlur(from: Int, to: Int, ms: Long) {
        blurAnim?.cancel()
        blurAnim = android.animation.ValueAnimator.ofInt(from, to).apply {
            duration = ms
            addUpdateListener { setBlur(it.animatedValue as Int) }
            start()
        }
    }

    /** 창 전체(배경 도형 포함) 투명도 + 내용 크기 + 뒤 블러를 한 번에 움직임 */
    private fun animatePanel(open: Boolean, ms: Long, end: () -> Unit = {}) {
        val d = panelDialog ?: return
        val root = panel ?: return
        blurAnim?.cancel()
        root.pivotX = 0f; root.pivotY = 0f
        val from = if (open) 0f else 1f; val to = if (open) 1f else 0f
        blurAnim = android.animation.ValueAnimator.ofFloat(from, to).apply {
            duration = ms
            interpolator = if (open) android.view.animation.DecelerateInterpolator(2f) else android.view.animation.AccelerateInterpolator(1.5f)
            addUpdateListener {
                val t = it.animatedValue as Float
                runCatching { d.window?.attributes = d.window!!.attributes.apply { alpha = t } }
                val sc = 0.86f + 0.14f * t
                root.scaleX = sc; root.scaleY = sc; root.alpha = t
                setBlur((dp(22) * t).toInt())
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { end() }
            })
            start()
        }
    }

    /** 동그라미가 작아지며 사라지고, 패널(배경 도형까지)이 그 자리에서 커지며 나타남 (뒤는 흐리게) */
    private fun openPanel() {
        val d = panelDialog ?: return
        if (panelShown) return
        panelShown = true
        bubble?.animate()?.alpha(0f)?.scaleX(0.6f)?.scaleY(0.6f)?.setDuration(120)
            ?.withEndAction { if (panelShown) bubble?.visibility = View.GONE }?.start()
        runCatching { d.window?.attributes = d.window!!.attributes.apply { alpha = 0f } }
        runCatching { d.show() }
        animatePanel(true, 240)
    }

    /** 패널이 작아지며 사라지고 동그라미가 통통 튀며 돌아옴 */
    private fun closePanel(animated: Boolean) {
        val d = panelDialog
        if (!panelShown) { if (!expanded && inGame) bubble?.visibility = View.VISIBLE; return }
        panelShown = false
        if (inGame) bubble?.let {
            it.visibility = View.VISIBLE
            if (animated) {
                it.alpha = 0f; it.scaleX = 0.6f; it.scaleY = 0.6f
                it.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(90).setDuration(220)
                    .setInterpolator(android.view.animation.OvershootInterpolator(1.6f)).start()
            } else { it.alpha = 1f; it.scaleX = 1f; it.scaleY = 1f }
        }
        if (!animated) { blurAnim?.cancel(); setBlur(0); runCatching { d?.hide() }; return }
        animatePanel(false, 170) { if (!panelShown) runCatching { d?.hide() } }
    }

    /** 화면 전체 표시층 (터치는 그대로 통과). 패널보다 먼저 붙여서 아래에 깔림 */
    /**
     * 실제 화면 터치를 '가로채지 않고 지켜보기'만 하도록 요청 (안드로이드 15 이상).
     * 지켜보기가 확실히 적용됐을 때만 켬. 아니면 원래대로 되돌려서 게임 터치를 절대 막지 않음.
     */
    private fun tryObserveTouches(): Boolean {
        if (Build.VERSION.SDK_INT < 35) return false
        val info = serviceInfo ?: return false
        return try {
            val cls = AccessibilityServiceInfo::class.java
            val setObs = cls.getMethod("setObservedMotionEventSources", Int::class.javaPrimitiveType)
            val getObs = cls.getMethod("getObservedMotionEventSources")
            info.motionEventSources = InputDevice.SOURCE_TOUCHSCREEN
            setObs.invoke(info, InputDevice.SOURCE_TOUCHSCREEN)
            serviceInfo = info
            val now = serviceInfo
            val ok = now != null &&
                ((getObs.invoke(now) as Int) and InputDevice.SOURCE_TOUCHSCREEN) == InputDevice.SOURCE_TOUCHSCREEN &&
                (now.motionEventSources and InputDevice.SOURCE_TOUCHSCREEN) == InputDevice.SOURCE_TOUCHSCREEN
            if (!ok) undoObserve(info)
            ok
        } catch (e: Throwable) {
            undoObserve(info)
            false
        }
    }

    private fun undoObserve(info: AccessibilityServiceInfo) {
        runCatching {
            info.motionEventSources = 0
            serviceInfo = info
        }
    }

    /** 지켜본 실제 손가락: 누르는 동안은 앱이 끼어들지 않고, 모두 떼면 바로 회전 재개 */
    override fun onMotionEvent(event: MotionEvent) = safe("터치") {
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return@safe
        val wasTouching = userTouching
        userTouching = when (event.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> false
            MotionEvent.ACTION_POINTER_UP -> event.pointerCount > 1
            else -> true
        }
        if (userTouching && !wasTouching) {
            lastUserDown = SystemClock.uptimeMillis()
            Log.i("BR", "real down dev=${event.deviceId}")
        }
        if (!userTouching && wasTouching) {
            Log.i("BR", "real up")
            if (driving && inGame && !spinActive && !wantRelease && joyMiss == 0 && jx >= 0) {
                resumeAngle = currentAngle()
                startSpin(quiet = true)
            }
        }
    }

    /**
     * 1픽셀짜리 감시 창: 화면 어디든 손가락이 닿으면 ACTION_OUTSIDE 신호를 받음.
     * 앱 자신이 누른 직후 신호는 무시하고, 나머지는 '사용자가 누름'으로 기록.
     */
    private fun createWatcher() {
        val v = View(this)
        val lp = WindowManager.LayoutParams(
            1, 1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 0; y = 0 }
        v.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                val now = SystemClock.uptimeMillis()
                if (now - lastOwnDown > 400) { lastUserDown = now; Log.i("BR", "user touch") }
            }
            false
        }
        runCatching { wm.addView(v, lp) }
        watcher = v
    }

    /** 최근 4초 안에 사용자가 화면을 눌렀거나 앱 터치가 끊겼으면 true */
    private fun recovering(): Boolean {
        if (observeTouches) return false   // 정확히 알 수 있으면 끊어 누르기 불필요
        val now = SystemClock.uptimeMillis()
        return now - lastUserDown < 4000 || now - lastCancel < 4000
    }

    private fun createFx() {
        val v = FxView(this)
        v.fingerAt = { fingerPos() }
        val lp = overlayParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT
        ).apply { flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE }
        wm.addView(v, lp)
        fx = v
    }

    /** 접힌 버튼: 동그란 알약 모양에 '프레임 / 핑' 두 줄 */
    private fun createBubble() {
        val b = TextView(this).apply {
            text = "--fps\n--ms"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(0f, 0.95f)
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat(); setColor(0xE6181818.toInt())
                setStroke(dp(2), 0xFF5A5A5A.toInt())
            }
        }
        val lp = overlayParams(dp(66), dp(44))
        makeDraggable(b, b, lp, onTap = { expanded = true; applyExpanded() }, onDrop = ::savePos)
        wm.addView(b, lp)
        bubble = b; bubbleLp = lp
        startStats()
    }

    private var statsOn = false

    /**
     * 프레임: 실시간 화면 공유 중이면 '게임 화면이 실제로 바뀐 횟수/초'(=게임 프레임),
     *        아니면 화면 새로고침 횟수/초.
     * 핑: 브롤스타즈 게임 서버(game.brawlstarsgame.com:9339)에 연결하는 데 걸린 시간 (3초마다).
     */
    private fun startStats() {
        if (statsOn) return
        statsOn = true
        val choreo = android.view.Choreographer.getInstance()
        val cb = object : android.view.Choreographer.FrameCallback {
            override fun doFrame(t: Long) {
                if (!statsOn) return
                choreoFrames++
                val now = SystemClock.uptimeMillis()
                if (choreoT0 == 0L) choreoT0 = now
                if (now - choreoT0 >= 1000) {
                    fpsNow = if (CaptureService.running) CaptureService.fps else (choreoFrames * 1000 / (now - choreoT0)).toInt()
                    choreoFrames = 0; choreoT0 = now
                    bubble?.text = "${fpsNow}fps\n${if (pingMs >= 0) "${pingMs}ms" else "--ms"}"
                }
                if (inGame) choreo.postFrameCallback(this) else { statsOn = false; choreoT0 = 0L }
            }
        }
        choreo.postFrameCallback(cb)
        Thread {
            while (statsOn) {
                pingMs = try {
                    val t0 = SystemClock.elapsedRealtime()
                    java.net.Socket().use { it.connect(java.net.InetSocketAddress("game.brawlstarsgame.com", 9339), 1500) }
                    (SystemClock.elapsedRealtime() - t0).toInt()
                } catch (e: Throwable) { -1 }
                try { Thread.sleep(3000) } catch (e: InterruptedException) { break }
            }
        }.start()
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
        val size = dp(40)
        fun icon(kind: RoundIcon.Kind, onClick: () -> Unit) = RoundIcon(this, kind).apply {
            setOnClickListener { safe("아이콘") { onClick() } }
            layoutParams = LinearLayout.LayoutParams(size, size).apply { marginStart = dp(6) }
        }

        // 손잡이(끌어서 이동)
        val grip = label("⠿", 18f, 0xFF8A8A8A.toInt()).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(22), size)
        }
        icAuto = icon(RoundIcon.Kind.PLAY) { toggleRunning() }
        icEnemy = icon(RoundIcon.Kind.TARGET) { toggleEnemy() }
        icRoute = icon(RoundIcon.Kind.ROUTE) { toggleAuto() }
        icSet = icon(RoundIcon.Kind.SLIDERS) {
            val box = settingsBox ?: return@icon
            box.visibility = if (box.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            updateUi()
        }
        val close = icon(RoundIcon.Kind.CLOSE) {
            expanded = false; settingsBox?.visibility = View.GONE; applyExpanded()
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(grip); addView(icAuto); addView(icEnemy); addView(icRoute); addView(icSet); addView(close)
        }

        autoStatus = label("", 11f, 0xFF9A9A9A.toInt()).apply { setPadding(dp(4), dp(6), dp(4), 0); isSingleLine = false; maxLines = 9 }

        // 설정(슬라이더) — 슬라이더 아이콘을 누르면 펼쳐짐
        val r0 = prefs.getInt(KEY_RADIUS, RADIUS_DEFAULT)
        val s0 = prefs.getInt(KEY_SPEED, SPEED_DEFAULT).coerceIn(SPEED_MIN, SPEED_MAX)
        radiusLabel = label("", 12f, 0xFFDDDDDD.toInt()).apply { setPadding(dp(4), dp(10), 0, 0) }
        speedLabelView = label("", 12f, 0xFFDDDDDD.toInt()).apply { setPadding(dp(4), dp(6), 0, 0) }
        val radiusBar = slider(RADIUS_MIN, RADIUS_MAX, r0) {
            prefs.edit().putInt(KEY_RADIUS, it).apply(); updateUi()
        }
        keepLabel = label("", 12f, 0xFFDDDDDD.toInt()).apply { setPadding(dp(4), dp(6), 0, 0) }
        val keepBar = slider(10, 80, prefs.getInt(KEY_KEEP, KEEP_DEFAULT)) {
            prefs.edit().putInt(KEY_KEEP, it).apply(); updateUi()
        }
        val speedBar = slider(SPEED_MIN, SPEED_MAX, s0) {
            prefs.edit().putInt(KEY_SPEED, it).apply(); updateUi()
        }
        val lpRow = { LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(keepLabel, lpRow()); addView(keepBar, lpRow())
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                fun b(t: String, on: () -> Unit) = label(t, 12f, 0xFFDDDDDD.toInt()).apply {
                    gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(8))
                    background = rounded(0xFF2C2C2E.toInt(), dp(10))
                    setOnClickListener { safe("색배우기") { on() } }
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) }
                }
                addView(b("부쉬 색 배우기") { startLearn(true) })
                addView(b("벽 색 배우기") { startLearn(false) })
                addView(b("배운 색 지우기") { clearPalette() })
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            addView(label("조이스틱 위치 다시 찾기", 12f, 0xFFDDDDDD.toInt()).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(8))
                background = rounded(0xFF2C2C2E.toInt(), dp(10))
                setOnClickListener { safe("조이초기화") { resetJoy(); toast("다음에 조이스틱을 다시 찾아요") } }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        settingsBox = box

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(10), dp(8))
            addView(row, lpRow())
            addView(autoStatus, lpRow())
            addView(box, lpRow())
        }
        // 대화상자 창: 창 배경(반투명 둥근 사각형) 뒤를 흐리게(블러) 할 수 있음 (안드로이드 12+)
        val d = android.app.Dialog(android.view.ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar))
        d.setContentView(root)
        d.setCancelable(false)
        val w = d.window!!
        w.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        w.setBackgroundDrawable(rounded(0xB8161616.toInt(), dp(26), 0x55FFFFFF))
        w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        w.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_SPLIT_TOUCH
        )
        w.setLayout(dp(268), WindowManager.LayoutParams.WRAP_CONTENT)
        w.setWindowAnimations(0)   // 기본 창 애니메이션 끄고 직접 만든 애니메이션 사용
        // 위쪽 빈 여백 원인: 대화상자가 상태바 높이만큼 안쪽 여백을 넣음 → 끔
        w.setDecorFitsSystemWindows(false)
        root.fitsSystemWindows = false
        w.decorView.setPadding(0, 0, 0, 0)
        w.decorView.setOnApplyWindowInsetsListener { _, insets -> android.view.WindowInsets.CONSUMED }
        val lp = w.attributes.apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("panel_x", dp(16)); y = prefs.getInt("panel_y", dp(16))
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        w.attributes = lp
        makeDraggable(grip, root, lp, onDrop = ::savePos)
        panelDialog = d
        panel = root; panelLp = lp
    }

    private fun toggleEnemy() {
        enemyOn = !enemyOn
        if (enemyOn) {
            // 브롤러 정보 준비 (처음 한 번 내려받음)
            Thread { BrawlerDb.ensure(applicationContext); main.post { updateUi() } }.start()
            // 실시간(화면 녹화 방식) 시작 요청 → 허용 창이 뜸. 거절하면 1초 3번 방식으로 계속
            if (!CaptureService.running && !prefs.getBoolean("test_no_capture", false)) safe("실시간요청") {
                startActivity(Intent(this, CaptureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        } else {
            fx?.setEnemies(emptyList(), 0f)
            fx?.tags = emptyList()
            foeNames = ""
            runCatching { stopService(Intent(this, CaptureService::class.java)) }
        }
        ensureLoop()
        updateUi()
    }

    fun onCaptureStarted() { updateUi() }

    fun keepPct() = prefs.getInt(KEY_KEEP, KEEP_DEFAULT)

    /** 지금 게임 위에 떠 있는 패널·알약의 화면 영역 [x0, y0, x1, y1] (없으면 null) — 두뇌가 그 아래는 안 보게 */
    @Volatile var overlayRect: FloatArray? = null
    fun refreshOverlayRect() {
        val v = (if (panelShown) panel else bubble) ?: run { overlayRect = null; return }
        val loc = IntArray(2)
        runCatching { v.getLocationOnScreen(loc) }
        overlayRect = if (v.width > 0) floatArrayOf(loc[0].toFloat() - dp(6), loc[1].toFloat() - dp(6), (loc[0] + v.width + dp(6)).toFloat(), (loc[1] + v.height + dp(6)).toFloat()) else null
    }
    fun anyOn() = autoOn || spinOn || enemyOn

    /** 자동 이동 켜기/끄기 (빙글과 동시에는 안 됨). 실시간 화면 분석이 필요해서 화면 공유도 요청 */
    private fun toggleAuto() {
        autoOn = !autoOn
        Log.i("BR", "toggleAuto -> $autoOn loaded=${Core.loaded}")
        if (autoOn) {
            if (spinOn) spinOn = false
            joyMiss = 0
            Core.reset()
            autoDir = null
            if (!CaptureService.running && !prefs.getBoolean("test_no_capture", false)) safe("실시간요청") {
                startActivity(Intent(this, CaptureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            toast(if (Core.loaded) "자동 이동은 친선전 설명용이에요" else "두뇌(Rust) 불러오기 실패 — 앱을 다시 설치해 주세요")
            Core.reset()
        } else {
            if (battle || spinActive) forceRelease("자동 이동 끔") else wantRelease = true
            autoDir = null
            fx?.auto = null
        }
        ensureLoop()
        updateUi()
    }

    /**
     * Rust 두뇌의 판단 결과.
     *  - 상태: 로비·결과 화면이면 손 떼고 대기, 게임 중이면 조이스틱을 잡고 방향대로 이동
     *  - 방향·경로·부쉬 칸·독구름 칸을 설명 화면에 그림
     */
    fun onCoreResult(r: Core.Result) = safe("두뇌결과") {
        if (!inGame) return@safe
        coreState = r.state; coreAt = SystemClock.uptimeMillis()
        // 상대 범위 원 판정용: 내 위치(화면 가운데)와 유지 거리 (부쉬 안이면 좁아짐)
        if (r.state == Core.State.BATTLE && r.keep > 0f) fx?.let { it.selfX = r.selfX; it.selfY = r.selfY; it.foeRange = r.keep }
        if (r.state != Core.State.BATTLE) {
            // 게임 중이 아니면 그린 것 전부 지우고 아무것도 안 함
            fx?.let { it.auto = null; it.setEnemies(emptyList(), 0f); it.tags = emptyList(); it.joyR = 0f; it.loading = false; it.invalidate() }
        }
        if (!driving) { updateUi(); return@safe }
        when (r.state) {
            Core.State.LOBBY, Core.State.RESULT, Core.State.MATCHMAKING, Core.State.OVER -> {
                if (battle || spinActive) forceRelease("게임 끝 (${r.state})")
                battle = false
                joyStatus = when (r.state) {
                    Core.State.MATCHMAKING -> "매칭 중 · 대기"
                    Core.State.RESULT -> "결과 화면 · 대기"
                    Core.State.OVER -> "패배 · 대기"
                    else -> "로비 · 대기"
                }
                fx?.auto = null
                updateUi()
                return@safe
            }
            Core.State.BATTLE -> {
                if (!battle && joySaved) { battle = true; joyStatus = "게임 중" }
                // 상대 표시: 두뇌가 모델+색으로 찾아 이어 붙인(추적한) 위치를 그대로 씀
                if (enemyOn && playing) {
                    coreEnemyAt = SystemClock.uptimeMillis()
                    val size = (resources.displayMetrics.heightPixels.coerceAtMost(resources.displayMetrics.widthPixels)) * 0.10f
                    fx?.setEnemies(r.enemies.map { (x, y) -> x.toInt() to y.toInt() }, size, lerpMs = 35f, missLimit = 2, needHits = 1)
                    if (enemyCount != r.enemies.size) { enemyCount = r.enemies.size; updateUi() }
                }
            }
            else -> {}
        }
        if (!battle) return@safe
        if (!autoOn) { updateUi(); return@safe }
        lastAutoFrame = SystemClock.uptimeMillis()
        refreshOverlayRect()
        autoDir = r.dir
        coreGas = r.gasDepth
        if (r.dir != null) lastDirAt = SystemClock.uptimeMillis()
        if (SystemClock.uptimeMillis() - lastMapName > 1000) { lastMapName = SystemClock.uptimeMillis(); Thread { coreMap = Core.mapName() }.start() }
        coreMode = r.mode + (if (r.inBush) " · 부쉬 안" else "") + (if (r.afk) " · 잠수 경고 감지" else "")
        corePlan = if (r.plan.isEmpty()) "" else {
            val k = r.planIdx.coerceIn(0, r.plan.size - 1)
            "동선 ${k + 1}/${r.plan.size}: ${Math.toDegrees(r.plan[k].first.toDouble()).toInt()}° %.1f초 남음 (전체 %.1f초)".format(r.planLeft, r.plan.sumOf { it.second.toDouble() })
        }
        coreBushCells = r.bushCells.size
        // 갈 방향이 있을 때만 누름 (멈춤이면 손 뗀 채로) + 끊긴 직후 0.3초는 다시 누르지 않음 (덜컥거림 방지)
        // 방향이 두 번 연달아 나와야 누름 (한 장만 튄 방향으로 눌렀다 떼는 반복 방지)
        dirStreak = if (r.dir != null) dirStreak + 1 else 0
        if (!spinActive && !userTouching && dirStreak >= 2 && SystemClock.uptimeMillis() - lastCancel > 300) startSpin(quiet = true)
        if (SystemClock.uptimeMillis() - lastAutoLog > 1000) {
            lastAutoLog = SystemClock.uptimeMillis()
            Log.i("BR", "core state=${r.state} mode=${r.mode} inBush=${r.inBush} dir=${r.dir} path=${r.path.size} gas=${r.gasCells.size} press=$spinActive ok=$gestOk cut=$gestCut user=$userTouching")
        }
        if (autoOn) fx?.auto = FxView.AutoViz(
            r.selfX, r.selfY, r.keep, r.dir, r.path.lastOrNull(),
            r.bushCells, r.gasCells, coreMode, r.path, r.bushEdges, r.trail
        )
        updateUi()
    }

    /** 초상화 아래 이름표 + 상태줄에 상대 브롤러 이름 */
    private fun showNames(res: List<Triple<android.graphics.Rect, Boolean, BrawlerDb.Brawler?>>) {
        if (!enemyOn || !playing) { fx?.tags = emptyList(); return }
        fx?.tags = res.mapNotNull { (r, enemy, b) ->
            b?.let { FxView.Tag(r.exactCenterX(), r.bottom + dp(4).toFloat(), "${it.name} · ${it.role}", enemy) }
        }
        foeNames = res.filter { it.second }.joinToString(", ") { it.third?.name ?: "?" }
        updateUi()
    }

    fun onCaptureEnded(denied: Boolean) {
        if (denied) toast("화면 공유를 거절해서 1초에 3번씩 찾아요")
        ensureLoop()
        updateUi()
    }

    /** 실시간 캡처 결과 (약 30번/초) */
    fun onRealtimeEnemies(foes: List<Pair<Int, Int>>, size: Float) = safe("실시간상대") {
        if (!enemyOn || !inGame || !playing) { fx?.setEnemies(emptyList(), 0f); return@safe }
        if (SystemClock.uptimeMillis() - coreEnemyAt < 400) return@safe   // 두뇌의 추적 결과를 쓰는 중
        val changed = enemyCount != foes.size
        enemyCount = foes.size
        fx?.setEnemies(foes, size, lerpMs = 45f, missLimit = 4, needHits = 4)
        if (changed) updateUi()
    }

    private fun updateUi() {
        icAuto?.active = running
        icEnemy?.active = enemyOn
        icRoute?.active = autoOn
        keepLabel?.text = "상대와 거리  화면 높이의 ${prefs.getInt(KEY_KEEP, KEEP_DEFAULT)}%"
        icSet?.active = settingsBox?.visibility == View.VISIBLE
        // 상태: 한 줄에 한 가지씩, 짧게
        val parts = ArrayList<String>()
        if (running) parts.add("▶ 자동 플레이  " + (if (foundNow) "버튼 찾음" else "버튼 기다리는 중") + " · ${tapDone}회 누름")
        if (autoOn) {
            val game = when {
                battle -> "전투 중"
                joyStatus.isNotEmpty() -> joyStatus
                else -> "대기"
            }
            parts.add("🎮 게임  $game")
            if (battle) {
                parts.add("🧭 지금  $coreMode" + if (corePlan.isNotEmpty()) "\n      $corePlan" else "")
                parts.add("🕹 조이스틱  " + (if (spinActive) (autoDir?.let { "${Math.toDegrees(it).toInt()}° 로 미는 중" } ?: "잡고 멈춤") else "손 뗌"))
                parts.add("🗺 맵  " + (if (coreMap.isNotEmpty()) coreMap else "찾는 중 (${Core.mapCount}개 중)"))
                if (coreGas >= 0f) parts.add("☁ 독구름  " + if (coreGas < 0.5f) "아직 없음 (시간으로 예상 중)" else "가장자리에서 %.0f칸 (예상)".format(coreGas))
            }
            parts.add("📷 화면  " + if (CaptureService.running) "실시간 ${CaptureService.fps}장/초" else "1초 3장 — 실시간을 켜야 정확해요")
        }
        if (enemyOn) {
            parts.add("🎯 상대  ${enemyCount}명" + if (foeNames.isNotEmpty()) " · $foeNames" else "")
            if (BrawlerDb.list.isEmpty()) parts.add("      ${BrawlerDb.status}")
        }
        autoStatus?.text = if (parts.isEmpty()) "자동 플레이 · 상대 표시 · 자동 이동 · 설정" else parts.joinToString("\n")

        fx?.let {
            // 화면 전체 점 효과는 조이스틱을 아직 못 찾았을 때만 (자동 이동 중엔 깜빡여서 정신없음)
            val searching = driving && inGame && playing && !joySaved
            if (it.loading != searching) { it.loading = searching; it.invalidate() }
        }
        (bubble?.background as? GradientDrawable)?.setStroke(
            dp(2), if (running || driving || enemyOn) Color.WHITE else 0xFF5A5A5A.toInt()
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

    // ───────────────────────── 감시 루프 (자동 플레이 + 조이스틱) ─────────────────────────

    private fun toggleRunning() {
        running = !running
        lastSeen = null; foundNow = false
        ensureLoop()
        updateUi()
    }

    private var loopOn = false

    /** 자동 플레이나 빙글이 켜져 있으면 0.7초마다 화면 확인 */
    private fun ensureLoop() {
        if (!loopOn && (running || driving || enemyOn)) { loopOn = true; main.post(tick) }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running && !driving && !enemyOn) { loopOn = false; return }
            safe("감시") {
                if (inGame && !busy) {
                    busy = true
                    val wantBtn = running || spinOn   // 빙글 중에도 '게임 끝' 판단용으로 버튼을 찾음
                    val wantJoy = driving
                    val savedSnap = joySaved
                    val activeSnap = spinActive
                    val wantAutoShot = (autoOn || spinOn || enemyOn) && !CaptureService.running
                    val wantEnemy = (enemyOn || autoOn) && !CaptureService.running
                    // 3초마다 위쪽 초상화로 브롤러 이름 확인
                    val wantBrawler = enemyOn && BrawlerDb.list.isNotEmpty() &&
                        SystemClock.uptimeMillis() - lastBrawlerScan > 3000
                    if (wantBrawler) lastBrawlerScan = SystemClock.uptimeMillis()
                    capture { bmp ->
                        var btn: Pair<Int, Int>? = null
                        var joy: Triple<Int, Int, Int>? = null
                        var foes: List<Pair<Int, Int>> = emptyList()
                        var foeSize = 0f
                        var coreRes: Core.Result? = null
                        val keepPct = prefs.getInt(KEY_KEEP, KEEP_DEFAULT)
                        var names: List<Triple<android.graphics.Rect, Boolean, BrawlerDb.Brawler?>>? = null
                        try {
                            if (bmp != null) {
                                if (wantBtn) btn = Detector.findPlayButton(bmp)
                                if (wantJoy) {
                                    joy = if (savedSnap) {
                                        // 기억한 자리만 확인 (돌고 있으면 손잡이가 움직이므로 주변까지)
                                        val there = Detector.joyNear(bmp, jx, jy, (maxOf(radiusPx(), jr * 2f) + jr * 1.5f).toInt(), jr)
                                        if (there) Triple(jx, jy, jr) else null
                                    } else Detector.findJoystick(bmp)
                                }
                                if (wantEnemy) { foes = Detector.findEnemies(bmp); foeSize = bmp.height * 0.10f }
                                if (wantAutoShot) coreRes = Core.update(bmp, SystemClock.uptimeMillis(), keepPct, 1f)
                                if (wantBrawler) names = Detector.portraitBoxes(bmp.width, bmp.height).map { (enemy, r) ->
                                    val crop = Bitmap.createBitmap(bmp, r.left, r.top, r.width(), r.height())
                                    Triple(r, enemy, BrawlerDb.match(crop).also { crop.recycle() })
                                }
                            }
                        } catch (e: Throwable) {
                            CrashLog.write(this@ReadyService, "오류(찾기)", e)
                        } finally { bmp?.recycle() }
                        main.post {
                            busy = false
                            safe("감시2") {
                                if (SystemClock.uptimeMillis() - lastTickLog > 2000) {
                                    lastTickLog = SystemClock.uptimeMillis()
                                    Log.i("BR", "tick bmp=${bmp != null} auto=$autoOn run=$running joy=$joy saved=$joySaved core=${coreRes?.state}/${coreRes?.mode}/${coreRes?.dir} battle=$battle press=$spinActive status=$joyStatus cap=${CaptureService.running} ok=$gestOk cut=$gestCut")
                                }
                                if (wantJoy) onJoy(joy, btn)
                                names?.let { showNames(it) }
                                coreRes?.let { onCoreResult(it) }
                                if (wantEnemy && enemyOn) { enemyCount = foes.size; fx?.setEnemies(foes, foeSize); Log.i("BR", "foes=$foes") }
                                if (running) onFound(btn)
                                updateUi()
                            }
                        }
                    }
                }
            }
            main.postDelayed(this, if (enemyOn && !CaptureService.running) 340L else INTERVAL_MS)
        }
    }

    // ───────────────────────── 자동 플레이 ─────────────────────────

    /** 두 번 연속으로 보이면 탭 (화면 전환 중 잘못 누르기 방지) */
    private fun onFound(p: Pair<Int, Int>?) {
        val prev = lastSeen
        lastSeen = p
        foundNow = p != null
        val now = SystemClock.elapsedRealtime()
        Log.i("BR", "found=$p prev=$prev running=$running inGame=$inGame spin=$spinActive")
        if (p != null && prev != null && running && inGame && !spinActive && now - lastTap > COOLDOWN_MS) {
            lastTap = now
            tapCount++
            Log.i("BR", "tap ${p.first},${p.second}")
            tap(p.first, p.second)
            lastSeen = null
        }
    }

    /** 게임이 확실히 '누름'으로 받도록 120ms 동안 누르고, 결과를 셈 + 클릭 효과 */
    private fun tap(x: Int, y: Int) {
        if (x < 0 || y < 0) return
        if (userTouching || SystemClock.uptimeMillis() - lastUserDown < 1000) return   // 사용자가 누르는 중엔 간섭 안 함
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
        lastOwnDown = SystemClock.uptimeMillis()
        fx?.ripple(x.toFloat(), y.toFloat(), big = true)
    }

    // ───────────────────────── 빙글빙글 ─────────────────────────

    private fun toggleSpin() {
        spinOn = !spinOn
        if (spinOn && autoOn) { autoOn = false; autoDir = null; fx?.auto = null }
        joyMiss = 0
        if (!spinOn) { if (battle || spinActive) forceRelease("빙글 끔") else wantRelease = true }
        ensureLoop()
        updateUi()
    }

    /**
     * 조이스틱 감지 결과 처리 (0.7초마다).
     *  - 노란 플레이/다시 플레이 버튼이 보이면 = 게임 끝(로비·결과 화면) → 손 떼고 다음 판까지 대기
     *  - 조이스틱이 두 번 연속 보이면 = 게임 중 → 그 자리·크기로 회전 시작
     *  - 조이스틱이 안 보이면 '못 찾음'으로 표시하고 돌지 않음 (예전 위치로 돌지 않음)
     * 돌고 있는 동안은 손잡이가 손가락을 따라 움직이므로 위치는 바꾸지 않음
     */
    private fun onJoy(j: Triple<Int, Int, Int>?, btn: Pair<Int, Int>?) {
        if (!driving) return
        val wasBattle = battle
        if (btn != null) {
            // 노란 플레이·다시 플레이 버튼 = 대기 화면(로비·결과) → 손 떼고 대기
            if (battle) Core.reset()
            battle = false
            joySeen = 0; joyMiss = 0
            joyStatus = "대기 화면 · 다음 판 기다리는 중"
            if (spinActive || wasBattle) forceRelease("대기 화면")
            fx?.let { it.joyR = 0f; it.auto = null; it.invalidate() }
            return
        }
        if (j == null) {
            joySeen = 0
            joyMiss++
            // 한 번 게임 중으로 판단하면 게임 끝(플레이 버튼)이 보일 때까지 조이스틱 자리를 기억하고 계속 씀
            if (battle) {
                if (joyMiss < 20) { joyStatus = "게임 중"; return }   // 누르기는 두뇌 결과(방향 있을 때)에서만
                if (joyMiss < 20) return
            }
            val limit = if (battle) 20 else 2
            if (joyMiss >= limit) {
                if (battle) Core.reset()
                battle = false
                joyStatus = "조이스틱 못 찾음 · 대기"
                if (spinActive || wasBattle) forceRelease("조이스틱 못 찾음")
                fx?.let { it.joyR = 0f; it.auto = null; it.invalidate() }
            }
            return
        }
        joyMiss = 0
        joySeen++
        if (spinActive && SystemClock.uptimeMillis() - segT0 > segDur + 500) {
            Log.i("BR", "spin stalled -> restart")
            resumeAngle = currentAngle()
            forceRelease("멈춘 터치 정리")
            main.postDelayed({ safe("재시작") { if (driving && battle && !spinActive) startSpin(quiet = true) } }, 120)
            return
        }
        if (!spinActive) {
            if (!battle && joySeen < 2) { joyStatus = "조이스틱 확인 중"; return }
            // 두뇌가 '게임 중'이라고 하기 전에는 시작하지 않음 (시작 전 화면·카운트다운·패배 화면 제외)
            if (Core.loaded && !playing) { joyStatus = "게임 시작 기다리는 중"; return }
            battle = true
            joyStatus = "게임 중"
            // 기억한 자리가 있으면 그 자리를 그대로 씀 (누를 때 손잡이가 움직여 위치가 흔들리지 않게)
            if (!joySaved) { jx = j.first; jy = j.second; jr = j.third; saveJoy() }
            fx?.let { it.joyX = jx.toFloat(); it.joyY = jy.toFloat(); it.joyR = jr.toFloat(); it.invalidate() }
            resumeAngle = 0.0
            startSpin()
        }
    }

    private fun loadJoy() {
        joySaved = prefs.getBoolean("joy_saved", false)
        if (joySaved) {
            jx = prefs.getInt("joy_x", -1); jy = prefs.getInt("joy_y", -1); jr = prefs.getInt("joy_r", 0)
            if (jx < 0 || jr <= 0) joySaved = false
        }
    }

    private fun saveJoy() {
        joySaved = true
        prefs.edit().putBoolean("joy_saved", true)
            .putInt("joy_x", jx).putInt("joy_y", jy).putInt("joy_r", jr).apply()
        toast("조이스틱 위치를 기억했어요")
        Log.i("BR", "joystick saved $jx,$jy r=$jr")
    }

    /** 기억한 조이스틱 자리 지우기 → 다음 판에서 다시 찾음 */
    fun resetJoy() {
        joySaved = false
        prefs.edit().remove("joy_saved").apply()
        joySeen = 0
        fx?.let { it.joyR = 0f; it.invalidate() }
        updateUi()
    }

    // ───────── 맵마다 다른 색 배우기 ─────────

    private var learnView: View? = null

    /**
     * 쇼다운 맵 칸 지도: 앱에 들어 있는 것(또는 전에 받아 둔 것)을 바로 쓰고,
     * GitHub에서 새 것을 받아 바뀌었으면 교체 (새 맵이 나와도 앱 업데이트 없이 반영)
     */
    private fun loadMaps() {
        Thread {
            // 1) 앱에 든 지도(압축) 또는 전에 받아 둔 새 지도
            val cache = java.io.File(filesDir, "grids_v2.txt")
            var text = ""
            try {
                text = if (cache.exists() && cache.length() > 1000) cache.readText()
                       else java.util.zip.GZIPInputStream(assets.open("grids_v2.dat")).bufferedReader().readText()
                Core.mapCount = Core.maps(text)
                Log.i("BR", "maps loaded ${Core.mapCount}")
            } catch (e: Throwable) { Log.i("BR", "maps asset: ${e.message}") }
            // 2) GitHub에 새 지도가 있으면 교체 (실패해도 1은 그대로)
            try {
                val conn = java.net.URL(MAPS_URL).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 8000; conn.readTimeout = 20000; conn.instanceFollowRedirects = true
                if (conn.responseCode == 200) {
                    val fresh = conn.inputStream.bufferedReader().readText()
                    if (fresh != text && fresh.length > 50_000) {
                        val n = Core.maps(fresh)
                        if (n > 0) { cache.writeText(fresh); Core.mapCount = n; Log.i("BR", "maps updated $n") }
                        else if (text.isNotEmpty()) Core.mapCount = Core.maps(text)
                    }
                }
            } catch (e: Throwable) { Log.i("BR", "maps download: ${e.message}") }
            main.post { updateUi() }
        }.start()
    }

    private fun loadPalette() {
        fun parse(k: String) = prefs.getString(k, "")!!.split(",").mapNotNull { it.toIntOrNull() }.toIntArray()
        Detector.learnedBush = parse("pal_bush")
        Detector.learnedWall = parse("pal_wall")
        Core.palette(Detector.learnedBush, Detector.learnedWall)
    }

    private fun clearPalette() {
        prefs.edit().remove("pal_bush").remove("pal_wall").apply()
        loadPalette()
        toast("배운 색을 지웠어요 (기본 색만 사용)")
    }

    /** 원을 부쉬(또는 벽) 위에 끌어다 놓으면 그 자리 색을 배움 */
    private fun startLearn(bush: Boolean) {
        learnView?.let { runCatching { wm.removeView(it) } }
        val size = dp(70)
        val strokeW = 3f * resources.displayMetrics.density
        val v = object : View(this) {
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE; strokeWidth = strokeW
                color = if (bush) Color.rgb(120, 255, 140) else Color.rgb(255, 120, 200)
            }
            override fun onDraw(c: android.graphics.Canvas) {
                val r = width / 2f
                c.drawCircle(r, r, r - strokeW, p)
                c.drawLine(r, r * 0.4f, r, r * 1.6f, p); c.drawLine(r * 0.4f, r, r * 1.6f, r, p)
            }
        }
        val (w, h) = screenSize()
        val lp = overlayParams(size, size).apply { x = w / 2 - size / 2; y = h / 3 - size / 2 }
        makeDraggable(v, v, lp, onDrop = { _, _ ->
            val loc = IntArray(2); v.getLocationOnScreen(loc)
            val cx = loc[0] + v.width / 2; val cy = loc[1] + v.height / 2
            v.visibility = View.INVISIBLE
            main.postDelayed({
                capture { bmp ->
                    val cols = bmp?.let { Detector.sampleColors(it, cx, cy, dp(8)) }
                    bmp?.recycle()
                    main.post {
                        runCatching { wm.removeView(v) }; learnView = null
                        if (cols == null) { toast("화면 캡처 실패 — 다시 해 주세요"); return@post }
                        val k = if (bush) "pal_bush" else "pal_wall"
                        val old = prefs.getString(k, "")!!.split(",").mapNotNull { it.toIntOrNull() }
                        val merged = (old + cols.toList()).distinct().takeLast(36)
                        prefs.edit().putString(k, merged.joinToString(",")).apply()
                        loadPalette()
                        toast((if (bush) "부쉬" else "벽") + " 색을 배웠어요 (지금까지 ${merged.size}개)")
                    }
                }
            }, 250)
        })
        wm.addView(v, lp)
        learnView = v
        toast((if (bush) "초록 원을 부쉬" else "분홍 원을 벽") + " 위에 끌어다 놓으세요")
    }

    private fun radiusPx(): Float {
        val set = prefs.getInt(KEY_RADIUS, RADIUS_DEFAULT)
        // 자동: 파란 손잡이 반지름의 1.4배 → 바깥 링 안쪽에서 돎
        if (autoOn) return maxOf(jr * 2.0f, dp(40).toFloat())   // 자동 이동: 손잡이 반지름의 2배 = 바깥 링 근처까지 기울임
        return if (set <= 0) maxOf(jr * 1.4f, dp(30).toFloat()) else dp(set).toFloat()
    }

    private fun omega() =   // 초당 라디안
        2 * Math.PI * prefs.getInt(KEY_SPEED, SPEED_DEFAULT).coerceIn(SPEED_MIN, SPEED_MAX) / 10.0

    private fun pointAt(a: Double): Pair<Float, Float> {
        val r = radiusPx()
        val (w, h) = screenSize()
        val x = (jx + r * cos(a)).coerceIn(1.0, w - 2.0)
        val y = (jy + r * sin(a)).coerceIn(1.0, h - 2.0)
        return x.toFloat() to y.toFloat()
    }

    /** 표시층에 그릴 '지금 손가락 위치' */
    private fun fingerPos(): Pair<Float, Float>? {
        if (!spinActive) return null
        val t = ((SystemClock.uptimeMillis() - segT0).toDouble() / segDur.coerceAtLeast(1)).coerceIn(0.0, 1.0)
        return when (spinPhase) {
            0 -> jx.toFloat() to jy.toFloat()
            3 -> lastX to lastY
            1 -> {
                val (ex, ey) = pointAt(segA1)
                (jx + (ex - jx) * t).toFloat() to (jy + (ey - jy) * t).toFloat()
            }
            else -> pointAt(segA0 + (segA1 - segA0) * t)
        }
    }

    /** 1) 조이스틱 중심을 정확히 누르고 잠깐 유지  2) 바깥으로 끌어낸 뒤  3) 손을 떼지 않고 계속 원 */
    private fun startSpin(quiet: Boolean = false) {
        if (jx < 0) return
        if (userTouching) return            // 사용자 손가락이 닿아 있으면 끼어들지 않음
        // 손가락을 뗀 걸 알 수 없는 휴대폰: 마지막 터치 후 1.2초 동안은 끼어들지 않음
        val sinceUser = SystemClock.uptimeMillis() - lastUserDown
        if (!observeTouches && sinceUser < 1200) {
            main.postDelayed({ safe("터치후시작") { if (driving && battle && !spinActive && !userTouching) startSpin(quiet = true) } }, 1250 - sinceUser)
            return
        }
        val gen = ++spinGen
        spinActive = true
        wantRelease = false
        val path = Path().apply { moveTo(jx.toFloat(), jy.toFloat()); lineTo(jx + 0.5f, jy.toFloat()) }
        // 다시 누를 때(공격 뒤 등)는 짧게, 처음엔 게임이 조이스틱을 잡도록 길게
        // 게임이 손가락을 '조이스틱 잡기'로 받아들이려면 0.15초는 눌러야 함 (짧으면 첫 시도가 무시되고 눌렀다 뗐다만 반복)
        val hold = 150L
        lastOwnDown = SystemClock.uptimeMillis()
        strokeStart = lastOwnDown
        lastX = jx + 0.5f; lastY = jy.toFloat()
        setSeg(0, resumeAngle, resumeAngle, hold)
        if (!quiet) fx?.ripple(jx.toFloat(), jy.toFloat(), big = false)
        sendSpin(gen, GestureDescription.StrokeDescription(path, 0, hold, true))
        updateUi()
    }

    private fun setSeg(phase: Int, a0: Double, a1: Double, dur: Long) {
        spinPhase = phase; segA0 = a0; segA1 = a1; segDur = dur
        segT0 = SystemClock.uptimeMillis()
        fx?.postInvalidateOnAnimation()
    }

    private fun sendSpin(gen: Int, s: GestureDescription.StrokeDescription) {
        spinStroke = s
        val ok = dispatchGesture(
            GestureDescription.Builder().addStroke(s).build(),
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) = safe("회전") {
                    gestOk++
                    if (gen != spinGen) return@safe
                    if (s.willContinue()) nextSpin(gen)
                    else if (restartAfterEnd && driving && inGame && !wantRelease) {
                        restartAfterEnd = false
                        val a = segA1
                        endSpin(quiet = true)
                        resumeAngle = a
                        startSpin(quiet = true)
                    } else endSpin()
                }
                override fun onCancelled(g: GestureDescription?) = safe("회전취소") {
                    gestCut++
                    if (gen != spinGen) return@safe
                    // 공격 등 실제 화면 터치가 들어오면 안드로이드가 앱의 터치를 끊음.
                    // 끊긴 각도부터 0.12초마다 다시 시도 → 손가락을 떼는 즉시 이어서 돎
                    lastCancel = SystemClock.uptimeMillis()
                    val angle = currentAngle()
                    endSpin(quiet = true)
                    // 지켜보기 가능: 손가락을 뗄 때 onMotionEvent에서 바로 재개
                    // 불가능: 사용자가 누른 지 1초 지난 뒤 재시도 (바로 다시 누르면 사용자 터치가 끊김)
                    if (!observeTouches && driving && inGame && !wantRelease && joyMiss == 0) {
                        val wait = (1000 - (SystemClock.uptimeMillis() - lastUserDown)).coerceIn(120, 1000)
                        main.postDelayed({
                            safe("회전재개") {
                                if (driving && inGame && !spinActive && !wantRelease && joyMiss == 0 && jx >= 0) {
                                    resumeAngle = angle
                                    startSpin(quiet = true)
                                }
                            }
                        }, wait)
                    }
                }
            }, main
        )
        if (!ok) { gestCut++; Log.i("BR", "gesture rejected"); endSpin() }
    }

    /**
     * 확실히 손 떼기: 진행 중인 앱 터치를 버리고 조이스틱 가운데를 아주 짧게 눌렀다 뗌.
     * 새 터치를 넣으면 안드로이드가 예전 터치를 끝내므로, 신호 없이 끊겨 게임에 '계속 누른 상태'로
     * 남은 손가락까지 확실히 떨어짐 → 한쪽으로 무한 이동 방지.
     */
    private fun forceRelease(reason: String) {
        if (jx < 0) return
        Log.i("BR", "force release: $reason")
        spinGen++
        spinActive = false
        spinStroke = null
        wantRelease = false
        val p = Path().apply { moveTo(jx.toFloat(), jy.toFloat()); lineTo(jx + 0.5f, jy.toFloat()) }
        lastOwnDown = SystemClock.uptimeMillis()
        runCatching {
            dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 40)).build(), null, null)
        }
        updateUi()
    }

    /** 지금 손가락이 가 있는 각도 */
    private fun currentAngle(): Double {
        if (spinPhase != 2) return segA1
        val t = ((SystemClock.uptimeMillis() - segT0).toDouble() / segDur.coerceAtLeast(1)).coerceIn(0.0, 1.0)
        return segA0 + (segA1 - segA0) * t
    }

    private fun endSpin(quiet: Boolean = false) {
        spinActive = false
        spinStroke = null
        if (!quiet && lastX > 0) fx?.ripple(lastX, lastY, big = false)
        updateUi()
    }

    private fun nextSpin(gen: Int) {
        val prev = spinStroke ?: return endSpin()
        val path = Path().apply { moveTo(lastX, lastY) }

        if (wantRelease || !driving || !inGame) {
            path.lineTo(lastX + 0.5f, lastY)
            sendSpin(gen, prev.continueStroke(path, 0, 30, false))
            return
        }

        if (spinPhase == 0) {
            val (ex, ey) = if (autoOn) (autoDir?.let { pointAt(it) } ?: (jx + 0.5f to jy.toFloat())) else pointAt(resumeAngle)
            path.lineTo(ex, ey)
            lastX = ex; lastY = ey
            val drag = if (recovering()) 50L else 100L
            setSeg(1, resumeAngle, resumeAngle, drag)
            sendSpin(gen, prev.continueStroke(path, 0, drag, true))
            return
        }

        // 사용자가 최근 화면을 눌렀으면, 손을 뗄 때 안드로이드가 앱 터치를 몰래 끝내버릴 수 있음
        // → 0.5초마다 한 번씩 손을 뗐다가 바로 다시 눌러서 '죽은 터치'로 계속 도는 일을 막음
        if (spinPhase == 2 && recovering() && SystemClock.uptimeMillis() - strokeStart > 500) {
            path.lineTo(lastX + 0.5f, lastY)
            restartAfterEnd = true
            sendSpin(gen, prev.continueStroke(path, 0, 20, false))
            return
        }

        // 자동 이동: 두뇌가 정한 방향으로 손가락을 옮김 (멈춤이면 조이스틱 가운데)
        if (autoOn) {
            // 화면 분석이 0.8초 넘게 안 들어오면 옛 방향으로 계속 가지 않고 멈춤
            val d = if (SystemClock.uptimeMillis() - lastAutoFrame > 800) null else autoDir
            val sx = lastX; val sy = lastY
            val curR = hypot((sx - jx).toDouble(), (sy - jy).toDouble())
            if (d == null && SystemClock.uptimeMillis() - lastDirAt < 1500) {
                // 잠깐 방향이 없을 때(목표 바꾸는 순간 등)는 손을 떼지 않고 지금 자리를 유지 → 다시 잡느라 덜컥거리지 않음
                path.lineTo(sx + 0.5f, sy); path.lineTo(sx, sy)
                setSeg(3, 0.0, 0.0, AUTO_SEG_MS)
                sendSpin(gen, prev.continueStroke(path, 0, AUTO_SEG_MS, true))
                return
            } else if (d == null) {
                // 멈춤이 계속되면 가운데로 돌아와서 손을 뗌
                val tx = jx + 0.5f; val ty = jy.toFloat()
                for (i in 1..4) path.lineTo(sx + (tx - sx) * i / 4, sy + (ty - sy) * i / 4)
                lastX = tx; lastY = ty
                sendSpin(gen, prev.continueStroke(path, 0, 60, false))
                return
            } else if (curR < radiusPx() * 0.5) {
                // 가운데 근처에서 출발: 곧장 바깥으로
                val (tx, ty) = pointAt(d)
                for (i in 1..6) path.lineTo(sx + (tx - sx) * i / 6, sy + (ty - sy) * i / 6)
                lastX = tx; lastY = ty
            } else {
                // 방향 바꾸기: 가운데를 지나지 않고 원을 따라 돌아서 (지나가면 순간 멈춤)
                val a0 = Math.atan2((sy - jy).toDouble(), (sx - jx).toDouble())
                var da = d - a0
                while (da > Math.PI) da -= 2 * Math.PI
                while (da < -Math.PI) da += 2 * Math.PI
                for (i in 1..8) {
                    val (px, py) = pointAt(a0 + da * i / 8)
                    path.lineTo(px, py); lastX = px; lastY = py
                }
            }
            setSeg(3, 0.0, 0.0, AUTO_SEG_MS)
            sendSpin(gen, prev.continueStroke(path, 0, AUTO_SEG_MS, true))
            return
        }

        // 일정한 각속도 유지: 조각 사이 끊긴 시간만큼 이번 조각에서 따라잡음
        val w = omega()
        val lateMs = if (spinPhase == 2) (SystemClock.uptimeMillis() - segT0 - segDur).coerceIn(0, 100) else 0
        val a0 = segA1
        val a1 = a0 + w * (SPIN_SEG_MS + lateMs) / 1000.0
        val n = maxOf(4, ceil((a1 - a0) / (Math.PI / 18)).toInt()).coerceAtMost(400)
        for (i in 1..n) {
            val (px, py) = pointAt(a0 + (a1 - a0) * i / n)
            path.lineTo(px, py)
            lastX = px; lastY = py
        }
        setSeg(2, a0, a1, SPIN_SEG_MS)
        sendSpin(gen, prev.continueStroke(path, 0, SPIN_SEG_MS, true))
    }
}
