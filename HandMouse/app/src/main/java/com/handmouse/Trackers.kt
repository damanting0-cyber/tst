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
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 전면 카메라 프레임을 '화면 방향 + 좌우 반전' 비트맵으로 넘겨 주는 도우미.
 * 손 모드·눈 모드·학습 화면이 모두 같은 방식으로 이미지를 받아야 학습한 모델이 그대로 맞는다.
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
    @Volatile var aspect = 0.75f
        private set
    @Volatile var lastFrameT = 0L
        private set
    private var lastTs = 0L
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
        runCatching { provider?.unbindAll() }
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
            p.unbindAll()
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
                try {
                    val raw = img.toBitmap()
                    val m = Matrix().apply {
                        postRotate(img.imageInfo.rotationDegrees.toFloat())
                        postScale(-1f, 1f)
                    }
                    val bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, false)
                    aspect = bmp.width.toFloat() / bmp.height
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
        runCatching { provider?.unbindAll() }
        camera = null
        runCatching { exec.execute { runCatching(after) } }
        exec.shutdown()
    }
}

/** 얼굴(홍채 포함 478점) 추적기 */
class FaceTracker(ctx: Context, private val onFace: (FaceFeatures.Face?, Long) -> Unit) {
    @Volatile var aspect = 0.75f
    private val lm: FaceLandmarker = FaceLandmarker.createFromOptions(
        ctx,
        FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(
                BaseOptions.builder().setModelAssetPath("face_landmarker.task").setDelegate(Delegate.CPU).build()
            )
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumFaces(1)
            .setMinFaceDetectionConfidence(0.5f)
            .setMinFacePresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setOutputFaceBlendshapes(false)
            .setResultListener { r: FaceLandmarkerResult, _ -> handle(r) }
            .setErrorListener { e -> Log.e("HandMouse", "얼굴 추적 오류", e) }
            .build()
    )

    fun feed(bmp: Bitmap, ts: Long, aspect: Float) {
        this.aspect = aspect
        lm.detectAsync(BitmapImageBuilder(bmp).build(), ts)
    }

    private fun handle(r: FaceLandmarkerResult) {
        val faces = r.faceLandmarks()
        if (faces.isEmpty()) { onFace(null, r.timestampMs()); return }
        val pts = faces[0]
        val xs = FloatArray(pts.size) { pts[it].x() }
        val ys = FloatArray(pts.size) { pts[it].y() }
        onFace(FaceFeatures.extract(xs, ys, aspect), r.timestampMs())
    }

    fun close() = runCatching { lm.close() }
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
            .setMinHandDetectionConfidence(0.6f)   // 처음 찾을 땐 확실할 때만 (헛것 방지)
            .setMinHandPresenceConfidence(0.4f)    // 한 번 잡으면 놓치지 않게
            .setMinTrackingConfidence(0.4f)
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
