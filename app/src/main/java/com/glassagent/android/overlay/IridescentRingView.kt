package com.glassagent.android.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Vòng trạng thái 3 dải cam, hổ phách, trắng uốn lượn hữu cơ, vẽ liên tục bằng Canvas. */
class IridescentRingView(ctx: Context) : View(ctx) {
    var centerText: String = ""
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }
    var active: Boolean = true
    var darkText: Boolean = false

    /** Kiểu lõi tròn giữa vòng theo .mob-ring-core: 0 sáng, 1 tối, 2 kính lỏng, 3 kính lỏng trên nền sáng. */
    var coreStyle: Int = 2
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }

    private val ribbons = listOf(
        intArrayOf(Color.parseColor("#F97316"), Color.parseColor("#FDBA74"), Color.parseColor("#EA580C")),
        intArrayOf(Color.parseColor("#FB923C"), Color.parseColor("#FBBF24"), Color.parseColor("#F97316")),
        intArrayOf(Color.WHITE, Color.parseColor("#FFEDD5"), Color.WHITE),
    )
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val path = Path()
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val coreStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        paint.strokeWidth = minOf(w, h) * 0.055f
        val base = minOf(w, h) / 2f - paint.strokeWidth - 4f
        val t = System.currentTimeMillis() / 1000.0
        val speed = if (active) 1.0 else 0.35
        for ((i, colors) in ribbons.withIndex()) {
            path.reset()
            val steps = 90
            val phase = t * speed * (1.0 + i * 0.35) + i * 2.1
            for (s in 0..steps) {
                val a = 2.0 * PI * s / steps
                val wobble = sin(a * (3 + i) + phase) * base * 0.075 + cos(a * 2 - phase * 0.8) * base * 0.045
                val r = base - i * paint.strokeWidth * 0.55f + wobble.toFloat()
                val x = cx + (r * cos(a)).toFloat()
                val y = cy + (r * sin(a)).toFloat()
                if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            val sg = SweepGradient(cx, cy, colors, null)
            canvas.save()
            canvas.rotate((t * 40.0 * speed * (i + 1)).toFloat() % 360f, cx, cy)
            paint.shader = sg
            paint.alpha = if (i == 2) 200 else 235
            canvas.drawPath(path, paint)
            canvas.restore()
        }
        paint.shader = null
        // Lõi kính 44/68 đường kính vòng, nền radial-gradient lệch (32%, 28%) như maket.
        val rc = minOf(w, h) * (44f / 68f) / 2f
        val (c1, c2, edge, txt) = when (coreStyle) {
            0 -> arrayOf(Color.argb(235, 255, 255, 255), Color.argb(140, 255, 255, 255), Color.argb(242, 255, 255, 255), Color.parseColor("#0B1220"))
            1 -> arrayOf(Color.argb(51, 255, 255, 255), Color.argb(143, 10, 14, 24), Color.argb(66, 255, 255, 255), Color.WHITE)
            3 -> arrayOf(Color.argb(240, 255, 255, 255), Color.argb(199, 226, 232, 240), Color.argb(41, 15, 23, 42), Color.parseColor("#0B1220"))
            else -> arrayOf(Color.argb(107, 255, 255, 255), Color.argb(31, 255, 255, 255), Color.argb(166, 255, 255, 255), Color.WHITE)
        }
        corePaint.shader = RadialGradient(cx - rc * 0.36f, cy - rc * 0.44f, rc * 1.98f, c1, c2, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, rc, corePaint)
        coreStroke.strokeWidth = resources.displayMetrics.density
        coreStroke.color = edge
        canvas.drawCircle(cx, cy, rc - coreStroke.strokeWidth / 2f, coreStroke)
        textPaint.color = txt
        textPaint.letterSpacing = -0.04f
        textPaint.textSize = minOf(w, h) * (12.5f / 68f)
        val ty = cy - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(centerText, cx, ty, textPaint)
        postInvalidateOnAnimation()
    }
}
