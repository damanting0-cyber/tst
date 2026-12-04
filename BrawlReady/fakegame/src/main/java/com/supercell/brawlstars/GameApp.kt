package com.supercell.brawlstars

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.View

class GameApp : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(Board(this))
    }

    class Board(ctx: Context) : View(ctx) {
        private val bg = Paint().apply { color = Color.rgb(40, 30, 80) }
        private val yellow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(246, 200, 24) }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true
        }
        private val red = Paint().apply { color = Color.rgb(235, 23, 45) }
        private val bush = Paint().apply { color = Color.rgb(15, 147, 172) }
        private val joy = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(30, 110, 230) }
        private var taps = 0
        private var moves = 0
        private var hiddenUntil = 0L
        private fun btnVisible() = android.os.SystemClock.uptimeMillis() > hiddenUntil
        private fun btn() = RectF(width * 0.68f, height * 0.78f, width * 0.95f, height * 0.93f)

        override fun onDraw(c: Canvas) {
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
            val r = btn()
            if (btnVisible()) {
                c.drawRoundRect(r, 14f, 14f, yellow)
                text.textSize = r.height() * 0.45f
                c.drawText("PLAY $taps", r.centerX(), r.centerY() + text.textSize * 0.35f, text)
            }
            postInvalidateDelayed(50)
            c.drawCircle(width * 0.115f, height * 0.87f, height * 0.06f, joy)
            // 부쉬 2개 (청록)
            c.drawRect(width * 0.60f, height * 0.40f, width * 0.70f, height * 0.55f, bush)
            c.drawRect(width * 0.20f, height * 0.25f, width * 0.28f, height * 0.38f, bush)
            // 움직이는 '상대' 체력바 (테스트용)
            val t = android.os.SystemClock.uptimeMillis() / 1000.0
            val ex = (width * (0.5 + 0.25 * Math.sin(t))).toFloat()
            c.drawRect(ex - width * 0.03f, height * 0.30f, ex + width * 0.03f, height * 0.32f, red)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_CANCEL)
                Log.i("FAKE", "${MotionEvent.actionToString(e.action)} x=${e.x.toInt()} y=${e.y.toInt()} btnVisible=${btnVisible()}")
            if (e.actionMasked == MotionEvent.ACTION_MOVE && (++moves % 15 == 0)) {
                val a = Math.toDegrees(Math.atan2((e.y - height * 0.87f).toDouble(), (e.x - width * 0.115f).toDouble())).toInt()
                Log.i("FAKE", "move#$moves x=${e.x.toInt()} y=${e.y.toInt()} angle=$a")
            }
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                val inBtn = btnVisible() && btn().contains(e.x, e.y)
                if (inBtn) { taps++; hiddenUntil = android.os.SystemClock.uptimeMillis() + 12000 }  // 12초간 '게임 중'

                Log.i("FAKE", "up x=${e.x.toInt()} y=${e.y.toInt()} inButton=$inBtn taps=$taps size=${width}x$height")
                invalidate()
            }
            return true
        }
    }
}
