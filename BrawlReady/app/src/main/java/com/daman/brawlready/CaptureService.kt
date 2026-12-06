package com.daman.brawlready

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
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
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager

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
            ReadyService.instance?.onCaptureEnded(denied = true)
        }
        finish()
    }
}

/**
 * 화면 녹화 방식(MediaProjection)으로 1초에 최대 약 30번 화면을 받아 상대 위치를 실시간 감지.
 * 처리량을 줄이려고 화면을 절반 크기로 받음.
 */
class CaptureService : Service() {

    companion object {
        @Volatile var running = false
        /** 게임 화면이 실제로 바뀐 횟수/초 */
        @Volatile var fps = 0
        private const val MIN_FRAME_MS = 33L
    }

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var lastFrame = 0L
    private var scale = 2f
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
            CrashLog.write(this, "오류(실시간캡처)", e)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("capture", "실시간 상대 표시", NotificationManager.IMPORTANCE_LOW)
        )
        val n = Notification.Builder(this, "capture")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("브롤 준비")
            .setContentText("상대 위치를 실시간으로 표시하는 중")
            .setOngoing(true)
            .build()
        startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    private fun start(code: Int, data: Intent) {
        val t = HandlerThread("capture").also { it.start() }
        thread = t
        val h = Handler(t.looper)
        handler = h

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = mpm.getMediaProjection(code, data)
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { main.post { stopSelf() } }
        }, h)

        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val b = wm.currentWindowMetrics.bounds
        val w = (b.width() / 2).coerceAtLeast(2)
        val hgt = (b.height() / 2).coerceAtLeast(2)
        scale = b.width().toFloat() / w
        val r = ImageReader.newInstance(w, hgt, PixelFormat.RGBA_8888, 2)
        reader = r
        r.setOnImageAvailableListener({ onFrame(it) }, h)
        display = mp.createVirtualDisplay(
            "brawlready", w, hgt, resources.displayMetrics.densityDpi / 2,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, h
        )
        running = true
        Log.i("BR", "realtime capture started ${w}x$hgt")
        main.post { ReadyService.instance?.onCaptureStarted() }
    }

    private var frames = 0
    private var rawFrames = 0
    private var rawT0 = 0L
    private var rateT0 = 0L

    private fun onFrame(r: ImageReader) {
        val img = try { r.acquireLatestImage() } catch (e: Throwable) { null } ?: return
        val now = SystemClock.uptimeMillis()
        rawFrames++
        if (now - rawT0 >= 1000) { fps = (rawFrames * 1000 / (now - rawT0)).toInt(); rawFrames = 0; rawT0 = now }
        if (now - lastFrame < MIN_FRAME_MS) { img.close(); return }
        lastFrame = now
        var bmp: Bitmap? = null
        try {
            val plane = img.planes[0]
            val px = plane.pixelStride
            val rowPx = plane.rowStride / px
            val full = Bitmap.createBitmap(rowPx, img.height, Bitmap.Config.ARGB_8888)
            full.copyPixelsFromBuffer(plane.buffer)
            bmp = if (rowPx == img.width) full
                  else Bitmap.createBitmap(full, 0, 0, img.width, img.height).also { full.recycle() }
        } catch (e: Throwable) {
            CrashLog.write(this, "오류(프레임)", e)
        } finally { img.close() }
        val b = bmp ?: return
        try {
            val foes = Detector.findEnemies(b).map { (x, y) -> (x * scale).toInt() to (y * scale).toInt() }
            val size = b.height * 0.10f * scale
            frames++
            if (now - rateT0 > 2000) { Log.i("BR", "realtime fps=${frames * 1000 / (now - rateT0).coerceAtLeast(1)} foes=$foes"); frames = 0; rateT0 = now }
            main.post { ReadyService.instance?.onRealtimeEnemies(foes, size) }
            if (ReadyService.instance?.anyOn() == true) {
                // Rust 두뇌에 화면을 넘김 (절반 크기 그대로, 좌표는 실제 화면 기준으로 되돌려 받음)
                Vision.submit(b, now)   // 모델은 따로 돌고 결과는 다음 화면부터 반영
                val keep = ReadyService.instance?.keepPct() ?: 30
                // 앱 패널 아래는 게임 화면이 가려져 있으니 두뇌가 안 보게 (실제 화면 좌표 → 넘긴 그림 좌표)
                val ov = ReadyService.instance?.overlayRect
                if (ov != null) Core.skip(ov[0] / scale, ov[1] / scale, ov[2] / scale, ov[3] / scale) else Core.skip(0f, 0f, 0f, 0f)
                Core.update(b, now, keep, scale)?.let { r -> main.post { ReadyService.instance?.onCoreResult(r) } }
            }
        } catch (e: Throwable) {
            CrashLog.write(this, "오류(실시간찾기)", e)
        } finally { b.recycle() }
    }

    override fun onDestroy() {
        running = false
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { display?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.stop() }
        thread?.quitSafely()
        main.post { ReadyService.instance?.onCaptureEnded(denied = false) }
        super.onDestroy()
    }
}
