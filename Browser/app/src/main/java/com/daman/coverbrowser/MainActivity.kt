package com.daman.coverbrowser

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import org.json.JSONObject
import java.io.ByteArrayInputStream
import kotlin.math.max
import kotlin.math.min

class Tab(val web: WebView) {
    var url = ""
    var title = ""
    var progress = 100
    var pending: String? = null
    var adblock = false
    var eff: JSONObject? = null
    var host = ""
}

/**
 * 커버 브라우저: 화면 전체를 웹페이지에 쓰고, 주소창은 필요할 때만 떠오르는 오버레이.
 * 페이지/사이트별 설정은 Rust 코어(Core)가 병합·해석.
 */
class MainActivity : Activity() {
    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT

    private lateinit var root: FrameLayout
    private lateinit var holder: FrameLayout
    private lateinit var progressView: View
    private lateinit var fsHost: FrameLayout
    private lateinit var pal: Pal
    private var cfg = JSONObject()
    private val tabs = ArrayList<Tab>()
    private var cur = 0
    private var defaultUa = ""

    private var bar: LinearLayout? = null
    private var grip: FrameLayout? = null
    private var addr: EditText? = null
    private var reloadIcon: IconView? = null
    private var tabsIcon: IconView? = null
    private var barShown = true
    private val handler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable { hideBar() }

    private var customView: View? = null
    private var customCb: WebChromeClient.CustomViewCallback? = null
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var pendingPerm: PermissionRequest? = null
    private var openedSettings = false
    private var cutRects: List<android.graphics.Rect> = emptyList()
    private var dockH = 0
    private var imeB = 0

    // ───────── 생명주기 ─────────
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        window.setDecorFitsSystemWindows(false)
        val lp = window.attributes
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        window.attributes = lp
        defaultUa = WebSettings.getDefaultUserAgent(this)
        if (!Core.loaded) Toast.makeText(this, "Rust 코어를 불러오지 못했습니다", Toast.LENGTH_LONG).show()

        root = FrameLayout(this)
        holder = FrameLayout(this)
        root.addView(holder, FrameLayout.LayoutParams(MATCH, MATCH))
        progressView = View(this)
        root.addView(progressView, FrameLayout.LayoutParams(0, dp(2), Gravity.TOP))
        fsHost = FrameLayout(this)
        fsHost.setBackgroundColor(Color.BLACK)
        fsHost.visibility = View.GONE
        root.addView(fsHost, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        root.setOnApplyWindowInsetsListener { _, ins -> onInsets(ins); ins }
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> positionGrip(); layoutDock() }

        loadCfg()
        buildChrome()
        applyWindow()

        val saved = Prefs.loadTabs()
        if (cfg.optBoolean("restoreTabs", true) && saved.first.isNotEmpty()) {
            saved.first.take(12).forEach { openTab(it, false) }
            selectTab(saved.second)
        }
        val d = intent?.data
        if (d != null) openTab(d.toString())
        if (tabs.isEmpty()) openTab(cfg.optString("home", "https://www.google.com"))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.let { openTab(it.toString()); showBar() }
    }

    override fun onResume() {
        super.onResume()
        if (openedSettings) {
            openedSettings = false
            loadCfg(); buildChrome(); applyWindow()
            tabs.forEach { it.web.setBackgroundColor(pal.bg) }
            tabs.getOrNull(cur)?.let { t ->
                val changed = applySite(t, t.url.ifEmpty { "about:blank" })
                if (changed) t.web.reload() else inject(t, true)
            }
            refreshAddress(); updateTabsIcon()
        }
        tabs.getOrNull(cur)?.web?.onResume()
    }

    override fun onPause() {
        super.onPause()
        tabs.getOrNull(cur)?.web?.onPause()
        persistTabs()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        tabs.forEach { it.web.destroy() }
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyWindow()
    }

    private fun persistTabs() {
        if (tabs.isEmpty()) return
        Prefs.saveTabs(tabs.map { val u = it.pending ?: it.url; if (u.isEmpty()) "about:blank" else u }, cur)
    }

    private fun loadCfg() {
        cfg = Prefs.eff()
        pal = Pal.from(this)
    }

    // ───────── 창·여백 ─────────
    private fun isDock() = cfg.optString("barStyle", "dock") == "dock"

    private fun onInsets(ins: WindowInsets) {
        if (customView != null) { root.setPadding(0, 0, 0, 0); return }
        val sb = ins.getInsets(WindowInsets.Type.systemBars())
        val ime = ins.getInsets(WindowInsets.Type.ime())
        val cut = ins.getInsets(WindowInsets.Type.displayCutout())
        cutRects = ins.displayCutout?.boundingRects ?: emptyList()
        val imm = cfg.optBoolean("immersive", true)
        var l = if (imm) 0 else sb.left
        var t = if (imm) 0 else sb.top
        var r = if (imm) 0 else sb.right
        var b = if (imm) 0 else sb.bottom
        if (cfg.optString("cutout", "avoid") == "avoid") {
            l = max(l, cut.left); r = max(r, cut.right)
            // 독 바가 붙는 쪽은 통째로 비우지 않고, 바를 컷아웃 옆으로 비켜서 그림 (layoutDock)
            val dockBottom = isDock() && !barAtTop()
            val dockTop = isDock() && barAtTop()
            if (!dockBottom) b = max(b, cut.bottom)
            if (!dockTop) t = max(t, cut.top)
        }
        imeB = ime.bottom
        b = max(b, ime.bottom)
        root.setPadding(l, t, r, b)
        layoutDock()
    }

    /** 독 바 높이와, 컷아웃(카메라 구멍)이 걸리는 쪽 여백을 계산해서 적용 */
    private fun layoutDock() {
        val b = bar ?: return
        if (!isDock()) { updateReserve(); return }
        val base = dp(40 * (cfg.optInt("barScale", 100) / 100f))
        val fixed = cfg.optInt("dockHeight", 0)
        dockH = if (fixed > 0) dp(fixed) else base
        var lm = 0
        var rm = 0
        if (cfg.optString("cutout", "avoid") == "avoid" && root.width > 0 && root.height > 0 && imeB == 0) {
            val bottom = if (barAtTop()) root.paddingTop + dockH else root.height - root.paddingBottom
            val top = bottom - dockH
            for (rc in cutRects) {
                if (rc.bottom > top && rc.top < bottom) {
                    if (rc.centerX() < root.width / 2) lm = max(lm, rc.right) else rm = max(rm, root.width - rc.left)
                }
            }
            lm = max(0, lm - root.paddingLeft); rm = max(0, rm - root.paddingRight)
        }
        val lp = b.layoutParams as FrameLayout.LayoutParams
        if (lp.height != dockH || lp.leftMargin != lm || lp.rightMargin != rm) {
            lp.height = dockH; lp.leftMargin = lm; lp.rightMargin = rm
            b.layoutParams = lp
        }
        updateReserve()
    }

    private fun applyWindow() {
        window.decorView.setBackgroundColor(pal.bg)
        val c = window.insetsController
        if (c != null) {
            if (cfg.optBoolean("immersive", true) || customView != null) {
                c.hide(WindowInsets.Type.systemBars())
                c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                c.show(WindowInsets.Type.systemBars())
            }
            val light = if (pal.dark) 0 else (WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
            c.setSystemBarsAppearance(light, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        }
        if (cfg.optBoolean("keepScreen", false)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root.requestApplyInsets()
    }

    // ───────── 바(주소창) ─────────
    private fun withAlpha(color: Int, pct: Int): Int = (color and 0x00FFFFFF) or ((pct.coerceIn(0, 100) * 255 / 100) shl 24)

    private fun barAtTop() = cfg.optString("barPos", "bottom") == "top"
    private fun barMode() = cfg.optString("barMode", "auto")

    private fun buildChrome() {
        bar?.let { root.removeView(it) }
        grip?.let { root.removeView(it) }
        handler.removeCallbacks(hideRunnable)

        val dock = isDock()
        val sc = cfg.optInt("barScale", 100) / 100f
        val bh = dp(44 * sc)
        val ib = dp(40 * sc)
        val opacity = cfg.optInt("barOpacity", 92)

        val b = LinearLayout(this)
        b.orientation = LinearLayout.HORIZONTAL
        b.gravity = Gravity.CENTER_VERTICAL
        if (dock) {
            // 독: 화면 가장자리에 붙은 얇고 납작한 바 (옛 내비게이션 자리)
            b.background = roundBg(alphaColor(pal.surface, opacity), 0f)
            b.setPadding(dp(4), 0, dp(2), 0)
        } else {
            b.background = roundBg(alphaColor(pal.surface, opacity), bh / 2f, pal.line, 1)
            b.elevation = dp(6).toFloat()
            b.setPadding(dp(4), 0, dp(4), 0)
        }

        val back = IconView(this, IconView.BACK, pal)
        back.setOnClickListener { goBack() }
        back.setOnLongClickListener { if (tab().web.canGoForward()) tab().web.goForward(); true }
        reloadIcon = IconView(this, IconView.RELOAD, pal).also {
            it.setOnClickListener { val t = tab(); if (t.progress < 100) t.web.stopLoading() else t.web.reload() }
        }
        tabsIcon = IconView(this, IconView.TABS, pal).also { it.setOnClickListener { showTabs() } }
        val menu = IconView(this, IconView.MENU, pal)
        menu.setOnClickListener { showMenu() }

        val et = EditText(this)
        et.background = null
        et.setTextColor(pal.text)
        et.setHintTextColor(pal.sub)
        et.textSize = 14f * sc
        et.isSingleLine = true
        et.ellipsize = TextUtils.TruncateAt.END
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        et.imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        et.setSelectAllOnFocus(true)
        et.hint = "검색 또는 주소 입력"
        et.gravity = Gravity.CENTER_VERTICAL
        et.setPadding(dp(if (dock) 12 else 8), 0, dp(8), 0)
        et.setOnFocusChangeListener { _, has ->
            if (has) {
                handler.removeCallbacks(hideRunnable)
                tabs.getOrNull(cur)?.let { t -> et.setText(if (t.url == "about:blank") "" else t.url) }
                et.selectAll()
            } else {
                refreshAddress(); scheduleHide()
            }
        }
        et.setOnEditorActionListener { v, actionId, ev ->
            if (actionId == EditorInfo.IME_ACTION_GO || (ev != null && ev.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN)) {
                go(v.text.toString()); true
            } else false
        }
        addr = et

        if (!dock) b.addView(back, LinearLayout.LayoutParams(ib, ib))
        b.addView(et, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        b.addView(reloadIcon, LinearLayout.LayoutParams(ib, ib))
        if (!dock) b.addView(tabsIcon, LinearLayout.LayoutParams(ib, ib))
        b.addView(menu, LinearLayout.LayoutParams(ib, ib))

        val lp = FrameLayout.LayoutParams(MATCH, if (dock) dp(40 * sc) else bh)
        lp.gravity = (if (barAtTop()) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL
        if (!dock) lp.setMargins(dp(8), dp(8), dp(8), dp(8))
        root.addView(b, lp)
        bar = b

        // 그립: 바가 숨었을 때 화면 가장자리에 살짝 보이는 손잡이
        val gs = dp(cfg.optInt("gripSize", 44))
        val left = cfg.optString("gripSide", "right") == "left"
        val g = FrameLayout(this)
        val pill = View(this)
        pill.background = roundBg(pal.text, dp(3).toFloat())
        pill.alpha = cfg.optInt("gripOpacity", 40) / 100f
        val plp = FrameLayout.LayoutParams(dp(5), gs, Gravity.CENTER_VERTICAL or (if (left) Gravity.LEFT else Gravity.RIGHT))
        plp.leftMargin = dp(3); plp.rightMargin = dp(3)
        g.addView(pill, plp)
        g.setOnClickListener { showBar() }
        val glp = FrameLayout.LayoutParams(dp(28), max(gs + dp(24), dp(64)), Gravity.TOP or (if (left) Gravity.LEFT else Gravity.RIGHT))
        root.addView(g, glp)
        grip = g

        fsHost.bringToFront()
        barShown = true
        b.visibility = View.VISIBLE; b.alpha = 1f; b.translationY = 0f
        updateGripVisibility()
        updateTabsIcon()
        layoutDock()
        b.post { layoutDock() }
        scheduleHide()
    }

    private fun positionGrip() {
        val g = grip ?: return
        val usable = root.height - root.paddingTop - root.paddingBottom - g.height
        g.translationY = max(0, usable) * cfg.optInt("gripY", 55) / 100f
    }

    private fun updateGripVisibility() {
        val g = grip ?: return
        val show = cfg.optBoolean("grip", true) && !barShown && barMode() != "always" && customView == null
        g.visibility = if (show) View.VISIBLE else View.GONE
        positionGrip()
    }

    private fun updateReserve() {
        val lp = holder.layoutParams as FrameLayout.LayoutParams
        val dock = isDock()
        val h = if (dock) dockH else (bar?.height ?: 0) + dp(16)
        val reserve = barMode() == "always" && (dock || cfg.optBoolean("barReserve", false))
        lp.topMargin = if (reserve && barAtTop()) h else 0
        lp.bottomMargin = if (reserve && !barAtTop()) h else 0
        holder.layoutParams = lp
    }

    private fun showBar() {
        val b = bar ?: return
        barShown = true
        b.animate().cancel()
        b.visibility = View.VISIBLE
        b.animate().translationY(0f).alpha(1f).setDuration(160).start()
        updateGripVisibility()
        scheduleHide()
    }

    private fun hideBar() {
        val b = bar ?: return
        if (barMode() == "always" || addr?.hasFocus() == true || !barShown) return
        barShown = false
        val dist = (b.height + dp(24)) * (if (barAtTop()) -1 else 1)
        b.animate().cancel()
        b.animate().translationY(dist.toFloat()).alpha(0f).setDuration(160).withEndAction { if (!barShown) b.visibility = View.GONE }.start()
        updateGripVisibility()
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideRunnable)
        if (barMode() == "grip") handler.postDelayed(hideRunnable, cfg.optInt("barTimeout", 4) * 1000L)
    }

    private fun refreshAddress() {
        val e = addr ?: return
        if (e.hasFocus()) return
        val t = tabs.getOrNull(cur)
        e.setText(if (t == null) "" else display(t))
    }

    private fun display(t: Tab): String {
        val u = t.url
        if (u.isEmpty() || u == "about:blank") return ""
        val h = Core.host(u)
        val base = if (h.isNotEmpty()) h.removePrefix("www.") else u
        val warn = if (u.startsWith("http://")) "안전하지 않음 · " else ""
        return if (isDock() && t.title.isNotEmpty() && t.title != base) "$warn$base  ·  ${t.title}" else warn + base
    }

    private fun updateTabsIcon() { tabsIcon?.badge = tabs.size.toString() }

    private fun updateReloadIcon() {
        val t = tabs.getOrNull(cur) ?: return
        reloadIcon?.kindNow = if (t.progress < 100) IconView.STOP else IconView.RELOAD
    }

    private fun updateProgress() {
        val t = tabs.getOrNull(cur) ?: return
        val lp = progressView.layoutParams as FrameLayout.LayoutParams
        lp.width = (root.width - root.paddingLeft - root.paddingRight) * t.progress / 100
        progressView.setBackgroundColor(pal.accent)
        progressView.layoutParams = lp
        progressView.visibility = if (t.progress in 1..99) View.VISIBLE else View.GONE
    }

    private fun go(text: String) {
        val u = Core.normalize(text, Prefs.cfg.toString())
        hideKeyboard()
        addr?.clearFocus()
        load(tab(), u)
    }

    private fun hideKeyboard() {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(root.windowToken, 0)
    }

    private fun focusAddress() {
        showBar()
        val e = addr ?: return
        e.post {
            e.requestFocus()
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(e, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    // ───────── 탭 ─────────
    private fun tab(): Tab = tabs[cur]

    private fun openTab(url: String?, select: Boolean = true): Tab {
        val w = makeWebView()
        val t = Tab(w)
        w.tag = t
        tabs.add(t)
        if (select) selectTab(tabs.size - 1)
        if (url != null) { if (select) load(t, url) else t.pending = url; t.url = url }
        updateTabsIcon()
        return t
    }

    private fun selectTab(i: Int) {
        cur = i.coerceIn(0, tabs.size - 1)
        val t = tabs[cur]
        holder.removeAllViews()
        (t.web.parent as? ViewGroup)?.removeView(t.web)
        holder.addView(t.web, FrameLayout.LayoutParams(MATCH, MATCH))
        val p = t.pending
        if (p != null) { t.pending = null; load(t, p) }
        refreshAddress(); updateReloadIcon(); updateProgress()
        t.web.onResume()
    }

    private fun closeTab(i: Int) {
        val t = tabs.removeAt(i)
        holder.removeView(t.web)
        t.web.destroy()
        if (tabs.isEmpty()) {
            openTab(cfg.optString("home", "https://www.google.com"))
        } else {
            if (i < cur) cur--
            selectTab(min(cur, tabs.size - 1))
        }
        updateTabsIcon()
    }

    private fun goBack() {
        val t = tab()
        if (t.web.canGoBack()) t.web.goBack()
        else if (tabs.size > 1) closeTab(cur)
    }

    private fun load(t: Tab, url: String) {
        applySite(t, url)
        t.url = url
        t.web.loadUrl(url)
        if (t === tabs.getOrNull(cur)) refreshAddress()
    }

    /** 이 주소의 사이트 설정을 웹뷰에 적용. UA 가 바뀌었으면 true (다시 불러와야 함) */
    private fun applySite(t: Tab, url: String): Boolean {
        val host = Core.host(url)
        val eff = Prefs.eff(host)
        t.eff = eff; t.host = host
        val s = t.web.settings
        s.javaScriptEnabled = eff.optBoolean("js", true)
        s.textZoom = eff.optInt("textZoom", 100)
        val zoom = eff.optBoolean("zoom", true)
        s.setSupportZoom(zoom); s.builtInZoomControls = zoom; s.displayZoomControls = false
        CookieManager.getInstance().setAcceptThirdPartyCookies(t.web, eff.optBoolean("thirdCookies", true))
        t.adblock = eff.optBoolean("adblock", false)
        Core.setBlock(eff.optString("blockList", ""))
        val ua = Core.userAgent(defaultUa, eff.toString())
        if (s.userAgentString != ua) { s.userAgentString = ua; return true }
        return false
    }

    private fun inject(t: Tab, finished: Boolean) {
        val e = t.eff?.toString() ?: return
        t.web.evaluateJavascript(Core.pageScript(e), null)
        if (finished) {
            val us = Core.userScript(e)
            if (us.isNotBlank()) t.web.evaluateJavascript("(function(){try{\n$us\n}catch(e){console.error('[CB]',e)}})();", null)
        }
    }

    // ───────── 웹뷰 ─────────
    private fun makeWebView(): WebView {
        val w = WebView(this)
        w.setBackgroundColor(pal.bg)
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.setSupportMultipleWindows(true)
        s.javaScriptCanOpenWindowsAutomatically = true
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.allowFileAccess = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        CookieManager.getInstance().setAcceptCookie(true)
        w.webViewClient = Client()
        w.webChromeClient = Chrome()

        w.setDownloadListener { url, ua, cd, mime, _ ->
            try {
                val req = DownloadManager.Request(Uri.parse(url))
                req.setMimeType(mime)
                req.addRequestHeader("User-Agent", ua)
                CookieManager.getInstance().getCookie(url)?.let { req.addRequestHeader("Cookie", it) }
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                val name = URLUtil.guessFileName(url, cd, mime)
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
                toast("다운로드: $name")
            } catch (e: Exception) { toast("다운로드할 수 없습니다") }
        }

        // 위로 밀면 바 숨김 / 아래로 밀면 바 표시 (페이지 안쪽 스크롤에도 반응하도록 터치로 판단)
        var lastY = 0f
        var acc = 0f
        w.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastY = e.y; acc = 0f
                    if (barMode() == "grip" && barShown && addr?.hasFocus() != true) hideBar()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (barMode() == "auto") {
                        val dy = e.y - lastY; lastY = e.y
                        if (dy * acc < 0) acc = 0f
                        acc += dy
                        if (acc < -dp(28)) { hideBar(); acc = 0f }
                        else if (acc > dp(28)) { showBar(); acc = 0f }
                    }
                }
            }
            false
        }

        w.setOnLongClickListener { v -> onLongPress(v as WebView) }
        return w
    }

    private fun onLongPress(w: WebView): Boolean {
        val r = w.hitTestResult
        val extra = r.extra ?: return false
        return when (r.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> { linkDialog(extra, false); true }
            WebView.HitTestResult.IMAGE_TYPE -> { linkDialog(extra, true); true }
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                val h = Handler(Looper.getMainLooper()) { m ->
                    val link = m.data?.getString("url")
                    linkDialog(if (link.isNullOrEmpty()) extra else link, false)
                    true
                }
                w.requestFocusNodeHref(Message.obtain(h))
                true
            }
            else -> false
        }
    }

    private fun linkDialog(url: String, image: Boolean) {
        val items = ArrayList<String>(); val acts = ArrayList<() -> Unit>()
        items.add("새 탭에서 열기"); acts.add { openTab(url) }
        items.add("링크 복사"); acts.add { copy(url) }
        items.add("공유"); acts.add { share(url) }
        if (image) { items.add("이미지 저장"); acts.add { downloadUrl(url) } }
        dialog().setItems(items.toTypedArray()) { _, i -> acts[i]() }.show()
    }

    private fun downloadUrl(url: String) {
        try {
            val req = DownloadManager.Request(Uri.parse(url))
            CookieManager.getInstance().getCookie(url)?.let { req.addRequestHeader("Cookie", it) }
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            val name = URLUtil.guessFileName(url, null, null)
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
            toast("저장: $name")
        } catch (e: Exception) { toast("저장할 수 없습니다") }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
            val u = req.url.toString()
            val sch = req.url.scheme ?: ""
            if (sch != "http" && sch != "https" && sch != "about" && sch != "data" && sch != "blob" && sch != "javascript") {
                openExternal(u); return true
            }
            val t = view.tag as? Tab ?: return false
            if (req.isForMainFrame && (sch == "http" || sch == "https")) {
                val changed = applySite(t, u)
                if (changed && req.method == "GET") { view.loadUrl(u); return true }
            }
            return false
        }

        override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
            val t = view.tag as? Tab
            if (t != null && t.adblock && Core.isBlocked(req.url.host ?: "")) {
                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            }
            return null
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            val t = view.tag as? Tab ?: return
            t.url = url
            if (t.eff == null) applySite(t, url)
            inject(t, false)
            if (t === tabs.getOrNull(cur)) { refreshAddress(); updateReloadIcon() }
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            (view.tag as? Tab)?.let { inject(it, false) }
        }

        override fun onPageFinished(view: WebView, url: String) {
            val t = view.tag as? Tab ?: return
            t.url = url
            inject(t, true)
            if (t === tabs.getOrNull(cur)) { refreshAddress(); updateReloadIcon() }
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            val t = view.tag as? Tab ?: return
            t.url = url
            if (t === tabs.getOrNull(cur)) refreshAddress()
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            val t = view.tag as? Tab ?: return
            t.progress = newProgress
            if (t === tabs.getOrNull(cur)) { updateProgress(); updateReloadIcon() }
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            val t = view.tag as? Tab ?: return
            t.title = title ?: ""
            if (t === tabs.getOrNull(cur)) refreshAddress()
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            val block = (view.tag as? Tab)?.eff?.optBoolean("blockPopups", true) ?: true
            if (block && !isUserGesture) return false
            val nt = openTab(null, true)
            val transport = resultMsg.obj as WebView.WebViewTransport
            transport.webView = nt.web
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView) {
            val i = tabs.indexOfFirst { it.web === window }
            if (i >= 0) closeTab(i)
        }

        override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            fileCb?.onReceiveValue(null)
            fileCb = cb
            return try { startActivityForResult(params.createIntent(), 41); true } catch (e: Exception) { fileCb = null; false }
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (customView != null) { callback.onCustomViewHidden(); return }
            customView = view; customCb = callback
            fsHost.removeAllViews()
            fsHost.addView(view, FrameLayout.LayoutParams(MATCH, MATCH))
            fsHost.visibility = View.VISIBLE
            fsHost.bringToFront()
            applyWindow()
        }

        override fun onHideCustomView() { hideCustom() }

        override fun onPermissionRequest(request: PermissionRequest) {
            runOnUiThread {
                val res = request.resources.filter { it == PermissionRequest.RESOURCE_VIDEO_CAPTURE || it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }
                if (res.isEmpty()) { request.deny(); return@runOnUiThread }
                val need = ArrayList<String>()
                if (res.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) need.add(android.Manifest.permission.CAMERA)
                if (res.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) need.add(android.Manifest.permission.RECORD_AUDIO)
                val missing = need.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                if (missing.isEmpty()) request.grant(res.toTypedArray())
                else { pendingPerm = request; requestPermissions(missing.toTypedArray(), 77) }
            }
        }
    }

    private fun hideCustom() {
        if (customView == null) return
        fsHost.removeAllViews()
        fsHost.visibility = View.GONE
        customCb?.onCustomViewHidden()
        customView = null; customCb = null
        applyWindow()
        updateGripVisibility()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == 41) {
            fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
            fileCb = null
        } else super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == 77) {
            val r = pendingPerm; pendingPerm = null
            if (r != null) {
                if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                    r.grant(r.resources.filter { it == PermissionRequest.RESOURCE_VIDEO_CAPTURE || it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }.toTypedArray())
                } else r.deny()
            }
        } else super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    private fun openExternal(u: String) {
        try {
            if (u.startsWith("intent:")) {
                val i = Intent.parseUri(u, Intent.URI_INTENT_SCHEME)
                try {
                    i.addCategory(Intent.CATEGORY_BROWSABLE); i.component = null; i.selector = null
                    startActivity(i)
                } catch (e: Exception) {
                    val fb = i.getStringExtra("browser_fallback_url")
                    if (!fb.isNullOrEmpty()) load(tab(), fb) else toast("열 수 있는 앱이 없습니다")
                }
            } else {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
            }
        } catch (e: Exception) { toast("열 수 있는 앱이 없습니다") }
    }

    // ───────── 메뉴·대화상자 ─────────
    private fun dialog(): AlertDialog.Builder = AlertDialog.Builder(
        this,
        if (pal.dark) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
    )

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun copy(text: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("url", text))
        toast("복사했습니다")
    }

    private fun share(text: String) {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
    }

    private fun openSettings(host: String?) {
        openedSettings = true
        startActivity(Intent(this, SettingsActivity::class.java).apply { if (host != null) putExtra("host", siteKey(host)) })
    }

    private fun showMenu() {
        val t = tab()
        val host = t.host.ifEmpty { Core.host(t.url) }
        val labels = ArrayList<String>(); val acts = ArrayList<() -> Unit>()
        fun item(label: String, a: () -> Unit) { labels.add(label); acts.add(a) }

        if (isDock()) {
            item("뒤로 가기") { goBack() }
            item("탭 ${tabs.size}개 보기") { showTabs() }
        }
        item("새 탭") { openTab("about:blank"); focusAddress() }
        item("앞으로") { if (tab().web.canGoForward()) tab().web.goForward() }
        if (host.isNotEmpty()) {
            val desktop = Prefs.eff(host).optString("mode", "mobile") == "desktop"
            item(if (desktop) "이 사이트: 모바일 모드로" else "이 사이트: 데스크톱 모드로") { toggleDesktop(host) }
            item("이 사이트 설정") { openSettings(host) }
        }
        if (t.url.startsWith("http")) {
            item("링크 공유") { share(t.url) }
            item("링크 복사") { copy(t.url) }
        }
        item("홈으로") { load(tab(), cfg.optString("home", "https://www.google.com")) }
        val imm = cfg.optBoolean("immersive", true)
        item(if (imm) "상태바·내비게이션 바 보이기" else "전체화면(상태바 숨김)") {
            Prefs.put("immersive", !imm); loadCfg(); applyWindow()
        }
        item("전체 설정") { openSettings(null) }
        item("종료") { finish() }
        dialog().setItems(labels.toTypedArray()) { _, i -> acts[i]() }.show()
    }

    private fun toggleDesktop(host: String) {
        val now = Prefs.eff(host).optString("mode", "mobile")
        val next = if (now == "desktop") "mobile" else "desktop"
        Prefs.put("mode", next, siteKey(host))
        val t = tab()
        applySite(t, t.url)
        t.web.reload()
        toast(if (next == "desktop") "데스크톱 모드" else "모바일 모드")
    }

    private fun showTabs() {
        val names = tabs.mapIndexed { i, t ->
            val h = Core.host(t.pending ?: t.url).removePrefix("www.")
            val title = if (t.title.isNotEmpty()) t.title else if (h.isNotEmpty()) h else "새 탭"
            (if (i == cur) "● " else "    ") + title + (if (h.isNotEmpty() && h != title) "  ·  $h" else "")
        }.toTypedArray()
        dialog().setTitle("탭 ${tabs.size}개")
            .setItems(names) { _, i -> selectTab(i) }
            .setPositiveButton("새 탭") { _, _ -> openTab("about:blank"); focusAddress() }
            .setNeutralButton("현재 탭 닫기") { _, _ -> closeTab(cur) }
            .setNegativeButton("취소", null)
            .show()
    }

    // ───────── 키·뒤로가기 ─────────
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (cfg.optBoolean("volScroll", false) && customView == null &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) tab().web.pageUp(false) else tab().web.pageDown(false)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (cfg.optBoolean("volScroll", false) && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) return true
        return super.onKeyUp(keyCode, event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (customView != null) { hideCustom(); return }
        if (addr?.hasFocus() == true) { addr?.clearFocus(); hideKeyboard(); return }
        val t = tab()
        if (t.web.canGoBack()) t.web.goBack()
        else if (tabs.size > 1) closeTab(cur)
        else finish()
    }
}
