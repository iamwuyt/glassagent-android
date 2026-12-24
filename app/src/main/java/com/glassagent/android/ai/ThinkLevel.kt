package com.glassagent.android.ai

/**
 * Mức suy nghĩ gửi kèm câu hỏi, chủ yếu cho từng bước của Agent. Không gửi gì thì model tự suy nghĩ theo mức mặc định của hãng, thường là cao,
 * nên một cú bấm cũng mất 5 đến 15 giây. Bước chỉ đọc chữ hoặc nhìn ảnh dùng mức thấp nhất model nhận, bước khó dùng mức vừa.
 *
 * Mức từng model nhận: Gemini theo https://ai.google.dev/gemini-api/docs/thinking, Groq theo https://console.groq.com/docs/reasoning.
 * Gemma 4 chỉ nhận minimal hoặc high. Hãng từ chối mức đã gửi thì [LlmGateway] gửi lại một lần không kèm mức nào.
 */
object ThinkLevel {
    private val refused = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Hãng không nhận mức này cho [model]: từ nay tới khi mở lại app thì không gửi nữa, khỏi mất hai lượt mỗi bước. */
    fun refuse(provider: String, model: String) {
        refused.add("$provider/$model")
    }

    fun forget() = refused.clear()

    /** Null: không gửi, để hãng tự chọn. */
    fun of(provider: String, model: String, kind: String): String? {
        if ("$provider/$model" in refused) return null
        // Tắt suy nghĩ cho mọi lượt Gemma, kể cả trò chuyện: câu dễ mới tới tay Gemma.
        if (provider == "gemini" && model.startsWith("gemma-4")) return "minimal"
        val hard = kind == ModelQuota.PLAN
        if (!hard && kind != ModelQuota.TAP && kind != ModelQuota.STEP) return null
        return when (provider) {
            "gemini" -> when {
                // Flash-Lite vốn đã ở mức thấp nhất, đời 2.5 dùng tham số khác.
                "lite" in model || !Regex("gemini-(helium|[3-9]).*").matches(model) -> null
                else -> if (hard) "medium" else "low"
            }
            "groq" -> when {
                "gpt-oss" in model -> if (hard) "medium" else "low"
                "qwen3.8" in model -> if (hard) null else "none"
                else -> null
            }
            "openrouter" -> if (hard || model == ModelQuota.OPENROUTER_ANY) null else "low"
            else -> null
        }
    }
}
