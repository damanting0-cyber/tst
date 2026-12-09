package com.handmouse

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Display
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 전면 카메라 프레임을 '화면 방향 + 좌우 반전' 비트맵으로 넘겨 주는 도우미.
 * 손 인식 서비스와 학습 화면이 모두 같은 방식으로 이미지를 받아야 학습한 모델이 그대로 맞는다.
 *
 * 화면을 껐다 켜거나 다른 앱이 카메라를 잠깐 가져가면 카메라가 닫히는데,
 * [pause]/[resume]과 카메라 상태 감시(+프레임 멈춤 감시)로 자동으로 다시 연결한다.
 */
class CameraFrames(
    private val ctx: Context,
    private val owner: LifecycleOwner,
    private val size: Size,
    private val onFrame: (Bitmap, Long) -> Unit,
) {
    val exec: ExecutorService = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var useCase: ImageAnalysis? = null

    /** 내 것만 연결 해제 (unbindAll은 같은 앱의 다른 화면 카메라까지 끊어 버림) */
    private fun unbindMine() {
        val u = useCase ?: return
        runCatching { provider?.unbind(u) }
        useCase = null
    }

    /** 미리보기용 작은 이미지 (학습 화면에서 손이 카메라에 어떻게 보이는지 보여 줌) */
    @Volatile var preview: Bitmap? = null
    var wantPreview = false
    @Volatile var aspect = 0.75f
        private set
    @Volatile var lastFrameT = 0L
        private set
    private var lastTs = 0L
    private var lastProcT = 0L
    private val MIN_GAP_MS = 45L
    private var wanted = false
    private var stopped = false

    fun start() {
        wanted = true
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            provider = future.get()
            if (wanted && !stopped) bind()
        }, ContextCompat.getMainExecutor(ctx))
        main.postDelayed(watchdog, 4000)
    }

    /** 화면이 꺼질 때: 카메라만 놓음 */
    fun pause() {
        wanted = false
        main.removeCallbacks(rebindRunnable)
        unbindMine()
        camera = null
    }

    /** 화면이 켜질 때: 현재 화면 방향으로 다시 연결 */
    fun resume() {
        if (stopped) return
        wanted = true
        main.removeCallbacks(rebindRunnable)
        main.postDelayed(rebindRunnable, 250)
    }

    private val rebindRunnable = Runnable { if (wanted && !stopped) bind() }

    /** 프레임이 한동안 안 들어오면 다시 연결 (카메라가 몰래 닫힌 경우 대비) */
    private val watchdog = object : Runnable {
        override fun run() {
            if (stopped) return
            if (wanted && provider != null && SystemClock.uptimeMillis() - lastFrameT > 3000) {
                Log.w("HandMouse", "프레임이 멈춰서 카메라 다시 연결")
                bind()
            }
            main.postDelayed(this, 3000)
        }
    }

    private fun rotation(): Int {
        val dm = ctx.getSystemService(DisplayManager::class.java)
        return dm.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: 0
    }

    private fun bind() {
        val p = provider ?: return
        try {
            unbindMine()
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder().setResolutionStrategy(
                        ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                    ).build()
                )
                .setTargetRotation(rotation())
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(exec) { img ->
                // 초당 약 20장만 처리 (30장 다 처리하면 발열이 커짐, 손 추적엔 20장이면 충분)
                if (SystemClock.uptimeMillis() - lastProcT < MIN_GAP_MS) { img.close(); lastFrameT = SystemClock.uptimeMillis(); return@setAnalyzer }
                lastProcT = SystemClock.uptimeMillis()
                try {
                    val raw = img.toBitmap()
                    val m = Matrix().apply {
                        postRotate(img.imageInfo.rotationDegrees.toFloat())
                        postScale(-1f, 1f)
                    }
                    val bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, false)
                    aspect = bmp.width.toFloat() / bmp.height
                    if (wantPreview) preview = Bitmap.createScaledBitmap(bmp, 150, (150 / aspect).toInt(), true)
                    var ts = SystemClock.uptimeMillis()
                    if (ts <= lastTs) ts = lastTs + 1
                    lastTs = ts
                    lastFrameT = ts
                    onFrame(bmp, ts)
                } catch (e: Throwable) {
                    Log.e("HandMouse", "프레임 처리 실패", e)
                } finally {
                    img.close()
                }
            }
            lastFrameT = SystemClock.uptimeMillis()
            useCase = analysis
            val cam = p.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
            camera = cam
            // 카메라가 오류로 닫히면 잠시 뒤 다시 연결
            var wasOpen = false
            cam.cameraInfo.cameraState.observe(owner) { st ->
                if (camera !== cam) return@observe
                if (st.type == CameraState.Type.OPEN) wasOpen = true
                // 처음 상태(CLOSED)는 무시하고, 열렸다가 닫혔거나 오류일 때만
                if ((st.error != null && st.error!!.type == CameraState.ErrorType.CRITICAL) ||
                    (wasOpen && st.type == CameraState.Type.CLOSED && wanted)) {
                    wasOpen = false
                    main.removeCallbacks(rebindRunnable)
                    main.postDelayed(rebindRunnable, 1000)
                }
            }
        } catch (e: Throwable) {
            Log.e("HandMouse", "카메라 연결 실패, 다시 시도", e)
            main.removeCallbacks(rebindRunnable)
            main.postDelayed(rebindRunnable, 1500)
        }
    }

    /** 카메라를 끄고, 남은 프레임 처리가 끝난 뒤 [after]를 같은 스레드에서 실행 */
    fun stop(after: () -> Unit = {}) {
        stopped = true
        wanted = false
        main.removeCallbacks(rebindRunnable)
        main.removeCallbacks(watchdog)
        unbindMine()
        camera = null
        runCatching { exec.execute { runCatching(after) } }
        exec.shutdown()
    }
}

/** 손(21점) 추적기. 손마다 (관절 좌표, 왼손/오른손 이름)을 넘겨줌 */
class HandTracker(ctx: Context, private val onHands: (List<GestureEngine.Hand>, List<String>, Long) -> Unit) {
    // GPU로 먼저 시도 (프레임이 빨라져 추적이 덜 끊김), 안 되면 CPU
    private val lm: HandLandmarker = runCatching { create(ctx, Delegate.GPU) }.getOrElse { create(ctx, Delegate.CPU) }

    private fun create(ctx: Context, d: Delegate): HandLandmarker = HandLandmarker.createFromOptions(
        ctx,
        HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(
                BaseOptions.builder().setModelAssetPath("hand_landmarker.task").setDelegate(d).build()
            )
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.5f)   // 처음 찾기
            .setMinHandPresenceConfidence(0.3f)    // 한 번 잡으면 손이 화면 끝에 걸쳐도 놓치지 않게
            .setMinTrackingConfidence(0.3f)
            .setResultListener { r: HandLandmarkerResult, _ -> handle(r) }
            .setErrorListener { e -> Log.e("HandMouse", "손 추적 오류", e) }
            .build()
    )

    fun feed(bmp: Bitmap, ts: Long) = lm.detectAsync(BitmapImageBuilder(bmp).build(), ts)

    private fun handle(r: HandLandmarkerResult) {
        val world = r.worldLandmarks()
        val hs = r.landmarks().mapIndexed { i, pts ->
            val wl = world.getOrNull(i)
            // 월드 좌표는 카메라 기준이라 좌우 반전된 이미지에 맞춰 x만 뒤집음 (각도엔 영향 없음)
            val w = wl?.let { l -> FloatArray(63) { k -> val p = l[k / 3]; when (k % 3) { 0 -> -p.x(); 1 -> p.y(); else -> p.z() } } }
            GestureEngine.Hand(FloatArray(21) { pts[it].x() }, FloatArray(21) { pts[it].y() }, w)
        }
        val keys = hs.indices.map { i -> r.handedness().getOrNull(i)?.firstOrNull()?.categoryName() ?: "H$i" }
        onHands(hs, keys, r.timestampMs())
    }

    fun close() = runCatching { lm.close() }
}
