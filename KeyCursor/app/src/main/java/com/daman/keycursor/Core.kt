package com.daman.keycursor

/**
 * Rust 두뇌(libkeycursor_core.so) 연결. 키 입력과 시간을 넘기고, 매 화면 [Frame]을 받음.
 * 서비스(펼친 화면)와 앱 안 연습 화면이 각각 하나씩 만들어 씀.
 */
class Core(w: Float, h: Float) {
    companion object {
        val loaded: Boolean = try { System.loadLibrary("keycursor_core"); true } catch (e: Throwable) { false }

        @JvmStatic external fun nativeNew(w: Float, h: Float): Long
        @JvmStatic external fun nativeFree(h: Long)
        @JvmStatic external fun nativeResize(h: Long, w: Float, hh: Float)
        @JvmStatic external fun nativeConfig(h: Long, sweepMs: Float, longMs: Int)
        @JvmStatic external fun nativeReset(h: Long)
        @JvmStatic external fun nativeTiltConfig(h: Long, method: Int, sens: Float, invert: Boolean)
        @JvmStatic external fun nativeTilt(h: Long, x: Float, y: Float, z: Float)
        @JvmStatic external fun nativeRecenter(h: Long)
        @JvmStatic external fun nativeKey(h: Long, key: Int, down: Boolean, t: Long): Boolean
        @JvmStatic external fun nativeTick(h: Long, t: Long): FloatArray?

        const val KEY_UP = 0
        const val KEY_DOWN = 1

        /** Rust의 메뉴 순서와 같아야 함 */
        val MENU = arrayOf(
            "뒤로", "홈", "최근 앱", "알림창", "아래로 스크롤", "위로 스크롤",
            "볼륨 +", "볼륨 −", "길게 누르기", "끌기", "일시정지", "기울기 기준 맞추기", "닫기"
        )
        val MENU_ICON = arrayOf("←", "⌂", "▢", "☰", "⇣", "⇡", "+", "−", "◉", "⤳", "Ⅱ", "◎", "✕")

        const val ITEM_BACK = 0; const val ITEM_HOME = 1; const val ITEM_RECENTS = 2
        const val ITEM_NOTIF = 3; const val ITEM_VOL_UP = 6; const val ITEM_VOL_DOWN = 7
    }

    private var h: Long = if (loaded) nativeNew(w, h) else 0L

    fun resize(w: Float, hh: Float) { if (h != 0L) nativeResize(h, w, hh) }
    fun config(sweepMs: Float, longMs: Int) { if (h != 0L) nativeConfig(h, sweepMs, longMs) }
    fun reset() { if (h != 0L) nativeReset(h) }
    /** method: 0 기울기, 1 스캔 / sens: 1.0 기본 */
    fun tiltConfig(method: Int, sens: Float, invert: Boolean) { if (h != 0L) nativeTiltConfig(h, method, sens, invert) }
    fun tilt(x: Float, y: Float, z: Float) { if (h != 0L) nativeTilt(h, x, y, z) }
    fun recenter() { if (h != 0L) nativeRecenter(h) }
    /** 돌려주는 값: 이 키를 먹었는지 (false면 원래 볼륨 동작) */
    fun key(k: Int, down: Boolean, t: Long): Boolean = if (h != 0L) nativeKey(h, k, down, t) else false
    fun tick(t: Long): Frame? = if (h != 0L) nativeTick(h, t)?.let { Frame.from(it) } else null
    fun free() { if (h != 0L) { nativeFree(h); h = 0L } }
}

enum class Mode { IDLE, SWEEP_X, SWEEP_Y, MENU, PAUSED }

class Act(val type: Int, val a: Float, val b: Float, val c: Float, val d: Float) {
    companion object {
        const val TAP = 1; const val LONG = 2; const val SWIPE = 3; const val GLOBAL = 4; const val HAPTIC = 5
        const val DOWN = 6; const val MOVE = 7; const val UP = 8
    }
}

class Frame(
    val mode: Mode, val lineX: Float, val lineY: Float, val curX: Float, val curY: Float,
    val menuIdx: Int, val holdNext: Boolean, val drag: Int, val dragX: Float, val dragY: Float,
    val hitX: Float, val hitY: Float, val hitAgo: Float,
    /** 0 기울기, 1 스캔 */
    val method: Int,
    /** 0 없음, 1 누르는 중, 2 끌기 잠금, 3 스크롤 */
    val finger: Int, val fx: Float, val fy: Float, val vx: Float, val vy: Float,
    val acts: List<Act>
) {
    val tilt get() = method == 0
    companion object {
        fun from(a: FloatArray): Frame? {
            if (a.size < 20) return null
            val n = a[19].toInt()
            val acts = ArrayList<Act>(n)
            var i = 20
            repeat(n) { if (i + 4 < a.size) acts.add(Act(a[i].toInt(), a[i + 1], a[i + 2], a[i + 3], a[i + 4])); i += 5 }
            return Frame(
                Mode.values()[a[0].toInt().coerceIn(0, 4)], a[1], a[2], a[3], a[4], a[5].toInt(),
                a[6] > 0.5f, a[7].toInt(), a[8], a[9], a[10], a[11], a[12],
                a[13].toInt(), a[14].toInt(), a[15], a[16], a[17], a[18], acts
            )
        }
    }
}
