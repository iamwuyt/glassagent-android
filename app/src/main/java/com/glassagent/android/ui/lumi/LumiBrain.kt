package com.glassagent.android.ui.lumi

/** Nét mặt của Lumi, tên giống bản PC (desktop/src/lumi/drawLumi.js) và iPhone (ios/App/Views/LumiView.swift). */
enum class LumiMood {
    HAPPY, BLINK_CALM, LOOK_LEFT, ZEN, SLEEPY, SMILE, SLEEP,
    CURIOUS, WINK, CUTE, ASK, THINK, VOICE, INFINITE, DONE, AGENT_TIMER, PAUSE, RESUME, FREEZE, RED_LOCK;

    val tone: LumiTone
        get() = when (this) {
            RED_LOCK -> LumiTone.CRIMSON
            FREEZE -> LumiTone.FROZEN
            ASK, VOICE, DONE -> LumiTone.AMBER
            else -> LumiTone.PRISM
        }
}

enum class LumiTone { PRISM, AMBER, CRIMSON, FROZEN }

/**
 * Quyết định Lumi đang mang nét mặt nào. Không dùng gì của Android nên kiểm thử được trên JVM.
 * Mỗi lần đổi nét đều chớp mắt: khép 95 ms, đổi nét lúc mắt đang khép, rồi mở 155 ms.
 */
class LumiBrain(startMs: Long, private val random: () -> Float = { Math.random().toFloat() }) {
    var shown = LumiMood.HAPPY
        private set
    var blink = 0f
        private set

    private var pending: LumiMood? = null
    private var blinkAt = Long.MIN_VALUE / 2
    private var idleIndex = 0
    private var nextIdle = startMs + 6_500
    private var lastActive = startMs

    fun wake(nowMs: Long) {
        lastActive = nowMs
    }

    /** [forced] là nét mặt do app yêu cầu; null thì Lumi tự đổi nét khi rảnh. */
    fun step(nowMs: Long, forced: LumiMood?) {
        if (nowMs >= nextIdle) {
            idleIndex = (idleIndex + 1) % IDLE.size
            nextIdle = nowMs + 6_500 + (random() * 3_500).toLong()
        }
        if (forced != null) lastActive = nowMs
        val wanted = forced ?: if (nowMs - lastActive > SLEEP_AFTER_MS) LumiMood.SLEEP else IDLE[idleIndex]
        if (wanted != shown && pending == null) {
            pending = wanted
            blinkAt = nowMs
        }
        val dt = nowMs - blinkAt
        if (dt < CLOSE_MS) {
            blink = dt / CLOSE_MS.toFloat()
            return
        }
        pending?.let { shown = it }
        pending = null
        blink = if (dt < CLOSE_MS + OPEN_MS) 1f - (dt - CLOSE_MS) / OPEN_MS.toFloat() else 0f
    }

    companion object {
        val IDLE = listOf(LumiMood.HAPPY, LumiMood.BLINK_CALM, LumiMood.LOOK_LEFT, LumiMood.ZEN, LumiMood.SLEEPY, LumiMood.SMILE)
        const val CLOSE_MS = 95L
        const val OPEN_MS = 155L
        const val SLEEP_AFTER_MS = 5 * 60_000L

        /** Tốc độ lượn sóng của vòng. */
        fun speedOf(mood: LumiMood, hour: Int): Float = when (mood) {
            LumiMood.AGENT_TIMER, LumiMood.RESUME -> 1.45f
            LumiMood.VOICE -> 2f
            LumiMood.PAUSE -> 0.14f
            LumiMood.SLEEP -> 0.35f
            LumiMood.THINK, LumiMood.CURIOUS -> 1.02f
            else -> if (hour >= 22 || hour < 5) 0.42f else 0.65f
        }
    }
}
