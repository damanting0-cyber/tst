package com.daman.brawlready

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/** 무채색 미니멀 설정 화면 */
class MainActivity : Activity() {

    private val BG = 0xFFF2F2F2.toInt()
    private val CARD = Color.WHITE
    private val INK = 0xFF111111.toInt()
    private val SUB = 0xFF6B6B6B.toInt()
    private val LINE = 0xFFE4E4E4.toInt()

    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var crashCard: LinearLayout
    private lateinit var crashText: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun round(color: Int, r: Int, stroke: Int = 0) = GradientDrawable().apply {
        cornerRadius = dp(r).toFloat(); setColor(color)
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    private fun tv(s: String, size: Float, color: Int = INK, bold: Boolean = false) =
        TextView(this).apply {
            text = s; textSize = size; setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(0f, 1.25f)
        }

    private fun card(parent: LinearLayout, title: String? = null): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = round(CARD, 18)
        }
        if (title != null) c.addView(tv(title, 13f, SUB, true).apply { setPadding(0, 0, 0, dp(10)) })
        parent.addView(c, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        return c
    }

    private fun primary(parent: LinearLayout, s: String, onClick: () -> Unit) =
        tv(s, 15f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(14))
            background = round(INK, 12)
            setOnClickListener { onClick() }
        }.also { parent.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }) }

    private fun secondary(parent: LinearLayout, s: String, onClick: () -> Unit) =
        tv(s, 15f, INK, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(13), 0, dp(13))
            background = round(CARD, 12, 0xFFCFCFCF.toInt())
            setOnClickListener { onClick() }
        }.also { parent.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }) }

    private fun slider(
        parent: LinearLayout, title: String, min: Int, max: Int, value: Int,
        fmt: (Int) -> String, onChange: (Int) -> Unit
    ) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val name = tv(title, 15f, INK, true)
        val v = tv(fmt(value), 15f, SUB).apply { gravity = Gravity.END }
        row.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(v)
        parent.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        val bar = SeekBar(this).apply {
            this.max = max - min
            progress = value - min
            progressTintList = ColorStateList.valueOf(INK)
            thumbTintList = ColorStateList.valueOf(INK)
            progressBackgroundTintList = ColorStateList.valueOf(0xFFCCCCCC.toInt())
            setPadding(dp(4), dp(10), dp(4), dp(14))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    v.text = fmt(p + min); onChange(p + min)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        parent.addView(bar, LinearLayout.LayoutParams(-1, -2))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        val prefs = getSharedPreferences(ReadyService.PREFS, Context.MODE_PRIVATE)
        if (intent?.getBooleanExtra("test_auto", false) == true) {
            prefs.edit().putBoolean("test_auto", true).apply()
        }
        if (intent?.hasExtra("test_no_capture") == true) {
            prefs.edit().putBoolean("test_no_capture", intent.getBooleanExtra("test_no_capture", false)).apply()
        }
        if (intent?.getBooleanExtra("test_auto_move", false) == true) {
            prefs.edit().putBoolean("test_auto_move", true).apply()
        }
        if (intent?.getBooleanExtra("test_enemy", false) == true) {
            prefs.edit().putBoolean("test_enemy", true).apply()
        }
        if (intent?.getBooleanExtra("test_spin", false) == true) {
            prefs.edit().putBoolean("test_spin", true).apply()
        }


        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(28), dp(18), dp(28))
        }

        // 머리말
        col.addView(tv("브롤 준비", 30f, INK, true))
        col.addView(tv("플레이 자동 누르기 · 빙글빙글", 14f, SUB).apply {
            setPadding(0, dp(2), 0, dp(22))
        })

        // 상태
        val st = card(col, "상태")
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(this)
        statusText = tv("", 17f, INK, true).apply { setPadding(dp(10), 0, 0, 0) }
        row.addView(statusDot, LinearLayout.LayoutParams(dp(10), dp(10)))
        row.addView(statusText)
        st.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        primary(st, "접근성 설정 열기") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        secondary(st, "앱 정보 · 제한된 설정 허용") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        secondary(st, "브롤스타즈 실행") {
            val i = packageManager.getLaunchIntentForPackage(ReadyService.GAME_PKG)
            if (i != null) startActivity(i)
            else Toast.makeText(this, "브롤스타즈가 설치되어 있지 않습니다", Toast.LENGTH_SHORT).show()
        }

        // 회전 설정
        val sp = card(col, "빙글빙글")
        slider(sp, "반지름", ReadyService.RADIUS_MIN, ReadyService.RADIUS_MAX,
            prefs.getInt(ReadyService.KEY_RADIUS, ReadyService.RADIUS_DEFAULT), ReadyService::radiusLabel) {
            prefs.edit().putInt(ReadyService.KEY_RADIUS, it).apply()
        }
        slider(sp, "속도", ReadyService.SPEED_MIN, ReadyService.SPEED_MAX,
            prefs.getInt(ReadyService.KEY_SPEED, ReadyService.SPEED_DEFAULT).coerceIn(ReadyService.SPEED_MIN, ReadyService.SPEED_MAX), ReadyService::speedLabel) {
            prefs.edit().putInt(ReadyService.KEY_SPEED, it).apply()
        }
        secondary(sp, "조이스틱 위치 다시 찾기") {
            prefs.edit().remove("joy_saved").apply()
            ReadyService.instance?.resetJoy()
            Toast.makeText(this, "다음 판에서 조이스틱을 다시 찾아요", Toast.LENGTH_SHORT).show()
        }
        sp.addView(tv("게임 안 패널에서도 똑같이 조절할 수 있어요. 게임이 화면 방향을 1초에 몇십 번만 읽어서, 너무 빠르면 오히려 제대로 안 돌아요. 초당 3~5바퀴가 가장 잘 보여요.", 13f, SUB))

        // 사용법
        val how = card(col, "사용법")
        listOf(
            "접근성에서 '브롤 준비 자동탭'을 켜요. 회색으로 막혀 있으면 앱 정보 → 오른쪽 위 ⋮ → 제한된 설정 허용.",
            "브롤스타즈를 켜면 왼쪽 위에 BR 동그라미가 생겨요. 누르면 패널이 펼쳐지고, 끌어서 옮길 수 있어요.",
            "자동 플레이 켜기 — 노란 '플레이', '다시 플레이' 버튼을 스스로 찾아 눌러요.",
            "빙글 시작 — 파란 이동 조이스틱을 스스로 찾아 돌아요. 켜 두면 다음 판에도 조이스틱이 보일 때 알아서 다시 돌아요.",
            "패널은 플레이 버튼을 가리지 않는 곳에 두거나 접어 두세요."
        ).forEachIndexed { i, s ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            line.addView(tv("${i + 1}", 14f, SUB, true), LinearLayout.LayoutParams(dp(22), -2))
            line.addView(tv(s, 14f, INK), LinearLayout.LayoutParams(0, -2, 1f))
            how.addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }

        // 오류 기록 (있을 때만)
        crashCard = card(col, "오류 기록")
        crashText = tv("", 11f, SUB).apply { typeface = Typeface.MONOSPACE }
        crashCard.addView(crashText)
        secondary(crashCard, "기록 지우기") { CrashLog.clear(this); refresh() }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
            addView(col)
            // 화면 끝까지 그려지므로 상태바·내비바만큼 여백
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        setContentView(scroll)

        // 화면이 만들어진 뒤에 상태바를 밝은 테마로 (먼저 하면 튕김)
        runCatching {
            window.statusBarColor = BG
            window.navigationBarColor = BG
            window.insetsController?.setSystemBarsAppearance(
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
        }
    }

    private fun refresh() {
        val on = ReadyService.instance != null
        val obs = ReadyService.instance?.observeTouches == true
        statusText.text = when {
            !on -> "꺼져 있음"
            obs -> "켜져 있음 · 터치 지켜보기 지원"
            else -> "켜져 있음 · 터치 지켜보기 미지원"
        }
        statusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (on) INK else Color.WHITE)
            setStroke(dp(2), INK)
        }
        val log = CrashLog.read(this)
        crashCard.visibility = if (log == null) View.GONE else View.VISIBLE
        crashText.text = log ?: ""
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }
}
