package com.daman.brawlready

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.sqrt

/**
 * 브롤러 정보·초상화 특징 데이터.
 *  - 이름·역할·희귀도: Brawlify API (api.brawlapi.com/v1/brawlers)
 *  - 초상화: Brawlify CDN (cdn.brawlify.com/brawlers/borderless/{id}.png)
 * 앱에 그림을 넣지 않고, 처음 한 번 받아서 '특징값'(24x24 흑백 숫자)만 휴대폰에 저장해 씀.
 */
object BrawlerDb {

    data class Brawler(val id: Int, val name: String, val role: String, val rarity: String, val feat: FloatArray)

    private const val N = 24
    @Volatile var list: List<Brawler> = emptyList(); private set
    @Volatile var status = "브롤러 정보 준비 전"; private set
    @Volatile private var loading = false

    private val ROLE_KO = mapOf(
        "Damage Dealer" to "딜러", "Tank" to "탱커", "Support" to "서포터",
        "Controller" to "컨트롤러", "Assassin" to "암살자", "Marksman" to "저격수",
        "Artillery" to "투척수"
    )

    private fun cache(ctx: Context) = File(ctx.filesDir, "brawlers_v1.txt")

    /** 저장된 데이터가 있으면 읽고, 없으면 내려받음 (백그라운드 스레드에서 호출) */
    fun ensure(ctx: Context) {
        if (list.isNotEmpty() || loading) return
        loading = true
        try {
            val f = cache(ctx)
            if (f.exists()) {
                list = f.readLines().mapNotNull { parseLine(it) }
                if (list.size > 50) { status = "브롤러 ${list.size}명 준비됨"; return }
            }
            download(ctx)
        } catch (e: Throwable) {
            status = "브롤러 정보 받기 실패 (인터넷 확인)"
            CrashLog.write(ctx, "오류(브롤러정보)", e)
        } finally { loading = false }
    }

    private fun get(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 15000
        c.setRequestProperty("User-Agent", "BrawlReady-personal")
        return c.inputStream.use { it.readBytes() }
    }

    private fun download(ctx: Context) {
        status = "브롤러 정보 받는 중"
        val json = JSONObject(String(get("https://api.brawlapi.com/v1/brawlers")))
        val arr = json.getJSONArray("list")
        val out = ArrayList<Brawler>()
        val lines = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (!o.optBoolean("released", true)) continue
            val id = o.getInt("id")
            val name = o.getString("name")
            val role = o.optJSONObject("class")?.optString("name") ?: ""
            val rarity = o.optJSONObject("rarity")?.optString("name") ?: ""
            status = "초상화 받는 중 ${i + 1}/${arr.length()}"
            val feat = try {
                val bytes = get("https://cdn.brawlify.com/brawlers/borderless/$id.png")
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                featOfIcon(bmp).also { bmp.recycle() }
            } catch (e: Throwable) { continue }
            out.add(Brawler(id, name, ROLE_KO[role] ?: role, rarity, feat))
            lines.add(listOf(id, name, ROLE_KO[role] ?: role, rarity, feat.joinToString(",") { "%.3f".format(it) }).joinToString("|"))
        }
        cache(ctx).writeText(lines.joinToString("\n"))
        list = out
        status = "브롤러 ${out.size}명 준비됨"
        Log.i("BR", "brawler db ${out.size}")
    }

    private fun parseLine(s: String): Brawler? {
        val p = s.split("|")
        if (p.size < 5) return null
        val f = p[4].split(",").mapNotNull { it.toFloatOrNull() }.toFloatArray()
        if (f.size != N * N) return null
        return Brawler(p[0].toInt(), p[1], p[2], p[3], f)
    }

    /** 투명 배경을 검정으로 채운 뒤 특징값 */
    private fun featOfIcon(icon: Bitmap): FloatArray {
        val b = Bitmap.createBitmap(icon.width, icon.height, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(Color.BLACK); drawBitmap(icon, 0f, 0f, null) }
        return feat(b).also { b.recycle() }
    }

    /** 24x24 흑백으로 줄이고 평균 0, 표준편차 1로 맞춘 숫자들 (밝기·색조 차이에 덜 민감) */
    fun feat(src: Bitmap): FloatArray {
        val s = Bitmap.createScaledBitmap(src, N, N, true)
        val px = IntArray(N * N)
        s.getPixels(px, 0, N, 0, 0, N, N)
        if (s !== src) s.recycle()
        val v = FloatArray(N * N) {
            val c = px[it]
            0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
        }
        val mean = v.average().toFloat()
        var sd = 0f
        for (i in v.indices) { v[i] -= mean; sd += v[i] * v[i] }
        sd = sqrt(sd / v.size) + 1e-6f
        for (i in v.indices) v[i] /= sd
        return v
    }

    /** 초상화 한 칸 → 가장 닮은 브롤러 (확실할 때만) */
    fun match(portrait: Bitmap): Brawler? {
        val all = list
        if (all.isEmpty()) return null
        val w = portrait.width; val h = portrait.height
        val inner = Bitmap.createBitmap(portrait, (w * 0.07).toInt(), (h * 0.07).toInt(), (w * 0.86).toInt(), (h * 0.86).toInt())
        val q = feat(inner)
        inner.recycle()
        var best: Brawler? = null; var b1 = -9f; var b2 = -9f
        for (br in all) {
            var dot = 0f
            for (i in q.indices) dot += q[i] * br.feat[i]
            val sc = dot / q.size
            if (sc > b1) { b2 = b1; b1 = sc; best = br } else if (sc > b2) b2 = sc
        }
        // 충분히 닮았고, 2등과 차이가 클 때만 인정 (어둡게 덮인 초상화는 '모름')
        return if (b1 >= 0.6f && b1 - b2 >= 0.12f) best else null
    }
}
