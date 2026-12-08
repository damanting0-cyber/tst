package com.handmouse

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import android.util.Size
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult

/**
 * 전면 카메라로 손 또는 눈을 추적하는 포그라운드 서비스.
 * - 손 모드: MediaPipe 손 21점 → GestureEngine (검지 까딱 클릭)
 * - 눈 모드: MediaPipe 얼굴 478점(홍채) → EyeEngine (한쪽 눈 감고 보기, 뜬 눈 깜빡 클릭)
 * 결과는 CursorService(가상 손·포인터 그리기 + 터치 넣기)로 넘긴다.
 */
class HandTrackService : LifecycleService() {

    companion object {
        private const val TAG = "HandMouse"
        private const val CH = "handmouse"
        private const val NOTI_ID = 1
        const val ACTION_STOP = "com.handmouse.STOP"

        const val MODE_HAND = "hand"
        const val MODE_EYE = "eye"

        @Volatile
        var running = false
            private set
        @Volatile
        var runningMode: String? = null
            private set

        fun mode(ctx: Context): String =
            GazeModel.prefs(ctx).getString("mode", MODE_HAND) ?: MODE_HAND

        fun setMode(ctx: Context, m: String) =
            GazeModel.prefs(ctx).edit().putString("mode", m).apply()

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, HandTrackService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, HandTrackService::class.java).setAction(ACTION_STOP))
        }
    }

    private var frames: CameraFrames? = null
    private var hands: HandLandmarker? = null
    private var face: FaceTracker? = null
    private val engine = GestureEngine(1080, 2640)
    private var eyeEngine: EyeEngine? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_STICKY

        var mode = mode(this)
        val model = if (mode == MODE_EYE) GazeModel.load(this) else null
        if (mode == MODE_EYE && model == null) mode = MODE_HAND // 학습 전이면 손 모드로

        val noti = buildNotification(mode)
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(NOTI_ID, noti, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTI_ID, noti)
        }
        running = true
        runningMode = mode
        try {
            @Suppress("DEPRECATION")
            val rotation = (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
            if (mode == MODE_EYE) {
                eyeEngine = EyeEngine(model!!, 1080, 2640)
                face = FaceTracker(this) { f, ts -> onFace(f, ts) }
                frames = CameraFrames(this, this, Size(1280, 960), rotation) { bmp, ts ->
                    face?.feed(bmp, ts, frames?.aspect ?: 0.75f)
                }
            } else {
                setupHands()
                frames = CameraFrames(this, this, Size(640, 480), rotation) { bmp, ts ->
                    hands?.detectAsync(BitmapImageBuilder(bmp).build(), ts)
                }
            }
            frames?.start()
        } catch (e: Throwable) {
            Log.e(TAG, "시작 실패", e)
            stopSelf()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        runningMode = null
        CursorService.instance?.hideCursor()
        val h = hands; val fc = face
        hands = null; face = null
        val f = frames
        frames = null
        if (f != null) f.stop { h?.close(); fc?.close() } else { h?.close(); fc?.close() }
        super.onDestroy()
    }

    private fun buildNotification(mode: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CH, "손마우스", NotificationManager.IMPORTANCE_LOW)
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
        val (title, body) = if (mode == MODE_EYE)
            "눈 모드 켜짐" to "한쪽 눈을 감고 보면 포인터, 뜬 눈을 깜빡하면 클릭"
        else
            "손 모드 켜짐" to "검지를 까딱하면 그 자리 클릭"
        return b.setSmallIcon(R.drawable.ic_stat_hand)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openPi)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "끄기", stopPi).build())
            .build()
    }

    // ───────── 손 모드 ─────────

    private fun setupHands() {
        val opts = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(
                BaseOptions.builder().setModelAssetPath("hand_landmarker.task").setDelegate(Delegate.CPU).build()
            )
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.5f)
            .setMinHandPresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setResultListener { result: HandLandmarkerResult, _ -> onHands(result) }
            .setErrorListener { e -> Log.e(TAG, "MediaPipe 오류", e) }
            .build()
        hands = HandLandmarker.createFromOptions(this, opts)
    }

    private fun onHands(result: HandLandmarkerResult) {
        val cs = CursorService.instance ?: return
        val hs = result.landmarks().map { pts ->
            GestureEngine.Hand(
                FloatArray(21) { pts[it].x() },
                FloatArray(21) { pts[it].y() },
            )
        }
        val (w, h) = cs.screenSize()
        engine.screenW = w
        engine.screenH = h
        val out = engine.update(hs, frames?.aspect ?: 0.75f, result.timestampMs())

        // 가상 손: 관절 21개를 화면 좌표로 (x,y 번갈아 42개)
        val handed = result.handedness()
        val screenHands = hs.mapIndexed { i, hd ->
            val key = handed.getOrNull(i)?.firstOrNull()?.categoryName() ?: "H$i"
            HandOverlayView.HandPts(key, FloatArray(42) { k ->
                if (k % 2 == 0) engine.toScreenX(hd.xs[k / 2]) else engine.toScreenY(hd.ys[k / 2])
            })
        }
        cs.showHands(screenHands, out)
        out.action?.let { cs.perform(it) }
    }

    // ───────── 눈 모드 ─────────

    private fun onFace(f: FaceFeatures.Face?, ts: Long) {
        val cs = CursorService.instance ?: return
        val e = eyeEngine ?: return
        val (w, h) = cs.screenSize()
        e.screenW = w
        e.screenH = h
        val out = e.update(f, ts)
        cs.showGaze(out)
        out.action?.let { cs.perform(it) }
    }
}
