package com.daman.keycursor

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.Surface

/**
 * 중력 센서 → 화면 기준 (x, y, z)로 돌려서 넘겨줌.
 * 화면이 가로로 돌아가면 축도 같이 돌리고, 기준 자세를 다시 잡게 알려줌.
 */
class TiltSensor(
    ctx: Context,
    private val display: () -> Display?,
    private val onRotate: () -> Unit,
    private val onSample: (Float, Float, Float) -> Unit,
) : SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private var on = false
    private var lastRot = -1
    val available get() = sensor != null

    fun start() {
        if (on || sensor == null) return
        on = sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() {
        if (!on) return
        sm.unregisterListener(this)
        on = false
        lastRot = -1
    }

    override fun onSensorChanged(e: SensorEvent) {
        val x = e.values[0]; val y = e.values[1]; val z = e.values[2]
        val rot = display()?.rotation ?: Surface.ROTATION_0
        if (rot != lastRot) { if (lastRot >= 0) onRotate(); lastRot = rot }
        when (rot) {
            Surface.ROTATION_90 -> onSample(-y, x, z)
            Surface.ROTATION_180 -> onSample(-x, -y, z)
            Surface.ROTATION_270 -> onSample(y, -x, z)
            else -> onSample(x, y, z)
        }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}

/**
 * 손가락을 내린 채 계속 움직이기 (끌기·스크롤).
 * 접근성 제스처를 짧은 조각(약 40ms)으로 나눠 이어 붙임 → 진짜 손가락처럼 한 번의 터치로 보임.
 */
class TouchStream(private val svc: AccessibilityService) {
    private sealed class Op { data class Down(val x: Float, val y: Float) : Op(); data class Move(val x: Float, val y: Float) : Op(); data class Up(val x: Float, val y: Float) : Op() }

    private val ops = ArrayDeque<Op>()
    private var stroke: GestureDescription.StrokeDescription? = null
    private var down = false
    private var busy = false
    private var lx = 0f; private var ly = 0f
    private val main = Handler(Looper.getMainLooper())
    private val seg = 40L

    /** 정수 좌표로: 이어지는 조각의 시작점이 앞 조각 끝점과 '정확히' 같아야 시스템이 이어 줌 */
    private fun r(v: Float) = Math.round(v.coerceAtLeast(0f)).toFloat()

    fun down(x: Float, y: Float) { ops.addLast(Op.Down(x, y)); pump() }
    fun move(x: Float, y: Float) {
        // 이어진 이동은 마지막 것만 있으면 됨
        if (ops.lastOrNull() is Op.Move) ops.removeLast()
        ops.addLast(Op.Move(x, y))
    }
    fun up(x: Float, y: Float) { ops.addLast(Op.Up(x, y)); pump() }

    fun reset() { ops.clear(); down = false; busy = false; stroke = null }

    /** 매 화면 + 조각이 끝날 때마다 호출 */
    fun pump() {
        if (busy) return
        if (!down) {
            // 다음 '내림'까지 넘김
            while (ops.isNotEmpty() && ops.first() !is Op.Down) ops.removeFirst()
            val d = ops.removeFirstOrNull() as? Op.Down ?: return
            down = true; stroke = null; lx = r(d.x); ly = r(d.y)
        }
        // 다음 목표점: 이동들은 합치고, 올림이 오면 거기서 끝
        var tx = lx; var ty = ly; var final = false
        while (ops.isNotEmpty()) {
            when (val o = ops.first()) {
                is Op.Move -> { tx = r(o.x); ty = r(o.y); ops.removeFirst() }
                is Op.Up -> { tx = r(o.x); ty = r(o.y); ops.removeFirst(); final = true; break }
                is Op.Down -> { final = true; break } // 올림 없이 새로 내리면 지금 걸 끝냄
            }
            if (final) break
        }
        // 길이 0인 조각은 시스템이 '탭'으로 보고 이어 붙이기를 거부함 → 가만히 있을 땐 1px 왕복
        val p = Path().apply {
            moveTo(lx, ly)
            if (tx == lx && ty == ly) { lineTo(lx + 1f, ly); lineTo(lx, ly) } else lineTo(tx, ty)
        }
        val prev = stroke
        val s = try {
            if (prev == null) GestureDescription.StrokeDescription(p, 0, seg, !final)
            else prev.continueStroke(p, 0, seg, !final)
        } catch (e: Throwable) { Log.e(KeyService.TAG, "터치 조각 실패", e); reset(); return }
        stroke = s
        lx = tx; ly = ty
        busy = true
        val ok = svc.dispatchGesture(GestureDescription.Builder().addStroke(s).build(), object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) {
                busy = false
                if (final) { down = false; stroke = null }
                main.post { pump() }
            }
            override fun onCancelled(d: GestureDescription?) {
                Log.w(KeyService.TAG, "터치 이어가기 취소됨")
                busy = false; down = false; stroke = null
                main.post { pump() }
            }
        }, null)
        if (!ok) { busy = false; down = false; stroke = null }
    }
}
