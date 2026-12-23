package com.glassagent.android.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class ModelInfo(val id: String, val free: Boolean)

data class ChatTurn(val role: String, val text: String, val images: List<String> = emptyList()) // role: user hoặc assistant; images là JPEG base64

data class Reply(
    val text: String,
    val thinking: String? = null,
    val sources: List<String> = emptyList(),
    /** Hãng, model và vai key đã trả lời (điền bởi [LlmGateway]). */
    val provider: String = "",
    val model: String = "",
    val role: String = "",
) {
    companion object {
        const val EMPTY = "(Mô hình không trả về nội dung)"
    }
}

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
            ModelInfo("claude-sonnet-5-6", false),
            ModelInfo("claude-haiku-5-5", false),
            ModelInfo("claude-opus-5-6", false),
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
        "claude-sonnet-4" to "claude-sonnet-5-6",
        "claude-sonnet-4-0" to "claude-sonnet-5-6",
        "claude-sonnet-4-5" to "claude-sonnet-5-6",
        "claude-sonnet-4-20250514" to "claude-sonnet-5-6",
        "claude-opus-4-1" to "claude-opus-5-6",
        "claude-3-5-haiku-20241022" to "claude-haiku-5-5",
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
        // Model tải từ danh sách của hãng.
        providers.firstOrNull { p -> ModelCatalog.cached(p).contains(m) }?.let { return it }
        // Model lạ (người dùng gõ tay): đoán theo tiền tố.
        return when {
            m.startsWith("gemini") || m.startsWith("gemma") -> "gemini"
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
    fun candidates(preferredModel: String, keyFor: (String) -> String?): List<Resolved> =
        KeyRouter.plan(preferredModel, MemoryKeySource.fromKeyFor(keyFor)).map { Resolved(it.provider, it.model, it.key.key) }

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

/** Nguồn key mặc định của app (gán khi khởi động). */
object KeySources {
    @Volatile
    var default: KeySource? = null
}

object LlmGateway {
    /** Cho bộ kiểm thử thay đồng hồ và hàm ngủ. */
    @Volatile
    var clock: () -> Long = { System.currentTimeMillis() }

    @Volatile
    var sleeper: (Long) -> Unit = { Thread.sleep(it) }

    /** Lần gọi gần nhất dùng key nào (để Mini-Bar và nhật ký hiển thị). */
    @Volatile
    var lastUsed: Attempt? = null

    /** Bộ đếm số lần gọi mỗi phút của từng key, dùng chung cho mọi tính năng. */
    val limiter = RateLimiter { clock() }

    /**
     * Chọn key đầu tiên (trong nhóm khỏe nhất) còn lượt gọi và giữ 1 lượt; trả về vị trí của key.
     * Mọi key trong nhóm đều đủ số lần thì chờ từng nhịp ngắn, để bấm Dừng hoặc đổi giới hạn có tác dụng ngay.
     */
    private fun acquire(keys: List<KeyRef>, src: KeySource, checkActive: () -> Unit, onWait: (RateWait?) -> Unit): Int {
        var waiting = false
        try {
            while (true) {
                checkActive()
                val now = clock()
                val ranks = keys.map { src.health(it.id).rank(now) }
                val best = keys.indices.filter { ranks[it] == ranks.min() }
                best.firstOrNull { limiter.tryTake(keys[it].id, KeySlots.rpmFor(src, keys[it])) }?.let { return it }
                val waits = best.associateWith { limiter.waitMs(keys[it].id, KeySlots.rpmFor(src, keys[it])) }
                val (soonest, ms) = waits.minBy { it.value }
                if (!waiting) {
                    waiting = true
                    onWait(RateWait(keys[soonest], KeySlots.rpmFor(src, keys[soonest]), ms))
                }
                sleeper(ms.coerceIn(50L, 500L))
            }
        } finally {
            if (waiting) onWait(null)
        }
    }

    /** Giữ 1 lượt gọi cho [key] (chờ nếu đã đủ số lần trong phút); dùng cho tạo ảnh. */
    suspend fun takeTurn(key: KeyRef, src: KeySource) {
        val ctx = currentCoroutineContext()
        withContext(Dispatchers.IO) { acquire(listOf(key), src, { ctx.ensureActive() }, { ctx[RateWaitHook]?.onWait?.invoke(it) }) }
    }

    private fun callOnce(r: Resolved, turns: List<ChatTurn>, system: String?, web: Boolean, think: Boolean, json: Boolean): Reply =
        when (r.provider) {
            "gemini" -> GeminiClient.chat(r.key, r.model, turns, system, web, json)
            "anthropic" -> ClaudeClient.chat(r.key, r.model, turns, system, think)
            "deepseek" -> OpenAICompatClient.chat(
                Endpoints.deepseek + "/chat/completions", r.key, r.model, turns, system,
                deepseekThinking = think, json = json,
            )
            else -> OpenAICompatClient.chat(Endpoints.groq + "/v1/chat/completions", r.key, r.model, turns, system, json = json)
        }

    /** Gọi 1 key; nếu model đã bị khai tử (404) thì lấy danh sách model thật của key đó và thử lại 1 lần. */
    fun callProvider(r: Resolved, turns: List<ChatTurn>, system: String?, web: Boolean, think: Boolean, json: Boolean = false): Reply {
        return try {
            callFormat(r, turns, system, web, think, json)
        } catch (e: ApiException) {
            if (!e.isModelMissing()) throw e
            val alt = LiveModels.replacement(r.provider, r.key, r.model) ?: throw e
            Http.beforeResend.get()?.invoke()
            callFormat(r.copy(model = alt), turns, system, web, think, json).copy(model = alt)
        }
    }

    /** Model không có chế độ JSON, báo JSON hỏng hoặc trả về rỗng thì hỏi lại 1 lần không dùng chế độ này. */
    private fun callFormat(r: Resolved, turns: List<ChatTurn>, system: String?, web: Boolean, think: Boolean, json: Boolean): Reply {
        // Claude không có chế độ JSON kiểu này, chỉ nhắc trong prompt. Gemini không dùng JSON chung với tìm web.
        val strict = json && r.provider != "anthropic" && !(web && r.provider == "gemini")
        try {
            val reply = callOnce(r, turns, system, web, think, strict)
            if (!strict || reply.text != Reply.EMPTY) return reply
        } catch (e: ApiException) {
            if (!strict || !e.isJsonModeRejected()) throw e
        }
        Http.beforeResend.get()?.invoke()
        return callOnce(r, turns, system, web, think, false)
    }

    suspend fun complete(
        preferredModel: String,
        turns: List<ChatTurn>,
        system: String?,
        web: Boolean = false,
        think: Boolean = false,
        keyFor: ((String) -> String?)? = null,
        source: KeySource? = null,
        vision: Boolean = false,
        json: Boolean = false,
        fit: Boolean = false,
    ): Reply = withContext(Dispatchers.IO) {
        val src = source ?: keyFor?.let { MemoryKeySource.fromKeyFor(it) } ?: KeySources.default
            ?: throw NoKeyException()
        val ctx = currentCoroutineContext()
        completeBlocking(
            preferredModel, turns, system, web, think, src, vision, json, fit,
            checkActive = { ctx.ensureActive() }, onWait = { ctx[RateWaitHook]?.onWait?.invoke(it) },
        )
    }

    /** Hãng đọc được ảnh (Gemini, Claude). */
    val VISION_PROVIDERS = setOf("gemini", "anthropic")

    /** Đọc ảnh chụp màn hình bằng key xoay vòng (Gemini trước, Claude dự phòng). */
    suspend fun vision(prompt: String, jpegBase64: String, system: String? = null, json: Boolean = false, source: KeySource? = null): String =
        complete(
            ProviderRouter.GEMINI_VISION, listOf(ChatTurn("user", prompt, listOf(jpegBase64))), system,
            source = source, vision = true, json = json,
        ).text

    /**
     * Thử lần lượt theo [KeyRouter.plan]. Key lỗi được ghi trạng thái (sai key, chờ hạn mức) để lần sau
     * xếp xuống cuối. Nếu mọi key chỉ đang hết hạn mức ngắn (≤ 20 giây) thì chờ rồi thử lại 1 vòng,
     * để vòng lặp dài không chết giữa chừng. Key đã đủ số lần gọi mỗi phút thì nhường key còn lượt;
     * không còn key nào thì chờ.
     *
     * [json]: câu trả lời phải là 1 đối tượng JSON. [fit]: gói hội thoại vào 8.000 token theo từng hãng.
     */
    fun completeBlocking(
        preferredModel: String,
        turns: List<ChatTurn>,
        system: String?,
        web: Boolean,
        think: Boolean,
        src: KeySource,
        vision: Boolean = false,
        json: Boolean = false,
        fit: Boolean = false,
        checkActive: () -> Unit = {},
        onWait: (RateWait?) -> Unit = {},
    ): Reply {
        var errors = LinkedHashMap<String, String>()
        var causes = ArrayList<Pair<String, Throwable>>()
        for (round in 0..1) {
            val plan = KeyRouter.plan(preferredModel, src, clock())
                .filter { !vision || it.provider in VISION_PROVIDERS }
            if (plan.isEmpty()) throw NoKeyException()
            errors = LinkedHashMap()
            causes = ArrayList()
            var onlyTransient = true
            val pending = plan.toMutableList()
            while (pending.isNotEmpty()) {
                val a = pending.removeAt(acquire(pending.map { it.key }, src, checkActive, onWait))
                val t0 = clock()
                try {
                    Http.beforeResend.set { acquire(listOf(a.key), src, checkActive, onWait) }
                    val sent = if (fit) ContextPacker.fit(system, turns, a.provider) else turns
                    val reply = callProvider(Resolved(a.provider, a.model, a.key.key), sent, system, web, think, json)
                    val used = reply.model.ifBlank { a.model }
                    src.setHealth(a.key.id, KeyHealthPolicy.onSuccess(src.health(a.key.id), used, clock() - t0, clock()))
                    lastUsed = a.copy(model = used)
                    return reply.copy(provider = a.provider, model = used, role = a.role)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    src.setHealth(a.key.id, KeyHealthPolicy.onFailure(src.health(a.key.id), e, clock()))
                    if (!(e is ApiException && (e.isQuota() || e.isBusy()) && e.code != 402)) onlyTransient = false
                    val tag = ProviderRouter.providerLabel(a.provider) + " " + a.key.masked +
                        (if (a.role != KeyRouter.ROLE_KEY) " (" + a.role + ")" else "")
                    errors[tag] = Http.friendly(e)
                    causes.add(a.provider to e)
                } finally {
                    Http.beforeResend.remove()
                }
            }
            if (round == 1 || !onlyTransient) break
            val now = clock()
            val soonest = plan.minOf { src.health(it.key.id).cooldownUntil } - now
            if (soonest > 20_000L) break
            sleeper(soonest.coerceAtLeast(500L))
        }
        throw AllProvidersFailedException(errors.entries.joinToString("\n") { it.key + ": " + it.value }, causes)
    }
}
