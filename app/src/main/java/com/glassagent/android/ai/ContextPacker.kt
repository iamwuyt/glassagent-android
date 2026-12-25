package com.glassagent.android.ai

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Gói mỗi lượt gọi AI vào 8.000 token, tính cả chỗ chừa cho câu trả lời và ảnh, giống context_packer.py trên PC.
 * Prompt chỉ mô tả việc cần làm; tầng Xanh, Cam, Đỏ do RiskGuard quyết định bằng mã, AI không có quyền tự khai.
 */
object ContextPacker {
    const val TOTAL = 8000

    /** Chỉ dùng khi chữ của chính người dùng (câu dán dài, tệp) không lọt vào [TOTAL] và hãng đọc được nhiều hơn. */
    const val WIDE = 32000
    const val IMAGE = 1600
    const val KEEP_TURNS = 3
    const val CHAT_OUTPUT = 2000
    const val AGENT_OUTPUT = 1000

    private const val SUMMARY = 700

    const val LUMI_CORE = "Bạn là Lumi, trợ lý AI của GlassAgent.\n" +
        "- Viết tiếng Việt tự nhiên, ngắn gọn, vào thẳng việc (người dùng muốn ngôn ngữ khác thì theo họ). Xưng \"Lumi\", gọi người dùng bằng tên nếu biết, không thì gọi \"bạn\".\n" +
        "- Không dùng emoji. Câu chữ cho người đọc viết \"và\" thay cho ký tự \"&\"; địa chỉ web, lệnh và mã nguồn thì giữ nguyên.\n" +
        "- Lumi không có giọng nói: không viết lời thoại hay ghi chú để đọc thành tiếng.\n" +
        "- Chỉ nói đã gửi, đã xóa, đã làm xong khi hệ thống báo thành công. Không bịa; thiếu dữ liệu thì nói thẳng là thiếu.\n" +
        "- Gặp lỗi thì giải thích dễ hiểu trong 1 đến 2 câu kèm 1 cách khắc phục, không chép mã lỗi thô."

    const val AGENT_SAFETY = "AN TOÀN: GlassAgent tự kiểm tra từng thao tác bằng mã, tự hỏi người dùng trước bước Gửi, Đăng, Xóa và tự khóa bước mật khẩu, OTP, thanh toán. " +
        "Cứ nêu đúng thao tác cần làm và chọn đúng phần tử, không tự nhận là đã được duyệt, không tìm cách lách bước bị khóa."

    const val JSON_GUARD = "\n\nĐẦU RA: đúng 1 đối tượng JSON hợp lệ theo mẫu trên, không bọc markdown, không thêm chữ nào ngoài JSON."
    const val TEXT_GUARD = "\n\nĐẦU RA: câu trả lời bằng chữ hoặc Markdown gọn, không trả về JSON trừ khi được hỏi."

    fun isSmallWindow(provider: String): Boolean = provider == "groq"

    fun chatSystem(userName: String, now: Date = Date()): String {
        val hour = Calendar.getInstance().apply { time = now }.get(Calendar.HOUR_OF_DAY)
        val part = when {
            hour < 5 || hour >= 22 -> "đêm"
            hour < 11 -> "sáng"
            hour < 13 -> "trưa"
            hour < 18 -> "chiều"
            else -> "tối"
        }
        val vi = Locale("vi", "VN")
        val time = SimpleDateFormat("HH:mm", vi).format(now) + " $part, " + SimpleDateFormat("EEEE 'ngày' dd/MM/yyyy", vi).format(now)
        val name = if (userName.isBlank()) "" else " Tên người dùng: ${userName.trim()}."
        // Phần thay đổi đứng cuối để hãng nào có lưu lời nhắc thì dùng lại được đoạn đầu.
        return "$LUMI_CORE\n\nMáy: điện thoại Android. Không gian: Trò chuyện.$TEXT_GUARD\n\nBây giờ: $time.$name"
    }

    /** Số token của cả lượt gọi, chưa kể câu trả lời. */
    fun size(system: String?, turns: List<ChatTurn>): Int =
        TokenBudget.estimate(system ?: "") + turns.sumOf { TokenBudget.estimate(it.text) + it.images.size * IMAGE }

    /**
     * Gói hội thoại cho [provider]: câu hỏi hiện tại và 3 lượt gần nhất giữ nguyên, lượt cũ hơn nén thành tóm tắt ngắn
     * đặt trước tin đầu. Hãng có cửa sổ nhỏ thì phần quá dài bị cắt bớt.
     */
    fun fit(system: String?, turns: List<ChatTurn>, provider: String, output: Int = CHAT_OUTPUT): List<ChatTurn> {
        val all = Turns.normalize(turns)
        val ask = all.lastOrNull() ?: return all
        val before = all.dropLast(1)
        // Mỗi lượt bắt đầu bằng tin của người dùng và gồm cả câu trả lời sau đó.
        val rounds = ArrayList<MutableList<ChatTurn>>()
        for (t in before) if (t.role == "user" || rounds.isEmpty()) rounds.add(mutableListOf(t)) else rounds.last().add(t)
        val recent = rounds.takeLast(KEEP_TURNS).flatten()
        val older = rounds.dropLast(KEEP_TURNS)

        val fixed = TokenBudget.estimate(system ?: "") + output + (recent + ask).sumOf { it.images.size } * IMAGE
        var room = (TOTAL - fixed).coerceAtLeast(500)
        val fromUser = (recent + ask).filter { it.role == "user" }.sumOf { TokenBudget.estimate(it.text) }
        if (fromUser > room && !isSmallWindow(provider)) room = WIDE - fixed

        // Câu hỏi hiện tại được chỗ trước, nhưng vẫn chừa một ít cho hội thoại để AI hiểu "cái đó" là cái gì.
        val asked = ask.copy(text = TokenBudget.cut(ask.text, room - if (recent.isEmpty()) 0 else room / 8, ends = true))
        room -= TokenBudget.estimate(asked.text)
        val kept = shrink(recent, room)
        room -= kept.sumOf { TokenBudget.estimate(it.text) }
        val summary = summarize(older, minOf(room - 20, SUMMARY))
        val out = kept + asked
        if (summary.isEmpty()) return out
        return listOf(out[0].copy(text = "$summary\n\n${out[0].text}")) + out.drop(1)
    }

    /** Lượt gần nhất giữ nguyên khi còn chỗ; chật thì cắt ngắn tin dài, tin ngắn vẫn nguyên. */
    private fun shrink(turns: List<ChatTurn>, room: Int): List<ChatTurn> {
        val sizes = turns.map { TokenBudget.estimate(it.text) }
        if (sizes.sum() <= room) return turns
        // Mức trần chung cho mỗi tin: tin nào ngắn hơn trần thì phần dư chuyển cho tin dài.
        var left = room
        val limits = IntArray(turns.size)
        sizes.indices.sortedBy { sizes[it] }.forEachIndexed { n, i ->
            limits[i] = minOf(sizes[i], left / (turns.size - n))
            left -= limits[i]
        }
        val cut = turns.mapIndexed { i, t -> t.copy(text = TokenBudget.cut(t.text, limits[i], ends = true)) }
        return Turns.normalize(cut)
    }

    private fun summarize(rounds: List<List<ChatTurn>>, limit: Int): String {
        val title = "(Tóm tắt phần trò chuyện trước, để tham khảo)"
        var room = limit - TokenBudget.estimate(title)
        val lines = ArrayList<String>()
        for (r in rounds.asReversed()) {
            val line = "- " + r.take(2).joinToString(" | ") { t ->
                val flat = t.text.replace(Regex("\\s+"), " ").trim()
                (if (t.role == "user") "Người dùng: " else "Lumi: ") + TokenBudget.head(flat, 110) + if (flat.length > 110) "…" else ""
            }
            val cost = TokenBudget.estimate(line) + 1
            if (cost > room) break
            room -= cost
            lines.add(0, line)
        }
        return if (lines.isEmpty()) "" else title + "\n" + lines.joinToString("\n")
    }

    /** Nhật ký của Agent: 3 bước gần nhất nguyên văn, bước cũ còn một dòng ngắn, bỏ dần từ bước cũ nhất. */
    fun history(lines: List<String>, limit: Int): String {
        val recent = TokenBudget.cut(lines.takeLast(KEEP_TURNS).joinToString("\n"), limit, ends = true)
        val older = lines.dropLast(KEEP_TURNS)
        var room = limit - TokenBudget.estimate(recent) - 20
        val kept = ArrayList<String>()
        for (line in older.asReversed()) {
            val short = TokenBudget.head(line, 260) + if (line.length > 260) "…" else ""
            val cost = TokenBudget.estimate(short) + 1
            if (cost > room) break
            room -= cost
            kept.add(0, short)
        }
        val skipped = older.size - kept.size
        if (skipped > 0 && room >= 0) kept.add(0, "($skipped việc đầu tiên đã lược bớt)")
        return (kept + recent).filter { it.isNotEmpty() }.joinToString("\n")
    }
}
