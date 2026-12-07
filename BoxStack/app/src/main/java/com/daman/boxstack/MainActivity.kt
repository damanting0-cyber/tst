package com.daman.boxstack

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var latTv: TextView
    private lateinit var latBar: SeekBar

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val p = getSharedPreferences(AutoService.PREFS, Context.MODE_PRIVATE)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(36f), dp(20f), dp(24f))
            setBackgroundColor(Color.rgb(242, 244, 246))
        }
        fun text(s: String, size: Float, bold: Boolean = false, color: Int = Color.rgb(25, 31, 40)) =
            TextView(this).apply {
                text = s; textSize = size; setTextColor(color)
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, dp(6f), 0, dp(6f))
            }
        fun button(s: String, onClick: () -> Unit) = Button(this).apply {
            text = s; isAllCaps = false; textSize = 15f; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat(); setColor(Color.rgb(49, 130, 246)) }
            setOnClickListener { onClick() }
        }
        val lp = { LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52f)).apply { topMargin = dp(8f) } }

        col.addView(text("📦 박스 자동쌓기", 24f, true))
        status = text("", 14f, color = Color.rgb(78, 89, 104))
        col.addView(status)

        col.addView(text("1. 접근성 켜기", 17f, true))
        col.addView(button("접근성 설정 열기") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, lp())
        col.addView(text("설치된 앱 → '박스 자동쌓기' → 사용 켜기", 13f, color = Color.GRAY))

        col.addView(text("2. 플로팅 띄우기", 17f, true))
        col.addView(button("플로팅 버튼 띄우기") {
            AutoService.instance?.showOverlay() ?: run { status.text = "먼저 접근성을 켜 주세요" }
        }, lp())
        col.addView(text(
            "게임을 열고 파란 '탭' 원을 쌓기 버튼 위로 끌어다 놓은 뒤 ▶ 시작.\n" +
            "화면 공유 창이 뜨면 '전체 화면'을 고르세요 (앱 하나만 공유하면 안 됨).",
            13f, color = Color.GRAY
        ))

        col.addView(text("3. 타이밍 보정", 17f, true))
        latTv = text("", 14f)
        col.addView(latTv)
        latBar = SeekBar(this).apply {
            max = 300
            progress = p.getFloat("latency", 60f).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, fromUser: Boolean) {
                    if (fromUser) { p.edit().putFloat("latency", v.toFloat()).apply(); AutoService.instance?.loadBrainSettings() }
                    showLatency()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        col.addView(latBar)
        col.addView(Switch(this).apply {
            text = "자동 학습 (쌓을 때마다 오차를 보고 스스로 맞춤)"
            isChecked = p.getBoolean("autoLearn", true)
            setOnCheckedChangeListener { _, on -> p.edit().putBoolean("autoLearn", on).apply(); AutoService.instance?.loadBrainSettings() }
            setPadding(0, dp(8f), 0, dp(8f))
        })
        col.addView(Switch(this).apply {
            text = "진단 사진 저장 (탭할 때마다 갤러리 Pictures/BoxStack에 장면 저장, 한 번 켤 때 최대 15장)"
            isChecked = p.getBoolean("debugRec", true)
            setOnCheckedChangeListener { _, on -> p.edit().putBoolean("debugRec", on).apply(); AutoService.instance?.loadBrainSettings() }
            setPadding(0, dp(8f), 0, dp(8f))
        })
        col.addView(button("보정값 처음으로 (60ms)") {
            p.edit().putFloat("latency", 60f).apply(); latBar.progress = 60
            AutoService.instance?.loadBrainSettings(); showLatency()
        }, lp())
        col.addView(text(
            "보정값 = 정확히 겹치는 순간보다 몇 ms 먼저 누를지.\n" +
            "처음 몇 번은 살짝 어긋날 수 있지만, 자동 학습이 켜져 있으면 쌓을 때마다 오차를 재서 금방 딱 맞춰집니다.\n" +
            "계속 늦게 떨어지면 값을 올리고, 일찍 떨어지면 내리세요.",
            13f, color = Color.GRAY
        ))

        setContentView(ScrollView(this).apply { addView(col) })
    }

    private fun showLatency() {
        val p = getSharedPreferences(AutoService.PREFS, Context.MODE_PRIVATE)
        latTv.text = "현재 보정값: ${"%.0f".format(p.getFloat("latency", 60f))}ms"
    }

    override fun onResume() {
        super.onResume()
        status.text = if (AutoService.instance != null) "✅ 접근성 켜짐 — 플로팅을 띄워 쓰세요" else "⚠️ 접근성이 꺼져 있어요"
        val p = getSharedPreferences(AutoService.PREFS, Context.MODE_PRIVATE)
        latBar.progress = p.getFloat("latency", 60f).toInt()
        showLatency()
    }
}
