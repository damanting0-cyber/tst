package com.handmouse

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * 손 학습 결과.
 * - 위치: 카메라 속 손 위치(x,y) + 손 크기(=카메라와의 거리) → 화면 좌표 (2차 다항식 릿지 회귀)
 * - 집게 판정: 이 사람이 '붙였을 때'와 '안 붙였을 때(살짝 뗀 것 포함)' 손 모양을 보고 구분하는 분류기 (로지스틱 회귀)
 */
class HandModel(
    private val mean: FloatArray,
    private val std: FloatArray,
    private val wx: DoubleArray,
    private val wy: DoubleArray,
    val screenW: Int,
    val screenH: Int,
    private val pMean: FloatArray,
    private val pStd: FloatArray,
    private val pW: FloatArray,   // [편향, 특징별 가중치...]
    val errorPx: Float,
    /** 학습 데이터에서 집게 판정 정확도 (0~1) */
    val pinchAcc: Float,
) {
    class Sample(val x: Float, val y: Float, val size: Float, val tx: Float, val ty: Float)

    fun predict(x: Float, y: Float, size: Float, w: Int, h: Int): Pair<Float, Float> {
        val t = terms(x, y, size)
        var px = 0.0; var py = 0.0
        for (i in t.indices) {
            val z = if (i == 0) 1.0 else ((t[i] - mean[i]) / std[i]).toDouble()
            px += z * wx[i]; py += z * wy[i]
        }
        return (px.toFloat() / screenW * w) to (py.toFloat() / screenH * h)
    }

    /** 붙였을 확률 0~1 */
    fun pinchProb(f: FloatArray): Float = logistic(f, pMean, pStd, pW)

    fun save(ctx: Context) {
        val o = JSONObject()
        o.put("mean", JSONArray(mean.toList())); o.put("std", JSONArray(std.toList()))
        o.put("wx", JSONArray(wx.toList())); o.put("wy", JSONArray(wy.toList()))
        o.put("w", screenW); o.put("h", screenH)
        o.put("pm", JSONArray(pMean.toList())); o.put("ps", JSONArray(pStd.toList())); o.put("pw", JSONArray(pW.toList()))
        o.put("err", errorPx.toDouble()); o.put("acc", pinchAcc.toDouble())
        Regression.prefs(ctx).edit().putString(KEY, o.toString()).apply()
    }

    companion object {
        private const val KEY = "hand_model_v3" // 집게 분류기 추가로 새로 학습

        fun exists(ctx: Context) = Regression.prefs(ctx).contains(KEY)

        fun load(ctx: Context): HandModel? = runCatching {
            val o = JSONObject(Regression.prefs(ctx).getString(KEY, null) ?: return null)
            fun fa(a: JSONArray) = FloatArray(a.length()) { a.getDouble(it).toFloat() }
            fun da(a: JSONArray) = DoubleArray(a.length()) { a.getDouble(it) }
            HandModel(fa(o.getJSONArray("mean")), fa(o.getJSONArray("std")),
                da(o.getJSONArray("wx")), da(o.getJSONArray("wy")),
                o.getInt("w"), o.getInt("h"),
                fa(o.getJSONArray("pm")), fa(o.getJSONArray("ps")), fa(o.getJSONArray("pw")),
                o.getDouble("err").toFloat(), o.getDouble("acc").toFloat())
        }.getOrNull()

        /** 손 크기: 손목(0) ~ 중지 뿌리(9) (이미지 기준) */
        fun handSize(h: GestureEngine.Hand, aspect: Float) =
            hypot((h.xs[0] - h.xs[9]) * aspect, h.ys[0] - h.ys[9])

        fun terms(x: Float, y: Float, s: Float) = floatArrayOf(
            1f, x, y, x * x, y * y, x * y, s, x * s, y * s, x * x * x, y * y * y,
        )

        private fun logistic(f: FloatArray, m: FloatArray, s: FloatArray, w: FloatArray): Float {
            var z = w[0]
            for (i in f.indices) z += w[i + 1] * (f[i] - m[i]) / s[i]
            return (1f / (1f + exp(-z))).coerceIn(0f, 1f)
        }

        /**
         * @param pos 엄지·검지를 붙였을 때의 손 모양 특징들
         * @param neg 안 붙였을 때(살짝 뗀 것 포함)의 특징들
         */
        fun fit(samples: List<Sample>, pos: List<FloatArray>, neg: List<FloatArray>, w: Int, h: Int): HandModel {
            // ── 위치 대응 ──
            val rows = samples.map { terms(it.x, it.y, it.size) }
            val n = rows[0].size
            val mean = FloatArray(n); val std = FloatArray(n) { 1f }
            for (i in 1 until n) {
                mean[i] = rows.map { it[i] }.average().toFloat()
                val sd = sqrt(rows.map { (it[i] - mean[i]) * (it[i] - mean[i]) }.average()).toFloat()
                std[i] = if (sd < 1e-6f) 1f else sd
            }
            val Z = rows.map { r -> DoubleArray(n) { i -> if (i == 0) 1.0 else ((r[i] - mean[i]) / std[i]).toDouble() } }
            val wx = Regression.ridge(Z, samples.map { it.tx.toDouble() })
            val wy = Regression.ridge(Z, samples.map { it.ty.toDouble() })
            var sum = 0.0
            Z.forEachIndexed { k, z ->
                var px = 0.0; var py = 0.0
                for (i in 0 until n) { px += z[i] * wx[i]; py += z[i] * wy[i] }
                sum += hypot(px - samples[k].tx, py - samples[k].ty)
            }

            // ── 집게 분류기 (로지스틱 회귀, 경사하강) ──
            val all = pos + neg
            val y = FloatArray(all.size) { if (it < pos.size) 1f else 0f }
            val d = all[0].size
            val pm = FloatArray(d) { i -> all.map { it[i] }.average().toFloat() }
            val ps = FloatArray(d) { i ->
                val sd = sqrt(all.map { (it[i] - pm[i]) * (it[i] - pm[i]) }.average()).toFloat()
                if (sd < 1e-6f) 1f else sd
            }
            val X = all.map { f -> FloatArray(d) { i -> (f[i] - pm[i]) / ps[i] } }
            // 두 쪽 개수가 달라도 공평하게
            val wPos = all.size / (2f * pos.size.coerceAtLeast(1))
            val wNeg = all.size / (2f * neg.size.coerceAtLeast(1))
            val pw = FloatArray(d + 1)
            val lr = 0.3f; val l2 = 0.01f
            repeat(600) {
                val g = FloatArray(d + 1)
                for (k in X.indices) {
                    var z = pw[0]
                    for (i in 0 until d) z += pw[i + 1] * X[k][i]
                    val p = 1f / (1f + exp(-z))
                    val e = (p - y[k]) * (if (y[k] > 0.5f) wPos else wNeg)
                    g[0] += e
                    for (i in 0 until d) g[i + 1] += e * X[k][i]
                }
                for (i in 0..d) {
                    val reg = if (i == 0) 0f else l2 * pw[i]
                    pw[i] -= lr * (g[i] / X.size + reg)
                }
            }
            var correct = 0
            all.forEachIndexed { k, f -> if ((logistic(f, pm, ps, pw) > 0.5f) == (y[k] > 0.5f)) correct++ }

            return HandModel(mean, std, wx, wy, w, h, pm, ps, pw,
                (sum / Z.size).toFloat(), correct.toFloat() / all.size)
        }
    }
}
