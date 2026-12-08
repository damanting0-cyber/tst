package com.handmouse

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.WindowManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 전면 카메라로 손을 추적하는 포그라운드 서비스.
 * 프레임마다 MediaPipe로 손 관절 21개를 찾고 → GestureEngine → CursorService(커서·터치)로 넘긴다.
 */
class HandTrackService : LifecycleService() {

    companion object {
        private const val TAG = "HandMouse"
        private const val CH = "handmouse"
        private const val NOTI_ID = 1
        const val ACTION_STOP = "com.handmouse.STOP"

        @Volatile
        var running = false
            private set

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, HandTrackService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, HandTrackService::class.java).setAction(ACTION_STOP))
        }
    }

    private lateinit var cameraExec: ExecutorService
    private var landmarker: HandLandmarker? = null
    private var provider: ProcessCameraProvider? = null
    private val engine = GestureEngine(1080, 2640)
    private var lastAspect = 0.75f
    private var lastTs = 0L

    override fun onCreate() {
        super.onCreate()
        cameraExec = Executors.newSingleThreadExecutor()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_STICKY

        val noti = buildNotification()
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(NOTI_ID, noti, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTI_ID, noti)
        }
        running = true
        try {
            setupLandmarker()
            setupCamera()
        } catch (e: Throwable) {
            Log.e(TAG, "시작 실패", e)
            stopSelf()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        provider?.unbindAll()
        CursorService.instance?.hideCursor()
        cameraExec.execute {
            landmarker?.close()
            landmarker = null
        }
        cameraExec.shutdown()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CH, "손 인식", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stopPi = PendingIntent.getService(
            this, 1,
            Intent(this, HandTrackService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openPi = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else Notification.Builder(this)
        return b.setSmallIcon(R.drawable.ic_stat_hand)
            .setContentTitle("손마우스 켜짐")
            .setContentText("양손 검지 끝을 맞대면 그 자리 클릭")
            .setContentIntent(openPi)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "끄기", stopPi).build())
            .build()
    }

    private fun setupLandmarker() {
        val base = BaseOptions.builder()
            .setModelAssetPath("hand_landmarker.task")
            .setDelegate(Delegate.CPU)
            .build()
        val opts = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(2)
            .setMinHandDetectionConfidence(0.5f)
            .setMinHandPresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setResultListener { result: HandLandmarkerResult, _ -> onResult(result) }
            .setErrorListener { e -> Log.e(TAG, "MediaPipe 오류", e) }
            .build()
        landmarker = HandLandmarker.createFromOptions(this, opts)
    }

    private fun setupCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val p = future.get()
            provider = p
            @Suppress("DEPRECATION")
            val rotation = (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(640, 480),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                            )
                        ).build()
                )
                .setTargetRotation(rotation)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(cameraExec) { img -> analyze(img) }
            p.unbindAll()
            p.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyze(img: ImageProxy) {
        try {
            val lm = landmarker ?: return
            val raw = img.toBitmap()
            // 화면 방향으로 돌리고, 전면 카메라라 좌우 반전(거울처럼)
            val m = Matrix().apply {
                postRotate(img.imageInfo.rotationDegrees.toFloat())
                postScale(-1f, 1f)
            }
            val bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, false)
            lastAspect = bmp.width.toFloat() / bmp.height
            var ts = SystemClock.uptimeMillis()
            if (ts <= lastTs) ts = lastTs + 1
            lastTs = ts
            lm.detectAsync(BitmapImageBuilder(bmp).build(), ts)
        } catch (e: Throwable) {
            Log.e(TAG, "프레임 처리 실패", e)
        } finally {
            img.close()
        }
    }

    private fun onResult(result: HandLandmarkerResult) {
        val cs = CursorService.instance ?: return
        val lms = result.landmarks()
        val hands = lms.map { pts ->
            GestureEngine.Hand(
                FloatArray(21) { pts[it].x() },
                FloatArray(21) { pts[it].y() },
            )
        }
        val (w, h) = cs.screenSize()
        engine.screenW = w
        engine.screenH = h
        val out = engine.update(hands, lastAspect, result.timestampMs())

        // 가상 손: 관절 21개를 화면 좌표로 (x,y 번갈아 42개)
        val handed = result.handedness()
        val screenHands = hands.mapIndexed { i, hd ->
            val key = handed.getOrNull(i)?.firstOrNull()?.categoryName() ?: "H$i"
            HandOverlayView.HandPts(key, FloatArray(42) { k ->
                if (k % 2 == 0) engine.toScreenX(hd.xs[k / 2]) else engine.toScreenY(hd.ys[k / 2])
            })
        }
        cs.showHands(screenHands, out)
        out.action?.let { cs.perform(it) }
    }
}
