package com.daman.coverbrowser

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * 설정 저장소. 전역 값 + "sites"(사이트별 덮어쓰기)를 JSON 하나로 보관.
 * 병합(전역 + 사이트 + 기본값)은 Rust 코어가 함.
 */
object Prefs {
    private var sp: SharedPreferences? = null
    var cfg = JSONObject()
        private set

    fun init(ctx: Context) {
        if (sp != null) return
        sp = ctx.applicationContext.getSharedPreferences("cb", Context.MODE_PRIVATE)
        cfg = try { JSONObject(sp!!.getString("cfg", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
    }

    private fun save() { sp?.edit()?.putString("cfg", cfg.toString())?.apply() }

    /** host 에 적용될 최종 설정 (기본값 포함). host 가 비면 전역. */
    fun eff(host: String = ""): JSONObject =
        try { JSONObject(Core.resolve(cfg.toString(), host)) } catch (e: Exception) { JSONObject() }

    fun put(key: String, value: Any, host: String? = null) {
        if (host == null) cfg.put(key, value) else site(host, true)!!.put(key, value)
        save()
    }

    fun remove(key: String, host: String? = null) {
        if (host == null) cfg.remove(key) else site(host, false)?.remove(key)
        save()
    }

    private fun site(host: String, create: Boolean): JSONObject? {
        var sites = cfg.optJSONObject("sites")
        if (sites == null) { if (!create) return null; sites = JSONObject(); cfg.put("sites", sites) }
        var o = sites.optJSONObject(host)
        if (o == null) { if (!create) return null; o = JSONObject(); sites.put(host, o) }
        return o
    }

    fun siteHas(host: String, key: String): Boolean = site(host, false)?.has(key) == true
    fun siteRaw(host: String, key: String): String = site(host, false)?.optString(key, "") ?: ""
    fun clearSite(host: String) { cfg.optJSONObject("sites")?.remove(host); save() }
    fun sites(): List<String> {
        val o = cfg.optJSONObject("sites") ?: return emptyList()
        val l = ArrayList<String>(); val it = o.keys(); while (it.hasNext()) l.add(it.next()); l.sort(); return l
    }

    /** 설정 통째로 내보내기/가져오기 (클립보드) */
    fun exportJson(): String = cfg.toString(2)
    fun importJson(text: String): Boolean = try {
        cfg = JSONObject(text); save(); true
    } catch (e: Exception) { false }

    // 열려 있던 탭 기억
    fun saveTabs(urls: List<String>, cur: Int) {
        sp?.edit()?.putString("tabs", JSONArray(urls).toString())?.putInt("cur", cur)?.apply()
    }
    fun loadTabs(): Pair<List<String>, Int> {
        val s = sp ?: return Pair(emptyList(), 0)
        return try {
            val a = JSONArray(s.getString("tabs", "[]"))
            Pair(List(a.length()) { a.getString(it) }, s.getInt("cur", 0))
        } catch (e: Exception) { Pair(emptyList(), 0) }
    }
}

/** 사이트 설정의 키: www./m. 을 떼서 하위 도메인 전체에 적용되게 */
fun siteKey(host: String): String = host.lowercase().removePrefix("www.").removePrefix("m.")
