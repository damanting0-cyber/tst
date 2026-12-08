package com.handmouse

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * 손 학습 결과.
 * - 위치: 카메라 속 손가락 위치(x,y) + 손 크기(=카메라와의 거리) → 화면 좌표 (2차 다항식 릿지 회귀)
 * - 까딱: 이 사람이 '편 검지'와 '구부린 검지'일 때의 각도로 클릭 판정 기준을 맞춤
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
        GazeModel.prefs(ctx).edit().putString(KEY, o.toString()).apply()
    }

    companion object {
        private const val KEY = "hand_model"

        fun exists(ctx: Context) = GazeModel.prefs(ctx).contains(KEY)

        fun load(ctx: Context): HandModel? = runCatching {
            val o = JSONObject(GazeModel.prefs(ctx).getString(KEY, null) ?: return null)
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
         * @param angles 까딱 연습 동안 기록한 검지 꺾임 각도들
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
            val wx = GazeModel.ridge(Z, samples.map { it.tx.toDouble() })
            val wy = GazeModel.ridge(Z, samples.map { it.ty.toDouble() })
            var sum = 0.0
            Z.forEachIndexed { k, z ->
                var px = 0.0; var py = 0.0
                for (i in 0 until n) { px += z[i] * wx[i]; py += z[i] * wy[i] }
                sum += hypot(px - samples[k].tx, py - samples[k].ty)
            }

            // 까딱 기준: 평소(편) 각도 = 하위 25%, 구부린 각도 = 상위 5%
            var on = GestureEngine.BEND_ON_DEG
            var off = GestureEngine.BEND_OFF_DEG
            if (angles.size > 30) {
                val sorted = angles.sorted()
                val straight = sorted[(sorted.size * 0.25f).toInt()]
                val bent = sorted[(sorted.size * 0.95f).toInt().coerceAtMost(sorted.size - 1)]
                if (bent - straight > 20f) {
                    on = (straight + (bent - straight) * 0.55f).coerceIn(30f, 95f)
                    off = (straight + (bent - straight) * 0.3f).coerceIn(15f, on - 10f)
                }
            }
            return HandModel(mean, std, wx, wy, w, h, on, off, (sum / Z.size).toFloat())
        }
    }
}
