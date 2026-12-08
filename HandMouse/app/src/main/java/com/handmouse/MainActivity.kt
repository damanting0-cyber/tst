package com.handmouse

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 설정 화면. 준비(카메라 권한 + 접근성 켜기)가 다 되어 있으면 열리자마자 손 인식을 바로 시작한다.
 * → 화면 터치가 안 될 때 PC에서 `adb shell am start -n com.handmouse/.MainActivity` 한 줄로 켤 수 있게.
 */
class MainActivity : Activity() {

    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (resources.displayMetrics.density * 24).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }
        root.addView(TextView(this).apply {
            text = "손마우스"
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "카메라 앞에 양손을 보여 주면 두 검지 끝 사이에 커서가 생깁니다.\n" +
                "• 두 검지 끝을 톡 맞댔다 떼기 → 그 자리 클릭\n" +
                "• 맞댄 채로 크게 움직이고 떼기 → 스와이프(스크롤)\n" +
                "• 한 손만 보이면 커서가 흐리게 따라오기만 함"
            textSize = 15f
            setPadding(0, pad / 2, 0, pad)
        })
        status = TextView(this).apply { textSize = 15f; setPadding(0, 0, 0, pad) }
        root.addView(status)

        fun btn(label: String, onClick: () -> Unit) = root.addView(Button(this).apply {
            text = label
            setOnClickListener { onClick(); refresh() }
        })
        btn("1. 카메라 권한 허용") { askPermissions() }
        btn("2. 접근성에서 '손마우스' 켜기") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        btn("손 인식 시작") { tryStart() }
        btn("끄기") { HandTrackService.stop(this) }

        root.gravity = Gravity.TOP
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        if (ready() && !HandTrackService.running) tryStart()
        refresh()
        // 서비스가 막 켜졌을 수 있어 잠시 뒤 한 번 더 표시
        status.postDelayed({ refresh() }, 800)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (ready()) tryStart()
        refresh()
    }

    private fun hasCamera() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    private fun ready() = hasCamera() && CursorService.isEnabled(this)

    private fun askPermissions() {
        val list = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) list += Manifest.permission.POST_NOTIFICATIONS
        requestPermissions(list.toTypedArray(), 1)
    }

    private fun tryStart() {
        if (!hasCamera()) { askPermissions(); return }
        HandTrackService.start(this)
    }

    private fun refresh() {
        val cam = if (hasCamera()) "✅" else "❌"
        val a11y = if (CursorService.isEnabled(this)) "✅" else "❌"
        val run = if (HandTrackService.running) "✅ 켜짐" else "⏸ 꺼짐"
        status.text = "카메라 권한 $cam   접근성 $a11y\n손 인식 $run"
    }
}
