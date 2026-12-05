package com.daman.brawlready

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 튕김(크래시)·오류를 파일에 남겨 앱 첫 화면에서 볼 수 있게 함 */
object CrashLog {
    private var installed = false

    private fun file(ctx: Context) = File(ctx.filesDir, "crash.txt")

    fun install(ctx: Context) {
        if (installed) return
        installed = true
        val app = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            write(app, "튕김", e)
            prev?.uncaughtException(t, e)
        }
    }

    fun write(ctx: Context, kind: String, e: Throwable) {
        runCatching {
            val sw = StringWriter()
            e.printStackTrace(PrintWriter(sw))
            val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA).format(Date())
            val f = file(ctx)
            val old = if (f.exists()) f.readText().takeLast(6000) else ""
            android.util.Log.e("BR", "ERR $kind: ${sw.toString().take(600)}")
            f.writeText("[$time] $kind\n${sw.toString().take(2500)}\n\n$old")
        }
    }

    fun read(ctx: Context): String? =
        file(ctx).takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() }

    fun clear(ctx: Context) { file(ctx).delete() }
}
