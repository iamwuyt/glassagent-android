package com.glassagent.android.ai

/** Kết quả kiểm tra 1 key, giống /api/test-connection bên PC. */
data class KeyTestResult(
    val ok: Boolean,
    val status: String,
    val latencyMs: Long,
    val modelTested: String = "",
    val modelsCount: Int = 0,
    val chatModels: List<String> = emptyList(),
    val warning: String = "",
    val error: String = "",
) {
    fun summary(): String = if (ok) {
        "Kết nối thành công · " + latencyMs + " ms · model " + modelTested + " · key dùng được " + modelsCount + " model" +
            (if (warning.isNotBlank()) "\nLưu ý: " + warning else "")
    } else {
        "Không kết nối được: " + error
    }
}

/**
 * Kiểm tra key theo cách của PC:
 * 1. Tải danh sách model thật của key (key sai sẽ lỗi ngay ở bước này).
 * 2. Gửi 1 câu chat ngắn bằng model đang chọn.
 * 3. Model đó không chat được (model ảnh, đã khai tử...) nhưng key vẫn tốt → thử model chat khác,
 *    báo cảnh báo thay vì đánh dấu key hỏng.
 */
object KeyTester {
    /** Chọn model rẻ, chỉ chữ, để kiểm tra (không chọn model ảnh, giọng nói, nhúng). */
    fun pickTestModel(provider: String, models: List<String>): String? {
        val chat = models.filter { LiveModels.isChatModel(it) }
        if (chat.isEmpty()) return null
        // Thử bằng model nhẹ, đừng tốn 20 lượt mỗi ngày của model Gemini mạnh.
        listOf("lite", "small", "strong").flatMap { t -> ModelQuota.modelsOf(provider).filter { it.tier == t } }
            .firstOrNull { it.id in chat }?.let { return it.id }
        ProviderRouter.models(provider).firstOrNull { chat.contains(it.id) }?.let { return it.id }
        return LiveModels.pick(provider, chat, "") ?: chat.first()
    }

    fun test(
        provider: String,
        key: String,
        model: String?,
        clock: () -> Long = { System.currentTimeMillis() },
        listFn: (String, String) -> List<String> = { p, k -> LiveModels.list(p, k, force = true) },
        chatFn: (Resolved) -> Reply = { r ->
            LlmGateway.callProvider(r, listOf(ChatTurn("user", "Ping. Reply with only OK.")), "Reply with only OK.", false, false)
        },
    ): KeyTestResult {
        val t0 = clock()
        return try {
            val models = listFn(provider, key)
            val chatModels = models.filter { LiveModels.isChatModel(it) }
            val wanted = model?.takeIf { it.isNotBlank() && !ModelQuota.isAuto(it) }?.let { ProviderRouter.migrate(it) }
            var chosen = wanted ?: pickTestModel(provider, models) ?: ProviderRouter.models(provider).first { !ModelQuota.isAuto(it.id) }.id
            var warning = ""
            try {
                val r = chatFn(Resolved(provider, chosen, key))
                if (r.model.isNotBlank() && r.model != chosen) {
                    warning = "Model '$chosen' đã ngừng, app tự đổi sang '${r.model}'."
                    chosen = r.model
                }
            } catch (e: ApiException) {
                // Các hãng này tính lượt theo từng model, nên một model hết lượt chưa phải là key hết lượt.
                if (e.isAuth() || e.isQuota() && provider !in ModelQuota.AUTO) throw e
                val fallback = pickTestModel(provider, models.filter { it != chosen }) ?: throw e
                chatFn(Resolved(provider, fallback, key))
                warning = "Key hợp lệ, nhưng model '$chosen' không trò chuyện được: " + Http.friendly(e).take(140)
                chosen = fallback
            }
            KeyTestResult(true, "ok", clock() - t0, chosen, models.size, chatModels, warning)
        } catch (e: Exception) {
            val status = when {
                e is ApiException && e.isAuth() -> "invalid"
                e is ApiException && e.isQuota() -> "quota"
                e is ApiException && e.isBusy() -> "busy"
                else -> "error"
            }
            KeyTestResult(false, status, clock() - t0, error = Http.friendly(e))
        }
    }
}

/** Danh sách model hiện trong ô chọn: model đã tải từ hãng (nếu có) cộng model cài sẵn. */
object ModelCatalog {
    /** provider → danh sách model chat đã tải gần nhất (gán khi khởi động từ bộ nhớ máy). */
    @Volatile
    var cached: (String) -> List<String> = { emptyList() }

    fun isFree(provider: String, id: String): Boolean {
        ProviderRouter.models(provider).firstOrNull { it.id == id }?.let { return it.free }
        // Groq có hạn mức miễn phí cho mọi model chat.
        return provider == "groq" || provider == "openrouter" && (id.endsWith(":free") || id == ModelQuota.OPENROUTER_ANY)
    }

    fun available(provider: String): List<ModelInfo> {
        val builtIn = ProviderRouter.models(provider)
        val live = cached(provider)
        if (live.isEmpty()) return builtIn
        val liveSet = live.toSet()
        // Model cài sẵn còn sống lên đầu, rồi các model khác của key.
        val head = builtIn.filter { ModelQuota.isAuto(it.id) || it.id == ModelQuota.OPENROUTER_ANY || liveSet.contains(it.id) }
        val tail = live.filter { id -> head.none { it.id == id } }.map { ModelInfo(it, isFree(provider, it)) }
        return head + tail
    }
}
