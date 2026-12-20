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
        @JvmStatic external fun nativeKey(h: Long, key: Int, down: Boolean, t: Long): Boolean
        @JvmStatic external fun nativeTick(h: Long, t: Long): FloatArray?

        const val KEY_UP = 0
        const val KEY_DOWN = 1

        /** Rust의 메뉴 순서와 같아야 함 */
        val MENU = arrayOf(
            "아래로 스크롤", "위로 스크롤", "뒤로", "홈", "최근 앱", "알림창",
            "볼륨 +", "볼륨 −", "길게 누르기", "끌기", "일시정지", "닫기"
        )
        val MENU_ICON = arrayOf("⇣", "⇡", "←", "⌂", "▢", "☰", "+", "−", "◉", "⤳", "Ⅱ", "✕")

        const val ITEM_BACK = 2; const val ITEM_HOME = 3; const val ITEM_RECENTS = 4
        const val ITEM_NOTIF = 5; const val ITEM_VOL_UP = 6; const val ITEM_VOL_DOWN = 7
    }

    private var h: Long = if (loaded) nativeNew(w, h) else 0L

    fun resize(w: Float, hh: Float) { if (h != 0L) nativeResize(h, w, hh) }
    fun config(sweepMs: Float, longMs: Int) { if (h != 0L) nativeConfig(h, sweepMs, longMs) }
    fun reset() { if (h != 0L) nativeReset(h) }
    /** 돌려주는 값: 이 키를 먹었는지 (false면 원래 볼륨 동작) */
    fun key(k: Int, down: Boolean, t: Long): Boolean = if (h != 0L) nativeKey(h, k, down, t) else false
    fun tick(t: Long): Frame? = if (h != 0L) nativeTick(h, t)?.let { Frame.from(it) } else null
    fun free() { if (h != 0L) { nativeFree(h); h = 0L } }
}

enum class Mode { IDLE, SWEEP_X, SWEEP_Y, MENU, PAUSED }

class Act(val type: Int, val a: Float, val b: Float, val c: Float, val d: Float) {
    companion object { const val TAP = 1; const val LONG = 2; const val SWIPE = 3; const val GLOBAL = 4; const val HAPTIC = 5 }
}

class Frame(
    val mode: Mode, val lineX: Float, val lineY: Float, val curX: Float, val curY: Float,
    val menuIdx: Int, val holdNext: Boolean, val drag: Int, val dragX: Float, val dragY: Float,
    val hitX: Float, val hitY: Float, val hitAgo: Float, val acts: List<Act>
) {
    companion object {
        fun from(a: FloatArray): Frame? {
            if (a.size < 14) return null
            val n = a[13].toInt()
            val acts = ArrayList<Act>(n)
            var i = 14
            repeat(n) { if (i + 4 < a.size) acts.add(Act(a[i].toInt(), a[i + 1], a[i + 2], a[i + 3], a[i + 4])); i += 5 }
            return Frame(
                Mode.values()[a[0].toInt().coerceIn(0, 4)], a[1], a[2], a[3], a[4], a[5].toInt(),
                a[6] > 0.5f, a[7].toInt(), a[8], a[9], a[10], a[11], a[12], acts
            )
        }
    }
}
