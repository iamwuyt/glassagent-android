package com.glassagent.android.agent

/** Khi nào một việc được coi là đủ. Không đặt gì: làm tới khi có kết quả. */
data class StopRule(
    /** Làm trong ngần này giây rồi dừng, theo đồng hồ của app; 0 = không hẹn giờ. */
    val seconds: Int = 0,
    /** Làm đủ ngần này lần rồi dừng; 0 = không đếm. */
    val count: Int = 0,
    /** Thứ được đếm, ví dụ "video". */
    val unit: String = "",
) {
    val timed: Boolean get() = seconds > 0
    val counted: Boolean get() = count > 0
    val thing: String get() = unit.ifBlank { "lần" }

    companion object {
        /** Một lần chạy lâu nhất ngần này giây, bằng mức giữ máy thức của [AgentRuntime]. */
        const val MAX_SECONDS = 2 * 3600
        const val MAX_COUNT = 1000
    }
}

/** Kể lại một lần chạy từ nhật ký [RunLog], không cần AI. */
object JobReport {
    private const val TOP = 12
    private const val FAILED = 8
    private const val LAST = 5
    private const val ERRORS = 20

    /** Bản đầy đủ để AI trả lời câu hỏi về việc vừa làm; nhật ký không có chữ Agent đã gõ hộ. */
    fun full(r: RunLog.Run, now: Long = System.currentTimeMillis()): String {
        val going = r.endedAt == 0L
        val bad = r.entries.filter { !it.ok }
        return listOf(
            "Việc: ${r.label}",
            "Bắt đầu ${RunLog.fmt(r.startedAt)}, " + (if (going) "đang chạy được " else "chạy ") + RunLog.duration(r, now) + ", ${steps(r)} bước",
            if (going) "" else "Kết thúc: ${r.summary}",
            tally(r).take(TOP).joinToString(", ") { "${it.first} ${it.second} lần" }.let { if (it.isEmpty()) "" else "Đã làm được: $it" },
            if (bad.isEmpty()) "Không có bước nào hỏng" else "${bad.size} bước không thành công, gần đây nhất: " + bad.takeLast(FAILED).joinToString("; ") { line(it) },
            r.entries.takeLast(LAST).joinToString("; ") { line(it) }.let { if (it.isEmpty()) "" else "Các bước cuối: $it" },
            RunLog.thinking(r),
        ).filter { it.isNotEmpty() }.joinToString("\n")
    }

    /** Chỉ các bước hỏng, mới nhất sau cùng. */
    fun errors(r: RunLog.Run): String = r.entries.filter { !it.ok }.takeLast(ERRORS).joinToString("\n") { line(it) }.ifEmpty { "Không có bước nào hỏng" }

    /** Một hai câu nói với người dùng khi việc dừng lại. */
    fun spoken(r: RunLog.Run, now: Long = System.currentTimeMillis()): String {
        val n = steps(r)
        if (n == 0) return ""
        val did = tally(r).take(3).joinToString(", ") { "${it.first.replaceFirstChar { c -> c.lowercase() }} ${it.second} lần" }
        val bad = r.entries.count { !it.ok }
        return "Trong ${RunLog.duration(r, now)}, Lumi làm $n bước" + (if (did.isEmpty()) "" else ", nhiều nhất là $did") + "." +
            if (bad > 0) " Có $bad bước không thành công." else ""
    }

    private fun steps(r: RunLog.Run) = r.entries.lastOrNull()?.n ?: 0

    fun tally(r: RunLog.Run) = r.entries.filter { it.ok && it.tier != RunLog.Tier.STOP && it.action != AgentRuntime.WAITED }
        .groupingBy { it.action }.eachCount().toList().sortedByDescending { it.second }

    private fun line(e: RunLog.Entry) = "bước ${e.n} ${e.action}" + (if (e.ok) "" else " (hỏng)") + if (e.note.isBlank()) "" else " (${e.note})"
}

/** Đồng hồ và bộ đếm của việc đang chạy, viết cho AI đọc ở mỗi bước. */
object JobPace {
    /** Số đo thay đổi theo từng bước, càng ngắn càng tốt. [bad]: số bước hỏng liền nhau. */
    fun line(stop: StopRule, ranMs: Long, leftMs: Long, tally: Int, step: Int, bad: Int = 0): String =
        "Trạng thái: giờ ${clock(ranMs)}" + (if (stop.timed) "/${clock(ranMs + leftMs.coerceAtLeast(0) + 500)}" else "") + "; bước $step; lỗi liền $bad" +
            if (stop.counted) "; đếm $tally/${stop.count} ${stop.thing}" else ""

    /** Cách đọc các số đo, chỉ gửi khi việc có hẹn giờ hoặc đếm số lần. */
    fun rule(stop: StopRule): String = listOf(
        if (!stop.timed) "" else "Việc này có hẹn giờ. App tự dừng khi hết giờ, nên còn giờ thì cứ làm tiếp, chưa trả done. Cần để yên cho phát hoặc chờ lâu thì trả wait kèm \"sec\" từ 2 đến $MAX_WAIT_SEC.",
        if (!stop.counted) "" else "Thao tác nào làm xong thêm một ${stop.thing} thì ghi thêm \"plus\":1 vào chính thao tác đó, các thao tác khác không ghi. App tự dừng khi đếm đủ.",
    ).filter { it.isNotEmpty() }.joinToString(" ")

    private fun clock(ms: Long): String = (ms.coerceAtLeast(0) / 1000).let { "%d:%02d".format(it / 60, it % 60) }

    fun length(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        return listOf(s / 3600 to "giờ", s / 60 % 60 to "phút", s % 60 to "giây").filter { it.first > 0 }.joinToString(" ") { "${it.first} ${it.second}" }.ifEmpty { "0 giây" }
    }

    const val MAX_WAIT_SEC = 60
}
