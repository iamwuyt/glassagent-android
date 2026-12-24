package com.glassagent.android.ai

import org.json.JSONArray
import org.json.JSONObject

object GeminiClient {
    private val BASE: String get() = Endpoints.gemini + "/v1beta/models/"

    private fun textPart(t: String): JSONObject = JSONObject().put("text", t)

    fun chat(
        key: String, model: String, turns: List<ChatTurn>, system: String?, web: Boolean, json: Boolean = false, retryBusy: Boolean = true,
        waitSec: Long? = null, effort: String? = null,
    ): Reply {
        // Gemma nhận lời dặn chung trong tin đầu và không có chế độ JSON, giống cách gọi của PC.
        val gemma = model.startsWith("gemma")
        val contents = JSONArray()
        Turns.normalize(turns).forEachIndexed { i, it ->
            val parts = JSONArray()
            if (gemma && i == 0 && !system.isNullOrBlank()) parts.put(textPart(system))
            if (it.text.isNotBlank()) parts.put(textPart(it.text))
            it.images.forEach { b64 ->
                parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", b64)))
            }
            contents.put(
                JSONObject()
                    .put("role", if (it.role == "assistant") "model" else "user")
                    .put("parts", parts)
            )
        }
        val body = JSONObject().put("contents", contents)
        if (!gemma && !system.isNullOrBlank()) {
            body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(textPart(system))))
        }
        val config = JSONObject()
        if (json && !gemma) config.put("responseMimeType", "application/json")
        if (effort != null) config.put("thinkingConfig", JSONObject().put("thinkingLevel", effort))
        if (config.length() > 0) body.put("generationConfig", config)
        if (web) body.put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
        val res = Http.postJson(BASE + model + ":generateContent", mapOf("x-goog-api-key" to key), body, retryBusy, waitSec)
        val cand = res.optJSONArray("candidates")?.optJSONObject(0)
        val parts = cand?.optJSONObject("content")?.optJSONArray("parts")
        val sb = StringBuilder()
        if (parts != null) for (i in 0 until parts.length()) {
            val pt = parts.getJSONObject(i)
            if (!pt.optBoolean("thought", false)) sb.append(pt.optString("text", ""))
        }
        val sources = ArrayList<String>()
        val chunks = cand?.optJSONObject("groundingMetadata")?.optJSONArray("groundingChunks")
        if (chunks != null) for (i in 0 until chunks.length()) {
            val t = chunks.getJSONObject(i).optJSONObject("web")?.optString("title", "") ?: ""
            if (t.isNotBlank() && !sources.contains(t)) sources.add(t)
        }
        val text = sb.toString().trim()
        val blocked = res.optJSONObject("promptFeedback")?.optString("blockReason", "") ?: ""
        val empty = when {
            blocked.isNotEmpty() -> "(Gemini từ chối câu hỏi: $blocked)"
            cand?.optString("finishReason") == "SAFETY" -> "(Gemini dừng vì bộ lọc an toàn)"
            else -> Reply.EMPTY
        }
        return Reply(text.ifEmpty { empty }, null, sources.take(5))
    }

    /** Đọc ảnh màn hình; nếu model đã bị khai tử thì tự đổi sang model Gemini còn dùng được. */
    fun vision(key: String, model: String, prompt: String, jpegBase64: String): String {
        val m = ProviderRouter.migrate(model)
        return try {
            visionOnce(key, m, prompt, jpegBase64)
        } catch (e: ApiException) {
            if (!e.isModelMissing()) throw e
            val alt = LiveModels.replacement("gemini", key, m) ?: throw e
            visionOnce(key, alt, prompt, jpegBase64)
        }
    }

    private fun visionOnce(key: String, model: String, prompt: String, jpegBase64: String): String {
        val parts = JSONArray()
            .put(textPart(prompt))
            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", jpegBase64)))
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
        val res = Http.postJson(BASE + model + ":generateContent", mapOf("x-goog-api-key" to key), body)
        val ps = res.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
        val sb = StringBuilder()
        if (ps != null) for (i in 0 until ps.length()) {
            val pt = ps.getJSONObject(i)
            if (!pt.optBoolean("thought", false)) sb.append(pt.optString("text", ""))
        }
        return sb.toString()
    }

    /** Trả về byte ảnh hoặc null nếu mô hình không sinh ảnh. */
    fun generateImage(key: String, modelIn: String, prompt: String, refBase64: String?, ratio: String): ByteArray? {
        val model = ProviderRouter.migrate(modelIn)
        if (model.startsWith("imagen")) {
            val body = JSONObject()
                .put("instances", JSONArray().put(JSONObject().put("prompt", prompt)))
                .put("parameters", JSONObject().put("sampleCount", 1).put("aspectRatio", ratio))
            val res = Http.postJson(BASE + model + ":predict", mapOf("x-goog-api-key" to key), body)
            val b64 = res.optJSONArray("predictions")?.optJSONObject(0)?.optString("bytesBase64Encoded", "") ?: ""
            return if (b64.isEmpty()) null else android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
        }
        val parts = JSONArray().put(textPart(prompt))
        if (refBase64 != null) {
            parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", refBase64)))
        }
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("TEXT").put("IMAGE")))
        val res = Http.postJson(BASE + model + ":generateContent", mapOf("x-goog-api-key" to key), body)
        val ps = res.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
        if (ps != null) for (i in 0 until ps.length()) {
            val p = ps.getJSONObject(i)
            val inline = p.optJSONObject("inlineData") ?: p.optJSONObject("inline_data")
            val data = inline?.optString("data", "") ?: ""
            if (data.isNotEmpty()) return android.util.Base64.decode(data, android.util.Base64.DEFAULT)
        }
        return null
    }

    fun ping(key: String) {
        Http.getJson(Endpoints.gemini + "/v1beta/models?pageSize=1", mapOf("x-goog-api-key" to key))
    }
}
