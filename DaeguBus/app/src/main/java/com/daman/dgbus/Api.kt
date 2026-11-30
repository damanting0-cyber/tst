package com.daman.dgbus

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 국토교통부 TAGO 버스 API (대구 도시코드 22).
 * - 버스노선정보: BusRouteInfoInqireService
 * - 버스위치정보: BusLcInfoInqireService
 */
object Api {
    private const val BASE = "https://apis.data.go.kr/1613000"
    private const val CITY = "22"

    data class Route(
        val id: String, val no: String, val type: String,
        val start: String, val end: String, val first: String, val last: String,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("id", id).put("no", no).put("type", type)
            .put("start", start).put("end", end).put("first", first).put("last", last)

        companion object {
            fun fromJson(o: JSONObject) = Route(
                o.optString("id"), o.optString("no"), o.optString("type"),
                o.optString("start"), o.optString("end"),
                o.optString("first"), o.optString("last"),
            )
        }
    }

    data class Stop(val id: String, val name: String, val ord: Int, val no: String, val updown: String)
    data class Bus(val vehicleNo: String, val ord: Int, val nodeId: String, val nodeName: String)

    class ApiException(msg: String) : Exception(msg)

    fun searchRoutes(key: String, routeNo: String): List<Route> =
        get(
            "BusRouteInfoInqireService/getRouteNoList", key,
            mapOf("routeNo" to routeNo, "numOfRows" to "100", "pageNo" to "1"),
        ).map {
            Route(
                it.optString("routeid"), it.optString("routeno"), it.optString("routetp"),
                it.optString("startnodenm"), it.optString("endnodenm"),
                fmtTime(it.optString("startvehicletime")), fmtTime(it.optString("endvehicletime")),
            )
        }.sortedWith(compareBy({ it.no.length }, { it.no }))

    fun stops(key: String, routeId: String): List<Stop> =
        get(
            "BusRouteInfoInqireService/getRouteAcctoThrghSttnList", key,
            mapOf("routeId" to routeId, "numOfRows" to "500", "pageNo" to "1"),
        ).map {
            Stop(
                it.optString("nodeid"), it.optString("nodenm"),
                it.optString("nodeord").toIntOrNull() ?: 0,
                it.optString("nodeno"), it.optString("updowncd"),
            )
        }.sortedBy { it.ord }

    fun buses(key: String, routeId: String): List<Bus> =
        get(
            "BusLcInfoInqireService/getRouteAcctoBusLcList", key,
            mapOf("routeId" to routeId, "numOfRows" to "200", "pageNo" to "1"),
        ).map {
            Bus(
                it.optString("vehicleno"),
                it.optString("nodeord").toIntOrNull() ?: -1,
                it.optString("nodeid"), it.optString("nodenm"),
            )
        }

    fun message(e: Throwable): String = when (e) {
        is ApiException -> e.message ?: "오류"
        is java.net.UnknownHostException -> "인터넷 연결을 확인해 주세요"
        is java.net.SocketTimeoutException -> "서버 응답이 늦어요. 잠시 후 다시 시도해 주세요"
        else -> "오류: ${e.javaClass.simpleName} ${e.message ?: ""}"
    }

    // 포털의 "Encoding" 키(%가 들어있음)와 "Decoding" 키 둘 다 받아준다.
    private fun encKey(key: String) =
        if (key.contains('%')) key else URLEncoder.encode(key, "UTF-8")

    private fun fmtTime(t: String): String =
        if (t.length >= 4 && t.all { it.isDigit() }) "${t.substring(0, 2)}:${t.substring(2, 4)}" else t

    private fun friendly(msg: String): String = when {
        msg.contains("SERVICE_KEY_IS_NOT_REGISTERED") ->
            "인증키가 아직 등록되지 않았어요. 발급 직후라면 1~2시간 뒤 다시 시도하고, 버스노선정보·버스위치정보 두 API 모두 활용신청했는지 확인해 주세요."
        msg.contains("LIMITED_NUMBER_OF_SERVICE_REQUESTS") -> "오늘 호출 한도를 넘었어요. 내일 다시 이용해 주세요."
        msg.contains("SERVICE_ACCESS_DENIED") -> "이 API에 대한 활용신청이 안 되어 있어요."
        else -> "API 오류: $msg"
    }

    private fun get(path: String, key: String, params: Map<String, String>): List<JSONObject> {
        val q = params.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        val url = URL("$BASE/$path?serviceKey=${encKey(key.trim())}&_type=json&cityCode=$CITY&$q")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 10000
        val body: String
        val code: Int
        try {
            code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            body = stream?.bufferedReader()?.use { it.readText() }?.trim() ?: ""
        } finally {
            conn.disconnect()
        }

        if (body.isEmpty()) throw ApiException("빈 응답 (HTTP $code)")
        if (body.startsWith("<")) {
            // 키 오류 등은 _type=json이어도 XML로 온다
            val msg = Regex("<returnAuthMsg>(.*?)</returnAuthMsg>").find(body)?.groupValues?.get(1)
                ?: Regex("<resultMsg>(.*?)</resultMsg>").find(body)?.groupValues?.get(1)
                ?: "HTTP $code"
            throw ApiException(friendly(msg))
        }
        if (!body.startsWith("{")) throw ApiException(friendly(body.take(80)))

        val root = JSONObject(body).optJSONObject("response") ?: throw ApiException("응답 형식 오류")
        val header = root.optJSONObject("header")
        val rc = header?.optString("resultCode").orEmpty()
        if (rc.isNotEmpty() && rc != "00" && rc != "0") {
            throw ApiException(friendly(header?.optString("resultMsg") ?: rc))
        }
        val items = root.optJSONObject("body")?.optJSONObject("items") ?: return emptyList()
        return when (val item = items.opt("item")) {
            is JSONArray -> (0 until item.length()).mapNotNull { item.optJSONObject(it) }
            is JSONObject -> listOf(item)
            else -> emptyList()
        }
    }
}
