package com.daman.boxstack

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.provider.MediaStore
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * 진단 기록: 최근 화면을 작게 저장해 두었다가, 탭할 때마다
 * 탭 앞 0.25초 ~ 뒤 0.6초 장면을 한 장의 사진(갤러리 Pictures/BoxStack)으로 남긴다.
 * 각 칸에 하늘색 = 움직이는 박스 중심, 초록 = 아래 박스 중심, 빨간 테두리 = 실제 탭 순간.
 */
class DebugRec {
    @Volatile var enabled = true
    private val CAP = 120
    private val TW = 150                 // 작은 화면 너비
    private var th = 0
    private val pix = arrayOfNulls<IntArray>(CAP)
    private val ts = DoubleArray(CAP)
    private val mx = FloatArray(CAP)
    private val tx = FloatArray(CAP)
    private var head = 0; private var count = 0
    private var scaleTo = 1f            // 캡처 좌표 → 작은 화면 좌표

    private var dumpAt = -1.0
    private var tapAt = 0.0
    private var info = ""
    private var saved = 0

    fun add(buf: ByteBuffer, w: Int, h: Int, rowStride: Int, pxStride: Int, t: Double, moverX: Float, targetX: Float) {
        if (!enabled) return
        val step = w.toFloat() / TW
        val hh = (h / step).toInt()
        if (hh != th) { th = hh; for (i in 0 until CAP) pix[i] = null; count = 0 }
        scaleTo = 1f / step
        val a = pix[head] ?: IntArray(TW * th).also { pix[head] = it }
        var k = 0
        for (y in 0 until th) {
            val base = (y * step).toInt() * rowStride
            for (x in 0 until TW) {
                val o = base + (x * step).toInt() * pxStride
                a[k++] = (0xff shl 24) or ((buf.get(o).toInt() and 0xff) shl 16) or
                    ((buf.get(o + 1).toInt() and 0xff) shl 8) or (buf.get(o + 2).toInt() and 0xff)
            }
        }
        ts[head] = t; mx[head] = moverX; tx[head] = targetX
        head = (head + 1) % CAP; if (count < CAP) count++
    }

    /** 탭을 예약하면 호출 */
    fun onTap(at: Double, text: String) {
        if (!enabled || dumpAt > 0) return
        tapAt = at; dumpAt = at + 600; info = text
    }

    /** 매 화면 호출: 탭 뒤 0.6초가 지났으면 저장 */
    fun maybeDump(ctx: Context, now: Double) {
        if (dumpAt < 0 || now < dumpAt) return
        dumpAt = -1.0
        if (saved >= 15) return
        // 고를 화면들
        val idx = ArrayList<Int>()
        for (i in 0 until count) {
            val j = (head - count + i + CAP) % CAP
            if (ts[j] >= tapAt - 250 && ts[j] <= tapAt + 600) idx.add(j)
        }
        if (idx.isEmpty()) return
        // 최대 30칸으로 솎기
        val pick = if (idx.size <= 30) idx else List(30) { idx[it * idx.size / 30] }
        val frames = pick.map { j -> Triple(pix[j]!!.copyOf(), ts[j], mx[j] to tx[j]) }
        val tapIdx = frames.indexOfFirst { it.second >= tapAt }
        val w = TW; val h = th; val sc = scaleTo; val tap = tapAt; val text = info
        saved++
        val n = saved
        thread(name = "dump") {
            try {
                val cols = 6
                val rows = (frames.size + cols - 1) / cols
                val head = 70
                val out = Bitmap.createBitmap(cols * (w + 4), head + rows * (h + 22), Bitmap.Config.ARGB_8888)
                val c = Canvas(out); c.drawColor(Color.BLACK)
                val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 15f }
                text.split("\n").forEachIndexed { i, s -> c.drawText(s, 6f, 20f + i * 18f, tp) }
                val pm = Paint().apply { color = Color.rgb(0, 220, 255); strokeWidth = 2f }
                val pt = Paint().apply { color = Color.rgb(0, 230, 90); strokeWidth = 2f }
                val pr = Paint().apply { color = Color.RED; style = Paint.Style.STROKE; strokeWidth = 4f }
                val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 14f }
                frames.forEachIndexed { i, (px, t, mt) ->
                    val x0 = (i % cols) * (w + 4) + 2
                    val y0 = head + (i / cols) * (h + 22)
                    val bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
                    c.drawBitmap(bmp, x0.toFloat(), y0.toFloat(), null); bmp.recycle()
                    if (mt.second >= 0) { val x = x0 + mt.second * sc; c.drawLine(x, y0 + h * 0.3f, x, y0 + h.toFloat(), pt) }
                    if (mt.first >= 0) { val x = x0 + mt.first * sc; c.drawLine(x, y0 + h * 0.2f, x, y0 + h * 0.7f, pm) }
                    if (i == tapIdx) c.drawRect(Rect(x0, y0, x0 + w, y0 + h), pr)
                    c.drawText("%+.0fms".format(t - tap), x0 + 4f, y0 + h + 16f, small)
                }
                val name = "tap_" + SimpleDateFormat("HHmmss", Locale.US).format(Date()) + "_$n.png"
                val cv = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/BoxStack")
                }
                val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                if (uri != null) ctx.contentResolver.openOutputStream(uri)?.use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
                out.recycle()
            } catch (e: Throwable) {
                android.util.Log.e("BOX", "dump", e)
            }
        }
    }

    fun reset() { dumpAt = -1.0; saved = 0 }
}
