package com.glassagent.android.ai

import org.json.JSONArray
import org.json.JSONObject

/** Dùng chung cho DeepSeek, Groq và OpenRouter (giao thức tương thích OpenAI). */
object OpenAICompatClient {
    /**
     * @param deepseekThinking chỉ dùng cho DeepSeek: model mới bật suy luận mặc định, nên phải tắt rõ ràng
     *   khi người dùng không bật "Suy nghĩ" để trả lời nhanh và rẻ. null = không gửi tham số (Groq, OpenRouter).
     * @param images gửi kèm ảnh, chỉ bật với model đọc được ảnh.
     * @param effort mức suy nghĩ; OpenRouter nhận theo dạng riêng ([openRouter]).
     * @param retryBusy, waitSec xem [Http.postJson].
     */
    fun chat(
        url: String,
        key: String,
        model: String,
        turns: List<ChatTurn>,
        system: String?,
        deepseekThinking: Boolean? = null,
        json: Boolean = false,
        images: Boolean = false,
        retryBusy: Boolean = true,
        waitSec: Long? = null,
        effort: String? = null,
        openRouter: Boolean = false,
    ): Reply {
        val msgs = JSONArray()
        if (!system.isNullOrBlank()) msgs.put(JSONObject().put("role", "system").put("content", system))
        Turns.normalize(turns).forEach { t ->
            val text = t.text.ifBlank { "(ảnh)" }
            val content: Any = if (!images || t.images.isEmpty()) text else JSONArray().put(JSONObject().put("type", "text").put("text", text)).also { parts ->
                t.images.forEach {
                    parts.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$it")))
                }
            }
            msgs.put(JSONObject().put("role", t.role).put("content", content))
        }
        val body = JSONObject().put("model", model).put("messages", msgs)
        if (deepseekThinking != null) {
            body.put("thinking", JSONObject().put("type", if (deepseekThinking) "enabled" else "disabled"))
        }
        if (effort != null) {
            if (openRouter) body.put("reasoning", JSONObject().put("effort", effort)) else body.put("reasoning_effort", effort)
        }
        if (json) body.put("response_format", JSONObject().put("type", "json_object"))
        val res = Http.postJson(url, mapOf("Authorization" to "Bearer $key"), body, retryBusy, waitSec)
        val msg = res.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
        val text = msg?.optString("content", "")?.takeIf { it != "null" }?.trim() ?: ""
        // DeepSeek trả "reasoning_content", Groq (gpt-oss, qwen) trả "reasoning".
        val reasoning = (msg?.optString("reasoning_content", "")?.takeIf { it.isNotBlank() && it != "null" }
            ?: msg?.optString("reasoning", "")?.takeIf { it != "null" })?.trim()
        return Reply(
            if (text.isEmpty()) Reply.EMPTY else text,
            if (reasoning.isNullOrEmpty()) null else reasoning,
        )
    }

    fun ping(modelsUrl: String, key: String) {
        Http.getJson(modelsUrl, mapOf("Authorization" to "Bearer $key"))
    }
}
