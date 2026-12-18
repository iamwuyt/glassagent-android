package com.glassagent.android.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ModelInfo(val id: String, val free: Boolean)

data class ChatTurn(val role: String, val text: String, val images: List<String> = emptyList()) // role: user hoặc assistant; images là JPEG base64

data class Reply(val text: String, val thinking: String? = null, val sources: List<String> = emptyList())

data class Resolved(val provider: String, val model: String, val key: String)

object ProviderRouter {
    val providers = listOf("gemini", "deepseek", "anthropic", "groq")

    fun providerLabel(p: String): String = when (p) {
        "gemini" -> "Gemini"
        "deepseek" -> "DeepSeek"
        "anthropic" -> "Claude"
        "groq" -> "Groq"
        else -> p
    }

    fun models(p: String): List<ModelInfo> = when (p) {
        "gemini" -> listOf(
            ModelInfo("gemini-4-neon", false),
            ModelInfo("gemini-4-hydrogen", true),
            ModelInfo("gemini-2.5-flash", true),
            ModelInfo("gemini-2.5-pro", false),
        )
        "deepseek" -> listOf(ModelInfo("deepseek-chat", false), ModelInfo("deepseek-reasoner", false))
        "anthropic" -> listOf(ModelInfo("claude-sonnet-4", false), ModelInfo("claude-3.5-haiku", false))
        "groq" -> listOf(
            ModelInfo("llama-3.3-70b-versatile", true),
            ModelInfo("llama-4-scout-17b-16e", true),
            ModelInfo("qwen-qwq-32b", true),
        )
        else -> emptyList()
    }

    val imageModels = listOf(
        ModelInfo("gemini-2.5-flash-image", false),
        ModelInfo("imagen-3.0-generate-002", false),
        ModelInfo("pollinations-flux", true),
        ModelInfo("ai-horde-sdxl", true),
    )

    fun imageLabel(id: String): String = when (id) {
        "pollinations-flux" -> "pollinations-flux (Miễn phí)"
        "ai-horde-sdxl" -> "ai-horde-sdxl (Miễn phí)"
        else -> id
    }

    fun providerOf(model: String): String? = providers.firstOrNull { p -> models(p).any { it.id == model } }

    /** Chọn nhà cung cấp theo model ưu tiên; thiếu key thì chuyển sang nhà cung cấp đầu tiên có key. */
    fun resolveChat(preferredModel: String, keyFor: (String) -> String?): Resolved? {
        val pref = providerOf(preferredModel)
        if (pref != null) {
            val k = keyFor(pref)
            if (k != null) return Resolved(pref, preferredModel, k)
        }
        for (p in providers) {
            val k = keyFor(p)
            if (k != null) return Resolved(p, models(p).first().id, k)
        }
        return null
    }

    /** Chuỗi tạo ảnh: model đang chọn, rồi Pollinations, AI Horde, cuối cùng Gemini (nếu có key). */
    fun imageChain(selected: String, hasGeminiKey: Boolean): List<String> {
        val out = ArrayList<String>()
        val selectedIsGemini = selected == "gemini-2.5-flash-image" || selected == "imagen-3.0-generate-002"
        if (!selectedIsGemini || hasGeminiKey) out.add(selected)
        out.add("pollinations-flux")
        out.add("ai-horde-sdxl")
        if (hasGeminiKey) out.add("gemini-2.5-flash-image")
        return out.distinct()
    }

    fun imageSize(ratio: String): Pair<Int, Int> = when (ratio) {
        "1:1" -> 768 to 768
        "16:9" -> 1024 to 576
        "4:5" -> 768 to 960
        else -> 576 to 1024
    }
}

object LlmGateway {
    suspend fun complete(
        preferredModel: String,
        turns: List<ChatTurn>,
        system: String?,
        web: Boolean = false,
        think: Boolean = false,
        keyFor: (String) -> String?,
    ): Reply = withContext(Dispatchers.IO) {
        val r = ProviderRouter.resolveChat(preferredModel, keyFor) ?: throw NoKeyException()
        when (r.provider) {
            "gemini" -> GeminiClient.chat(r.key, r.model, turns, system, web)
            "anthropic" -> ClaudeClient.chat(r.key, r.model, turns, system)
            "deepseek" -> OpenAICompatClient.chat(
                "https://api.deepseek.com/chat/completions", r.key,
                if (think && r.model == "deepseek-chat") "deepseek-reasoner" else r.model, turns, system,
            )
            else -> OpenAICompatClient.chat("https://api.groq.com/openai/v1/chat/completions", r.key, r.model, turns, system)
        }
    }
}
