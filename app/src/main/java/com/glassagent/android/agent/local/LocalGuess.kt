package com.glassagent.android.agent.local

import com.glassagent.android.agent.local.LocalMath.fold
import java.time.LocalDateTime
import java.util.Locale

/**
 * Điều Lumi hiểu từ một câu. [best] đứng đầu, [others] là tối đa hai lệnh gần nghĩa khác. [exact] false: không luật nào khớp trọn câu,
 * [best] chỉ là lệnh có lời nói giống nhất. [learned]: [best] lấy từ thói quen của người dùng, xem PersonalHabits.
 */
data class LocalGuess(
    val best: LocalMatch, val others: List<LocalMatch> = emptyList(), val confidence: Int = 100, val exact: Boolean = true, val learned: Boolean = false,
) {
    /** Có hỏi lại trước khi chạy không. Việc Tầng Cam đã có câu hỏi riêng nên chỉ hỏi thêm khi câu dễ nhầm. */
    fun mustAsk(mode: String, orangeAsks: Boolean = true): Boolean {
        val unsure = confidence < SURE
        return when {
            learned && best.tier == "green" -> mode == ALWAYS
            !exact -> true
            mode == OFF -> false
            best.tier == "orange" && orangeAsks -> unsure
            else -> mode == ALWAYS || unsure || best.risk.isNotEmpty() || best.tier == "orange"
        }
    }

    companion object {
        /** Chỉ hỏi khi dễ nhầm, luôn xác nhận, chạy ngay lệnh an toàn. */
        const val AUTO = "auto"
        const val ALWAYS = "always"
        const val OFF = "off"
        const val SURE = 80
    }
}

/** Chấm độ tin cậy của một câu và tìm các lệnh gần nghĩa. Cùng cách tính với router.py (PC) và LocalGuess.swift (iPhone), đối chiếu bằng mục "guess" của local_phrases.json. */
class LocalGuesser(private val router: LocalActionRouter) {
    private class Sample(val match: LocalMatch, val folded: List<String>, val marked: Set<String>)

    private val samples: List<Sample>
    private val weight: Map<String, Int>

    init {
        val rows = ArrayList<Sample>()
        for ((id, op, eg) in router.examples()) {
            val m = router.match(eg) ?: continue
            if (m.id != id || m.op != op || rows.any { it.match.id == m.id && it.match.op == m.op && it.match.eg == m.eg }) continue
            val marked = LocalActionRouter.clean(m.eg).lowercase(Locale.ROOT).split(" ")
            rows += Sample(m, marked.map { fold(it) }.distinct(), marked.toSet())
        }
        samples = rows
        // Tiếng càng hiếm trong các câu mẫu thì càng nặng.
        weight = rows.flatMap { it.folded }.groupingBy { it }.eachCount().mapValues { (_, n) -> maxOf(2, 10 - (32 - n.countLeadingZeroBits())) }
    }

    /**
     * Như `match` nhưng kèm độ tin cậy và các lệnh gần nghĩa. [near]: đoán cả câu chưa luật nào khớp trọn.
     * [habits]: thói quen nói của người dùng, được xét trước mọi luật. Câu đã học là để AI thì trả về null.
     */
    fun guess(text: String, now: LocalDateTime, near: Boolean, habits: PersonalHabits? = null): LocalGuess? {
        habits?.find(text)?.let { h ->
            if (h.ai) return null
            val known = habits.match(h, text) ?: return@let
            val usual = guess(text, now, near)
            return LocalGuess(known, apart(listOf(known) + listOfNotNull(usual?.best) + usual?.others.orEmpty()).drop(1).take(2), learned = true)
        }
        val found = router.matches(text)
        val said = LocalActionRouter.clean(text)
        if (found.isEmpty()) {
            if (!near) return null
            val tries = missing(said)
            if (tries.isNotEmpty()) return LocalGuess(tries[0], tries.drop(1).take(2), 50, false)
            val close = near(said, NEAR)
            return if (close.isEmpty()) null else LocalGuess(close[0].first, close.drop(1).take(2).map { it.first }, close[0].second - 21, false)
        }
        var best = found[0]
        var rest = apart(found).drop(1).take(2)
        var score = 100 - 25 * rest.size
        if ("vague" in best.args && best.id in TIMED) {
            score -= 25
            val at = due(best, now)
            rest = listOf(atHour(best, at.plusHours(12))) + rest
            best = atHour(best, at)
        }
        if (LocalActionRouter.unmarked(said) && !sameWithMarks(said, best)) score -= 30
        val kin = if (score < LocalGuess.SURE || best.risk.isNotEmpty()) near(said, KIN, best).map { it.first } else emptyList()
        return LocalGuess(best, apart(listOf(best) + rest + kin).drop(1).take(2), score)
    }

    /** Câu thiếu thông số, như "hẹn giờ": vài lệnh đủ thông số để người dùng chọn. */
    private fun missing(said: String): List<LocalMatch> {
        val plain = LocalActionRouter.unmarked(said)
        val bare = router.bare(said, plain)
        return router.missing(plain).filter { (re, _) -> re.matcher(bare).matches() }.flatMap { it.second }.mapNotNull { router.match(it) }.take(3)
    }

    /** Câu vốn không cần dấu, như "15*23" hay "ping": luật có dấu cũng nhận ra đúng việc đó. */
    private fun sameWithMarks(said: String, best: LocalMatch): Boolean =
        best.id == "59" || best.id == "138" || router.tried(said, false).firstOrNull().let { it != null && it.id == best.id && it.op == best.op }

    /** Các lệnh có câu mẫu giống câu này, điểm từ 0 đến 100, giống nhất đứng trước. */
    private fun near(said: String, least: Int, skip: LocalMatch? = null): List<Pair<LocalMatch, Int>> {
        val plain = LocalActionRouter.unmarked(said)
        if (router.elsewhere(said, plain)) return emptyList()
        val words = router.bare(said, plain).lowercase(Locale.ROOT).split(" ").filter { it.isNotEmpty() }
        if (words.size !in 2..10) return emptyList()
        val mine = words.map { fold(it) }.toSet()
        val guard = router.guard.map { if (plain) fold(it) else it }.toSet()
        val heavy = router.heavy.map { if (plain) fold(it) else it }.toSet()
        val total = mine.sumOf { weight[it] ?: 10 }
        return samples.mapNotNull { s ->
            val theirs = if (plain) s.folded else s.marked
            when {
                skip != null && s.match.id == skip.id && s.match.op == skip.op -> null
                words.any { it in guard && it !in theirs } -> null
                // Không đoán "hẹn giờ" thành "dừng hẹn giờ".
                skip == null && theirs.any { it in heavy && it !in words } -> null
                else -> {
                    val both = s.folded.sumOf { if (it in mine) weight.getValue(it) else 0 }
                    (s.match to 200 * both / (total + s.folded.sumOf { weight.getValue(it) })).takeIf { it.second >= least }
                }
            }
        }.sortedByDescending { it.second }
    }

    companion object {
        /** Điểm giống tối thiểu để đoán một câu không luật nào khớp. */
        private const val NEAR = 80

        /** Điểm giống tối thiểu để đứng vào các lệnh gần nghĩa khác. */
        private const val KIN = 62

        /** Việc hẹn theo giờ, giá trị là `guess` mà hàm của việc đó dùng. */
        private val TIMED = mapOf("44" to false, "283" to true, "358" to true, "362" to false)

        private fun due(m: LocalMatch, now: LocalDateTime) = LocalClock.at(m.args, now, TIMED[m.id] ?: false)

        /** Câu nói "6 giờ" chưa rõ sáng hay chiều, giờ đã chọn một nửa ngày. */
        private fun atHour(m: LocalMatch, at: LocalDateTime) = m.copy(args = m.args - "vague" + ("time" to "%02d:%02d".format(at.hour, at.minute)))

        /** Bỏ các lệnh trùng, và bỏ "mở ứng dụng" khi đã có lệnh khớp hơn: luật đó nhận mọi câu bắt đầu bằng "mở". */
        private fun apart(found: List<LocalMatch>): List<LocalMatch> {
            val out = ArrayList<LocalMatch>()
            for (m in found) {
                val same = out.any {
                    it.id == m.id && it.op == m.op && it.args["time"] == m.args["time"] || it.eg.lowercase(Locale.ROOT) == m.eg.lowercase(Locale.ROOT) && it.args == m.args
                }
                if (!same && (out.isEmpty() || m.id != "171")) out += m
            }
            return out
        }

        /** Việc sắp làm, viết thành lời: "đặt báo thức 06:30 ngày mai". */
        fun label(m: LocalMatch, now: LocalDateTime = LocalDateTime.now()): String = when {
            m.eg.isEmpty() -> m.name.replaceFirstChar { it.lowercase(Locale.ROOT) }
            "time" in m.args -> m.eg.replace("{time}", LocalClock.spokenTime(due(m, now), now))
            else -> m.eg
        }

        fun question(m: LocalMatch, now: LocalDateTime = LocalDateTime.now()) = "Ý bạn là ${label(m, now)} phải không?"
    }
}
