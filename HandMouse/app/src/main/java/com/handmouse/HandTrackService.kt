package com.handmouse

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.view.Display
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import kotlin.math.max

/**
 * 전면 카메라로 손을 추적하는 포그라운드 서비스.
 * MediaPipe 손 21점 → GestureEngine(엄지·검지 집게) → CursorService(가상 손 그리기 + 실제 터치)
 *
 * 화면이 꺼지면 카메라를 놓고, 켜지면 카메라와 손 인식기를 새로 만들어 이어서 작동.
 * 프레임은 들어오는데 인식 결과가 안 나오면(인식기 멈춤) 인식기를 새로 만듦.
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

        /** 접혀 있거나 화면이 꺼져서 카메라를 잠시 멈춘 상태 */
        @Volatile
        var paused = false
            private set

        /** 사용자가 켜 둔 상태인지 (재부팅·화면 켜짐 때 자동으로 다시 켤지) */
        fun wanted(ctx: Context) = Regression.prefs(ctx).getBoolean("wanted", false)
        private fun setWanted(ctx: Context, v: Boolean) = Regression.prefs(ctx).edit().putBoolean("wanted", v).apply()

        fun start(ctx: Context) {
            setWanted(ctx, true)
            ContextCompat.startForegroundService(ctx, Intent(ctx, HandTrackService::class.java))
        }

        fun stop(ctx: Context) {
            setWanted(ctx, false)
            ctx.startService(Intent(ctx, HandTrackService::class.java).setAction(ACTION_STOP))
        }

        /** 학습 화면처럼 잠깐 카메라가 필요할 때: 켜 둔 상태는 유지하고 서비스만 멈춤 */
        fun pause(ctx: Context) {
            ctx.startService(Intent(ctx, HandTrackService::class.java).setAction(ACTION_STOP))
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var frames: CameraFrames? = null
    @Volatile private var hands: HandTracker? = null
    private lateinit var engine: GestureEngine
    @Volatile private var lastResultT = 0L
    private var receiverOn = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = checkActive()
    }

    /**
     * 안쪽 화면이 켜져 있을 때만 카메라를 돌림.
     * 접으면(안쪽 화면 꺼짐) 또는 화면을 끄면 카메라·손 인식을 멈춰서 발열·배터리 소모를 막음.
     * (플립은 접어도 바깥 화면이 켜져 있어서 '화면 꺼짐' 신호만으로는 알 수 없음 → 안쪽 화면 상태를 직접 봄)
     */
    private var active = true

    /**
     * 큰 안쪽 화면이 켜져 있나.
     * 삼성 플립은 화면 번호(ID)로 안쪽/바깥을 구분할 수 없는 경우가 있어서(접으면 같은 번호가 바깥 화면으로 바뀜)
     * '켜져 있는 화면 중 실제 해상도가 큰 게 있나'로 판단. (안쪽 1080x2640, 바깥 720x748)
     */
    private fun innerOn(): Boolean {
        val dm = getSystemService(DisplayManager::class.java)
        val ds = runCatching { dm.displays }.getOrNull()
        if (ds.isNullOrEmpty()) return true
        return ds.any { d ->
            val m = d.mode
            d.state == Display.STATE_ON && max(m.physicalWidth, m.physicalHeight) >= 1600
        }
    }

    private fun checkActive() {
        val on = innerOn()
        if (on == active) return
        active = on
        paused = !on
        if (on) {
            renewTracker()
            frames?.resume()
        } else {
            frames?.pause()
            CursorService.instance?.hideCursor()
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) { main.post { checkActive() } }
    }

    /** 카메라 프레임은 오는데 인식 결과가 3초 넘게 없으면 인식기를 새로 만듦 */
    private val resultWatch = object : Runnable {
        override fun run() {
            val f = frames
            val now = SystemClock.uptimeMillis()
            if (active && f != null && now - f.lastFrameT < 1000 && now - lastResultT > 3000) {
                Log.w(TAG, "인식 결과가 멈춰서 인식기 새로 만듦")
                renewTracker()
            }
            main.postDelayed(this, 3000)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_STICKY

        val noti = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(NOTI_ID, noti, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
            } else {
                startForeground(NOTI_ID, noti)
            }
        } catch (e: Throwable) {
            // 백그라운드에서는 카메라 서비스를 못 켬 → 접근성 서비스가 화면을 띄워 다시 시도함
            Log.e(TAG, "포그라운드 시작 실패", e)
            stopSelf()
            return START_NOT_STICKY
        }
        // 학습 화면이 카메라를 쓰는 중이면 켜지 않음 (끝나면 학습 화면이 다시 켬)
        // (포그라운드 시작을 먼저 해야 시스템이 앱을 강제 종료하지 않음)
        if (CalibrationActivity.active) { stopSelf(); return START_NOT_STICKY }
        running = true
        try {
            engine = GestureEngine(1080, 2640, HandModel.load(this), GestureEngine.Tuning.load(this))
            hands = HandTracker(this) { hs, keys, ts -> onHands(hs, keys, ts) }
            lastResultT = SystemClock.uptimeMillis()
            frames = CameraFrames(this, this, Size(640, 480)) { bmp, ts ->
                hands?.feed(bmp, ts)
            }
            frames?.start()
            getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, main)
            active = true
            paused = false
            if (!innerOn()) { active = false; paused = true; main.postDelayed({ if (!innerOn()) frames?.pause() }, 500) }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, filter, RECEIVER_NOT_EXPORTED)
            else registerReceiver(screenReceiver, filter)
            receiverOn = true
            main.postDelayed(resultWatch, 5000)
        } catch (e: Throwable) {
            Log.e(TAG, "시작 실패", e)
            stopSelf()
        }
        // 시스템이 서비스를 죽였다가 살릴 때는 카메라를 못 켜므로 접근성 서비스가 대신 다시 켬
        return START_NOT_STICKY
    }

    /** 인식기를 새로 만듦 (프레임 스레드에서 교체해서 사용 중 충돌 방지) */
    private fun renewTracker() {
        val f = frames ?: return
        runCatching {
            f.exec.execute {
                val old = hands
                hands = runCatching { HandTracker(this) { hs, keys, ts -> onHands(hs, keys, ts) } }.getOrNull() ?: old
                if (old !== hands) old?.close()
                lastResultT = SystemClock.uptimeMillis()
            }
        }
    }

    override fun onDestroy() {
        main.removeCallbacks(resultWatch)
        runCatching { getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener) }
        if (receiverOn) runCatching { unregisterReceiver(screenReceiver) }
        receiverOn = false
        running = false
        CursorService.instance?.hideCursor()
        val h = hands
        hands = null
        val f = frames
        frames = null
        if (f != null) f.stop { h?.close() } else h?.close()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CH, "손마우스", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stopPi = PendingIntent.getActivity(
            this, 1,
            Intent(this, StartActivity::class.java).setAction(StartActivity.ACTION_OFF)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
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
            .setContentText("톡 맞대면 클릭, 붙이고 있으면 길게 누르기·끌기")
            .setContentIntent(openPi)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "끄기", stopPi).build())
            .build()
    }

    private fun onHands(hs: List<GestureEngine.Hand>, keys: List<String>, ts: Long) {
        lastResultT = SystemClock.uptimeMillis()
        val cs = CursorService.instance ?: return
        val (w, h) = cs.screenSize()
        engine.screenW = w
        engine.screenH = h
        val out = engine.update(hs, frames?.aspect ?: 0.75f, ts)

        // 가상 손: 관절 21개를 화면 좌표로 (x,y 번갈아 42개)
        val screenHands = hs.mapIndexed { i, hd ->
            val pts = FloatArray(42)
            for (j in 0 until 21) {
                val (sx, sy) = engine.toScreen(hd.xs[j], hd.ys[j])
                pts[j * 2] = sx; pts[j * 2 + 1] = sy
            }
            HandOverlayView.HandPts(keys.getOrElse(i) { "H$i" }, pts)
        }
        cs.showHands(screenHands, out)
    }
}
