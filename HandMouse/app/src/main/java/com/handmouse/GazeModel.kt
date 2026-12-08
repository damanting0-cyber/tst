package com.handmouse

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * 시선 → 화면 좌표 모델. 눈마다 따로 학습한다 (한쪽 눈을 감고 다른 눈으로 볼 때 그 눈의 모델을 씀).
 * 2차 다항식 + 릿지 회귀: 홍채 위치(u,v), 고개 방향(hx,hy), 얼굴 위치(cx,cy), 얼굴 거리(s)를 조합.
 */
class GazeModel(
    private val eyes: Array<EyeModel>,
    /** 눈 뜬 정도 기준값 (학습 때 평소 뜬 눈의 중앙값) */
    val openEar: FloatArray,
    val screenW: Int,
    val screenH: Int,
    /** 학습 데이터에서의 평균 오차(px) */
    val errorPx: FloatArray,
) {
    class EyeModel(val mean: FloatArray, val std: FloatArray, val wx: DoubleArray, val wy: DoubleArray)

    class Sample(val face: FaceFeatures.Face, val x: Float, val y: Float)

    fun predict(face: FaceFeatures.Face, eye: Int): Pair<Float, Float> {
        val m = eyes[eye]
        val z = terms(face, eye).mapIndexed { i, t -> if (i == 0) 1.0 else ((t - m.mean[i]) / m.std[i]).toDouble() }
        var x = 0.0; var y = 0.0
        for (i in z.indices) { x += z[i] * m.wx[i]; y += z[i] * m.wy[i] }
        return x.toFloat() to y.toFloat()
    }

    /** 0(감음)~1(평소처럼 뜸) */
    fun openness(face: FaceFeatures.Face, eye: Int): Float {
        val base = openEar[eye]
        val closed = base * 0.35f
        return ((face.eye(eye).ear - closed) / (base - closed)).coerceIn(0f, 1.2f)
    }

    fun save(ctx: Context) {
        val o = JSONObject()
        o.put("w", screenW); o.put("h", screenH)
        o.put("ear", JSONArray(openEar.toList()))
        o.put("err", JSONArray(errorPx.toList()))
        o.put("eyes", JSONArray(eyes.map { e ->
            JSONObject().apply {
                put("mean", JSONArray(e.mean.toList()))
                put("std", JSONArray(e.std.toList()))
                put("wx", JSONArray(e.wx.toList()))
                put("wy", JSONArray(e.wy.toList()))
            }
        }))
        prefs(ctx).edit().putString(KEY, o.toString()).apply()
    }

    companion object {
        private const val KEY = "gaze_model"
        private const val LAMBDA = 2.0

        fun prefs(ctx: Context) = ctx.getSharedPreferences("handmouse", Context.MODE_PRIVATE)

        fun load(ctx: Context): GazeModel? = runCatching {
            val o = JSONObject(prefs(ctx).getString(KEY, null) ?: return null)
            fun fa(a: JSONArray) = FloatArray(a.length()) { a.getDouble(it).toFloat() }
            fun da(a: JSONArray) = DoubleArray(a.length()) { a.getDouble(it) }
            val es = o.getJSONArray("eyes")
            GazeModel(
                Array(es.length()) {
                    val e = es.getJSONObject(it)
                    EyeModel(fa(e.getJSONArray("mean")), fa(e.getJSONArray("std")),
                        da(e.getJSONArray("wx")), da(e.getJSONArray("wy")))
                },
                fa(o.getJSONArray("ear")), o.getInt("w"), o.getInt("h"), fa(o.getJSONArray("err")),
            )
        }.getOrNull()

        fun exists(ctx: Context) = prefs(ctx).contains(KEY)

        /** 학습에 쓰는 항 목록 (0번은 상수항 자리) */
        fun terms(f: FaceFeatures.Face, eye: Int): FloatArray {
            val e = f.eye(eye)
            val u = e.u; val v = e.v
            return floatArrayOf(
                1f, u, v, u * u, v * v, u * v,
                f.hx, f.hy, f.cx, f.cy, f.s,
                u * f.s, v * f.s, u * f.hx, v * f.hy,
            )
        }

        fun fit(samples: List<Sample>, w: Int, h: Int): GazeModel {
            val ears = FloatArray(2) { eye -> median(samples.map { it.face.eye(eye).ear }) }
            val errs = FloatArray(2)
            val models = Array(2) { eye ->
                val rows = samples.map { terms(it.face, eye) }
                val n = rows[0].size
                val mean = FloatArray(n); val std = FloatArray(n) { 1f }
                for (i in 1 until n) {
                    mean[i] = rows.map { it[i] }.average().toFloat()
                    val sd = sqrt(rows.map { (it[i] - mean[i]) * (it[i] - mean[i]) }.average()).toFloat()
                    std[i] = if (sd < 1e-6f) 1f else sd
                }
                val Z = rows.map { r -> DoubleArray(n) { i -> if (i == 0) 1.0 else ((r[i] - mean[i]) / std[i]).toDouble() } }
                val wx = ridge(Z, samples.map { it.x.toDouble() })
                val wy = ridge(Z, samples.map { it.y.toDouble() })
                // 학습 오차
                var sum = 0.0
                Z.forEachIndexed { k, z ->
                    var px = 0.0; var py = 0.0
                    for (i in 0 until n) { px += z[i] * wx[i]; py += z[i] * wy[i] }
                    sum += hypot(px - samples[k].x, py - samples[k].y)
                }
                errs[eye] = (sum / Z.size).toFloat()
                EyeModel(mean, std, wx, wy)
            }
            return GazeModel(models, ears, w, h, errs)
        }

        private fun median(v: List<Float>): Float = v.sorted()[v.size / 2]

        /** (ZᵀZ + λI) w = Zᵀy 풀기 (상수항은 규제 안 함) */
        private fun ridge(Z: List<DoubleArray>, y: List<Double>): DoubleArray {
            val n = Z[0].size
            val A = Array(n) { DoubleArray(n) }
            val b = DoubleArray(n)
            for (k in Z.indices) {
                val z = Z[k]
                for (i in 0 until n) {
                    b[i] += z[i] * y[k]
                    for (j in 0 until n) A[i][j] += z[i] * z[j]
                }
            }
            for (i in 1 until n) A[i][i] += LAMBDA
            return solve(A, b)
        }

        private fun solve(A: Array<DoubleArray>, b: DoubleArray): DoubleArray {
            val n = b.size
            val M = Array(n) { i -> A[i].copyOf() }
            val r = b.copyOf()
            for (c in 0 until n) {
                var p = c
                for (i in c + 1 until n) if (abs(M[i][c]) > abs(M[p][c])) p = i
                val t = M[c]; M[c] = M[p]; M[p] = t
                val tb = r[c]; r[c] = r[p]; r[p] = tb
                val d = if (abs(M[c][c]) < 1e-12) 1e-12 else M[c][c]
                for (i in c + 1 until n) {
                    val f = M[i][c] / d
                    if (f == 0.0) continue
                    for (j in c until n) M[i][j] -= f * M[c][j]
                    r[i] -= f * r[c]
                }
            }
            val x = DoubleArray(n)
            for (i in n - 1 downTo 0) {
                var s = r[i]
                for (j in i + 1 until n) s -= M[i][j] * x[j]
                x[i] = s / (if (abs(M[i][i]) < 1e-12) 1e-12 else M[i][i])
            }
            return x
        }
    }
}
