package com.daman.coverbrowser

/** Rust 코어(libcover_core.so) 연결. 주소 해석·사이트별 설정·주입 스크립트·UA·광고 차단. */
object Core {
    val loaded: Boolean = try { System.loadLibrary("cover_core"); true } catch (e: Throwable) { false }

    @JvmStatic external fun nativeResolve(cfg: String, host: String): String
    @JvmStatic external fun nativeNormalize(input: String, cfg: String): String
    @JvmStatic external fun nativeHost(url: String): String
    @JvmStatic external fun nativeUserAgent(ua: String, eff: String): String
    @JvmStatic external fun nativePageScript(eff: String): String
    @JvmStatic external fun nativeUserScript(eff: String): String
    @JvmStatic external fun nativeSetBlock(text: String)
    @JvmStatic external fun nativeIsBlocked(host: String): Boolean

    fun resolve(cfg: String, host: String): String = if (loaded) nativeResolve(cfg, host) else "{}"
    fun normalize(input: String, cfg: String): String = if (loaded) nativeNormalize(input, cfg) else input
    fun host(url: String): String = if (loaded) nativeHost(url) else ""
    fun userAgent(ua: String, eff: String): String = if (loaded) nativeUserAgent(ua, eff) else ua
    fun pageScript(eff: String): String = if (loaded) nativePageScript(eff) else ""
    fun userScript(eff: String): String = if (loaded) nativeUserScript(eff) else ""
    fun setBlock(text: String) { if (loaded) nativeSetBlock(text) }
    fun isBlocked(host: String): Boolean = loaded && nativeIsBlocked(host)
}
