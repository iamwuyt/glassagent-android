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

/**
 * [hasNext]: còn model khác trên cùng key để chuyển sang, nên gặp lỗi thì báo ngay thay vì thử lại.
 * [brief]: câu trả lời ngắn (một bước của Agent), nên model im lặng quá lâu thì không chờ hết giờ.
 * [kind]: loại việc, để chọn mức suy nghĩ.
 */
data class Resolved(val provider: String, val model: String, val key: String, val hasNext: Boolean = false, val brief: Boolean = false, val kind: String = "") {
    /** Số giây chờ model trả lời trước khi chuyển sang model khác; null = mức chờ thường. */
    val waitSec: Long? get() = when {
        !hasNext || !brief -> null
        kind == ModelQuota.TAP || kind == ModelQuota.STEP -> Http.briefWaitSec
        else -> Http.hardWaitSec
    }
}

object ProviderRouter {
    val providers = listOf("gemini", "deepseek", "anthropic", "groq", "openrouter")

    /** Model Gemini dùng cho đọc màn hình (vision) của Agent. */
    const val GEMINI_VISION = ModelQuota.GEMINI_AUTO

    fun providerLabel(p: String): String = when (p) {
        "gemini" -> "Gemini"
        "deepseek" -> "DeepSeek"
        "anthropic" -> "Claude"
        "groq" -> "Groq"
        "openrouter" -> "OpenRouter"
        else -> p
    }

    /**
     * Danh sách model kiểm tra ngày 19/12/2026 theo tài liệu chính thức của từng hãng.
     * Model bị hãng khai tử sẽ tự được thay ở [LiveModels] khi gọi lỗi 404.
     */
    fun models(p: String): List<ModelInfo> = when (p) {
        "gemini" -> listOf(
            ModelInfo(ModelQuota.GEMINI_AUTO, true),
            ModelInfo("gemini-4-hydrogen", true),
            ModelInfo("gemini-helium", true),
            ModelInfo("gemini-4-neon", false),
            ModelInfo("gemini-3.8-flash", true),
            ModelInfo("gemini-3.6-flash", true),
            ModelInfo("gemini-3.5-flash-lite", true),
            ModelInfo("gemini-3.1-flash-lite", true),
            ModelInfo("gemma-4-31b-it", true),
            ModelInfo("gemma-4-26b-a4b-it", true),
        )
        "deepseek" -> listOf(ModelInfo("deepseek-flash", false), ModelInfo("deepseek-v4-pro", false))
        "anthropic" -> listOf(
            ModelInfo("claude-sonnet-5-6", false),
            ModelInfo("claude-haiku-5-5", false),
            ModelInfo("claude-opus-5-6", false),
        )
        "groq", "openrouter" -> listOf(ModelInfo(ModelQuota.AUTO.getValue(p), true)) + ModelQuota.modelsOf(p).map { ModelInfo(it.id, true) }
        else -> emptyList()
    }

    /** Tên model để hiện cho người dùng. */
    fun modelLabel(id: String): String = if (ModelQuota.isAuto(id)) ModelQuota.AUTO_LABEL else id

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
            m.endsWith(":free") || m.startsWith("openrouter/") -> "openrouter"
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

    /** Số lượt đã dùng và model đang nghỉ của từng key Gemini, Groq, OpenRouter. */
    val quota = ModelQuota { clock() }

    /** Số mili giây model của lần thử này còn phải nghỉ theo lời hãng. */
    private fun resting(a: Attempt): Long = when {
        a.provider !in ModelQuota.AUTO -> 0L
        a.web -> maxOf(quota.blockedFor(a.key.ref, a.model), quota.blockedFor(a.key.ref, a.model + ModelQuota.SEARCH))
        else -> quota.blockedFor(a.key.ref, a.model)
    }

    /**
     * Như [resting], cộng thêm giới hạn mỗi phút của bảng miễn phí. Groq báo hết token thì nói rõ phải chờ bao lâu và
     * không trừ lượt, nên với Groq bảng chỉ dùng để chọn model ([firm] = false), không bắt người dùng chờ.
     */
    private fun modelWait(a: Attempt, tokens: Int, firm: Boolean = false): Long {
        if (a.provider !in ModelQuota.AUTO) return 0L
        // Còn phải nghỉ lâu mà vẫn được đưa vào đây nghĩa là không còn lựa chọn nào khác: gọi luôn để nhận đúng lỗi.
        val rest = resting(a).takeIf { it <= ModelQuota.MAX_WAIT_MS } ?: 0L
        return if (a.picked || firm && a.provider == "groq") rest else maxOf(rest, quota.minuteWait(a.key.ref, a.model, tokens))
    }

    /**
     * Chọn lần thử đầu tiên (trong nhóm key khỏe nhất) còn lượt gọi và giữ 1 lượt; trả về vị trí của nó.
     * Mọi key trong nhóm đều đủ số lần thì chờ từng nhịp ngắn, để bấm Dừng hoặc đổi giới hạn có tác dụng ngay.
     */
    private fun acquire(tries: List<Attempt>, src: KeySource, sizes: (String) -> Int, checkActive: () -> Unit, onWait: (RateWait?) -> Unit): Int {
        val keys = tries.map { it.key }
        var waiting = false
        try {
            while (true) {
                checkActive()
                val now = clock()
                val ranks = keys.map { src.health(it.id).rank(now) }
                val best = keys.indices.filter { ranks[it] == ranks.min() }
                fun wait(i: Int, firm: Boolean = false) = modelWait(tries[i], sizes(keys[i].provider), firm)
                val go = best.filter { wait(it) <= 0L } + best.filter { wait(it) > 0L && wait(it, firm = true) <= 0L }.sortedBy { wait(it) }
                go.firstOrNull { limiter.tryTake(keys[it].id, KeySlots.rpmFor(src, keys[it])) }?.let {
                    if (keys[it].provider in ModelQuota.AUTO && tries[it].model.isNotEmpty()) quota.note(keys[it].ref, tries[it].model, sizes(keys[it].provider))
                    return it
                }
                val waits = best.associateWith { maxOf(wait(it, firm = true), limiter.waitMs(keys[it].id, KeySlots.rpmFor(src, keys[it]))) }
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
        val one = listOf(Attempt(key.provider, "", key, KeyRouter.ROLE_KEY))
        withContext(Dispatchers.IO) { acquire(one, src, { 0 }, { ctx.ensureActive() }, { ctx[RateWaitHook]?.onWait?.invoke(it) }) }
    }

    private fun callOnce(r: Resolved, turns: List<ChatTurn>, system: String?, web: Boolean, think: Boolean, json: Boolean, effort: String?): Reply =
        when (r.provider) {
            "gemini" -> GeminiClient.chat(r.key, r.model, turns, system, web, json, retryBusy = !r.hasNext, waitSec = r.waitSec, effort = effort)
            "anthropic" -> ClaudeClient.chat(r.key, r.model, turns, system, think)
            "deepseek" -> OpenAICompatClient.chat(
                Endpoints.deepseek + "/chat/completions", r.key, r.model, turns, system,
                deepseekThinking = think, json = json,
            )
            else -> OpenAICompatClient.chat(
                (if (r.provider == "openrouter") Endpoints.openrouter else Endpoints.groq) + "/v1/chat/completions", r.key, r.model, turns, system,
                json = json, images = ModelQuota.canSee(r.provider, r.model), retryBusy = !r.hasNext, waitSec = r.waitSec,
                effort = effort, openRouter = r.provider == "openrouter",
            )
        }

    /** Gọi 1 key; nếu model đã bị khai tử (404) thì lấy danh sách model thật của key đó và thử lại 1 lần. */
    fun callProvider(r: Resolved, turns: List<ChatTurn>, system: String?, web: Boolean, think: Boolean, json: Boolean = false): Reply {
        return try {
            callFormat(r, turns, system, web, think, json)
        } catch (e: ApiException) {
            if (!e.isModelMissing() || r.hasNext) throw e
            val alt = LiveModels.replacement(r.provider, r.key, r.model) ?: throw e
            Http.beforeResend.get()?.invoke()
            callFormat(r.copy(model = alt), turns, system, web, think, json).copy(model = alt)
        }
    }

    /**
     * Model không có chế độ JSON, báo JSON hỏng hoặc trả về rỗng thì hỏi lại không dùng chế độ này;
     * model không nhận mức suy nghĩ thì hỏi lại không kèm mức nào.
     */
    private fun callFormat(r: Resolved, turns: List<ChatTurn>, system: String?, web: Boolean, think: Boolean, json: Boolean): Reply {
        // Claude không có chế độ JSON kiểu này, chỉ nhắc trong prompt. Gemini không dùng JSON chung với tìm web.
        var strict = json && r.provider != "anthropic" && !(web && r.provider == "gemini")
        var effort = ThinkLevel.of(r.provider, r.model, r.kind)
        while (true) {
            try {
                val reply = callOnce(r, turns, system, web, think, strict, effort)
                if (!strict || reply.text != Reply.EMPTY) return reply
                strict = false
            } catch (e: ApiException) {
                if (effort != null && e.isThinkingRejected()) {
                    ThinkLevel.refuse(r.provider, r.model)
                    effort = null
                } else if (strict && e.isJsonModeRejected()) strict = false
                else throw e
            }
            Http.beforeResend.get()?.invoke()
        }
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
        kind: String = "",
        avoid: Set<String> = emptySet(),
    ): Reply = withContext(Dispatchers.IO) {
        val src = source ?: keyFor?.let { MemoryKeySource.fromKeyFor(it) } ?: KeySources.default
            ?: throw NoKeyException()
        val ctx = currentCoroutineContext()
        completeBlocking(
            preferredModel, turns, system, web, think, src, vision, json, fit, kind, avoid,
            checkActive = { ctx.ensureActive() }, onWait = { ctx[RateWaitHook]?.onWait?.invoke(it) },
        )
    }

    /** Hãng có model đọc được ảnh. */
    val VISION_PROVIDERS = setOf("gemini", "anthropic", "groq", "openrouter")

    /** Đọc ảnh chụp màn hình bằng key xoay vòng (Gemini trước, các hãng khác dự phòng). */
    suspend fun vision(prompt: String, jpegBase64: String, system: String? = null, json: Boolean = false, source: KeySource? = null, kind: String = ""): String =
        complete(
            ProviderRouter.GEMINI_VISION, listOf(ChatTurn("user", prompt, listOf(jpegBase64))), system,
            source = source, vision = true, json = json, kind = kind,
        ).text

    /**
     * Thử lần lượt theo [KeyRouter.plan]. Key lỗi được ghi trạng thái (sai key, chờ hạn mức) để lần sau
     * xếp xuống cuối. Nếu mọi key chỉ đang hết hạn mức ngắn (≤ 20 giây) thì chờ rồi thử lại 1 vòng,
     * để vòng lặp dài không chết giữa chừng. Key đã đủ số lần gọi mỗi phút thì nhường key còn lượt;
     * không còn key nào thì chờ.
     *
     * Key Gemini, Groq, OpenRouter thử lần lượt nhiều model ([KeyRouter.spread]): model nào hết lượt thì chỉ model đó nghỉ.
     *
     * [json]: câu trả lời phải là 1 đối tượng JSON. [fit]: gói hội thoại vào 8.000 token theo từng hãng.
     * [kind]: loại việc để chọn model, xem [ModelQuota]; để trống thì tự suy ra.
     * [avoid]: model vừa thử mà chưa được việc, chỉ dùng lại khi không còn model nào khác.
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
        kind: String = "",
        avoid: Set<String> = emptySet(),
        checkActive: () -> Unit = {},
        onWait: (RateWait?) -> Unit = {},
    ): Reply {
        val errors = LinkedHashMap<String, String>()
        val causes = ArrayList<Pair<String, Throwable>>()
        val work = kind.ifEmpty { if (think) ModelQuota.DEEP else if (json) ModelQuota.STEP else ModelQuota.CHAT }
        val counted = HashMap<Boolean, Int>()
        val sizes = { p: String ->
            counted.getOrPut(ContextPacker.isSmallWindow(p)) { ContextPacker.size(system, if (fit) ContextPacker.fit(system, turns, p) else turns) }
        }
        val image = turns.any { it.images.isNotEmpty() }
        for (round in 0..1) {
            val keys = KeyRouter.plan(preferredModel, src, clock())
                .filter { !vision || it.provider in VISION_PROVIDERS }
                // Model hết lượt ngắn của các hãng tự xoay đã được chờ và thử lại ngay trong vòng đầu.
                .filter { round == 0 || it.provider !in ModelQuota.AUTO }
            if (keys.isEmpty()) {
                if (round == 0) throw NoKeyException() else break
            }
            causes.removeAll { it.first !in ModelQuota.AUTO }
            val plan = KeyRouter.spread(keys, work, sizes, web, image, quota)
                .filter { !vision || ModelQuota.canSee(it.provider, it.model) }
                .sortedBy { it.model in avoid }
            if (plan.isEmpty()) throw NoKeyException()
            var onlyTransient = true
            val again = HashMap<Attempt, Int>()
            val silent = HashMap<KeyRef, Int>()
            val pending = plan.filter { resting(it) <= ModelQuota.MAX_WAIT_MS }.ifEmpty { plan.take(1) }.toMutableList()
            while (pending.isNotEmpty()) {
                val a = pending.removeAt(acquire(pending, src, sizes, checkActive, onWait))
                val t0 = clock()
                try {
                    // Lượt gửi lại trên đúng model này không phải xếp hàng theo bảng miễn phí nữa.
                    Http.beforeResend.set { acquire(listOf(a.copy(picked = true)), src, sizes, checkActive, onWait) }
                    val sent = if (fit) ContextPacker.fit(system, turns, a.provider) else turns
                    val hasNext = a.provider in ModelQuota.AUTO && pending.any { it.key == a.key }
                    val search = if (a.provider == "gemini") a.web else web
                    val reply = callProvider(Resolved(a.provider, a.model, a.key.key, hasNext, brief = json, kind = work), sent, system, search, think, json)
                    val used = reply.model.ifBlank { a.model }
                    quota.succeeded(a.key.ref, used)
                    src.setHealth(a.key.id, KeyHealthPolicy.onSuccess(src.health(a.key.id), used, clock() - t0, clock()))
                    lastUsed = a.copy(model = used)
                    val noSearch = !json && !a.web && plan.any { it.web }
                    return reply.copy(text = if (noSearch) reply.text + NO_SEARCH else reply.text, provider = a.provider, model = used, role = a.role)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (a.provider in ModelQuota.AUTO) {
                        modelFailed(a, e, src, pending, again, silent)
                    } else {
                        src.setHealth(a.key.id, KeyHealthPolicy.onFailure(src.health(a.key.id), e, clock()))
                    }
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
            val others = plan.filter { it.provider !in ModelQuota.AUTO }
            if (others.isEmpty()) break
            val soonest = others.minOf { src.health(it.key.id).cooldownUntil } - clock()
            if (soonest > 20_000L) break
            sleeper(soonest.coerceAtLeast(500L))
        }
        throw AllProvidersFailedException(errors.entries.joinToString("\n") { it.key + ": " + it.value }, causes)
    }

    /** Hãng của key sẽ được hỏi đầu tiên cho [preferredModel]. */
    fun leads(preferredModel: String, source: KeySource? = null): String? =
        (source ?: KeySources.default)?.let { KeyRouter.plan(preferredModel, it, clock()).firstOrNull()?.provider }

    /** Số mili giây tới khi có ít nhất một model dùng được cho [preferredModel]; null nếu không còn key nào dùng được. */
    fun untilFree(preferredModel: String, source: KeySource? = null): Long? {
        val src = source ?: KeySources.default ?: return null
        val now = clock()
        return KeyRouter.plan(preferredModel, src, now).filter { src.health(it.key.id).status != "invalid" }.minOfOrNull {
            val key = (src.health(it.key.id).cooldownUntil - now).coerceAtLeast(0L)
            if (it.provider in ModelQuota.AUTO) maxOf(key, quota.keyOutFor(it.key.ref)) else key
        }
    }

    private const val NO_SEARCH = "\n\n(Đang hết lượt tìm Google nên Lumi trả lời theo hiểu biết sẵn có.)"

    /** Một lần gọi lỗi: cho đúng model đó nghỉ, bỏ các lần thử chắc chắn cũng lỗi, xếp lại lần thử chỉ phải chờ ngắn. */
    private fun modelFailed(a: Attempt, e: Exception, src: KeySource, pending: MutableList<Attempt>, again: HashMap<Attempt, Int>, silent: HashMap<KeyRef, Int>) {
        val id = a.key.id
        val ref = a.key.ref
        val old = src.health(id)
        val now = clock()
        val times = (again[a] ?: 0) + 1
        again[a] = times
        val slow = e is java.net.SocketTimeoutException
        val lost = e is java.net.UnknownHostException || e is java.net.ConnectException || slow && e.message.orEmpty().contains("connect", true)
        when {
            // OpenRouter báo 402 theo từng model, hãng khác báo cho cả key.
            lost || e is ApiException && (e.isAuth() || e.code == 402 && a.provider != "openrouter") -> {
                src.setHealth(id, KeyHealthPolicy.onFailure(old, e, now))
                pending.removeAll { it.key == a.key }
            }
            // Một model im lặng thì đổi model; hai model cùng im lặng thì do mạng, không thử hết cả bảng.
            slow -> {
                quota.block(ref, a.model, ModelQuota.BUSY_MS)
                val count = (silent[a.key] ?: 0) + 1
                silent[a.key] = count
                src.setHealth(id, KeyHealthPolicy.onFailure(old, e, now))
                if (count >= 2) pending.removeAll { it.key == a.key }
            }
            e is ApiException && ModelQuota.isTooLarge(e.body) -> pending.removeAll { it.key == a.key }
            e is ApiException && e.isQuota() -> {
                val told = if (ModelQuota.retrySec(e.body) == null && e.retryAfterSec != null) "${e.body} retry in ${e.retryAfterSec}s" else e.body
                if (a.web) quota.hitSearch(ref, a.model, told) else quota.hitLimit(ref, a.model, told)
                val rest = resting(a)
                if (times < 3 && rest <= ModelQuota.MAX_WAIT_MS) pending.add(a)
                // Hết lượt tìm Google hoặc hết lượt của tài khoản OpenRouter là hết cho nhiều model cùng lúc.
                pending.removeAll { it.key == a.key && resting(it) > ModelQuota.MAX_WAIT_MS }
                val out = quota.keyOutFor(ref)
                src.setHealth(
                    id,
                    if (out > ModelQuota.MAX_WAIT_MS) old.copy(status = "quota", cooldownUntil = now + out, lastError = Http.friendly(e), checkedAt = now)
                    else old.copy(lastError = "${a.model} đang hết lượt, đã chuyển model khác.", checkedAt = now),
                )
            }
            e is ApiException && e.isBusy() -> {
                quota.block(ref, a.model, ModelQuota.BUSY_MS)
                if (times < 2) pending.add(a)
            }
            // Key này không có model đó.
            e is ApiException && (e.code == 404 || a.provider != "gemini" && e.isModelMissing()) -> quota.blockUntilTomorrow(ref, a.model)
            else -> {
                if (a.web && e is ApiException && e.code == 400) quota.blockUntilTomorrow(ref, a.model + ModelQuota.SEARCH)
                src.setHealth(id, KeyHealthPolicy.onFailure(old, e, now))
                val tier = ModelQuota.tierOf(a.provider, a.model)
                pending.removeAll { it.key == a.key && it.web == a.web && ModelQuota.tierOf(it.provider, it.model) == tier }
            }
        }
    }
}
