package com.daman.kakaorust

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private val bg = Color.parseColor("#141414")
    private val card = Color.parseColor("#1F1F1F")
    private val fg = Color.parseColor("#EDEDED")
    private val dim = Color.parseColor("#8A8A8A")
    private val accent = Color.parseColor("#FEE500") // 카톡 노랑

    private val prefs by lazy { getSharedPreferences("kakaorust", Context.MODE_PRIVATE) }
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var email: EditText
    private lateinit var password: EditText
    private lateinit var passcode: EditText
    private lateinit var version: EditText
    private lateinit var xvc1: EditText
    private lateinit var xvc2: EditText
    private lateinit var status: TextView
    private lateinit var raw: TextView
    private lateinit var rooms: LinearLayout
    private lateinit var roomsBtn: Button

    private var userId = 0L
    private var accessToken = ""
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(28), dp(18), dp(40))
        }

        col.addView(text("카톡 Rust", 26f, fg, bold = true))
        col.addView(text("1단계: 로그인 테스트", 14f, dim).apply { setPadding(0, dp(2), 0, dp(18)) })

        email = field("카카오 계정 이메일", InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS or InputType.TYPE_CLASS_TEXT)
        email.setText(prefs.getString("email", ""))
        password = field("비밀번호 (저장 안 함)", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        col.addView(email); col.addView(password)

        col.addView(button("로그인") { doLogin(false) })

        col.addView(section("기기 인증 (처음 한 번)"))
        col.addView(text("로그인 결과가 '기기 등록 필요'이면 인증번호를 요청하세요. 폰 카톡에 온 안내대로 진행한 뒤, 번호가 왔다면 아래에 넣고 등록하세요.", 13f, dim))
        col.addView(button("인증번호 요청") { run("passcode", "인증번호 요청") })
        passcode = field("인증번호", InputType.TYPE_CLASS_NUMBER)
        col.addView(passcode)
        col.addView(button("기기 등록") { run("register", "기기 등록") })

        col.addView(section("채팅"))
        roomsBtn = button("채팅방 목록 불러오기") { loadRooms() }.apply { isEnabled = false; alpha = 0.4f }
        col.addView(roomsBtn)

        status = text("", 15f, accent, bold = true).apply { setPadding(0, dp(14), 0, dp(6)) }
        col.addView(status)
        rooms = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(rooms)

        col.addView(section("고급 설정"))
        version = field("앱 버전", InputType.TYPE_CLASS_TEXT).apply { setText(prefs.getString("version", "26.10.0")) }
        xvc1 = field("X-VC 시드 1", InputType.TYPE_CLASS_TEXT).apply { setText(prefs.getString("xvc1", "ARTHUR")) }
        xvc2 = field("X-VC 시드 2", InputType.TYPE_CLASS_TEXT).apply { setText(prefs.getString("xvc2", "RUZ")) }
        col.addView(label("앱 버전")); col.addView(version)
        col.addView(label("X-VC 시드")); col.addView(xvc1); col.addView(xvc2)
        col.addView(button("체크인만 테스트 (계정 불필요)") { run("checkin", "체크인") })
        col.addView(text("기기 ID: ${deviceUuid().take(12)}…  이름: ${deviceName()}", 12f, dim).apply { setPadding(0, dp(8), 0, 0) })

        col.addView(section("서버 응답 원문"))
        raw = text("", 12f, fg).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            background = round(card, 10)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        col.addView(raw)
        col.addView(button("응답 복사 (토큰은 가려짐)") {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("kakaorust", raw.text))
            Toast.makeText(this, "복사했어요", Toast.LENGTH_SHORT).show()
        })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
            addView(col)
        })
    }

    // ---------- 동작 ----------

    private fun params(): JSONObject {
        prefs.edit()
            .putString("email", email.text.toString().trim())
            .putString("version", version.text.toString().trim())
            .putString("xvc1", xvc1.text.toString().trim())
            .putString("xvc2", xvc2.text.toString().trim())
            .apply()
        return JSONObject()
            .put("email", email.text.toString().trim())
            .put("password", password.text.toString())
            .put("uuid", deviceUuid())
            .put("deviceName", deviceName())
            .put("version", version.text.toString().trim())
            .put("osVersion", "10.0")
            .put("xvc1", xvc1.text.toString().trim())
            .put("xvc2", xvc2.text.toString().trim())
            .put("passcode", passcode.text.toString().trim())
            .put("permanent", true)
            .put("userId", userId)
            .put("accessToken", accessToken)
    }

    private fun background(label: String, action: String, p: JSONObject, done: (String) -> Unit) {
        if (busy) return
        busy = true
        status.text = "$label 중…"
        thread {
            val out = try { Core.call(action, p.toString()) } catch (t: Throwable) { "오류: $t" }
            ui.post { busy = false; done(out) }
        }
    }

    private fun run(action: String, label: String) {
        background(label, action, params()) { out ->
            raw.text = mask(out)
            status.text = "$label: " + explain(out)
        }
    }

    private fun doLogin(forced: Boolean) {
        val p = params().put("forced", forced)
        background("로그인", "login", p) { out ->
            raw.text = mask(out)
            val json = bodyJson(out)
            val st = json?.optInt("status", Int.MIN_VALUE) ?: Int.MIN_VALUE
            if (st == 0 && json != null) {
                userId = json.optLong("userId")
                accessToken = json.optString("access_token")
                status.text = "로그인 성공 ✓  (userId $userId)"
                roomsBtn.isEnabled = true; roomsBtn.alpha = 1f
                loadRooms()
            } else if (st == -101) {
                status.text = "다른 PC에 로그인되어 있어요. 강제 로그인할게요…"
                ui.postDelayed({ doLogin(true) }, 600)
            } else {
                status.text = "로그인: " + explain(out)
            }
        }
    }

    private fun loadRooms() {
        if (accessToken.isEmpty()) return
        background("채팅방 불러오기", "loco", params()) { out ->
            raw.text = mask(out)
            rooms.removeAllViews()
            if (!out.startsWith("OK")) {
                status.text = "채팅 서버: " + out.lineSequence().last()
                return@background
            }
            val arr = JSONArray(out.substringAfter('\n'))
            status.text = "채팅방 ${arr.length()}개 불러옴 ✓"
            for (i in 0 until arr.length()) {
                val r = arr.getJSONObject(i)
                val names = r.optJSONArray("names")
                val title = buildString {
                    if (names != null) for (j in 0 until names.length()) { if (j > 0) append(", "); append(names.getString(j)) }
                    if (isEmpty()) append(r.optString("kind"))
                }
                val unread = r.optInt("unread")
                rooms.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = round(card, 10)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) }
                    addView(text(if (unread > 0) "$title  ·  $unread" else title, 15f, fg, bold = true))
                    addView(text(r.optString("last").replace('\n', ' ').take(80), 13f, dim))
                })
            }
        }
    }

    // ---------- 응답 해석 ----------

    private fun bodyJson(out: String): JSONObject? =
        try { JSONObject(out.substringAfter('\n')) } catch (_: Exception) { null }

    private fun mask(s: String): String =
        s.replace(Regex("\"(access_token|refresh_token|autoLoginAccountId)\"\\s*:\\s*\"[^\"]*\""), "\"$1\":\"***\"")

    private fun explain(out: String): String {
        val json = bodyJson(out) ?: return out.lineSequence().firstOrNull() ?: out
        val st = json.optInt("status", Int.MIN_VALUE)
        val msg = when (st) {
            0 -> "성공"
            12 -> "비밀번호가 틀렸어요"
            30 -> "로그인 실패 (이메일/비밀번호 확인)"
            -100 -> "기기 등록 필요 → '인증번호 요청'을 누르세요"
            -101 -> "다른 기기에 로그인됨"
            -111 -> "인증번호가 틀렸어요"
            -112 -> "인증번호 요청 실패"
            -132 -> "허용되지 않은 기기 모델"
            -999 -> "버전 업그레이드 필요 (고급 설정의 앱 버전이 너무 낮음)"
            -997, 27 -> "계정 제한됨"
            -20, -30, -32 -> "요청이 너무 많아요. 잠시 후 다시"
            Int.MIN_VALUE -> "응답 형식이 달라요"
            else -> "알 수 없는 상태"
        }
        val server = json.optString("message").ifEmpty { json.optString("msg") }
        return "$msg (status $st)" + if (server.isNotEmpty()) "\n$server" else ""
    }

    // ---------- 기기 정보 ----------

    private fun deviceUuid(): String {
        prefs.getString("uuid", null)?.let { return it }
        val b = ByteArray(64).also { SecureRandom().nextBytes(it) }
        val u = Base64.encodeToString(b, Base64.NO_WRAP)
        prefs.edit().putString("uuid", u).apply()
        return u
    }

    private fun deviceName(): String = "DAMAN-" + Build.MODEL.replace(' ', '-').take(20)

    // ---------- 화면 부품 ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun round(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun label(s: String) = text(s, 12f, dim).apply { setPadding(0, dp(10), 0, dp(2)) }

    private fun section(s: String) = text(s, 13f, dim, bold = true).apply { setPadding(0, dp(26), 0, dp(6)) }

    private fun field(hint: String, type: Int) = EditText(this).apply {
        this.hint = hint; inputType = type; textSize = 15f
        setTextColor(fg); setHintTextColor(dim)
        background = round(card, 10)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) }
    }

    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 15f
        setTextColor(Color.parseColor("#141414"))
        background = round(accent, 10)
        gravity = Gravity.CENTER
        stateListAnimator = null
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(48)).apply { topMargin = dp(10) }
        setOnClickListener { onClick() }
    }
}
