package com.glassagent.android.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Sóng sin tắt dần, biên độ tăng mỗi khi Agent chuyển bước hoặc có giọng nói. */
class HarmonicWaveView(ctx: Context) : View(ctx) {
    private var amp = 0.25f
    private var lastPulse = 0L
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()

    fun pulse() {
        amp = 1f
        lastPulse = System.currentTimeMillis()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        paint.shader = LinearGradient(
            0f, 0f, w.toFloat(), 0f,
            intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#FB923C"), Color.parseColor("#F97316")),
            null, Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val mid = h / 2f
        val t = System.currentTimeMillis() / 1000.0
        amp = (amp * 0.985f).coerceAtLeast(0.18f)
        path.reset()
        val n = 80
        for (i in 0..n) {
            val x = w * i / n
            val u = i.toDouble() / n
            val env = exp(-3.0 * u) + 0.12
            val y = mid + (sin(2.0 * PI * (u * 3.0 - t * 1.4)) * env * amp * (h * 0.42)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, paint)
        postInvalidateOnAnimation()
    }
}
