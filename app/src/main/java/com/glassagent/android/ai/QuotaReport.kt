package com.glassagent.android.ai

/** Một model trong trang Hạn mức: đã dùng [used] trên [limit] lượt hôm nay (null = không có giới hạn đã biết). */
data class QuotaRow(val model: String, val used: Int, val limit: Int?, /** Lúc dùng lại được; 0 = đang dùng được. */ val restUntil: Long = 0L)

/** Mọi key của một hãng cộng lại. [shared]: lượt tính chung cho mọi model của hãng. */
data class QuotaGroup(val provider: String, val keys: Int, val rows: List<QuotaRow>, val shared: QuotaRow? = null, val resetAt: Long? = null) {
    val used: Int get() = shared?.used ?: rows.sumOf { it.used }
}

object QuotaReport {
    /** Tài khoản OpenRouter từng nạp từ 10 credit được 1.000 lượt mỗi ngày. */
    private const val OPENROUTER_PAID = 1000

    fun of(src: KeySource, quota: ModelQuota, now: Long = System.currentTimeMillis()): List<QuotaGroup> = ProviderRouter.providers.mapNotNull { p ->
        val keys = src.keys(p).map { KeyRef(p, it) }
        if (keys.isEmpty()) return@mapNotNull null
        val usage = keys.map { quota.usage(it.ref) }
        val table = ModelQuota.modelsOf(p)
        fun used(model: String) = usage.sumOf { it[model] ?: 0 }
        fun rest(model: String): Long = keys.minOf { quota.blockedFor(it.ref, model) }.let { if (it > 0) now + it else 0L }
        val pooled = p == "openrouter"
        val known = table.map { QuotaRow(it.id, used(it.id), if (pooled) null else it.rpd * keys.size, rest(it.id)) }
        val others = usage.flatMap { it.keys }.distinct().filter { id -> table.none { it.id == id } }.map { QuotaRow(it, used(it), null, rest(it)) }
        val shared = if (!pooled) null else {
            val each = keys.map { quota.spent(it.ref, ModelQuota.OPENROUTER_ANY) }
            QuotaRow("", each.sum(), each.sumOf { if (it > table.first().rpd) OPENROUTER_PAID else table.first().rpd }, known.minOf { it.restUntil })
        }
        // Groq cộng dần lượt theo giờ nên không có một mốc sang ngày mới.
        QuotaGroup(p, keys.size, known + others, shared, if (p == "gemini" || pooled) ModelQuota.nextMidnight(p, now) else null)
    }
}
