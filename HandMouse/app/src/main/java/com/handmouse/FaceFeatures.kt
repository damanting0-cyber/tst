package com.handmouse

import kotlin.math.hypot

/**
 * MediaPipe 얼굴 관절(478개, 홍채 포함)에서 시선 추정에 쓸 값을 뽑는다.
 *
 * 눈마다:
 *  - u, v : 눈꼬리~눈머리 기준 좌표계에서 홍채 중심의 위치 (눈 너비로 나눔 → 거리·고개 기울기와 무관)
 *  - ear  : 눈 뜬 정도 (위아래 눈꺼풀 거리 ÷ 눈 너비)
 * 얼굴 전체:
 *  - hx, hy : 코끝이 두 눈 가운데에서 얼마나 벗어났나 (고개 좌우·위아래 돌림)
 *  - cx, cy : 화면(카메라) 안에서 얼굴 위치
 *  - s      : 두 눈 사이 거리 = 얼굴과의 거리 (가까울수록 큼)
 *
 * 좌표는 이미 좌우 반전된 카메라 이미지 기준. 눈 A/B는 이미지 왼쪽/오른쪽 눈.
 */
object FaceFeatures {

    class Eye(val u: Float, val v: Float, val ear: Float)

    class Face(
        val a: Eye, val b: Eye,
        val hx: Float, val hy: Float,
        val cx: Float, val cy: Float,
        val s: Float,
    ) {
        fun eye(which: Int) = if (which == 0) a else b
    }

    // 눈 A: 바깥 33, 안쪽 133, 위 159, 아래 145, 홍채 468
    // 눈 B: 안쪽 362, 바깥 263, 위 386, 아래 374, 홍채 473
    private val EYE_A = intArrayOf(33, 133, 159, 145, 468)
    private val EYE_B = intArrayOf(362, 263, 386, 374, 473)
    private const val NOSE = 1

    fun extract(xs: FloatArray, ys: FloatArray, aspect: Float): Face? {
        if (xs.size < 478) return null
        // 가로세로 비율 보정 (x에 aspect를 곱해 정사각 좌표로)
        val X = FloatArray(xs.size) { xs[it] * aspect }
        val Y = ys

        fun eye(idx: IntArray): Eye {
            val (c1, c2, top, bot, iris) = idx.toList()
            val ex = X[c2] - X[c1]; val ey = Y[c2] - Y[c1]
            val w = hypot(ex, ey).coerceAtLeast(1e-5f)
            val ux = ex / w; val uy = ey / w        // 눈 가로 방향
            val px = -uy; val py = ux               // 눈 세로 방향
            val mx = (X[c1] + X[c2]) / 2f; val my = (Y[c1] + Y[c2]) / 2f
            val ix = X[iris] - mx; val iy = Y[iris] - my
            val u = (ix * ux + iy * uy) / w
            val v = (ix * px + iy * py) / w
            val ear = hypot(X[top] - X[bot], Y[top] - Y[bot]) / w
            return Eye(u, v, ear)
        }

        val a = eye(EYE_A)
        val b = eye(EYE_B)
        val lx = (X[33] + X[133]) / 2f; val ly = (Y[33] + Y[133]) / 2f
        val rx = (X[362] + X[263]) / 2f; val ry = (Y[362] + Y[263]) / 2f
        val s = hypot(rx - lx, ry - ly).coerceAtLeast(1e-5f)
        val mx = (lx + rx) / 2f; val my = (ly + ry) / 2f
        val hx = (X[NOSE] - mx) / s
        val hy = (Y[NOSE] - my) / s
        return Face(a, b, hx, hy, mx / aspect, my, s)
    }
}
