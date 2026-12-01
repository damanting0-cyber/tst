package com.daman.brawlready

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var crashView: TextView

    private fun refreshCrash() {
        val log = CrashLog.read(this)
        crashView.text = if (log == null) "오류 기록 없음" else "오류 기록 (캡처해서 보내 주세요)\n\n$log"
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        val prefs = getSharedPreferences(ReadyService.PREFS, Context.MODE_PRIVATE)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(40), dp(24), dp(24))
        }
        fun text(s: String, size: Float = 15f, bold: Boolean = false) = TextView(this).apply {
            text = s; textSize = size; setTextColor(Color.BLACK)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(6), 0, dp(6))
        }.also { col.addView(it) }
        fun button(s: String, onClick: () -> Unit) = Button(this).apply {
            text = s; setOnClickListener { onClick() }
        }.also { col.addView(it) }

        text("브롤 준비", 26f, true)
        status = text("", 16f, true)

        text(
            "사용 순서\n" +
                "1. 아래 [접근성 설정 열기] → 설치된 앱 → '브롤 준비 자동탭' 켜기\n" +
                "   (회색으로 막혀 있으면 [앱 정보 열기] → 오른쪽 위 ⋮ → '제한된 설정 허용' 후 다시)\n" +
                "2. 브롤스타즈를 켜면 작은 패널이 뜸 (⠿ 부분을 끌어서 이동)\n" +
                "3. 준비완료 버튼이 보이는 화면에서 [위치] → 빨간 원을 버튼 글자 위로 이동 → [저장]\n" +
                "4. [시작] — 그 버튼이 다시 보이면 자동으로 탭 (같은 버튼 연속 탭은 3초 간격)\n" +
                "5. 패널은 버튼과 겹치지 않는 곳에 두기\n\n" +
                "빙글빙글\n" +
                "• 게임 중에는 'BR' 동그라미만 보임 → 누르면 패널이 펼쳐지고 [접기]로 다시 접힘\n" +
                "• [조이] → 파란 원을 이동 조이스틱 자리(왼쪽 아래)에 놓기 (놓으면 자동 저장)\n" +
                "• [빙글] → 제자리에서 계속 회전, [멈춤] → 정지\n" +
                "• [속도 N] 누를 때마다 1→5 순서로 바뀜 (5가 가장 빠름)\n" +
                "• 동그라미 테두리: 빨강 = 자동탭 중, 파랑 = 회전 중\n" +
                "• 빙글 중에는 직접 이동 조작이 섞이니 공격·스킬만 쓰세요"
        )

        button("접근성 설정 열기") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        button("앱 정보 열기 (제한된 설정 허용)") {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        }
        button("브롤스타즈 실행") {
            val i = packageManager.getLaunchIntentForPackage(ReadyService.GAME_PKG)
            if (i != null) startActivity(i)
            else Toast.makeText(this, "브롤스타즈가 설치되어 있지 않습니다", Toast.LENGTH_SHORT).show()
        }

        val tolLabel = text("", 15f, true).apply { setPadding(0, dp(20), 0, 0) }
        val bar = SeekBar(this).apply {
            max = 40 - 5
            progress = prefs.getInt(ReadyService.KEY_TOL, ReadyService.DEFAULT_TOL) - 5
        }
        fun showTol(v: Int) {
            tolLabel.text = "인식 허용 오차: $v  (낮을수록 엄격, 기본 ${ReadyService.DEFAULT_TOL})"
        }
        showTol(bar.progress + 5)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                val v = p + 5
                showTol(v)
                prefs.edit().putInt(ReadyService.KEY_TOL, v).apply()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        col.addView(bar)
        text(
            "패널의 '차이' 숫자를 보고 조절하세요. 준비완료 버튼이 보일 때 차이가 허용 오차보다 " +
                "커서 안 눌리면 올리고, 다른 화면에서 잘못 눌리면 내립니다.",
            13f
        ).setTextColor(Color.DKGRAY)

        // 튕김·오류 기록
        crashView = text("", 12f).apply { setTextColor(Color.rgb(180, 30, 30)) }
        button("오류 기록 지우기") { CrashLog.clear(this); refreshCrash() }

        setContentView(ScrollView(this).apply { addView(col) })
    }

    override fun onResume() {
        super.onResume()
        val on = ReadyService.instance != null
        status.text = if (on) "● 서비스 켜짐" else "○ 서비스 꺼짐 — 접근성에서 켜 주세요"
        status.setTextColor(if (on) Color.rgb(0, 128, 0) else Color.rgb(180, 30, 30))
        status.gravity = Gravity.START
        refreshCrash()
    }
}
