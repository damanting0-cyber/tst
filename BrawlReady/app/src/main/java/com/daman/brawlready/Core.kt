package com.daman.brawlready

import android.graphics.Bitmap

/**
 * Rust 두뇌(libbrawl_core.so) 연결. 화면을 넘기면 게임 상태·부쉬 안 여부·이동 방향·경로 등을 돌려줌.
 * 한 번에 한 화면만 넘기도록 잠금.
 */
object Core {
    val loaded: Boolean = try { System.loadLibrary("brawl_core"); true } catch (e: Throwable) { false }

    @JvmStatic external fun nativeNew(): Long
    @JvmStatic external fun nativeFree(h: Long)
    @JvmStatic external fun nativeReset(h: Long)
    @JvmStatic external fun nativePalette(h: Long, bush: IntArray, wall: IntArray)
    @JvmStatic external fun nativeDetections(h: Long, dets: FloatArray, now: Long)
    @JvmStatic external fun nativeSkip(h: Long, x0: Float, y0: Float, x1: Float, y1: Float)
    @JvmStatic external fun nativeMaps(h: Long, text: String): Int
    @JvmStatic external fun nativeMapName(h: Long): String
    @JvmStatic external fun nativeUpdate(h: Long, px: IntArray, w: Int, hgt: Int, now: Long, keepPct: Int): FloatArray

    private val lock = Any()
    private var handle = 0L
    private var buf = IntArray(0)

    private fun h(): Long { if (handle == 0L && loaded) handle = nativeNew(); return handle }

    fun palette(bush: IntArray, wall: IntArray) = synchronized(lock) { if (loaded) nativePalette(h(), bush, wall) }
    /** 쇼다운 맵 칸 지도 넘기기 → 읽은 맵 수 */
    fun maps(text: String): Int = synchronized(lock) { if (loaded) nativeMaps(h(), text) else 0 }
    /** 지금 게임의 맵 이름 (아직 모르면 "") */
    fun mapName(): String = synchronized(lock) { if (loaded && handle != 0L) nativeMapName(handle) else "" }
    var mapCount = 0
    /** 두뇌가 보지 말아야 할 곳 (넘기는 그림 좌표) */
    fun skip(x0: Float, y0: Float, x1: Float, y1: Float) = synchronized(lock) { if (loaded) nativeSkip(h(), x0, y0, x1, y1) }
    /** 인식 모델 결과 넘기기 ([종류,x0,y0,x1,y1,확신도] 반복, update 에 넘긴 프레임 좌표) */
    fun detections(arr: FloatArray, now: Long) = synchronized(lock) { if (loaded) nativeDetections(h(), arr, now) }

    fun reset() = synchronized(lock) { if (loaded && handle != 0L) nativeReset(handle) }

    enum class State { UNKNOWN, LOBBY, MATCHMAKING, BATTLE, RESULT, OVER }

    val MODE_TEXT = arrayOf(
        "대기", "기다리는 중", "부쉬로 이동 중", "부쉬 안에서 대기", "어서 움직이세요 → 부쉬 안에서 이동",
        "상대와 거리 벌리는 중", "상대와 거리 유지", "독구름 피하는 중", "부쉬 찾는 중"
    )

    class Result(
        val state: State, val inBush: Boolean, val dir: Double?, val selfX: Float, val selfY: Float,
        val keep: Float, val mode: String, val play: Pair<Float, Float>?,
        val enemies: List<Pair<Float, Float>>, val path: List<Pair<Float, Float>>,
        val bushCells: List<FloatArray>, val gasCells: List<FloatArray>, val bushEdges: List<FloatArray>,
        /** 미리 짠 조이스틱 순서 (각도 라디안, 초), 지금 몇 번째 구간, 그 구간 남은 초 */
        val plan: List<Pair<Float, Float>> = emptyList(), val planIdx: Int = 0, val planLeft: Float = 0f, val afk: Boolean = false,
        /** 지나온 길 (화면 좌표) */
        val trail: List<Pair<Float, Float>> = emptyList(),
        /** 독구름이 맵 가장자리에서 들어온 예상 칸 수 (맵 모르면 -1) */
        val gasDepth: Float = -1f
    )

    /** 화면 한 장 → 결과. scale: 넘긴 그림이 실제 화면보다 작으면 그 배율 (좌표를 실제 화면 기준으로 돌려줌) */
    fun update(bmp: Bitmap, now: Long, keepPct: Int, scale: Float): Result? {
        if (!loaded) return null
        val a = synchronized(lock) {
            val n = bmp.width * bmp.height
            if (buf.size != n) buf = IntArray(n)
            bmp.getPixels(buf, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            nativeUpdate(h(), buf, bmp.width, bmp.height, now, keepPct)
        }
        if (a.size < 11) return null
        var i = 10
        fun pts(): List<Pair<Float, Float>> { val n = a[i++].toInt(); return List(n) { (a[i++] * scale) to (a[i++] * scale) } }
        fun rects(): List<FloatArray> { val n = a[i++].toInt(); return List(n) { FloatArray(4) { a[i++] * scale } } }
        val enemies = pts(); val path = pts(); val bush = rects(); val gas = rects()
        val edges = if (i < a.size) rects() else emptyList()
        var plan = emptyList<Pair<Float, Float>>(); var pIdx = 0; var pLeft = 0f; var afk = false
        if (i < a.size) {
            val n = a[i++].toInt(); plan = List(n) { a[i++] to a[i++] }
            if (i + 2 < a.size) { pIdx = a[i++].toInt(); pLeft = a[i++]; afk = a[i++] > 0.5f }
        }
        var trail = emptyList<Pair<Float, Float>>()
        if (i < a.size) { val n = a[i++].toInt(); trail = List(n) { (a[i++] * scale) to (a[i++] * scale) } }
        val gasDepth = if (i < a.size) a[i++] else -1f
        return Result(
            State.values()[a[0].toInt().coerceIn(0, 5)], a[1] > 0.5f, if (a[2] > 0.5f) a[3].toDouble() else null,
            a[4] * scale, a[5] * scale, a[6] * scale, MODE_TEXT[a[7].toInt().coerceIn(0, MODE_TEXT.size - 1)],
            if (a[8] >= 0) (a[8] * scale) to (a[9] * scale) else null, enemies, path, bush, gas, edges,
            plan, pIdx, pLeft, afk, trail, gasDepth
        )
    }
}
