package com.handmouse

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.handmouse.Ui.dp
import com.handmouse.Ui.dpi
import com.handmouse.Ui.enter
import com.handmouse.Ui.pressable

/**
 * 설정 화면. 준비(카메라 권한 + 접근성 켜기)가 다 되어 있으면 열리자마자 손 인식을 바로 시작한다.
 * → 화면 터치가 안 될 때 PC에서 `adb shell am start -n com.handmouse/.MainActivity` 한 줄로 켤 수 있게.
 */
class MainActivity : Activity() {

    private lateinit var orb: PowerOrb
    private lateinit var statusTitle: TextView
    private lateinit var statusSub: TextView
    private lateinit var pill: TextView
    private val steps = mutableListOf<StepRow>()
    private lateinit var segHand: TextView
    private lateinit var segEye: TextView
    private lateinit var segThumb: View
    private lateinit var handGuide: View
    private lateinit var eyeGuide: View
    private var shownMode: String? = null
    private val ticker = object : Runnable {
        override fun run() { refresh(); orb.postDelayed(this, 700) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupWindow()

        val root = FrameLayout(this)
        root.addView(BlobBackground(this), FrameLayout.LayoutParams(-1, -1))

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(20f), dpi(20f), dpi(20f), dpi(32f))
        }
        scroll.addView(col)
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        root.setOnApplyWindowInsetsListener { _, insets ->
            @Suppress("DEPRECATION")
            val top = insets.systemWindowInsetTop
            @Suppress("DEPRECATION")
            val bottom = insets.systemWindowInsetBottom
            scroll.setPadding(0, top, 0, bottom)
            insets
        }
        setContentView(root)

        var order = 0
        col.addView(header().also { it.enter(order++) })
        col.addView(heroCard().also { it.enter(order++) }, lp(top = 22f))
        col.addView(sectionTitle("준비").also { it.enter(order++) }, lp(top = 26f))
        col.addView(stepsCard().also { it.enter(order++) }, lp(top = 10f))
        col.addView(sectionTitle("사용법").also { it.enter(order++) }, lp(top = 26f))
        col.addView(guideCard().also { it.enter(order++) }, lp(top = 10f))
    }

    override fun onResume() {
        super.onResume()
        if (ready() && !HandTrackService.running) tryStart()
        refresh()
        orb.post(ticker)
    }

    override fun onPause() {
        orb.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (ready()) tryStart()
        refresh()
    }

    // ───────── 화면 구성 ─────────

    private fun setupWindow() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
    }

    private fun lp(top: Float = 0f, w: Int = -1, h: Int = -2) =
        LinearLayout.LayoutParams(w, h).apply { topMargin = dpi(top) }

    private fun text(size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        textSize = size
        setTextColor(color)
        typeface = if (bold) Typeface.create("sans-serif", Typeface.BOLD)
        else Typeface.create("sans-serif", Typeface.NORMAL)
        includeFontPadding = false
    }

    private fun header() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpi(4f), dpi(12f), dpi(4f), 0)
        addView(text(12f, Ui.SUB, true).apply { text = "HAND  MOUSE"; letterSpacing = 0.25f })
        addView(text(34f, Ui.TEXT, true).apply { text = "손마우스" }, lp(top = 8f))
        addView(text(15f, Ui.SUB).apply { text = "카메라로 손을 읽어 화면을 조작해요" }, lp(top = 8f))
    }

    private fun sectionTitle(s: String) = text(13f, Ui.SUB, true).apply {
        text = s
        letterSpacing = 0.08f
        setPadding(dpi(6f), 0, 0, 0)
    }

    private fun heroCard() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = Ui.glass(context, 32f)
        setPadding(dpi(20f), dpi(26f), dpi(20f), dpi(24f))

        pill = text(12f, Ui.TEXT, true).apply {
            setPadding(dpi(12f), dpi(6f), dpi(12f), dpi(6f))
        }
        addView(pill, lp(w = -2))
        addView(modeSwitch(), lp(top = 16f, w = dpi(220f), h = dpi(44f)))

        orb = PowerOrb(context).apply {
            isClickable = true
            pressable()
            setOnClickListener { toggle() }
            contentDescription = "손 인식 켜기/끄기"
        }
        addView(orb, lp(top = 8f, w = dpi(210f), h = dpi(210f)))

        statusTitle = text(22f, Ui.TEXT, true).apply { gravity = Gravity.CENTER }
        addView(statusTitle, lp(top = 4f))
        statusSub = text(14f, Ui.SUB).apply {
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.25f)
        }
        addView(statusSub, lp(top = 8f))
    }

    private fun stepsCard() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.glass(context, 26f)
        setPadding(dpi(6f), dpi(6f), dpi(6f), dpi(6f))
        val s1 = StepRow(1, "카메라 권한", "손을 보려면 전면 카메라가 필요해요") { askPermissions() }
        val s2 = StepRow(2, "제한된 설정 허용", "앱 정보 → ⋮ 메뉴 → 제한된 설정 허용") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        val s3 = StepRow(3, "접근성에서 켜기", "설치된 앱 → 손마우스 → 사용") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        val s4 = StepRow(4, "손 학습 (선택)", "점을 검지로 따라가고 까딱 5번 — 내 손에 맞춤") {
            startActivity(Intent(this@MainActivity, CalibrationActivity::class.java).putExtra("mode", "hand"))
        }
        val s5 = StepRow(5, "눈 학습 (눈 모드)", "움직이는 점을 눈으로 22초 따라가기") {
            startActivity(Intent(this@MainActivity, CalibrationActivity::class.java))
        }
        steps += listOf(s1, s2, s3, s4, s5)
        steps.forEachIndexed { i, s ->
            addView(s.view)
            if (i < steps.size - 1) addView(View(context).apply {
                setBackgroundColor(Color.argb(0x18, 255, 255, 255))
            }, LinearLayout.LayoutParams(-1, dpi(1f)).apply { marginStart = dpi(66f); marginEnd = dpi(16f) })
        }
    }

    private fun guideRow(key: String, desc: String) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(text(13f, Ui.TEXT, true).apply {
            text = key
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(10f)
                setColor(Color.argb(0x1F, 255, 255, 255))
            }
            setPadding(dpi(10f), dpi(7f), dpi(10f), dpi(7f))
        }, LinearLayout.LayoutParams(dpi(96f), -2))
        addView(text(14f, Ui.SUB).apply { text = desc }, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dpi(12f)
        })
    }

    private fun tip(s: String) = text(12f, Ui.SUB).apply {
        text = s
        setLineSpacing(0f, 1.3f)
        alpha = 0.8f
    }

    private fun guideCard() = FrameLayout(this).apply {
        background = Ui.glass(context, 26f)
        setPadding(dpi(20f), dpi(18f), dpi(20f), dpi(20f))

        handGuide = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val demoBox = FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(20f)
                    setColor(Color.argb(0x30, 0, 0, 0))
                }
                addView(FlickDemo(context), FrameLayout.LayoutParams(-1, -1))
            }
            addView(demoBox, lp(h = dpi(150f)))
            addView(guideRow("가리키기", "검지 끝을 따라 조준 링이 움직여요"), lp(top = 16f))
            addView(guideRow("까딱", "검지를 구부렸다 펴면 그 자리를 클릭"), lp(top = 10f))
            addView(guideRow("구부린 채 이동", "움직였다 펴면 스크롤(스와이프)"), lp(top = 10f))
            addView(tip("손은 카메라에서 30~50cm, 손바닥 쪽이 보이게 들면 가장 잘 잡혀요."), lp(top = 16f))
        }
        eyeGuide = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val demoBox = FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(20f)
                    setColor(Color.argb(0x30, 0, 0, 0))
                }
                addView(WinkDemo(context), FrameLayout.LayoutParams(-1, -1))
            }
            addView(demoBox, lp(h = dpi(150f)))
            addView(guideRow("한쪽 눈 감기", "뜬 눈이 보는 곳에 포인터가 나와요"), lp(top = 16f))
            addView(guideRow("뜬 눈 깜빡", "그 눈마저 감았다 뜨면 클릭"), lp(top = 10f))
            addView(guideRow("두 눈 뜨기", "포인터가 사라져요 (평소 깜빡임은 무시)"), lp(top = 10f))
            addView(tip("학습할 때와 비슷한 거리·자세에서 가장 정확해요. 버튼처럼 큰 목표를 노리기 좋아요."), lp(top = 16f))
        }
        addView(handGuide, FrameLayout.LayoutParams(-1, -2))
        addView(eyeGuide, FrameLayout.LayoutParams(-1, -2))
    }

    /** 손 / 눈 모드 고르는 알약 모양 스위치 (선택 표시가 미끄러지듯 이동) */
    private fun modeSwitch() = FrameLayout(this).apply {
        background = GradientDrawable().apply {
            cornerRadius = dp(100f)
            setColor(Color.argb(0x26, 0, 0, 0))
            setStroke(dpi(1f), Color.argb(0x22, 255, 255, 255))
        }
        setPadding(dpi(4f), dpi(4f), dpi(4f), dpi(4f))
        segThumb = View(context).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Ui.BLUE, Ui.VIOLET)).apply {
                cornerRadius = dp(100f)
            }
            elevation = dp(4f)
        }
        addView(segThumb, FrameLayout.LayoutParams(dpi(106f), -1))
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        segHand = text(14f, Ui.TEXT, true).apply { text = "✋  손"; gravity = Gravity.CENTER }
        segEye = text(14f, Ui.TEXT, true).apply { text = "👁  눈"; gravity = Gravity.CENTER }
        segHand.setOnClickListener { chooseMode(HandTrackService.MODE_HAND) }
        segEye.setOnClickListener { chooseMode(HandTrackService.MODE_EYE) }
        segHand.elevation = dp(5f); segEye.elevation = dp(5f)
        row.addView(segHand, LinearLayout.LayoutParams(0, -1, 1f))
        row.addView(segEye, LinearLayout.LayoutParams(0, -1, 1f))
        addView(row, FrameLayout.LayoutParams(-1, -1))
    }

    private fun chooseMode(m: String) {
        if (m == HandTrackService.mode(this) && (m != HandTrackService.MODE_EYE || GazeModel.exists(this))) return
        if (m == HandTrackService.MODE_EYE && !GazeModel.exists(this)) {
            // 눈은 학습부터 (학습이 끝나면 자동으로 눈 모드로 시작됨)
            startActivity(Intent(this, CalibrationActivity::class.java))
            return
        }
        HandTrackService.setMode(this, m)
        if (HandTrackService.running) {
            HandTrackService.stop(this)
            orb.postDelayed({ tryStart() }, 700)
        }
        refresh()
    }

    private fun showMode(m: String) {
        if (shownMode == m) return
        val first = shownMode == null
        shownMode = m
        val eye = m == HandTrackService.MODE_EYE
        segThumb.post {
            val target = if (eye) (segThumb.parent as View).width - segThumb.width - dp(8f) else 0f
            if (first) segThumb.translationX = target
            else segThumb.animate().translationX(target).setDuration(450).setInterpolator(Ui.SPRING).start()
        }
        segHand.alpha = if (eye) 0.55f else 1f
        segEye.alpha = if (eye) 1f else 0.55f
        val (show, hide) = if (eye) eyeGuide to handGuide else handGuide to eyeGuide
        if (first) {
            show.visibility = View.VISIBLE; hide.visibility = View.INVISIBLE; show.alpha = 1f
        } else {
            hide.animate().alpha(0f).setDuration(160).withEndAction { hide.visibility = View.INVISIBLE }.start()
            show.alpha = 0f; show.visibility = View.VISIBLE
            show.translationY = dp(10f)
            show.animate().alpha(1f).translationY(0f).setStartDelay(120).setDuration(420).setInterpolator(Ui.EASE).start()
        }
    }

    /** 준비 단계 한 줄: 번호/체크 동그라미 + 제목 + 설명 + 화살표 */
    private inner class StepRow(val num: Int, title: String, sub: String, onClick: () -> Unit) {
        val badge = text(14f, Ui.TEXT, true).apply { gravity = Gravity.CENTER }
        val subView = text(13f, Ui.SUB).apply {
            text = sub
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        var done: Boolean? = null
        val view = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(14f), dpi(14f), dpi(14f), dpi(14f))
            isClickable = true
            background = GradientDrawable().apply { cornerRadius = dp(20f); setColor(Color.TRANSPARENT) }
            foreground = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.argb(0x22, 255, 255, 255)), null,
                GradientDrawable().apply { cornerRadius = dp(20f); setColor(Color.WHITE) })
            pressable()
            setOnClickListener { onClick() }

            addView(badge, LinearLayout.LayoutParams(dpi(38f), dpi(38f)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(16f, Ui.TEXT, true).apply { text = title })
                addView(subView, lp(top = 5f))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dpi(14f) })
            addView(text(20f, Ui.SUB).apply { text = "›" })
        }

        fun set(state: Boolean?) {
            if (done == state && badge.background != null) return
            val first = done == null && badge.background == null
            done = state
            badge.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                when (state) {
                    true -> setColor(Ui.GREEN)
                    false -> { setColor(Color.argb(0x14, 255, 255, 255)); setStroke(dpi(1.5f), Color.argb(0x55, 255, 255, 255)) }
                    null -> { setColor(Color.argb(0x14, 255, 255, 255)) }
                }
            }
            badge.text = if (state == true) "✓" else num.toString()
            badge.setTextColor(if (state == true) Ui.BG else Ui.TEXT)
            if (!first) {
                badge.scaleX = 0.6f; badge.scaleY = 0.6f
                badge.animate().scaleX(1f).scaleY(1f).setDuration(450).setInterpolator(Ui.SPRING).start()
            }
        }
    }

    // ───────── 동작 ─────────

    private fun hasCamera() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    private fun a11y() = CursorService.isEnabled(this)
    private fun ready() = hasCamera() && a11y()

    private fun askPermissions() {
        val list = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) list += Manifest.permission.POST_NOTIFICATIONS
        requestPermissions(list.toTypedArray(), 1)
    }

    private fun tryStart() {
        if (!hasCamera()) { askPermissions(); return }
        HandTrackService.start(this)
    }

    private fun toggle() {
        if (HandTrackService.running) HandTrackService.stop(this) else tryStart()
        orb.postDelayed({ refresh() }, 300)
    }

    private var lastShown: String? = null

    private fun refresh() {
        val running = HandTrackService.running
        val cam = hasCamera()
        val acc = a11y()
        orb.on = running

        steps.getOrNull(0)?.set(cam)
        steps.getOrNull(1)?.set(if (acc) true else null) // 확인할 방법이 없어 접근성 켜지면 완료로 표시
        steps.getOrNull(2)?.set(acc)
        val handTrained = HandModel.exists(this)
        steps.getOrNull(3)?.let {
            it.set(if (handTrained) true else null)
            it.subView.text = if (handTrained) "다시 학습하려면 누르세요" else "점을 검지로 따라가고 까딱 5번 — 내 손에 맞춤"
        }
        val trained = GazeModel.exists(this)
        steps.getOrNull(4)?.let {
            it.set(trained)
            it.subView.text = if (trained) "다시 학습하려면 누르세요 (자세·거리 바뀌면 추천)" else "움직이는 점을 눈으로 22초 따라가기"
        }
        val mode = if (HandTrackService.mode(this) == HandTrackService.MODE_EYE && trained) HandTrackService.MODE_EYE else HandTrackService.MODE_HAND
        showMode(mode)
        val eyeOn = HandTrackService.runningMode == HandTrackService.MODE_EYE

        val (title, sub, pillText, pillColor) = when {
            running && acc && eyeOn -> Quad("눈 모드 켜짐", "한쪽 눈을 감고 보면 포인터가 나와요.\n뜬 눈을 깜빡하면 클릭돼요.", "● 작동 중", Ui.GREEN)
            running && acc -> Quad("손 모드 켜짐", "검지로 가리키고, 까딱하면 클릭돼요.\n구슬을 누르면 꺼져요.", "● 작동 중", Ui.GREEN)
            running -> Quad("카메라만 켜져 있어요", "접근성에서 손마우스를 켜야\n화면을 누를 수 있어요.", "● 설정 필요", 0xFFFFB648.toInt())
            !cam || !acc -> Quad("준비가 필요해요", "아래 준비 단계를 마치면\n바로 시작돼요.", "○ 준비 중", Ui.SUB)
            else -> Quad("꺼져 있어요", "구슬을 누르면 손 인식을 시작해요.", "○ 대기", Ui.SUB)
        }
        val key = title + pillText
        if (key != lastShown) {
            val changing = lastShown != null
            lastShown = key
            val apply = {
                statusTitle.text = title
                statusSub.text = sub
                pill.text = pillText
                pill.setTextColor(pillColor)
                pill.background = GradientDrawable().apply {
                    cornerRadius = dp(100f)
                    setColor(Color.argb(0x24, Color.red(pillColor), Color.green(pillColor), Color.blue(pillColor)))
                    setStroke(dpi(1f), Color.argb(0x55, Color.red(pillColor), Color.green(pillColor), Color.blue(pillColor)))
                }
            }
            if (changing) {
                listOf<View>(statusTitle, statusSub, pill).forEach {
                    it.animate().alpha(0f).translationY(dp(-6f)).setDuration(140).withEndAction {
                        apply()
                        it.translationY = dp(8f)
                        it.animate().alpha(1f).translationY(0f).setDuration(380).setInterpolator(Ui.EASE).start()
                    }.start()
                }
            } else apply()
        }
    }

    private data class Quad(val a: String, val b: String, val c: String, val d: Int)
}
