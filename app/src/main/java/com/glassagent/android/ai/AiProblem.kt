package com.glassagent.android.ai

import java.io.IOException

/** Lỗi nguồn AI nói theo cách người dùng xử lý được; cùng cách phân loại với backend/ai_problems.py của PC. */
data class AiProblem(
    val kind: Kind,
    val title: String,
    val body: String,
    /** Hãng nên thay key; rỗng khi không phải lỗi của một hãng. */
    val provider: String = "",
    /** Lúc có lượt mới, theo lời hãng; 0 nếu hãng không nói. */
    val retryAt: Long = 0,
) {
    enum class Kind { QUOTA, AUTH, NETWORK, BUSY, NO_KEY, OTHER }

    companion object {
        /** Chờ bao lâu trước mỗi lần tự thử lại khi mất mạng. */
        val NETWORK_RETRY_SEC = listOf(5, 15, 30)

        fun of(e: Throwable, now: Long = System.currentTimeMillis()): AiProblem {
            if (e is NoKeyException) {
                return AiProblem(Kind.NO_KEY, "Chưa có key AI nào", "Dán một key vào ô bên dưới để bắt đầu. Groq và Gemini có gói miễn phí.", "groq")
            }
            val causes = (e as? AllProvidersFailedException)?.causes.orEmpty().ifEmpty { listOf("" to e) }
            val kinds = causes.map { it.first to kindOf(it.second) }
            // Nhiều nguồn cùng lỗi thì nói về lỗi người dùng xử lý được dễ nhất.
            val kind = ORDER.first { k -> kinds.any { it.second == k } }
            val same = causes.filter { kindOf(it.second) == kind }
            val names = same.map { it.first }.filter { it.isNotEmpty() }.distinct()
            val who = names.singleOrNull()?.let { ProviderRouter.providerLabel(it) }
            val others = kinds.filter { it.second != kind && it.first.isNotEmpty() }.distinct()
                .joinToString("") { " " + ProviderRouter.providerLabel(it.first) + " " + SHORT.getValue(it.second) + "." }
            return when (kind) {
                Kind.QUOTA -> {
                    val waits = same.mapNotNull { (it.second as? ApiException)?.retryAfterSec }
                    AiProblem(
                        kind, if (who != null) "$who đã hết lượt dùng" else "Các nguồn AI đều đã hết lượt",
                        "Lumi giữ nguyên cuộc trò chuyện. Bạn có thể thêm một key khác hoặc chờ có lượt mới.$others",
                        names.firstOrNull() ?: "", waits.minOrNull()?.let { now + (it * 1000).toLong() } ?: 0,
                    )
                }
                Kind.AUTH -> AiProblem(
                    kind, if (who != null) "Key $who không dùng được" else "Các key đều không dùng được",
                    "Key có thể đã hết hạn, bị thu hồi hoặc dán thiếu ký tự. Dán key mới rồi kiểm tra.$others", names.firstOrNull() ?: "",
                )
                Kind.BUSY -> AiProblem(kind, "${who ?: "Các nguồn AI"} đang quá tải", "Máy chủ của hãng đang bận, thường chỉ vài phút là hết.$others", names.firstOrNull() ?: "")
                Kind.NETWORK -> AiProblem(kind, "Mất kết nối tới máy chủ AI", "Lumi giữ nguyên yêu cầu và tự thử lại. Bạn nên kiểm tra Wi-Fi hoặc dữ liệu di động.")
                else -> AiProblem(Kind.OTHER, "Lumi chưa trả lời được", Http.friendly(same.first().second).take(300), names.firstOrNull() ?: "")
            }
        }

        private val ORDER = listOf(Kind.QUOTA, Kind.AUTH, Kind.BUSY, Kind.NETWORK, Kind.OTHER)
        private val SHORT = mapOf(
            Kind.QUOTA to "hết lượt", Kind.AUTH to "sai key", Kind.BUSY to "đang bận", Kind.NETWORK to "không kết nối được", Kind.OTHER to "bị lỗi",
        )

        private fun kindOf(e: Throwable): Kind = when {
            e is ApiException && e.isAuth() -> Kind.AUTH
            e is ApiException && e.isQuota() -> Kind.QUOTA
            e is ApiException && e.isBusy() -> Kind.BUSY
            e is ApiException -> Kind.OTHER
            e is IOException -> Kind.NETWORK
            else -> Kind.OTHER
        }
    }
}
