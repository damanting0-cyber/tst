package com.handmouse

import android.content.Context
import kotlin.math.abs

/** 설정 저장소 + 릿지 회귀(학습) 계산 */
object Regression {
    private const val LAMBDA = 2.0

    fun prefs(ctx: Context) = ctx.getSharedPreferences("handmouse", Context.MODE_PRIVATE)

    /** (ZᵀZ + λI) w = Zᵀy 풀기 (0번 상수항은 규제 안 함) */
    fun ridge(Z: List<DoubleArray>, y: List<Double>): DoubleArray {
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
