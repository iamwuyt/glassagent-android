package com.glassagent.android.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ModelInfo(val id: String, val free: Boolean)

data class ChatTurn(val role: String, val text: String, val images: List<String> = emptyList()) // role: user hoặc assistant; images là JPEG base64

data class Reply(val text: String, val thinking: String? = null, val sources: List<String> = emptyList())

data class Resolved(val provider: String, val model: String, val key: String)

object ProviderRouter {
    val providers = listOf("gemini", "deepseek", "anthropic", "groq")

    /** Model Gemini dùng cho đọc màn hình (vision) của Agent. */
    const val GEMINI_VISION = "gemini-4-hydrogen"

    fun providerLabel(p: String): String = when (p) {
        "gemini" -> "Gemini"
        "deepseek" -> "DeepSeek"
        "anthropic" -> "Claude"
        "groq" -> "Groq"
        else -> p
    }

    /**
     * Danh sách model kiểm tra ngày 19/12/2026 theo tài liệu chính thức của từng hãng.
     * Model bị hãng khai tử sẽ tự được thay ở [LiveModels] khi gọi lỗi 404.
     */
    fun models(p: String): List<ModelInfo> = when (p) {
        "gemini" -> listOf(
            ModelInfo("gemini-4-hydrogen", true),
            ModelInfo("gemini-helium", true),
            ModelInfo("gemini-4-neon", false),
            ModelInfo("gemini-3.8-flash", true),
            ModelInfo("gemini-3.1-flash-lite", true),
        )
        "deepseek" -> listOf(ModelInfo("deepseek-flash", false), ModelInfo("deepseek-v4-pro", false))
        "anthropic" -> listOf(
            ModelInfo("claude-sonnet-5-5", false),
            ModelInfo("claude-haiku-5-5", false),
            ModelInfo("claude-opus-5-5", false),
        )
        "groq" -> listOf(
            ModelInfo("openai/gpt-oss-120b", true),
            ModelInfo("openai/gpt-oss-20b", true),
            ModelInfo("qwen/qwen3.8-27b", true),
        )
        else -> emptyList()
    }

    /** Tên model cũ đã bị hãng khai tử → tên mới. Dùng để sửa lựa chọn đã lưu trên máy. */
    private val legacy = mapOf(
        "gemini-2.5-flash" to "gemini-4-hydrogen",
        "gemini-2.5-flash-lite" to "gemini-3.1-flash-lite",
        "gemini-2.5-pro" to "gemini-4-neon",
        "gemini-2.0-flash" to "gemini-4-hydrogen",
        "gemini-1.5-flash" to "gemini-4-hydrogen",
        "gemini-1.5-pro" to "gemini-4-neon",
        "gemini-4-argon" to "gemini-4-neon",
        "deepseek-chat" to "deepseek-flash",
        "deepseek-reasoner" to "deepseek-flash",
        "deepseek-v4-flash" to "deepseek-flash",
        "claude-sonnet-4" to "claude-sonnet-5-5",
        "claude-sonnet-4-0" to "claude-sonnet-5-5",
        "claude-3.5-haiku" to "claude-haiku-5-5",
        "claude-3-5-haiku-latest" to "claude-haiku-5-5",
        "llama-3.3-70b-versatile" to "openai/gpt-oss-120b",
        "llama-3.1-8b-instant" to "openai/gpt-oss-20b",
        "llama-4-scout-17b-16e" to "openai/gpt-oss-20b",
        "meta-llama/llama-4-scout-17b-16e-instruct" to "openai/gpt-oss-20b",
        "qwen-qwq-32b" to "qwen/qwen3.8-27b",
        "gemini-2.5-flash-image" to "gemini-3.1-flash-image",
        "gemini-2.5-flash-image-preview" to "gemini-3.1-flash-image",
        "imagen-3.0-generate-002" to "gemini-3.1-flash-lite-image",
    )

    fun migrate(model: String): String = legacy[model.trim()] ?: model.trim()

    val imageModels = listOf(
        ModelInfo("gemini-3.1-flash-image", false),
        ModelInfo("gemini-3.1-flash-lite-image", false),
        ModelInfo("pollinations-flux", true),
        ModelInfo("ai-horde-sdxl", true),
    )

    private val geminiImageIds = setOf("gemini-3.1-flash-image", "gemini-3.1-flash-lite-image")

    fun imageLabel(id: String): String = when (id) {
        "pollinations-flux" -> "pollinations-flux (Miễn phí)"
        "ai-horde-sdxl" -> "ai-horde-sdxl (Miễn phí)"
        else -> id
    }

    fun providerOf(model: String): String? {
        val m = migrate(model)
        providers.firstOrNull { p -> models(p).any { it.id == m } }?.let { return it }
        // Model lạ (người dùng gõ tay hoặc lấy từ danh sách trực tuyến): đoán theo tiền tố.
        return when {
            m.startsWith("gemini") -> "gemini"
            m.startsWith("deepseek") -> "deepseek"
            m.startsWith("claude") -> "anthropic"
            m.contains("/") || m.startsWith("llama") || m.startsWith("qwen") -> "groq"
            else -> null
        }
    }

    /** Chọn nhà cung cấp theo model ưu tiên; thiếu key thì chuyển sang nhà cung cấp đầu tiên có key. */
    fun resolveChat(preferredModel: String, keyFor: (String) -> String?): Resolved? =
        candidates(preferredModel, keyFor).firstOrNull()

    /**
     * Thứ tự thử: model ưu tiên trước, sau đó lần lượt các nhà cung cấp khác có key.
     * Khi một hãng lỗi (key sai, hết hạn mức, máy chủ lỗi) thì [LlmGateway] chuyển sang hãng kế tiếp.
     */
    fun candidates(preferredModel: String, keyFor: (String) -> String?): List<Resolved> {
        val out = ArrayList<Resolved>()
        val pref = migrate(preferredModel)
        val prefProvider = providerOf(pref)
        if (prefProvider != null) {
            val k = keyFor(prefProvider)
            if (k != null) out.add(Resolved(prefProvider, pref, k))
        }
        for (p in providers) {
            if (p == prefProvider) continue
            val k = keyFor(p) ?: continue
            out.add(Resolved(p, models(p).first().id, k))
        }
        return out
    }

    /** Chuỗi tạo ảnh: model đang chọn, rồi Pollinations, AI Horde, cuối cùng Gemini (nếu có key). */
    fun imageChain(selected: String, hasGeminiKey: Boolean): List<String> {
        val sel = migrate(selected)
        val out = ArrayList<String>()
        val selectedIsGemini = sel in geminiImageIds || sel.startsWith("gemini") || sel.startsWith("imagen")
        if (!selectedIsGemini || hasGeminiKey) out.add(sel)
        out.add("pollinations-flux")
        out.add("ai-horde-sdxl")
        if (hasGeminiKey) out.add("gemini-3.1-flash-image")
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
    private fun callOnce(r: Resolved, turns: List<ChatTurn>, system: String?, web: Boolean, think: Boolean): Reply =
        when (r.provider) {
            "gemini" -> GeminiClient.chat(r.key, r.model, turns, system, web)
            "anthropic" -> ClaudeClient.chat(r.key, r.model, turns, system, think)
            "deepseek" -> OpenAICompatClient.chat(
                "https://api.deepseek.com/chat/completions", r.key, r.model, turns, system,
                deepseekThinking = think,
            )
            else -> OpenAICompatClient.chat("https://api.groq.com/openai/v1/chat/completions", r.key, r.model, turns, system)
        }

    /** Gọi 1 hãng; nếu model đã bị khai tử (404) thì lấy danh sách model thật của key đó và thử lại 1 lần. */
    fun callProvider(r: Resolved, turns: List<ChatTurn>, system: String?, web: Boolean, think: Boolean): Reply {
        return try {
            callOnce(r, turns, system, web, think)
        } catch (e: ApiException) {
            if (!e.isModelMissing()) throw e
            val alt = LiveModels.replacement(r.provider, r.key, r.model) ?: throw e
            callOnce(r.copy(model = alt), turns, system, web, think)
        }
    }

    suspend fun complete(
        preferredModel: String,
        turns: List<ChatTurn>,
        system: String?,
        web: Boolean = false,
        think: Boolean = false,
        keyFor: (String) -> String?,
    ): Reply = withContext(Dispatchers.IO) {
        val list = ProviderRouter.candidates(preferredModel, keyFor)
        if (list.isEmpty()) throw NoKeyException()
        val errors = ArrayList<String>()
        for (r in list) {
            try {
                return@withContext callProvider(r, turns, system, web, think)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                errors.add(ProviderRouter.providerLabel(r.provider) + ": " + Http.friendly(e))
            }
        }
        throw AllProvidersFailedException(errors.joinToString("\n"))
    }
}
