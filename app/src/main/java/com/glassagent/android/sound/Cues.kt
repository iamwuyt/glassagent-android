package com.glassagent.android.sound

/** Một tiếng cần phát: hiệu ứng ngắn hoặc bản nhạc theo tác vụ. */
data class Cue(val id: String, val music: Boolean = false)

/** LOCKED là gặp Tầng Đỏ, HALTED là Smart Stop tự dừng. */
enum class RunEnd { DONE, QUESTION, STOPPED, LOCKED, HALTED, FAILED }

/** Chọn tiếng cho từng tình huống, giống bản PC (desktop/src/App.jsx). Không dùng gì của Android nên kiểm thử được trên JVM. */
object Cues {
    /** Việc của Agent kết thúc: việc dài được chúc mừng lâu hơn, từ 5 phút trở lên có nhạc. */
    fun runEnd(end: RunEnd, elapsedMs: Long): Cue = when (end) {
        RunEnd.DONE -> when {
            elapsedMs >= 5 * 60_000L -> Cue("sunset", music = true)
            elapsedMs >= 60_000L -> Cue("celebrate_long")
            else -> Cue("done")
        }
        RunEnd.QUESTION -> Cue("curious")
        RunEnd.STOPPED -> Cue("reject_cancel")
        RunEnd.LOCKED -> Cue("red")
        RunEnd.HALTED -> Cue("pause")
        RunEnd.FAILED -> Cue("confused_tilt")
    }

    /** Năm giây cuối có nhịp đếm. */
    fun ticks(remainingSec: Int): Boolean = remainingSec in 1..5

    private val POKES = listOf("wink_pop", "giggle_trill", "shy_blush", "pet_purr")

    /** Chạm vào Lumi lần thứ [n]. */
    fun poke(n: Int): String = POKES[n.mod(POKES.size)]
}
