package com.handmouse

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * 손 학습 결과.
 * - 위치: 카메라 속 손가락 위치(x,y) + 손 크기(=카메라와의 거리) → 화면 좌표 (2차 다항식 릿지 회귀)
 * - 집게: 이 사람이 엄지·검지를 '맞댔을 때'와 '벌렸을 때'의 거리로 누름 판정 기준을 맞춤 (bendOn/bendOff = 누름/뗌 거리)
 */
class HandModel(
    private val mean: FloatArray,
    private val std: FloatArray,
    private val wx: DoubleArray,
    private val wy: DoubleArray,
    val screenW: Int,
    val screenH: Int,
    val bendOn: Float,
    val bendOff: Float,
    val errorPx: Float,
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

    fun save(ctx: Context) {
        val o = JSONObject()
        o.put("mean", JSONArray(mean.toList())); o.put("std", JSONArray(std.toList()))
        o.put("wx", JSONArray(wx.toList())); o.put("wy", JSONArray(wy.toList()))
        o.put("w", screenW); o.put("h", screenH)
        o.put("on", bendOn.toDouble()); o.put("off", bendOff.toDouble()); o.put("err", errorPx.toDouble())
        Regression.prefs(ctx).edit().putString(KEY, o.toString()).apply()
    }

    companion object {
        private const val KEY = "hand_model_v2" // 집게 방식으로 바뀌면서 새로 학습

        fun exists(ctx: Context) = Regression.prefs(ctx).contains(KEY)

        fun load(ctx: Context): HandModel? = runCatching {
            val o = JSONObject(Regression.prefs(ctx).getString(KEY, null) ?: return null)
            fun fa(a: JSONArray) = FloatArray(a.length()) { a.getDouble(it).toFloat() }
            fun da(a: JSONArray) = DoubleArray(a.length()) { a.getDouble(it) }
            HandModel(fa(o.getJSONArray("mean")), fa(o.getJSONArray("std")),
                da(o.getJSONArray("wx")), da(o.getJSONArray("wy")),
                o.getInt("w"), o.getInt("h"),
                o.getDouble("on").toFloat(), o.getDouble("off").toFloat(), o.getDouble("err").toFloat())
        }.getOrNull()

        /** 손 크기: 손목(0) ~ 중지 뿌리(9) */
        fun handSize(h: GestureEngine.Hand, aspect: Float) =
            hypot((h.xs[0] - h.xs[9]) * aspect, h.ys[0] - h.ys[9])

        fun terms(x: Float, y: Float, s: Float) = floatArrayOf(
            1f, x, y, x * x, y * y, x * y, s, x * s, y * s, x * x * x, y * y * y,
        )

        /**
         * @param angles 집게 연습 동안 기록한 엄지 끝~검지 끝 거리(미터)들
         */
        fun fit(samples: List<Sample>, angles: List<Float>, w: Int, h: Int): HandModel {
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

            // 집게 기준: 맞댄 거리 = 하위 10%, 벌린 거리 = 상위 30%
            var on = GestureEngine.PINCH_ON_M
            var off = GestureEngine.PINCH_OFF_M
            if (angles.size > 30) {
                val sorted = angles.sorted()
                val closed = sorted[(sorted.size * 0.10f).toInt()]
                val open = sorted[(sorted.size * 0.70f).toInt().coerceAtMost(sorted.size - 1)]
                if (open - closed > 0.015f) {
                    on = (closed + (open - closed) * 0.30f).coerceIn(0.012f, 0.06f)
                    off = (closed + (open - closed) * 0.50f).coerceIn(on + 0.006f, 0.09f)
                }
            }
            return HandModel(mean, std, wx, wy, w, h, on, off, (sum / Z.size).toFloat())
        }
    }
}
