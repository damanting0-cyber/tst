package com.handmouse

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.camera.core.CameraSelector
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
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 전면 카메라 프레임을 '화면 방향 + 좌우 반전' 비트맵으로 넘겨 주는 도우미.
 * 손 모드·눈 모드·눈 학습 화면이 모두 같은 방식으로 이미지를 받아야 학습한 모델이 그대로 맞는다.
 */
class CameraFrames(
    private val ctx: Context,
    private val owner: LifecycleOwner,
    private val size: Size,
    private val rotation: Int = Surface.ROTATION_0,
    private val onFrame: (Bitmap, Long) -> Unit,
) {
    val exec: ExecutorService = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    @Volatile var aspect = 0.75f
        private set
    private var lastTs = 0L

    fun start() {
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            val p = future.get()
            provider = p
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder().setResolutionStrategy(
                        ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                    ).build()
                )
                .setTargetRotation(rotation)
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
                    onFrame(bmp, ts)
                } catch (e: Throwable) {
                    Log.e("HandMouse", "프레임 처리 실패", e)
                } finally {
                    img.close()
                }
            }
            p.unbindAll()
            p.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
        }, ContextCompat.getMainExecutor(ctx))
    }

    /** 카메라를 끄고, 남은 프레임 처리가 끝난 뒤 [after]를 같은 스레드에서 실행 */
    fun stop(after: () -> Unit = {}) {
        provider?.unbindAll()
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
