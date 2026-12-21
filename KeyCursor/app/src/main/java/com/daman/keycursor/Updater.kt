package com.daman.keycursor

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 스스로 업데이트: GitHub 릴리스(keycursor-latest)의 빌드 번호가 지금 앱보다 크면 APK를 받아 설치.
 * 안드로이드 12+ 에서 이 앱이 설치한 앱을 다시 설치할 땐 확인 창 없이 조용히 끝날 수 있음 (기기에 따라 확인 창이 뜸).
 */
object Updater {
    private const val API = "https://api.github.com/repos/damanting0-cyber/tst/releases/tags/keycursor-latest"
    const val ACTION = "com.daman.keycursor.UPDATE_RESULT"

    class Info(val build: Long, val url: String)

    fun current(c: Context): Long =
        c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode

    /** 새 버전이 있으면 Info, 없으면 null. 인터넷 쓰므로 백그라운드 스레드에서 */
    fun latest(c: Context): Info? {
        val conn = URL(API).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8000; conn.readTimeout = 8000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            if (conn.responseCode != 200) return null
            val j = JSONObject(conn.inputStream.bufferedReader().readText())
            val build = Regex("build=(\\d+)").find(j.optString("body"))?.groupValues?.get(1)?.toLongOrNull() ?: return null
            val assets = j.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk")) {
                    return if (build > current(c)) Info(build, a.getString("browser_download_url")) else null
                }
            }
        } finally { conn.disconnect() }
        return null
    }

    fun canInstall(c: Context) = c.packageManager.canRequestPackageInstalls()

    /** ‘이 앱에서 설치’ 허용 화면 */
    fun askPermission(c: Context) {
        c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** 받아서 설치 요청. 백그라운드 스레드에서 */
    fun install(c: Context, info: Info, progress: (String) -> Unit) {
        val f = File(c.cacheDir, "update.apk")
        progress("내려받는 중…")
        val conn = URL(info.url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10000; conn.readTimeout = 20000
            conn.instanceFollowRedirects = true
            conn.inputStream.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        } finally { conn.disconnect() }
        progress("설치하는 중…")
        val pi = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(c.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            f.inputStream().use { i -> s.openWrite("KeyCursor.apk", 0, f.length()).use { o -> i.copyTo(o); s.fsync(o) } }
            val intent = Intent(ACTION).setPackage(c.packageName)
            val pend = PendingIntent.getBroadcast(c, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            s.commit(pend.intentSender)
        }
    }
}

/** 설치 결과 받기: 확인이 필요하면 확인 창 띄우기 */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val next = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                next?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            else -> {}   // 성공하면 앱이 새 버전으로 다시 시작됨
        }
    }
}
