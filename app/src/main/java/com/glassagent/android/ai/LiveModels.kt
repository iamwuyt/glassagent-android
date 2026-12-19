package com.glassagent.android.ai

import java.util.concurrent.ConcurrentHashMap

/**
 * Lấy danh sách model thật mà key đang dùng được gọi (GET /models của từng hãng).
 * Dùng khi model cài sẵn trong app bị hãng khai tử: app tự chọn model còn sống thay vì báo lỗi.
 */
object LiveModels {
    private val cache = ConcurrentHashMap<String, Pair<Long, List<String>>>()
    private const val TTL = 6 * 60 * 60 * 1000L

    fun list(provider: String, key: String): List<String> {
        val ck = provider + ":" + key.takeLast(6)
        cache[ck]?.let { (t, l) -> if (System.currentTimeMillis() - t < TTL) return l }
        val ids = when (provider) {
            "gemini" -> {
                val o = Http.getJson("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200", mapOf("x-goog-api-key" to key))
                val a = o.optJSONArray("models")
                val out = ArrayList<String>()
                if (a != null) for (i in 0 until a.length()) {
                    val m = a.getJSONObject(i)
                    val methods = m.optJSONArray("supportedGenerationMethods")?.toString() ?: ""
                    if (methods.isNotEmpty() && !methods.contains("generateContent")) continue
                    out.add(m.optString("name").removePrefix("models/"))
                }
                out
            }
            "anthropic" -> idsOf(Http.getJson("https://api.anthropic.com/v1/models?limit=100", mapOf("anthropic-version" to "2023-06-01", "x-api-key" to key)))
            "deepseek" -> idsOf(Http.getJson("https://api.deepseek.com/models", mapOf("Authorization" to "Bearer $key")))
            else -> idsOf(Http.getJson("https://api.groq.com/openai/v1/models", mapOf("Authorization" to "Bearer $key")))
        }
        cache[ck] = System.currentTimeMillis() to ids
        return ids
    }

    private fun idsOf(o: org.json.JSONObject): List<String> {
        val a = o.optJSONArray("data") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("id")?.takeIf { s -> s.isNotBlank() } }
    }

    /** Chọn model thay thế; null nếu không lấy được danh sách. */
    fun replacement(provider: String, key: String, broken: String): String? {
        val ids = try {
            list(provider, key)
        } catch (e: Exception) {
            return null
        }
        return pick(provider, ids, broken)
    }

    /** Hàm thuần (không gọi mạng) để kiểm thử: ưu tiên model cài sẵn, sau đó model chat phù hợp đầu tiên. */
    fun pick(provider: String, ids: List<String>, broken: String): String? {
        val usable = ids.filter { it != broken && isChatModel(it) }
        if (usable.isEmpty()) return null
        ProviderRouter.models(provider).firstOrNull { m -> usable.contains(m.id) }?.let { return it.id }
        val hint = when (provider) {
            "anthropic" -> listOf("sonnet", "haiku", "opus")
            "gemini" -> listOf("flash", "hydrogen", "helium", "neon", "pro")
            "deepseek" -> listOf("flash", "chat", "pro")
            else -> listOf("gpt-oss", "qwen", "llama")
        }
        for (h in hint) usable.firstOrNull { it.contains(h) }?.let { return it }
        return usable.first()
    }

    private val notChat = listOf(
        "embed", "tts", "live", "image", "transcribe", "whisper", "guard", "orpheus", "safeguard",
        "aqa", "imagen", "veo", "lyria", "genie", "omni", "translate", "audio", "vision-exp",
    )

    fun isChatModel(id: String): Boolean {
        val l = id.lowercase()
        return notChat.none { l.contains(it) }
    }
}
