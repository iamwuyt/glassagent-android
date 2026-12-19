package com.glassagent.android.ai

/**
 * Chuẩn hóa lịch sử hội thoại trước khi gửi: các hãng (nhất là Claude) báo lỗi 400 nếu
 * tin đầu là của trợ lý, có 2 tin liền nhau cùng vai, hoặc có tin rỗng.
 */
object Turns {
    fun normalize(turns: List<ChatTurn>): List<ChatTurn> {
        val out = ArrayList<ChatTurn>()
        for (t in turns) {
            val role = if (t.role == "assistant") "assistant" else "user"
            val text = t.text.trim()
            if (text.isEmpty() && t.images.isEmpty()) continue
            if (out.isEmpty() && role == "assistant") continue
            val last = out.lastOrNull()
            if (last != null && last.role == role) {
                out[out.size - 1] = ChatTurn(role, (last.text + "\n\n" + text).trim(), last.images + t.images)
            } else {
                out.add(ChatTurn(role, text, t.images))
            }
        }
        return out
    }
}
