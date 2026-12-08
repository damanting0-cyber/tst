package com.handmouse

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 화면 전체를 덮는(터치는 통과) 투명 뷰. 점 커서 대신 '가상의 손'을 그린다.
 * - 손바닥 + 손가락 뼈대를 빛나는 반투명 손으로
 * - 검지 끝에 조준 링, 구부릴수록 링이 차오름
 * - 구부린 동안 파란 빛, 클릭 순간 물결 + 불꽃 효과
 */
class HandOverlayView(ctx: Context) : View(ctx) {

    class HandPts(val key: String, val pts: FloatArray) // x0,y0,x1,y1,... (21개 관절)

    private val dp = ctx.resources.displayMetrics.density

    // 손가락 뼈대 연결 (MediaPipe 관절 번호)
    private val fingers = arrayOf(
        intArrayOf(0, 1, 2, 3, 4),
        intArrayOf(5, 6, 7, 8),
        intArrayOf(9, 10, 11, 12),
        intArrayOf(13, 14, 15, 16),
        intArrayOf(17, 18, 19, 20),
    )
    private val palm = intArrayOf(0, 1, 5, 9, 13, 17)

    // 손마다 부드럽게 보정된 관절 위치
    private val smooth = HashMap<String, FloatArray>()
    private var hands: List<FloatArray> = emptyList()
    private var touching = false
    private var bend = 0f
    private var cx = 0f
    private var cy = 0f
    private var lastUpdate = 0L

    private class Burst(val x: Float, val y: Float, val t0: Long, val big: Boolean)
    private val bursts = ArrayList<Burst>()

    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val bone = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val softPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()

    /** 가운데가 진하고 가장자리로 갈수록 사라지는 빛 (하드웨어 가속으로 가볍게) */
    private fun softCircle(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        if (r <= 0f) return
        softPaint.shader = RadialGradient(
            x, y, r,
            intArrayOf(color, color and 0x00FFFFFF or ((Color.alpha(color) / 2) shl 24), color and 0x00FFFFFF),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(x, y, r, softPaint)
    }

    private var gaze = false
    private var gazeVisible = false

    fun update(newHands: List<HandPts>, out: GestureEngine.Output, gazeMode: Boolean = false) {
        gaze = gazeMode
        gazeVisible = gazeMode && out.visible
        val seen = HashSet<String>()
        hands = newHands.map { h ->
            seen += h.key
            val prev = smooth[h.key]
            val cur = if (prev == null) h.pts.copyOf() else {
                // 크게 움직이면 바로, 조금 떨리면 천천히 따라감
                val move = hypot(h.pts[16] - prev[16], h.pts[17] - prev[17])
                val a = (move / (40 * dp)).coerceIn(0.35f, 0.9f)
                FloatArray(42) { prev[it] + (h.pts[it] - prev[it]) * a }
            }
            smooth[h.key] = cur
            cur
        }
        smooth.keys.retainAll(seen)
        touching = out.pressed
        bend = out.bend
        cx = out.cursorX
        cy = out.cursorY
        lastUpdate = SystemClock.uptimeMillis()
        invalidate()
    }

    fun clear() {
        hands = emptyList()
        smooth.clear()
        touching = false
        invalidate()
    }

    /** 클릭 순간 효과 (big=스와이프보다 클릭이 더 화려하게) */
    fun burst(x: Float, y: Float, big: Boolean = true) {
        bursts += Burst(x, y, SystemClock.uptimeMillis(), big)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        if (now - lastUpdate > 400) hands = emptyList()

        for (h in hands) drawHand(c, h)
        if (now - lastUpdate > 400) gazeVisible = false
        if (gazeVisible) {
            // 눈 포인터: 넓게 번지는 빛 (시선은 손보다 덜 정확하니 범위를 보여 줌)
            softCircle(c, cx, cy, 46 * dp, Color.argb(if (touching) 150 else 90, 90, 170, 255))
        }
        if (hands.isNotEmpty() || gazeVisible) drawAim(c, now)
        drawBursts(c, now)

        if (bursts.isNotEmpty() || touching) postInvalidateOnAnimation()
    }

    private fun drawHand(c: Canvas, p: FloatArray) {
        val size = hypot(p[0] - p[18], p[1] - p[19]) // 손목(0) ~ 중지 뿌리(9)
        val w = (size * 0.17f).coerceIn(5 * dp, 22 * dp)
        val a = 0.9f

        // 손바닥
        path.reset()
        palm.forEachIndexed { i, j ->
            if (i == 0) path.moveTo(p[j * 2], p[j * 2 + 1]) else path.lineTo(p[j * 2], p[j * 2 + 1])
        }
        path.close()
        fill.color = Color.argb((60 * a).toInt(), 160, 220, 255)
        c.drawPath(path, fill)

        // 손가락: 바깥 빛 → 몸통
        bone.strokeWidth = w
        bone.color = Color.argb((215 * a).toInt(), 235, 248, 255)
        for (f in fingers) {
            path.reset()
            path.moveTo(p[f[0] * 2], p[f[0] * 2 + 1])
            for (k in 1 until f.size) path.lineTo(p[f[k] * 2], p[f[k] * 2 + 1])
            glow.strokeWidth = w * 2.6f
            glow.color = Color.argb((40 * a).toInt(), 80, 190, 255)
            c.drawPath(path, glow)
            glow.strokeWidth = w * 1.7f
            glow.color = Color.argb((80 * a).toInt(), 100, 200, 255)
            c.drawPath(path, glow)
            c.drawPath(path, bone)
        }
        // 손바닥 테두리
        path.reset()
        palm.forEachIndexed { i, j ->
            if (i == 0) path.moveTo(p[j * 2], p[j * 2 + 1]) else path.lineTo(p[j * 2], p[j * 2 + 1])
        }
        path.close()
        bone.strokeWidth = w * 0.55f
        c.drawPath(path, bone)

        // 검지 끝은 더 밝게
        val tx = p[16]; val ty = p[17]
        softCircle(c, tx, ty, w * 2.2f,
            if (touching) Color.argb(230, 40, 140, 255) else Color.argb((170 * a).toInt(), 120, 210, 255))
        fill.color = Color.argb((255 * a).toInt(), 255, 255, 255)
        c.drawCircle(tx, ty, w * 0.55f, fill)
    }

    private fun drawAim(c: Canvas, now: Long) {
        if (touching) {
            // 구부린(누른) 동안: 맥박치듯 퍼지는 파란 빛
            val pulse = 0.5f + 0.5f * sin(now / 90.0).toFloat()
            softCircle(c, cx, cy, (30 + 10 * pulse) * dp, Color.argb(200, 30, 136, 229))
            fill.color = Color.WHITE
            c.drawCircle(cx, cy, 4 * dp, fill)
            return
        }
        // 평소: 작은 조준 링. 검지를 구부릴수록 좁혀지고 진해짐
        val k = bend
        val r = (24 - 12 * k) * dp
        ring.strokeWidth = (1.8f + 1.4f * k) * dp
        ring.color = Color.argb((110 + 145 * k).toInt(), 255, 255, 255)
        c.drawCircle(cx, cy, r, ring)
        if (k > 0f) {
            // 구부린 만큼 차오르는 호
            ring.color = Color.argb(255, 90, 180, 255)
            c.drawArc(cx - r, cy - r, cx + r, cy + r, -90f, 360f * k, false, ring)
        }
        fill.color = Color.argb(230, 255, 255, 255)
        c.drawCircle(cx, cy, 2.5f * dp, fill)
    }

    private fun drawBursts(c: Canvas, now: Long) {
        val it = bursts.iterator()
        while (it.hasNext()) {
            val b = it.next()
            val dur = if (b.big) 520f else 380f
            val t = (now - b.t0) / dur
            if (t >= 1f) { it.remove(); continue }
            val e = 1f - (1f - t) * (1f - t) * (1f - t) // 빠르게 퍼지다 느려짐
            val fade = 1f - t

            // 중심 섬광
            softCircle(c, b.x, b.y, (20 + 34 * e) * dp * (1f - 0.4f * t), Color.argb((240 * fade).toInt(), 255, 220, 90))

            // 물결 두 겹
            ring.strokeWidth = (5 * fade + 1) * dp
            ring.color = Color.argb((255 * fade).toInt(), 255, 255, 255)
            c.drawCircle(b.x, b.y, (10 + 70 * e) * dp, ring)
            if (t > 0.15f) {
                val t2 = ((t - 0.15f) / 0.85f)
                val e2 = 1f - (1f - t2) * (1f - t2)
                ring.color = Color.argb((180 * (1f - t2)).toInt(), 120, 200, 255)
                c.drawCircle(b.x, b.y, (10 + 50 * e2) * dp, ring)
            }

            // 불꽃 튀기
            if (b.big) {
                bone.strokeWidth = 3 * dp * fade + dp
                bone.color = Color.argb((255 * fade).toInt(), 255, 235, 150)
                val n = 12
                for (k in 0 until n) {
                    val ang = (k * 2 * Math.PI / n + b.t0 % 7 * 0.1).toFloat()
                    val r1 = (16 + 60 * e) * dp
                    val r2 = r1 + 14 * dp * fade
                    c.drawLine(
                        b.x + cos(ang) * r1, b.y + sin(ang) * r1,
                        b.x + cos(ang) * r2, b.y + sin(ang) * r2, bone
                    )
                }
            }
        }
    }
}
