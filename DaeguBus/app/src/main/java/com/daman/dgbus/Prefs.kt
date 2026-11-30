package com.daman.dgbus

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import org.json.JSONArray

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("dgbus", Context.MODE_PRIVATE)

    fun key(c: Context): String = sp(c).getString("key", "") ?: ""
    fun setKey(c: Context, k: String) = sp(c).edit().putString("key", k.trim()).apply()

    fun favorites(c: Context): List<Api.Route> {
        val arr = runCatching { JSONArray(sp(c).getString("favs", "[]")) }.getOrElse { JSONArray() }
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(Api.Route::fromJson) }
    }

    fun isFavorite(c: Context, id: String) = favorites(c).any { it.id == id }

    fun toggleFavorite(c: Context, r: Api.Route): Boolean {
        val list = favorites(c).toMutableList()
        val exists = list.removeAll { it.id == r.id }
        if (!exists) list.add(r)
        val arr = JSONArray().also { a -> list.forEach { a.put(it.toJson()) } }
        sp(c).edit().putString("favs", arr.toString()).apply()
        return !exists
    }
}

object KeyDialog {
    fun show(a: Activity, onSaved: () -> Unit) {
        val input = EditText(a).apply {
            hint = "인증키 붙여넣기"
            setText(Prefs.key(a))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
        }
        val pad = (20 * a.resources.displayMetrics.density).toInt()
        val box = LinearLayout(a).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(a)
            .setTitle("공공데이터 인증키")
            .setMessage(
                "공공데이터포털(data.go.kr)에서 아래 두 API를 활용신청한 뒤, " +
                    "마이페이지의 일반 인증키를 붙여넣어 주세요.\n\n" +
                    "· 국토교통부_(TAGO)_버스노선정보\n" +
                    "· 국토교통부_(TAGO)_버스위치정보\n\n" +
                    "발급 직후엔 1~2시간 지나야 작동할 수 있어요.",
            )
            .setView(box)
            .setPositiveButton("저장") { _, _ ->
                Prefs.setKey(a, input.text.toString())
                onSaved()
            }
            .setNeutralButton("포털 열기") { _, _ ->
                a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.data.go.kr/data/15098533/openapi.do")))
            }
            .setNegativeButton("닫기", null)
            .show()
    }
}
