package com.glassagent.android.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.provider.Settings
import android.view.View
import com.glassagent.android.agent.RunUi
import com.glassagent.android.sound.RunEnd
import com.glassagent.android.ui.lumi.LumiFrame
import com.glassagent.android.ui.lumi.LumiMood
import com.glassagent.android.ui.lumi.LumiMotion
import com.glassagent.android.ui.lumi.LumiRenderer
import java.util.Calendar

/** Lumi trên Mini-Bar và bong bóng nổi. Có [number] thì con số nằm trong viên nhỏ dưới vòng, để đôi mắt vẫn thấy được. */
class LumiOrbView(ctx: Context) : View(ctx) {
    var mood = LumiMood.HAPPY
    var light = true
        set(v) { field = v; invalidate() }
    var number = ""
        set(v) { field = v; invalidate() }

    /** Bong bóng không có khung nên cần lớp lót để mắt và số vẫn rõ trên mọi ứng dụng. */
    var backed = false
        set(v) { field = v; invalidate() }

    /** Nút gửi của ô chat: mũi tên nằm giữa vòng, không có mắt, giống nút gửi của thanh nhập trong app. */
    var arrow = false
        set(v) { field = v; invalidate() }

    /** Mini-Bar nghỉ có thể nằm trên màn hình cả ngày, nên Lumi đứng yên cho đỡ tốn pin. */
    var resting = false
        set(v) { if (field != v) { field = v; invalidate() } }

    private val still = Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    private val renderer = LumiRenderer()
    private var motion: LumiMotion? = null
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val digits = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        fontFeatureSettings = "tnum"
    }

    override fun onDraw(canvas: Canvas) {
        val size = width.toFloat()
        val ms = System.currentTimeMillis()
        val m = motion ?: LumiMotion(ms).also { motion = it }
        m.step(ms, mood, hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
        if (backed) {
            fill.color = if (light) Color.WHITE else 0xFF0B0F19.toInt()
            canvas.drawCircle(size / 2, size / 2, size * 0.33f, fill)
        }
        val frame = if (still) LumiFrame(mood) else m.frame
        renderer.draw(canvas, size, if (still) 0f else (ms % 3_600_000L) / 1000f, frame, light, symbols = !arrow, eyes = !arrow)
        if (arrow) drawArrow(canvas)
        if (number.isNotEmpty()) {
            digits.color = if (light) 0xFF0B0F19.toInt() else Color.WHITE
            digits.textSize = size * 0.19f
            val h = size * 0.29f
            val w = maxOf(digits.measureText(number) + h * 0.9f, h * 1.5f)
            val y = height - h / 2 - 1
            fill.color = if (light) 0xF2FFFFFF.toInt() else 0xF20B0F19.toInt()
            edge.color = if (light) 0x290F172A else 0x3DFFFFFF
            edge.strokeWidth = size * 0.016f
            canvas.drawRoundRect(size / 2 - w / 2, y - h / 2, size / 2 + w / 2, y + h / 2, h / 2, h / 2, fill)
            canvas.drawRoundRect(size / 2 - w / 2, y - h / 2, size / 2 + w / 2, y + h / 2, h / 2, h / 2, edge)
            canvas.drawText(number, size / 2, y - (digits.descent() + digits.ascent()) / 2, digits)
        }
        if (!still && !resting) postInvalidateDelayed(33) // 30 hình mỗi giây là đủ mượt cho vòng nhỏ, đỡ tốn pin
    }

    /** Cùng số đo với arrowUp trong CapsuleComposer. */
    private fun drawArrow(canvas: Canvas) {
        val dp = resources.displayMetrics.density
        val box = 11 * dp
        val x = width / 2f
        val y = width / 2f - box / 2
        val wing = box * 0.36f
        val top = y + box * 0.08f
        edge.color = if (light) 0xFF0B0F19.toInt() else 0xFFF8FAFC.toInt()
        edge.strokeWidth = 1.7f * dp
        edge.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(x, y + box * 0.94f, x, top, edge)
        canvas.drawLine(x - wing, top + wing, x, top, edge)
        canvas.drawLine(x + wing, top + wing, x, top, edge)
    }

    companion object {
        /** Nét mặt theo việc Agent đang làm. */
        fun moodOf(s: RunUi): LumiMood = when {
            s.approvalText != null -> LumiMood.ASK
            s.recording -> LumiMood.CURIOUS
            s.paused -> LumiMood.PAUSE
            s.running && s.infinite && s.totalRounds == 0 -> LumiMood.INFINITE
            s.running -> LumiMood.AGENT_TIMER
            else -> when (s.end) {
                RunEnd.LOCKED -> LumiMood.RED_LOCK
                RunEnd.HALTED -> LumiMood.FREEZE
                RunEnd.QUESTION -> LumiMood.ASK
                RunEnd.DONE -> LumiMood.DONE
                else -> LumiMood.HAPPY
            }
        }

        /** Con số trong bong bóng: số thao tác đã ghi, lượt đang chạy hoặc giờ còn lại. */
        fun numberOf(s: RunUi): String = when {
            s.recording -> "${s.dotCount + s.swipeCount}"
            s.running && s.totalRounds > 0 -> "${(s.rounds + 1).coerceAtMost(s.totalRounds)}/${s.totalRounds}"
            s.running && s.infinite -> "∞"
            s.running -> "%02d:%02d".format(s.remainingSec / 60, s.remainingSec % 60)
            else -> ""
        }
    }
}
