package com.glassagent.android.agent

/**
 * Các thao tác nối tiếp AI trả kèm trong cùng một câu, để gõ chữ rồi bấm nút hay bấm vài phím liền nhau chỉ tốn một lần hỏi.
 *
 * Lúc AI trả lời, nó chưa thấy màn hình sau từng thao tác. Vì vậy mỗi thao tác nối tiếp phải tìm lại đúng một phần tử
 * trùng nhãn trên màn hình mới đọc; không thấy, thấy nhiều hơn một, hoặc là nút cần cẩn thận (Gửi, Đăng, Xóa, thanh toán,
 * mật khẩu) thì bỏ hết phần còn lại và hỏi AI với màn hình thật.
 */
object FollowUps {
    const val MAX = 5
    private val ALLOWED = setOf("tap", "input", "swipe")

    /** Gắn nhãn cho các thao tác nối tiếp của [act]; AI chỉ ghi số thì lấy nhãn của phần tử đó trên màn hình [nodes] nó vừa đọc. */
    fun of(act: AgentAction, nodes: List<UiNode>): List<AgentAction> = act.then.take(MAX)
        .map { if (it.on.isBlank() && it.action != "swipe") it.copy(on = nodes.getOrNull(it.index)?.title.orEmpty()) else it }
        .takeWhile { it.action in ALLOWED && (it.action != "tap" || it.on.isNotBlank()) && (it.action != "input" || it.text.isNotEmpty()) }

    /** Thao tác đã trỏ đúng phần tử trên màn hình [nodes]; null là không chắc, phải hỏi AI. */
    fun aim(act: AgentAction, nodes: List<UiNode>): AgentAction? {
        val at = when (act.action) {
            "swipe" -> -1
            "tap" -> only(nodes) { (it.interactive || it.inButton) && !it.merged && same(it.title, act.on) }
            "input" -> only(nodes) { it.editable && (same(it.title, act.on) || same(it.resId.substringAfterLast("/"), act.on)) } ?: only(nodes) { it.editable }
            else -> null
        }
        return at?.let { act.copy(index = it) }
    }

    /** Bước nối tiếp chỉ được chạm vào thứ vô hại, kể cả khi người dùng đã tắt hỏi trước khi Gửi. */
    fun harmless(act: AgentAction, node: UiNode?, pkg: String?): Boolean {
        val words = listOf(act.on, node?.title.orEmpty(), node?.resId.orEmpty().substringAfterLast("/"))
        val typed = act.action == "input" && (RiskGuard.cardNumber(act.text) || risky(RiskGuard.typed(act.text), pkg))
        return !typed && words.none { risky(it, pkg) } && !risky(words.joinToString(" "), pkg)
    }

    private fun risky(text: String, pkg: String?) = RiskGuard.classify(text, pkg, RiskConfig(orangeAsk = true)) != RiskTier.GREEN

    private fun only(nodes: List<UiNode>, ok: (UiNode) -> Boolean): Int? = nodes.indices.filter { ok(nodes[it]) }.singleOrNull()

    private fun same(a: String, b: String): Boolean = tidy(a).let { it.isNotEmpty() && it == tidy(b) }

    private fun tidy(s: String) = s.replace(Regex("\\s+"), " ").trim().lowercase()
}
