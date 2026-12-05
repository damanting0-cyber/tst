package com.daman.brawlready

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 화면 인식 모델 (YOLO, 공개 데이터셋으로 학습 → GitHub 릴리스에서 받음).
 * 부쉬·벽·물·독구름·상대·나·팀원·상자를 찾아서 Rust 두뇌에 넘김.
 * 모델이 없거나 못 받으면 예전처럼 색으로만 판단.
 */
object Vision {
    const val URL_MODEL = "https://github.com/damanting0-cyber/tst/releases/download/brawlready-model/brawl_yolo.onnx"
    val NAMES = listOf("부쉬", "벽", "물", "독구름", "상대", "나", "팀원", "상자")
    private const val S = 416
    private const val CONF = 0.35f

    data class Det(val cls: Int, val x0: Float, val y0: Float, val x1: Float, val y1: Float, val conf: Float)

    @Volatile var ready = false; private set
    @Volatile var last: List<Det> = emptyList(); private set   // 마지막 결과 (프레임 좌표)
    @Volatile var lastMs = 0L; private set                      // 한 번 돌리는 데 걸린 시간
    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private val exec = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean(false)

    /** 받아 둔 모델이 있으면 바로 쓰고, 서버 것과 크기가 다르면 새로 받음 */
    fun load(ctx: Context) {
        Thread {
            val f = File(ctx.filesDir, "brawl_yolo.onnx")
            try { if (f.exists() && f.length() > 100_000) open(f) } catch (e: Throwable) { Log.i("BR", "vision open: ${e.message}") }
            try {
                val c = URL(URL_MODEL).openConnection() as HttpURLConnection
                c.instanceFollowRedirects = true; c.connectTimeout = 8000; c.readTimeout = 60000
                if (c.responseCode == 200) {
                    val len = c.contentLengthLong
                    if (!f.exists() || len <= 0 || len != f.length()) {
                        val tmp = File(ctx.filesDir, "brawl_yolo.tmp")
                        c.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                        if (tmp.length() > 100_000) { tmp.renameTo(f); open(f); Log.i("BR", "vision model updated ${f.length()}") }
                    } else c.disconnect()
                }
            } catch (e: Throwable) { Log.i("BR", "vision download: ${e.message}") }
        }.start()
    }

    @Synchronized private fun open(f: File) {
        val e = env ?: OrtEnvironment.getEnvironment().also { env = it }
        val opts = OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) }
        session?.close()
        session = e.createSession(f.absolutePath, opts)
        ready = true
        Log.i("BR", "vision ready")
    }

    /**
     * 프레임을 넘김. 앞 프레임을 아직 처리 중이면 건너뜀 (게임 화면 처리를 막지 않게 따로 돌림).
     * 결과는 Core 에 바로 넘기고 last 에도 남김.
     */
    fun submit(frame: Bitmap, now: Long) {
        if (!ready || !busy.compareAndSet(false, true)) return
        val h = frame.height
        // 양옆 검은 띠를 잘라낸 게임 화면만 정사각형으로 늘려서 넣음 (녹화 영상으로 해 보니 이게 상대를 제일 잘 찾음)
        val row = h * 2 / 5
        fun lit(x: Int): Boolean { val c = frame.getPixel(x, row); return ((c shr 16) and 0xff) + ((c shr 8) and 0xff) + (c and 0xff) > 60 }
        var vl = 0; while (vl < frame.width / 3 && !lit(vl)) vl += 2
        var vr = frame.width - 1; while (vr > frame.width * 2 / 3 && !lit(vr)) vr -= 2
        val w = vr - vl
        val small = try { Bitmap.createScaledBitmap(Bitmap.createBitmap(frame, vl, 0, w, h), S, S, true) } catch (e: Throwable) { busy.set(false); return }
        exec.execute {
            try {
                val t0 = android.os.SystemClock.uptimeMillis()
                val px = IntArray(S * S); small.getPixels(px, 0, S, 0, 0, S, S); small.recycle()
                val buf = FloatBuffer.allocate(3 * S * S)
                for (i in px.indices) {
                    val c = px[i]
                    buf.put(i, ((c shr 16) and 0xff) / 255f)
                    buf.put(S * S + i, ((c shr 8) and 0xff) / 255f)
                    buf.put(2 * S * S + i, (c and 0xff) / 255f)
                }
                val e = env ?: return@execute
                val sess = session ?: return@execute
                val dets = OnnxTensor.createTensor(e, buf, longArrayOf(1, 3, S.toLong(), S.toLong())).use { inp ->
                    sess.run(mapOf(sess.inputNames.first() to inp)).use { res ->
                        @Suppress("UNCHECKED_CAST")
                        val out = (res[0].value as Array<Array<FloatArray>>)[0]   // [4+종류][후보]
                        decode(out, w / S.toFloat(), h / S.toFloat(), vl.toFloat())
                    }
                }
                last = dets; lastMs = android.os.SystemClock.uptimeMillis() - t0
                val arr = FloatArray(dets.size * 6)
                dets.forEachIndexed { k, d -> arr[k * 6] = d.cls.toFloat(); arr[k * 6 + 1] = d.x0; arr[k * 6 + 2] = d.y0; arr[k * 6 + 3] = d.x1; arr[k * 6 + 4] = d.y1; arr[k * 6 + 5] = d.conf }
                Core.detections(arr, now)
            } catch (t: Throwable) {
                Log.i("BR", "vision run: ${t.message}")
            } finally { busy.set(false) }
        }
    }

    private fun decode(o: Array<FloatArray>, sx: Float, sy: Float, ox: Float): List<Det> {
        val nc = o.size - 4; val n = o[0].size
        val cand = ArrayList<Det>()
        for (i in 0 until n) {
            var best = 0; var bs = 0f
            for (c in 0 until nc) { val v = o[4 + c][i]; if (v > bs) { bs = v; best = c } }
            if (bs < CONF) continue
            val cx = o[0][i]; val cy = o[1][i]; val bw = o[2][i]; val bh = o[3][i]
            cand.add(Det(best, ox + (cx - bw / 2) * sx, (cy - bh / 2) * sy, ox + (cx + bw / 2) * sx, (cy + bh / 2) * sy, bs))
        }
        // 같은 종류끼리 겹치는 상자 정리 (NMS)
        cand.sortByDescending { it.conf }
        val keep = ArrayList<Det>()
        for (d in cand) {
            if (keep.none { it.cls == d.cls && iou(it, d) > 0.5f }) keep.add(d)
            if (keep.size >= 100) break
        }
        return keep
    }

    private fun iou(a: Det, b: Det): Float {
        val ix = maxOf(0f, minOf(a.x1, b.x1) - maxOf(a.x0, b.x0)); val iy = maxOf(0f, minOf(a.y1, b.y1) - maxOf(a.y0, b.y0))
        val inter = ix * iy
        val u = (a.x1 - a.x0) * (a.y1 - a.y0) + (b.x1 - b.x0) * (b.y1 - b.y0) - inter
        return if (u <= 0f) 0f else inter / u
    }
}
