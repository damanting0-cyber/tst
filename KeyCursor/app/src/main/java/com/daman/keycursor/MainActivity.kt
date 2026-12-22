package com.daman.keycursor

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/**
 * 커버 화면(접은 상태)에서 모든 설정을 끝내도록 만든 화면.
 *  - 상태: 지금 켜질 준비가 됐는지 한눈에 (미리보기가 실제 동작을 자동으로 보여줌)
 *  - 설정 순서: 제한된 설정 허용 → 접근성 켜기
 *  - 연습: 접은 채로 볼륨키로 과녁 맞히기
 *  - 키 안내, 세부 설정
 */
class MainActivity : Activity() {

    private val bgColor = Color.rgb(11, 13, 18)
    private val cardColor = Color.rgb(21, 24, 33)
    private val sub = Color.rgb(150, 156, 170)
    private val dp by lazy { resources.displayMetrics.density }
    private lateinit var prefs: SharedPreferences

    private lateinit var preview: PreviewView
    private lateinit var caption: TextView
    private lateinit var statusTitle: TextView
    private lateinit var statusBody: TextView
    private lateinit var statusDot: View
    private lateinit var setupCard: LinearLayout
    private lateinit var stepAcc: TextView
    private lateinit var practice: PracticeView
    private lateinit var practiceBtn: Button
    private val swatches = ArrayList<View>()
    private lateinit var updText: TextView
    private lateinit var updBtn: Button
    private var updating = false
    private lateinit var guide: LinearLayout
    private lateinit var methodBtns: List<Button>
    private lateinit var tiltOnly: List<View>
    private lateinit var scanOnly: List<View>
    private lateinit var tiltSensor: TiltSensor

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = Prefs.get(this)
        window.statusBarColor = bgColor
        window.navigationBarColor = bgColor

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(12), px(12), px(12), px(24))
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(bgColor); addView(root); isFillViewport = true }
        setContentView(scroll)

        // ── 머리
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply { text = "키커서"; textSize = 22f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD })
            addView(TextView(context).apply {
                text = "  볼륨키로 펼친 화면 조작"; textSize = 12.5f; setTextColor(sub)
            })
        }, lp(bottom = 10))

        // ── 업데이트
        val upd = card(root)
        updText = body("버전 ${Updater.current(this)} · 업데이트 확인 중…")
        upd.addView(updText)
        updBtn = pillButton("업데이트 확인", accent = true) { checkUpdate(true) }
        upd.addView(updBtn, lp(top = 6))

        // ── 상태 카드 (미리보기 + 상태)
        val status = card(root)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        statusDot = View(this).apply { background = circle(Color.GRAY) }
        row.addView(statusDot, LinearLayout.LayoutParams(px(10), px(10)).apply { rightMargin = px(8) })
        statusTitle = TextView(this).apply { textSize = 16f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD }
        row.addView(statusTitle)
        status.addView(row)
        statusBody = TextView(this).apply { textSize = 12.5f; setTextColor(sub); setLineSpacing(0f, 1.2f) }
        status.addView(statusBody, lp(top = 4, bottom = 8))
        preview = PreviewView(this).apply { theme = Theme.ALL[Prefs.theme(prefs)]; method = Prefs.method(prefs) }
        status.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(260)))
        caption = TextView(this).apply { textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; text = " " }
        status.addView(caption, lp(top = 6))
        preview.onCaption = { s -> caption.text = s }

        // ── 설정 순서
        setupCard = card(root)
        setupCard.addView(h2("처음 한 번만 (커버 화면에서)"))
        setupCard.addView(body("1. 접근성에서 ‘키커서’가 회색으로 막혀 있으면: 앱 정보 → 오른쪽 위 ⋮ → ‘제한된 설정 허용’"), lp(top = 6))
        setupCard.addView(pillButton("앱 정보 열기") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }, lp(top = 6))
        stepAcc = body("")
        setupCard.addView(stepAcc, lp(top = 12))
        setupCard.addView(pillButton("접근성 설정 열기", accent = true) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }, lp(top = 6))
        setupCard.addView(body("(선택) 음성 명령을 쓰려면 마이크를 허용하세요. 메뉴 → ‘음성 명령’ → 예: “홈 스크린샷”처럼 이어서 말하면 차례로 실행돼요."), lp(top = 12))
        setupCard.addView(pillButton("마이크 허용 (음성 명령용)") {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 7)
        }, lp(top = 6))
        setupCard.addView(body("(선택) 핫스팟 버튼: 알림을 허용하면 알림창에 ‘핫스팟 켜기/끄기’ 버튼이 생겨요. 빠른 설정 편집에서 키커서의 핫스팟 타일을 추가할 수도 있어요."), lp(top = 12))
        setupCard.addView(pillButton("알림 허용 (핫스팟 버튼용)") {
            if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 8)
        }, lp(top = 6))
        setupCard.addView(body("3. 끝! 폰을 펴면 테두리가 빛나면서 바로 시작돼요. 접으면 볼륨키는 원래대로."), lp(top = 12))

        // ── 연습
        val prac = card(root)
        prac.addView(h2("연습해 보기"))
        prac.addView(body("폰을 접은 채로 기울이고 볼륨키를 눌러 과녁을 맞혀 보세요. 과녁을 ▲로 잡아 끌어 옮겨도 점수! 펼쳤을 때와 똑같이 움직여요."), lp(top = 4, bottom = 8))
        practice = PracticeView(this).apply { drawer.theme = Theme.ALL[Prefs.theme(prefs)]; config(prefs) }
        tiltSensor = TiltSensor(this, display = { display }, onRotate = { practice.recenter() }, onSample = { x, y, z -> practice.tilt(x, y, z) })
        prac.addView(practice, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(230)))
        practiceBtn = pillButton("연습 시작", accent = true) { setPractice(!practice.running) }
        prac.addView(practiceBtn, lp(top = 8))

        // ── 키 안내 (방식에 따라 바뀜)
        guide = card(root)
        fillGuide()

        // ── 설정
        val set = card(root)
        set.addView(h2("설정"))
        set.addView(body("조작 방식"), lp(top = 8))
        val mrow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        methodBtns = listOf("기울기 (빠름)", "스캔 (선 기다리기)").mapIndexed { i, label ->
            pillButton(label) { prefs.edit().putInt(Prefs.METHOD, i).apply(); onMethod() }.also {
                mrow.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i == 0) rightMargin = px(6) })
            }
        }
        set.addView(mrow, lp(top = 6))
        set.addView(switchRow("펴면 자동으로 시작", Prefs.enabled(prefs)) { prefs.edit().putBoolean(Prefs.ENABLED, it).apply(); refresh() }, lp(top = 6))
        val sensRow = seekRow("기울기 감도", 40, 250, Prefs.sens(prefs), step = 5, fmt = { "$it%" }) {
            prefs.edit().putInt(Prefs.SENS, it).apply(); practice.config(prefs)
        }
        set.addView(sensRow, lp(top = 10))
        val invRow = switchRow("스크롤 방향 반대로", Prefs.invert(prefs)) { prefs.edit().putBoolean(Prefs.INVERT, it).apply(); practice.config(prefs) }
        set.addView(invRow, lp(top = 6))
        val sweepRow = seekRow("선 속도", 1200, 5000, Prefs.sweep(prefs), invert = true, fmt = { "한 번 지나는 데 ${"%.1f".format(it / 1000f)}초" }) {
            prefs.edit().putInt(Prefs.SWEEP, it).apply(); practice.config(prefs)
        }
        set.addView(sweepRow, lp(top = 10))
        val longRow = seekRow("길게 누르기 판정", 300, 900, Prefs.long(prefs), fmt = { "${it}ms" }) {
            prefs.edit().putInt(Prefs.LONG, it).apply(); practice.config(prefs)
        }
        set.addView(longRow, lp(top = 10))
        tiltOnly = listOf(sensRow, invRow)
        scanOnly = listOf(sweepRow, longRow)
        set.addView(switchRow("진동으로 알려주기", Prefs.haptic(prefs)) { prefs.edit().putBoolean(Prefs.HAPTIC, it).apply() }, lp(top = 10))
        set.addView(switchRow("화면 위 키 안내 보이기", Prefs.hints(prefs)) {
            prefs.edit().putBoolean(Prefs.HINTS, it).apply(); practice.drawer.hints = it
        }, lp(top = 6))
        set.addView(switchRow("화면 위 CPU·메모리 사용량 보이기", Prefs.stats(prefs)) {
            prefs.edit().putBoolean(Prefs.STATS, it).apply()
        }, lp(top = 6))
        set.addView(body("테두리 색"), lp(top = 12))
        val sw = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        Theme.ALL.forEachIndexed { i, th ->
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            val v = View(this)
            swatches.add(v)
            col.addView(v, LinearLayout.LayoutParams(px(38), px(38)))
            col.addView(TextView(this).apply { text = th.name; textSize = 11f; setTextColor(sub); gravity = Gravity.CENTER }, lp(top = 3))
            col.setOnClickListener {
                prefs.edit().putInt(Prefs.THEME, i).apply()
                preview.theme = th; practice.drawer.theme = th; paintSwatches()
            }
            sw.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        set.addView(sw, lp(top = 6))
        paintSwatches()
        onMethod()

        root.addView(TextView(this).apply {
            text = "펼친 화면 터치가 안 될 때를 위한 앱 · 개인용"; textSize = 11f; setTextColor(Color.rgb(90, 95, 108)); gravity = Gravity.CENTER
        }, lp(top = 14))
    }

    private val ticker = object : Runnable {
        override fun run() { refresh(); window.decorView.postDelayed(this, 1000) }
    }
    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (code == 8 && KeyService.running) Hotspot.showButton(this)
    }

    override fun onResume() {
        super.onResume(); window.decorView.post(ticker)
        if (KeyService.running) Hotspot.showButton(this)
        if (!updating) checkUpdate(false)
    }

    /** 새 버전 확인. manual=false(앱 열 때 자동)면 허용돼 있을 때 바로 받아 설치, manual=true면 허용 화면도 띄움 */
    private fun checkUpdate(manual: Boolean) {
        if (updating) return
        updating = true
        updBtn.isEnabled = false
        Thread {
            val ver = Updater.current(this)
            try {
                val info = Updater.latest(this)
                if (info == null) {
                    runOnUiThread { updText.text = "버전 $ver · 최신입니다"; updBtn.text = "다시 확인" }
                } else if (!Updater.canInstall(this)) {
                    runOnUiThread {
                        updText.text = "새 버전 ${info.build} 이(가) 있어요 (지금 $ver). 설치하려면 ‘이 앱에서 설치’를 한 번 허용해 주세요."
                        updBtn.text = "허용하고 업데이트"
                        if (manual) Updater.askPermission(this)
                    }
                } else {
                    Updater.install(this, info) { s -> runOnUiThread { updText.text = "새 버전 ${info.build}: $s" } }
                }
            } catch (e: Throwable) {
                runOnUiThread { updText.text = "버전 $ver · 확인 실패 (인터넷 확인)"; updBtn.text = "다시 확인" }
            }
            runOnUiThread { updating = false; updBtn.isEnabled = true }
        }.start()
    }
    override fun onPause() { super.onPause(); window.decorView.removeCallbacks(ticker); setPractice(false) }

    private fun setPractice(on: Boolean) {
        practice.running = on
        if (on && Prefs.method(prefs) == 0) tiltSensor.start() else tiltSensor.stop()
        practiceBtn.text = if (on) "연습 끝내기 (볼륨키 원래대로)" else "연습 시작"
        if (on) practice.requestFocus()
    }

    // 연습 중일 때만 볼륨키를 연습 화면으로
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (practice.running && (e.keyCode == KeyEvent.KEYCODE_VOLUME_UP || e.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount > 0) return true
            val k = if (e.keyCode == KeyEvent.KEYCODE_VOLUME_UP) Core.KEY_UP else Core.KEY_DOWN
            practice.key(k, e.action == KeyEvent.ACTION_DOWN)
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    private fun onMethod() {
        val m = Prefs.method(prefs)
        methodBtns.forEachIndexed { i, b ->
            b.background = GradientDrawable().apply {
                cornerRadius = 21 * dp
                if (i == m) { orientation = GradientDrawable.Orientation.LEFT_RIGHT; colors = intArrayOf(Theme.ALL[0].a, Theme.ALL[0].b) }
                else setColor(Color.rgb(38, 42, 54))
            }
        }
        tiltOnly.forEach { it.visibility = if (m == 0) View.VISIBLE else View.GONE }
        scanOnly.forEach { it.visibility = if (m == 1) View.VISIBLE else View.GONE }
        preview.method = m
        practice.config(prefs)
        if (practice.running) setPractice(true)
        fillGuide()
    }

    private fun fillGuide() {
        guide.removeAllViews()
        guide.addView(h2("키 안내  (▲ 볼륨 위 · ▼ 볼륨 아래)"))
        if (Prefs.method(prefs) == 0) {
            guideRow(guide, "커서 움직이기", "폰을 기울이기", "", "조금 = 천천히(정밀) · 많이 = 빠르게")
            guideRow(guide, "▲ 마우스 버튼", "짧게 = 클릭", "누른 채 기울이기 = 끌기", "가만히 누르고 있기 = 길게 누르기")
            guideRow(guide, "▼ 스크롤·메뉴", "누른 채 앞으로 기울이기 = 아래로", "뒤로 기울이기 = 위로", "짧게 = 메뉴")
            guideRow(guide, "메뉴", "▲ 실행", "▼ 다음 항목", "첫 칸이 ‘뒤로’ → ▼▲ 두 번이면 뒤로 · ▲▼ 같이 = 닫기")
            guideRow(guide, "▲▼ 같이", "기울기 기준 다시 잡기", "", "일시정지는 메뉴에서 · 풀 때는 ▲▼ 같이")
            guide.addView(body("커서가 혼자 흘러가면 ▲▼를 같이 누르세요 (지금 들고 있는 자세가 ‘멈춤’이 돼요). 폰을 펼 때와 일시정지를 풀 때도 자동으로 다시 맞춰요."), lp(top = 8))
        } else {
            guideRow(guide, "평소", "▲ 위치 고르기 시작", "▼ 메뉴 열기", "길게: ▲ 뒤로 · ▼ 홈")
            guideRow(guide, "세로선 이동 중", "▲ 이 줄로 결정", "▼ 방향 바꾸기", "길게: 취소")
            guideRow(guide, "가로선 이동 중", "▲ 그 지점 누르기", "▼ 방향 바꾸기", "길게 ▲: 길게 누르기")
            guideRow(guide, "메뉴", "▲ 실행", "▼ 다음 항목", "▲▼ 같이: 닫기")
            guideRow(guide, "▲▼ 같이", "일시정지 / 다시 시작", "", "일시정지 중엔 볼륨 조절 가능")
        }
        guide.addView(body("메뉴: 뒤로, 홈, 최근 앱, 알림창, 아래로·위로 스크롤, 볼륨 +/−, 길게 누르기, 끌기, 일시정지, 기울기 기준 맞추기"), lp(top = 8))
        guide.addView(body("테두리 색: 평소 = 고른 색이 천천히 흐름 · 움직이는 중 = 밝고 빠르게 · 메뉴 = 주황 · 일시정지 = 흐린 회색"), lp(top = 6))
    }

    private fun accEnabled(): Boolean {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val full = "$packageName/${KeyService::class.java.name}"
        val short = "$packageName/.KeyService"
        return s.split(':').any { it.equals(full, true) || it.equals(short, true) }
    }

    private fun refresh() {
        val acc = accEnabled()
        val on = Prefs.enabled(prefs)
        val (color, title, bodyText) = when {
            !Core.loaded -> Triple(Color.rgb(239, 68, 68), "앱 파일이 손상됐어요", "다시 설치해 주세요 (두뇌 라이브러리를 못 읽음).")
            !acc -> Triple(Color.rgb(245, 158, 11), "접근성 권한이 필요해요", "아래 ‘접근성 설정 열기’에서 키커서를 켜 주세요. 볼륨키를 읽고 화면을 대신 누르는 데 필요해요.")
            !on -> Triple(Color.rgb(107, 114, 128), "꺼 둠", "‘펴면 자동으로 시작’이 꺼져 있어요. 아래 설정에서 켜면 돼요.")
            KeyService.activeNow -> Triple(Color.rgb(34, 197, 94), "작동 중", "지금 펼친 화면에서 볼륨키로 조작하는 중이에요.")
            else -> Triple(Color.rgb(34, 197, 94), "준비 완료 — 펴면 바로 시작", "폰을 펴면 테두리가 빛나면서 볼륨키가 커서로 바뀌어요. 접으면 원래대로.")
        }
        statusDot.background = circle(color)
        statusTitle.text = title
        statusBody.text = bodyText
        preview.dim = !(acc && on)
        stepAcc.text = if (acc) "2. 접근성에서 키커서 켜기  ✓ 완료" else "2. 접근성 → 설치된 앱 → 키커서 → 켜기"
        stepAcc.setTextColor(if (acc) Color.rgb(74, 222, 128) else Color.WHITE)
    }

    // ───── 작은 부품들
    private fun px(v: Int) = (v * dp).toInt()

    private fun lp(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(top); bottomMargin = px(bottom)
        }

    private fun card(parent: LinearLayout): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(14), px(14), px(14), px(14))
            background = GradientDrawable().apply { setColor(cardColor); cornerRadius = 18 * dp }
        }
        parent.addView(c, lp(bottom = 10))
        return c
    }

    private fun circle(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

    private fun h2(s: String) = TextView(this).apply { text = s; textSize = 14.5f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD }
    private fun body(s: String) = TextView(this).apply { text = s; textSize = 12.5f; setTextColor(sub); setLineSpacing(0f, 1.2f) }

    private fun pillButton(s: String, accent: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 13.5f; setTextColor(Color.WHITE)
        stateListAnimator = null
        minHeight = px(42); minimumHeight = px(42)
        background = GradientDrawable().apply {
            cornerRadius = 21 * dp
            if (accent) { orientation = GradientDrawable.Orientation.LEFT_RIGHT; colors = intArrayOf(Theme.ALL[0].a, Theme.ALL[0].b) }
            else setColor(Color.rgb(38, 42, 54))
        }
        setOnClickListener { onClick() }
    }

    private fun guideRow(parent: LinearLayout, mode: String, up: String, down: String, long: String) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, px(8), 0, 0) }
        r.addView(TextView(this).apply {
            text = mode; textSize = 11.5f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            setPadding(px(8), px(2), px(8), px(2))
            background = GradientDrawable().apply { cornerRadius = 8 * dp; setColor(Color.rgb(44, 48, 62)) }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val line = listOf(up, down, long).filter { it.isNotEmpty() }.joinToString("   ·   ")
        r.addView(TextView(this).apply { text = line; textSize = 12.5f; setTextColor(Color.rgb(215, 220, 230)) }, lp(top = 3))
        parent.addView(r)
    }

    private fun switchRow(label: String, value: Boolean, onChange: (Boolean) -> Unit): View {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        r.addView(TextView(this).apply { text = label; textSize = 13.5f; setTextColor(Color.WHITE) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(Switch(this).apply { isChecked = value; setOnCheckedChangeListener { _, c -> onChange(c) } })
        return r
    }

    private fun seekRow(label: String, min: Int, max: Int, value: Int, invert: Boolean = false, step: Int = 50, fmt: (Int) -> String, onChange: (Int) -> Unit): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val top = FrameLayout(this)
        val valueT = TextView(this).apply { textSize = 12f; setTextColor(sub); text = fmt(value) }
        top.addView(TextView(this).apply { text = label; textSize = 13.5f; setTextColor(Color.WHITE) })
        top.addView(valueT, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL))
        col.addView(top)
        val range = max - min
        // invert: 오른쪽으로 갈수록 빠름(=시간이 짧음)
        fun toProg(v: Int) = if (invert) max - v else v - min
        fun fromProg(p: Int) = if (invert) max - p else min + p
        col.addView(SeekBar(this).apply {
            this.max = range; progress = toProg(value)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) {
                    val v = (fromProg(p) / step) * step
                    valueT.text = fmt(v)
                    if (user) onChange(v)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        if (invert) col.addView(LinearLayout(this).apply {
            addView(TextView(context).apply { text = "느림"; textSize = 10.5f; setTextColor(sub) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(context).apply { text = "빠름"; textSize = 10.5f; setTextColor(sub) })
        })
        return col
    }

    private fun paintSwatches() {
        val sel = Prefs.theme(prefs)
        swatches.forEachIndexed { i, v ->
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                orientation = GradientDrawable.Orientation.TL_BR
                colors = intArrayOf(Theme.ALL[i].a, Theme.ALL[i].b)
                if (i == sel) setStroke(px(3), Color.WHITE)
            }
        }
    }
}
