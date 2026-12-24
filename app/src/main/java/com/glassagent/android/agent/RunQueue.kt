package com.glassagent.android.agent

/** Số lượt chạy của 1 Kĩ Năng hoặc 1 lịch: 1..500, hoặc [LOOP] = lặp theo mục "Thời lượng chạy" như trước. */
object Rounds {
    const val LOOP = 0
    const val DEFAULT = 1
    const val MAX = 500

    fun clamp(n: Int): Int = n.coerceIn(LOOP, MAX)

    fun label(n: Int): String = if (n <= LOOP) "Lặp liên tục" else "$n lượt"
}

/**
 * Việc đến trong lúc Agent đang bận (lịch, lệnh từ PC, bấm Chạy) chờ ở đây và chạy lần lượt,
 * thay vì cắt ngang việc đang chạy. Cùng một việc chỉ xếp hàng 1 lần.
 */
class RunQueue<T>(private val maxSize: Int = 20, private val sameJob: (T, T) -> Boolean) {
    enum class Added { QUEUED, DUPLICATE, FULL }

    private val items = ArrayDeque<T>()

    @Synchronized
    fun add(item: T): Added = when {
        items.any { sameJob(it, item) } -> Added.DUPLICATE
        items.size >= maxSize -> Added.FULL
        else -> {
            items.addLast(item)
            Added.QUEUED
        }
    }

    @Synchronized
    fun next(): T? = items.removeFirstOrNull()

    @Synchronized
    fun clear(): List<T> = items.toList().also { items.clear() }

    val size: Int @Synchronized get() = items.size
}

/** Đọc lệnh JSON của Agent; câu trả lời hỏng thì hỏi lại thay vì bỏ cả việc. */
object ActionReader {
    const val MAX_ASKS = 3
    private val KNOWN = setOf("tap", "swipe", "input", "back", "home", "open_app", "notifications", "quick_settings", "wait", "done", "ask", "mcp")

    private const val REMINDER =
        "\n\n[LƯU Ý] Câu trả lời trước của bạn bị cắt giữa chừng hoặc sai định dạng nên không dùng được. " +
            "Hãy trả về đúng MỘT đối tượng JSON hoàn chỉnh, action chỉ được là: tap, swipe, input, back, home, open_app, notifications, quick_settings, wait, done, ask."

    /** [ask] nhận phần nhắc thêm (rỗng ở lần đầu) và trả về câu trả lời thô của AI. Null nếu hỏi 3 lần vẫn sai. */
    suspend fun read(ask: suspend (reminder: String) -> String): AgentAction? {
        for (i in 0 until MAX_ASKS) {
            val act = AgentRuntime.parseAction(ask(if (i == 0) "" else REMINDER))
            if (act != null && act.action in KNOWN) return act
        }
        return null
    }
}
