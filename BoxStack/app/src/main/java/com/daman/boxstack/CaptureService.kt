package com.daman.boxstack

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Display
import kotlin.math.abs

/** 화면 공유 허용 창만 띄우는 투명 화면. 허용하면 CaptureService 시작 */
class CaptureActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == RESULT_OK && data != null) {
            startForegroundService(
                Intent(this, CaptureService::class.java)
                    .putExtra("code", resultCode).putExtra("data", data)
            )
        } else {
            AutoService.instance?.onCaptureEnded()
        }
        finish()
    }
}

/**
 * 화면을 1초에 최대 60번(화면 절반 크기로) 받아 두뇌에 넘기고,
 * 두뇌가 정한 시각에 정확히 탭하도록 AutoService에 예약한다.
 */
class CaptureService : Service() {

    companion object {
        @Volatile var running = false
        @Volatile var fps = 0
        /** 캡처 이미지 → 실제 화면 배율 */
        @Volatile var scale = 2f
        val brain = Brain()
        val rec = DebugRec()
    }

    private var thread: HandlerThread? = null
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startAsForeground()
            val code = intent?.getIntExtra("code", 0) ?: 0
            val data = intent?.getParcelableExtra("data", Intent::class.java)
            if (data == null || running) { if (!running) stopSelf(); return START_NOT_STICKY }
            start(code, data)
        } catch (e: Throwable) {
            Log.e("BOX", "capture start failed", e)
            AutoService.instance?.toast("화면 캡처 시작 실패: ${e.message}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("capture", "박스 자동쌓기", NotificationManager.IMPORTANCE_LOW)
        )
        val n = Notification.Builder(this, "capture")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("박스 자동쌓기")
            .setContentText("화면을 보면서 자동으로 쌓는 중")
            .setOngoing(true)
            .build()
        startForeground(9, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    private fun start(code: Int, data: Intent) {
        val t = HandlerThread("capture", Process.THREAD_PRIORITY_URGENT_DISPLAY).also { it.start() }
        thread = t
        val h = Handler(t.looper)

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = mpm.getMediaProjection(code, data)
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { main.post { stopSelf() } }
        }, h)

        val dm = getSystemService(DisplayManager::class.java)
        val disp = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val real = android.graphics.Point()
        @Suppress("DEPRECATION") disp.getRealSize(real)
        val w = (real.x / 2).coerceAtLeast(2)
        val hgt = (real.y / 2).coerceAtLeast(2)
        scale = real.x.toFloat() / w
        val r = ImageReader.newInstance(w, hgt, PixelFormat.RGBA_8888, 4)
        reader = r
        r.setOnImageAvailableListener({ onFrame(it) }, h)
        display = mp.createVirtualDisplay(
            "boxstack", w, hgt, resources.displayMetrics.densityDpi / 2,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, h
        )
        brain.reset()
        running = true
        Log.i("BOX", "capture started ${w}x$hgt scale=$scale")
        main.post { AutoService.instance?.onCaptureStarted() }
    }

    private var rawFrames = 0
    private var rateT0 = 0L
    private var lastT = 0.0
    private var frameMs = 16.7

    private fun onFrame(r: ImageReader) {
        val img = try { r.acquireLatestImage() } catch (e: Throwable) { null } ?: return
        try {
            val nowMs = SystemClock.uptimeMillis().toDouble()
            // 화면이 만들어진 시각 (uptime과 같은 시계). 이상하면 도착 시각 사용
            var tMs = img.timestamp / 1_000_000.0
            if (abs(tMs - nowMs) > 500) tMs = nowMs
            if (lastT > 0) {
                val d = tMs - lastT
                if (d in 4.0..100.0) frameMs = frameMs * 0.9 + d * 0.1
            }
            lastT = tMs
            rawFrames++
            val nowL = nowMs.toLong()
            if (nowL - rateT0 >= 1000) { fps = (rawFrames * 1000 / (nowL - rateT0)).toInt(); rawFrames = 0; rateT0 = nowL }

            if (AutoService.instance?.active != true) return
            val plane = img.planes[0]
            val tap = brain.process(
                plane.buffer, img.width, img.height, plane.rowStride, plane.pixelStride,
                tMs, nowMs, frameMs
            )
            if (tap != null) {
                AutoService.instance?.scheduleTap(tap.atMs)
                rec.onTap(tap.atMs.toDouble(), brain.lastInfo)
            }
            rec.add(plane.buffer, img.width, img.height, plane.rowStride, plane.pixelStride, tMs, brain.moverX, brain.targetX)
            rec.maybeDump(this, nowMs)
        } catch (e: Throwable) {
            Log.e("BOX", "frame", e)
        } finally {
            img.close()
        }
    }

    override fun onDestroy() {
        running = false
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { display?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.stop() }
        thread?.quitSafely()
        main.post { AutoService.instance?.onCaptureEnded() }
        super.onDestroy()
    }
}
