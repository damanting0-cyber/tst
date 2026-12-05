package com.supercell.brawlstars

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 시험용 가짜 브롤스타즈.
 *  - 로비: 노란 PLAY 버튼 → 누르면 45초 게임
 *  - 게임: 양옆 검은 띠, 오른쪽 아래 빨간 공격 버튼, 왼쪽 아래 파란 조이스틱,
 *          실제 타일 크기(가로 0.0667H, 세로 0.057H)의 지도(땅·부쉬·벽), 화면 가운데 내 캐릭터,
 *          돌아다니는 상대(빨간 체력바), 20초 뒤부터 바깥에서 좁혀오는 독구름
 *  - 왼쪽 절반을 누르고 끌면 그 방향으로 이동 (카메라가 따라감)
 *  - 1초마다 위치를 로그로 남겨서, 자동 이동이 실제로 캐릭터를 움직였는지 확인
 */
class GameApp : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(Board(this))
    }

    class Board(ctx: Context) : View(ctx) {
        companion object {
            const val MW = 34; const val MH = 30
            const val BATTLE_MS = 45_000L
        }

        private val p = Paint()
        private val pa = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true }

        // 0 땅, 1 부쉬, 2 벽
        private val map = Array(MH) { IntArray(MW) }
        init {
            val rnd = java.util.Random(7)
            for (j in 0 until MH) for (i in 0 until MW) if (i == 0 || j == 0 || i == MW - 1 || j == MH - 1) map[j][i] = 2
            repeat(16) {   // 부쉬 덩어리
                val w = 3 + rnd.nextInt(3); val h = 2 + rnd.nextInt(3)
                val x = 2 + rnd.nextInt(MW - w - 3); val y = 2 + rnd.nextInt(MH - h - 3)
                for (j in y until y + h) for (i in x until x + w) map[j][i] = 1
            }
            repeat(12) {   // 벽 덩어리
                val horiz = rnd.nextBoolean(); val len = 2 + rnd.nextInt(3)
                val x = 2 + rnd.nextInt(MW - 6); val y = 2 + rnd.nextInt(MH - 6)
                for (k in 0 until len) { val (i, j) = if (horiz) x + k to y else x to y + k; if (map[j][i] == 0) map[j][i] = 2 }
            }
            // 시작 자리 주변은 땅
            for (j in 13..17) for (i in 15..19) map[j][i] = 0
        }

        private var battle = false
        private var battleStart = 0L
        private var px = 17.5f; private var py = 15.5f        // 내 위치 (칸 단위)
        private var ex = 8.5f; private var ey = 8.5f           // 상대 위치
        private var lastStep = 0L
        private var lastLog = 0L
        private var moved = 0f; private var movedTotal = 0f
        private var bushMs = 0L; private var gasMs = 0L
        private var touchId = -1
        private var downX = 0f; private var downY = 0f; private var curX = 0f; private var curY = 0f
        private var taps = 0
        private var hiddenUntil = 0L

        private fun btn() = RectF(width * 0.68f, height * 0.78f, width * 0.95f, height * 0.93f)
        private fun cw() = height * 0.0667f
        private fun ch() = height * 0.057f
        private fun vl() = width * 0.13f
        private fun vr() = width * 0.87f
        private fun joyC() = width * 0.075f to height * 0.80f
        private fun gasRing(now: Long): Int = if (!battle) 0 else ((now - battleStart - 20_000L) / 2500L).toInt().coerceAtLeast(0)
        private fun isGas(i: Int, j: Int, now: Long): Boolean { val g = gasRing(now); return g > 0 && (i < g || j < g || i >= MW - g || j >= MH - g) }
        private fun tile(i: Int, j: Int) = if (i in 0 until MW && j in 0 until MH) map[j][i] else 2

        private fun startBattle() {
            battle = true; battleStart = SystemClock.uptimeMillis(); lastStep = battleStart
            px = 17.5f; py = 15.5f; movedTotal = 0f; bushMs = 0; gasMs = 0
            Log.i("FAKE", "battle start")
        }

        private fun step(now: Long) {
            val dt = ((now - lastStep).coerceIn(0, 100)) / 1000f
            lastStep = now
            // 내 이동: 누른 자리 기준으로 끈 방향, 초당 2.4칸
            if (touchId >= 0) {
                val vx = curX - downX; val vy = curY - downY
                val len = hypot(vx, vy)
                if (len > height * 0.02f) {
                    val sp = 2.4f * dt
                    // 화면 픽셀 방향을 칸 단위로 (가로 세로 칸 크기가 다름)
                    val dx = vx / len * sp; val dy = vy / len * sp * (cw() / ch())
                    val nx = px + dx; val ny = py + dy
                    if (tile(floor(nx).toInt(), floor(py).toInt()) != 2) { px = nx }
                    if (tile(floor(px).toInt(), floor(ny).toInt()) != 2) { py = ny }
                    val d = hypot(dx, dy); moved += d; movedTotal += d
                }
            }
            // 상대: 천천히 원을 그리며 돌아다님
            val t = (now - battleStart) / 1000.0
            ex = (17 + 9 * cos(t * 0.25)).toFloat(); ey = (15 + 8 * sin(t * 0.31)).toFloat()
            val ti = floor(px).toInt(); val tj = floor(py).toInt()
            if (tile(ti, tj) == 1) bushMs += (dt * 1000).toLong()
            if (isGas(ti, tj, now)) gasMs += (dt * 1000).toLong()
            if (now - lastLog >= 1000) {
                lastLog = now
                val foe = hypot(px - ex, py - ey)
                Log.i("FAKE", "pos t=${(now - battleStart) / 1000} x=%.1f y=%.1f moved=%.2f bush=%b gas=%b foe=%.1f touch=%b".format(
                    px, py, moved, tile(ti, tj) == 1, isGas(ti, tj, now), foe, touchId >= 0))
                moved = 0f
            }
            if (now - battleStart > BATTLE_MS) {
                battle = false; touchId = -1
                Log.i("FAKE", "battle end moved=%.1f bushSec=%d gasSec=%d".format(movedTotal, bushMs / 1000, gasMs / 1000))
            }
        }

        override fun onDraw(c: Canvas) {
            val now = SystemClock.uptimeMillis()
            postInvalidateDelayed(33)
            val W = width.toFloat(); val H = height.toFloat()
            if (!battle) { drawLobby(c, W, H); return }
            step(now)
            // 땅 + 지도 (카메라: 내 캐릭터가 게임 영역 가운데)
            val cx = (vl() + vr()) / 2f; val cy = H * 0.5f
            p.color = Color.rgb(214, 170, 120); c.drawRect(0f, 0f, W, H, p)
            val cw = cw(); val ch = ch()
            val i0 = floor(px - (cx - vl()) / cw).toInt() - 1; val i1 = floor(px + (vr() - cx) / cw).toInt() + 1
            val j0 = floor(py - cy / ch).toInt() - 1; val j1 = floor(py + (H - cy) / ch).toInt() + 1
            for (j in j0..j1) for (i in i0..i1) {
                val l = cx + (i - px) * cw; val t = cy + (j - py) * ch
                val k = tile(i, j)
                p.color = when {
                    isGas(i, j, now) -> Color.rgb(148, 229, 134)
                    k == 1 -> if ((i + j) % 2 == 0) Color.rgb(10, 176, 30) else Color.rgb(6, 160, 22)
                    k == 2 -> Color.rgb(210, 50, 130)
                    (i + j) % 2 == 0 -> Color.rgb(214, 170, 120)
                    else -> Color.rgb(204, 160, 112)
                }
                if (k != 0 || isGas(i, j, now) || (i + j) % 2 != 0) c.drawRect(l, t, l + cw + 1, t + ch + 1, p)
                if (k == 2) { p.color = Color.rgb(120, 25, 80); c.drawRect(l, t + ch * 0.75f, l + cw + 1, t + ch + 1, p) }
            }
            // 상대: 몸 + 빨간 체력바
            val sx = cx + (ex - px) * cw; val sy = cy + (ey - py) * ch
            p.color = Color.rgb(60, 60, 70); c.drawRect(sx - cw * 0.35f, sy - ch * 0.9f, sx + cw * 0.35f, sy, p)
            p.color = Color.rgb(230, 30, 40); c.drawRect(sx - cw * 0.55f, sy - ch * 1.35f, sx + cw * 0.55f, sy - ch * 1.15f, p)
            // 내 캐릭터: 밖이면 명암이 큼(흰 얼굴 + 진한 몸), 부쉬 안이면 부쉬색으로 흐려짐
            val inBush = tile(floor(px).toInt(), floor(py).toInt()) == 1
            val bodyL = cx - H * 0.035f; val bodyR = cx + H * 0.035f
            if (!inBush) {
                p.color = Color.rgb(30, 30, 60); c.drawRect(bodyL, cy - H * 0.055f, bodyR, cy + H * 0.006f, p)
                p.color = Color.rgb(250, 240, 220); c.drawRect(bodyL + H * 0.012f, cy - H * 0.05f, bodyR - H * 0.012f, cy - H * 0.025f, p)
            } else {
                p.color = Color.rgb(20, 120, 30); c.drawRect(bodyL, cy - H * 0.055f, bodyR, cy + H * 0.006f, p)
                p.color = Color.rgb(26, 132, 36); c.drawRect(bodyL + H * 0.012f, cy - H * 0.05f, bodyR - H * 0.012f, cy - H * 0.025f, p)
            }
            // 양옆 검은 띠
            p.color = Color.BLACK; c.drawRect(0f, 0f, vl(), H, p); c.drawRect(vr(), 0f, W, H, p)
            // 조이스틱 (바탕 + 손잡이, 누르면 손잡이가 따라감)
            val (jx, jy) = joyC()
            pa.color = Color.rgb(9, 47, 86); c.drawCircle(jx, jy, H * 0.11f, pa)
            var kx = jx; var ky = jy
            if (touchId >= 0) {
                val vx = curX - downX; val vy = curY - downY; val len = hypot(vx, vy).coerceAtLeast(1f)
                val r = minOf(len, H * 0.08f); kx = jx + vx / len * r; ky = jy + vy / len * r
            }
            pa.color = Color.rgb(30, 110, 230); c.drawCircle(kx, ky, H * 0.06f, pa)
            // 공격 버튼
            pa.color = Color.rgb(170, 35, 35); c.drawCircle(W * 0.94f, H * 0.86f, H * 0.08f, pa)
        }

        private fun drawLobby(c: Canvas, W: Float, H: Float) {
            p.color = Color.rgb(40, 30, 80); c.drawRect(0f, 0f, W, H, p)
            val r = btn()
            if (SystemClock.uptimeMillis() > hiddenUntil) {
                pa.color = Color.rgb(246, 200, 24); c.drawRoundRect(r, 14f, 14f, pa)
                text.textSize = r.height() * 0.45f
                c.drawText("PLAY $taps", r.centerX(), r.centerY() + text.textSize * 0.35f, text)
            }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val idx = e.actionIndex
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    val x = e.getX(idx); val y = e.getY(idx)
                    Log.i("FAKE", "down x=${x.toInt()} y=${y.toInt()} battle=$battle")
                    if (battle && touchId < 0 && x < width * 0.5f) {
                        touchId = e.getPointerId(idx); downX = x; downY = y; curX = x; curY = y
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val k = e.findPointerIndex(touchId)
                    if (k >= 0) { curX = e.getX(k); curY = e.getY(k) }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                    if (e.getPointerId(idx) == touchId || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                        val a = Math.toDegrees(atan2((curY - downY).toDouble(), (curX - downX).toDouble())).toInt()
                        Log.i("FAKE", "joy up len=${hypot(curX - downX, curY - downY).toInt()} angle=$a")
                        touchId = -1
                    }
                    if (!battle && e.actionMasked == MotionEvent.ACTION_UP && btn().contains(e.getX(idx), e.getY(idx)) &&
                        SystemClock.uptimeMillis() > hiddenUntil) {
                        taps++; hiddenUntil = SystemClock.uptimeMillis() + 3000
                        Log.i("FAKE", "play tapped taps=$taps")
                        startBattle()
                    }
                }
            }
            return true
        }
    }
}
