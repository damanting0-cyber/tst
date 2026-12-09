package com.daman.coverbrowser

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

/**
 * 설정 화면. host 가 없으면 전역 설정, 있으면 그 사이트만 덮어쓰는 설정.
 * 값 저장은 Prefs, 병합은 Rust 코어가 하므로 여기서는 화면만 그림.
 */
class SettingsActivity : Activity() {
    private lateinit var pal: Pal
    private lateinit var col: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var rootView: LinearLayout
    private var host: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        host = intent.getStringExtra("host")
        window.setDecorFitsSystemWindows(false)
        build()
    }

    private fun rebuild() {
        val y = scroll.scrollY
        build()
        scroll.post { scroll.scrollTo(0, y) }
    }

    private fun eff(): JSONObject = Prefs.eff(host ?: "")
    private fun overridden(key: String) = host != null && Prefs.siteHas(host!!, key)
    private fun setv(key: String, v: Any) = Prefs.put(key, v, host)
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun dialog(): AlertDialog.Builder = AlertDialog.Builder(
        this,
        if (pal.dark) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
    )

    // ───────── 틀 ─────────
    private fun build() {
        pal = Pal.from(this)
        window.decorView.setBackgroundColor(pal.bg)

        rootView = LinearLayout(this)
        rootView.orientation = LinearLayout.VERTICAL
        rootView.setBackgroundColor(pal.bg)
        rootView.setOnApplyWindowInsetsListener { v, ins ->
            val t = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
            val b = ins.getInsets(t)
            v.setPadding(b.left, b.top, b.right, b.bottom)
            ins
        }

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(dp(6), dp(4), dp(16), dp(4))
        val back = IconView(this, IconView.BACK, pal)
        back.setOnClickListener { finish() }
        head.addView(back, LinearLayout.LayoutParams(dp(44), dp(44)))
        val title = TextView(this)
        title.text = if (host == null) "설정" else "사이트 설정 · $host"
        title.setTextColor(pal.text); title.textSize = 18f; title.typeface = Typeface.DEFAULT_BOLD
        title.maxLines = 1
        head.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        rootView.addView(head)

        scroll = ScrollView(this)
        col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(0, 0, 0, dp(32))
        scroll.addView(col)
        rootView.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(rootView)

        if (host == null) buildGlobal() else buildSite()
    }

    private fun buildGlobal() {
        section("바 · 손잡이")
        choice("바 모양", "barStyle", listOf("독 (가장자리에 붙은 얇은 바)", "떠 있는 바"), listOf("dock", "float"),
            "독: 사이트 정보·새로고침·메뉴만. 뒤로가기는 시스템 제스처, 뒤로/탭은 메뉴에도 있음")
        slider("독 높이", "dockHeight", 0, 64, "dp", 2, "자동")
        choice("바 동작", "barMode", listOf("스크롤하면 자동 숨김", "손잡이로만 열기 (몇 초 뒤 숨김)", "항상 표시"), listOf("auto", "grip", "always"),
            "페이지를 위로 밀면 숨고 아래로 밀면 나타남. 손잡이 모드는 페이지를 탭하면 숨김")
        choice("바 위치", "barPos", listOf("아래", "위"), listOf("bottom", "top"))
        slider("바 투명도", "barOpacity", 30, 100, "%")
        slider("바 크기", "barScale", 70, 140, "%", 5)
        slider("손잡이 모드 자동 숨김 시간", "barTimeout", 2, 15, "초")
        sw("바 자리 비워두기", "barReserve", "항상 표시 모드에서 바가 페이지를 가리지 않게 여백 확보")
        sw("손잡이 표시", "grip", "바가 숨었을 때 화면 가장자리의 작은 막대. 누르면 바가 나타남")
        choice("손잡이 위치", "gripSide", listOf("오른쪽", "왼쪽"), listOf("right", "left"))
        slider("손잡이 크기", "gripSize", 24, 120, "dp", 4)
        slider("손잡이 진하기", "gripOpacity", 10, 100, "%", 5)
        slider("손잡이 세로 위치", "gripY", 0, 100, "%", 5)

        section("화면")
        sw("전체화면 (상태바·내비게이션 바 숨김)", "immersive", "가장자리를 쓸어서 잠깐 꺼낼 수 있음")
        choice("카메라 컷아웃", "cutout", listOf("피해서 표시", "무시하고 꽉 채우기"), listOf("avoid", "ignore"),
            "카메라 구멍 부분만 비켜서 그림 (독 바는 구멍 옆으로 줄어듦)")
        sw("화면 계속 켜두기", "keepScreen")
        sw("볼륨 키로 페이지 넘기기", "volScroll", "볼륨 위 = 위로 한 화면, 볼륨 아래 = 아래로 한 화면")
        choice("테마", "theme", listOf("어둡게", "밝게", "시스템 따라가기"), listOf("dark", "light", "system"))
        accentRow()

        section("페이지 기본값 (사이트마다 따로 바꿀 수 있음)")
        pageRows()

        section("검색 · 시작")
        choice("검색엔진", "engine", listOf("Google", "네이버", "다음", "DuckDuckGo", "Bing", "직접 지정"),
            listOf("google", "naver", "daum", "ddg", "bing", "custom"))
        text("직접 지정 검색주소", "customEngine", "검색어 자리에 %s 를 넣으세요")
        text("홈페이지", "home", "https://…")
        sw("시작할 때 이전 탭 복원", "restoreTabs")

        section("사이트별 설정")
        action("저장된 사이트 설정 보기", "${Prefs.sites().size}개 사이트") { showSites() }
        action("사이트 추가", "도메인을 입력해서 그 사이트만의 설정 만들기") { addSite() }

        section("백업 · 데이터")
        action("설정 복사", "모든 설정을 클립보드에 JSON 으로 복사") {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("cb", Prefs.exportJson()))
            toast("복사했습니다")
        }
        action("설정 붙여넣기", "복사해 둔 JSON 으로 모든 설정을 덮어씀") { importFromClipboard() }
        action("쿠키·저장 데이터·캐시 삭제", "로그인 상태도 모두 풀립니다") { clearData() }
        action("설정 모두 초기화", "사이트별 설정 포함") {
            dialog().setMessage("모든 설정을 기본값으로 되돌릴까요?")
                .setPositiveButton("초기화") { _, _ -> Prefs.importJson("{}"); rebuild() }
                .setNegativeButton("취소", null).show()
        }
    }

    private fun buildSite() {
        val h = host!!
        note("$h 와 그 하위 도메인에만 적용됩니다. 값을 바꾸면 '사이트 전용' 표시가 붙고, 항목을 길게 누르면 전역 설정으로 되돌아갑니다.")
        pageRows()
        section("관리")
        action("이 사이트 설정 모두 지우기", "전역 설정을 따르도록 되돌림") {
            Prefs.clearSite(h); toast("지웠습니다"); rebuild()
        }
    }

    private fun pageRows() {
        choice("보기 모드", "mode", listOf("모바일", "데스크톱"), listOf("mobile", "desktop"),
            "데스크톱: PC용 사이트(UA)를 받아 아래 '데스크톱 너비'로 맞춰 표시")
        slider("데스크톱 너비", "desktopWidth", 500, 1600, "px", 50)
        slider("모바일 너비 고정", "mobileWidth", 0, 1200, "px", 50, "자동")
        slider("글자 크기", "textZoom", 50, 200, "%", 5)
        sw("페이지 어둡게 (색 반전)", "darkPage", "사진·영상은 원래 색 유지")
        sw("스크롤바 숨기기", "hideScrollbar")
        sw("핀치 확대/축소 허용", "zoom")
        sw("JavaScript", "js")
        sw("자동 팝업 차단", "blockPopups", "탭하지 않았는데 뜨는 새 창 막기")
        sw("광고·추적 차단", "adblock", "알려진 광고·추적 도메인 요청을 막음")
        sw("서드파티 쿠키 허용", "thirdCookies")
        text("추가 차단 도메인", "blockList", "한 줄에 하나 (예: ads.example.com)", multiline = true, additive = true)
        text("User-Agent 직접 지정", "ua", "비우면 모드에 맞게 자동")
        text("사용자 CSS", "css", "예: header{display:none}", multiline = true, mono = true, additive = true)
        text("사용자 스크립트 (JS)", "script", "페이지가 다 열리면 실행됨", multiline = true, mono = true, additive = true)
    }

    // ───────── 행 만들기 ─────────
    private fun section(t: String) {
        val v = TextView(this)
        v.text = t; v.setTextColor(pal.accent); v.textSize = 13f; v.typeface = Typeface.DEFAULT_BOLD
        v.setPadding(dp(18), dp(22), dp(18), dp(6))
        col.addView(v)
    }

    private fun note(t: String) {
        val v = TextView(this)
        v.text = t; v.setTextColor(pal.sub); v.textSize = 12.5f
        v.setPadding(dp(18), dp(8), dp(18), dp(8))
        col.addView(v)
    }

    private fun row(title: String, sub: String?, trailing: View?, key: String?, onClick: () -> Unit): LinearLayout {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(dp(18), dp(11), dp(18), dp(11))
        r.isClickable = true
        r.background = RippleDrawable(ColorStateList.valueOf(0x22808080), null, ColorDrawable(Color.WHITE))
        val tv = LinearLayout(this)
        tv.orientation = LinearLayout.VERTICAL
        val t = TextView(this)
        t.text = title; t.setTextColor(pal.text); t.textSize = 15f
        tv.addView(t)
        val mark = if (key != null && overridden(key)) "● 사이트 전용" else null
        val subText = listOfNotNull(sub, mark).joinToString("  ")
        if (subText.isNotEmpty()) {
            val s = TextView(this)
            s.text = subText; s.setTextColor(if (mark != null && sub == null) pal.accent else pal.sub); s.textSize = 12.5f
            s.setPadding(0, dp(2), 0, 0)
            tv.addView(s)
        }
        r.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (trailing != null) r.addView(trailing)
        r.setOnClickListener { onClick() }
        if (key != null && host != null) {
            r.setOnLongClickListener {
                if (overridden(key)) { Prefs.remove(key, host); toast("전역 설정으로 되돌렸습니다"); rebuild() }
                true
            }
        }
        col.addView(r)
        return r
    }

    private fun sw(title: String, key: String, sub: String? = null) {
        val s = Switch(this)
        s.isChecked = eff().optBoolean(key)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        s.thumbTintList = ColorStateList(states, intArrayOf(pal.accent, pal.sub))
        s.trackTintList = ColorStateList(states, intArrayOf(alphaColor(pal.accent, 45), pal.line))
        s.setOnCheckedChangeListener { _, c -> setv(key, c); if (host != null) rebuild() }
        row(title, sub, s, key) { s.toggle() }
    }

    private fun choice(title: String, key: String, labels: List<String>, values: List<String>, sub: String? = null) {
        val idx = values.indexOf(eff().optString(key)).coerceAtLeast(0)
        val t = TextView(this)
        t.text = labels[idx]; t.setTextColor(pal.sub); t.textSize = 13.5f
        row(title, sub, t, key) {
            dialog().setTitle(title)
                .setSingleChoiceItems(labels.toTypedArray(), idx) { d, i -> setv(key, values[i]); d.dismiss(); rebuild() }
                .show()
        }
    }

    private fun slider(title: String, key: String, min: Int, max: Int, unit: String, step: Int = 1, zeroLabel: String? = null) {
        val v = eff().optInt(key, min)
        fun label(x: Int) = if (x == 0 && zeroLabel != null) zeroLabel else "$x$unit"
        val value = TextView(this)
        value.text = label(v); value.setTextColor(pal.sub); value.textSize = 13.5f
        val r = row(title, null, value, key) {}
        val sb = SeekBar(this)
        sb.max = (max - min) / step
        sb.progress = ((v - min) / step).coerceIn(0, sb.max)
        sb.progressTintList = ColorStateList.valueOf(pal.accent)
        sb.thumbTintList = ColorStateList.valueOf(pal.accent)
        sb.progressBackgroundTintList = ColorStateList.valueOf(pal.line)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { value.text = label(min + p * step) }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) { setv(key, min + s.progress * step) }
        })
        // 행 아래에 슬라이더 (행 안에 같이 넣으면 눌림이 겹침)
        r.setPadding(dp(18), dp(11), dp(18), 0)
        val box = LinearLayout(this)
        box.setPadding(dp(10), 0, dp(10), dp(6))
        box.addView(sb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(box)
    }

    private fun text(title: String, key: String, hint: String, multiline: Boolean = false, mono: Boolean = false, additive: Boolean = false) {
        val value = if (additive && host != null) Prefs.siteRaw(host!!, key) else eff().optString(key)
        val preview = if (value.isBlank()) "(비어 있음)" else value.replace("\n", " ").let { if (it.length > 46) it.take(46) + "…" else it }
        val note = if (additive && host != null) "이 사이트에 추가로 적용 · $preview" else preview
        row(title, note, null, key) {
            val et = EditText(this)
            et.setText(value)
            et.hint = hint
            et.setTextColor(pal.text); et.setHintTextColor(pal.sub)
            if (mono) et.typeface = Typeface.MONOSPACE
            if (multiline) { et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; et.minLines = 5; et.gravity = Gravity.TOP }
            else et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            val wrap = LinearLayout(this)
            wrap.setPadding(dp(20), dp(8), dp(20), 0)
            wrap.addView(et, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            dialog().setTitle(title).setView(wrap)
                .setPositiveButton("저장") { _, _ ->
                    val s = et.text.toString()
                    if (s.isEmpty() && host != null) Prefs.remove(key, host) else setv(key, s)
                    rebuild()
                }
                .setNegativeButton("취소", null).show()
        }
    }

    private fun action(title: String, sub: String?, onClick: () -> Unit) { row(title, sub, null, null, onClick) }

    private fun accentRow() {
        val labels = listOf("모노 (테마색)", "파랑", "초록", "주황", "분홍", "보라", "직접 입력…")
        val values = listOf("mono", "#7AA2F7", "#7BD88F", "#FFB86B", "#F78FB3", "#B794F6", "custom")
        val cur = eff().optString("accent", "mono")
        val idx = values.indexOf(cur).let { if (it >= 0) it else 6 }
        val dot = View(this)
        dot.background = roundBg(pal.accent, dp(9).toFloat(), pal.line, 1)
        dot.layoutParams = LinearLayout.LayoutParams(dp(18), dp(18))
        row("강조색", labels[idx] + (if (idx == 6) "  ($cur)" else ""), dot, "accent") {
            dialog().setTitle("강조색").setSingleChoiceItems(labels.toTypedArray(), idx) { d, i ->
                d.dismiss()
                if (values[i] == "custom") {
                    val et = EditText(this)
                    et.setText(if (cur.startsWith("#")) cur else "#")
                    et.setTextColor(pal.text)
                    val wrap = LinearLayout(this)
                    wrap.setPadding(dp(20), dp(8), dp(20), 0)
                    wrap.addView(et, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    dialog().setTitle("색 코드 (예: #FF6B6B)").setView(wrap)
                        .setPositiveButton("저장") { _, _ ->
                            val c = et.text.toString().trim()
                            try { Color.parseColor(c); setv("accent", c); rebuild() } catch (e: Exception) { toast("색 코드가 올바르지 않습니다") }
                        }.setNegativeButton("취소", null).show()
                } else { setv("accent", values[i]); rebuild() }
            }.show()
        }
    }

    // ───────── 동작 ─────────
    private fun showSites() {
        val sites = Prefs.sites()
        if (sites.isEmpty()) { toast("저장된 사이트 설정이 없습니다"); return }
        dialog().setTitle("사이트 설정").setItems(sites.toTypedArray()) { _, i ->
            startActivity(Intent(this, SettingsActivity::class.java).putExtra("host", sites[i]))
        }.setNegativeButton("닫기", null).show()
    }

    private fun addSite() {
        val et = EditText(this)
        et.hint = "예: instagram.com"
        et.setTextColor(pal.text); et.setHintTextColor(pal.sub)
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        val wrap = LinearLayout(this)
        wrap.setPadding(dp(20), dp(8), dp(20), 0)
        wrap.addView(et, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dialog().setTitle("사이트 추가").setView(wrap)
            .setPositiveButton("열기") { _, _ ->
                var h = et.text.toString().trim().lowercase()
                if (h.contains("://")) h = Core.host(h)
                h = siteKey(h.substringBefore('/'))
                if (h.isNotEmpty()) startActivity(Intent(this, SettingsActivity::class.java).putExtra("host", h))
            }.setNegativeButton("취소", null).show()
    }

    private fun importFromClipboard() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val t = cm.primaryClip?.getItemAt(0)?.text?.toString() ?: ""
        if (Prefs.importJson(t)) { toast("불러왔습니다"); rebuild() } else toast("클립보드에 올바른 설정(JSON)이 없습니다")
    }

    private fun clearData() {
        dialog().setMessage("쿠키, 사이트 저장 데이터, 캐시를 모두 지웁니다. 로그인이 풀립니다.")
            .setPositiveButton("삭제") { _, _ ->
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                WebStorage.getInstance().deleteAllData()
                val w = WebView(this); w.clearCache(true); w.clearFormData(); w.destroy()
                toast("삭제했습니다")
            }.setNegativeButton("취소", null).show()
    }
}
