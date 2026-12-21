package com.daman.keycursor

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast

/**
 * 핫스팟 켜기/끄기. 안드로이드는 일반 앱이 핫스팟을 직접 켜지 못하게 막아서,
 * 접근성으로 빠른 설정을 열고 '모바일 핫스팟' 버튼을 대신 눌러 줌.
 */
class Hotspot(private val svc: AccessibilityService) {
    companion object {
        const val ACTION = "com.daman.keycursor.HOTSPOT"
        private const val CHANNEL = "hotspot"
        private const val NOTE_ID = 1

        /** 알림창에 늘 있는 '핫스팟 켜기/끄기' 버튼 (커버 화면에서도 누를 수 있게) */
        fun showButton(c: Context) {
            val nm = c.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "핫스팟 버튼", NotificationManager.IMPORTANCE_LOW))
            val tap = PendingIntent.getBroadcast(c, 0, Intent(ACTION).setPackage(c.packageName),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val icon = Icon.createWithResource(c, R.drawable.ic_hotspot)
            val n = Notification.Builder(c, CHANNEL)
                .setSmallIcon(icon)
                .setContentTitle("키커서")
                .setContentText("눌러서 핫스팟 켜기/끄기")
                .setContentIntent(tap)
                .addAction(Notification.Action.Builder(icon, "핫스팟 켜기/끄기", tap).build())
                .setOngoing(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .build()
            try { nm.notify(NOTE_ID, n) } catch (_: Throwable) {}
        }

        fun hideButton(c: Context) {
            c.getSystemService(NotificationManager::class.java)?.cancel(NOTE_ID)
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var busy = false

    fun toggle() {
        if (busy) return
        busy = true
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
        main.postDelayed({ search(0) }, 900)
    }

    fun cancel() { main.removeCallbacksAndMessages(null); busy = false }

    /** 빠른 설정에서 찾고, 없으면 다음 장으로 넘겨 가며 최대 3장 */
    private fun search(page: Int) {
        val node = find()
        if (node != null && click(node)) {
            Log.i(KeyService.TAG, "핫스팟 버튼 누름 (${page + 1}장)")
            finish("핫스팟 버튼을 눌렀어요", 1200)
            return
        }
        if (page < 3 && swipeToNextPage()) main.postDelayed({ search(page + 1) }, 700)
        else finish("빠른 설정에서 ‘모바일 핫스팟’을 못 찾았어요. 빠른 설정 편집에서 추가해 주세요", 0)
    }

    private fun finish(msg: String, delay: Long) {
        main.postDelayed({
            if (Build.VERSION.SDK_INT >= 31) svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            else svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            Toast.makeText(svc, msg, Toast.LENGTH_LONG).show()
            busy = false
        }, delay)
    }

    private fun roots(): List<AccessibilityNodeInfo> {
        val list = svc.windows.mapNotNull { it.root }
        return list.ifEmpty { listOfNotNull(svc.rootInActiveWindow) }
    }

    private fun find(): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.addAll(roots())
        var seen = 0
        while (queue.isNotEmpty() && seen++ < 3000) {
            val n = queue.removeFirst()
            if (n.isVisibleToUser && isTile(n)) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    private fun isTile(n: AccessibilityNodeInfo): Boolean {
        if (n.packageName == svc.packageName) return false
        val s = "${n.text ?: ""} ${n.contentDescription ?: ""}".lowercase()
        // 우리 알림·타일('켜기/끄기')은 제외
        if (s.contains("켜기/끄기") || s.contains("키커서")) return false
        return s.contains("핫스팟") || s.contains("hotspot")
    }

    private fun click(start: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = start
        var up = 0
        while (n != null && up++ < 4) {
            if (n.isClickable) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            n = n.parent
        }
        return false
    }

    private fun swipeToNextPage(): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.addAll(roots().filter { it.packageName == "com.android.systemui" })
        var seen = 0
        val r = Rect()
        while (queue.isNotEmpty() && seen++ < 3000) {
            val n = queue.removeFirst()
            if (n.isScrollable && n.isVisibleToUser) {
                n.getBoundsInScreen(r)
                if (r.width() > r.height() / 3 && n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return false
    }
}

/** 빠른 설정에 추가할 수 있는 키커서 타일 */
class HotspotTile : TileService() {
    override fun onClick() {
        super.onClick()
        if (KeyService.running) sendBroadcast(Intent(Hotspot.ACTION).setPackage(packageName))
        else Toast.makeText(this, "접근성에서 키커서를 먼저 켜 주세요", Toast.LENGTH_LONG).show()
    }
}
