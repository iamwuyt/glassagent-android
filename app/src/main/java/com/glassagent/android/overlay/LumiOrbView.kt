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

/** Lumi trên Mini-Bar và bong bóng nổi. Có [number] thì hiện con số giữa vòng thay cho đôi mắt. */
class LumiOrbView(ctx: Context) : View(ctx) {
    var mood = LumiMood.HAPPY
    var light = true
        set(v) { field = v; invalidate() }
    var number = ""
        set(v) { field = v; invalidate() }

    /** Bong bóng không có khung nên cần lớp lót để mắt và số vẫn rõ trên mọi ứng dụng. */
    var backed = false
        set(v) { field = v; invalidate() }

    private val still = Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    private val renderer = LumiRenderer()
    private var motion: LumiMotion? = null
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val digits = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        fontFeatureSettings = "tnum"
    }

    override fun onDraw(canvas: Canvas) {
        val size = minOf(width, height).toFloat()
        val ms = System.currentTimeMillis()
        val m = motion ?: LumiMotion(ms).also { motion = it }
        m.step(ms, mood, hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
        if (backed) {
            fill.color = if (light) Color.WHITE else 0xFF0B0F19.toInt()
            canvas.drawCircle(size / 2, size / 2, size * 0.33f, fill)
        }
        val frame = if (still) LumiFrame(mood) else m.frame
        renderer.draw(canvas, size, if (still) 0f else (ms % 3_600_000L) / 1000f, frame, light, symbols = number.isEmpty(), eyes = number.isEmpty())
        if (number.isNotEmpty()) {
            digits.color = if (light) 0xFF0B0F19.toInt() else Color.WHITE
            digits.textSize = size * if (number.length > 3) 0.2f else 0.3f
            canvas.drawText(number, size / 2, size / 2 - (digits.descent() + digits.ascent()) / 2, digits)
        }
        if (!still) postInvalidateDelayed(33) // 30 hình mỗi giây là đủ mượt cho vòng nhỏ, đỡ tốn pin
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
