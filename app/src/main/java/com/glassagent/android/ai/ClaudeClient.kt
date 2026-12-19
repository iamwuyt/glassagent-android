package com.glassagent.android.ai

import org.json.JSONArray
import org.json.JSONObject

object ClaudeClient {
    private val headersBase = mapOf("anthropic-version" to "2023-06-01")

    /** Tên cũ lưu trên máy → tên API hiện hành. */
    fun apiId(model: String): String = ProviderRouter.migrate(model)

    fun chat(key: String, model: String, turns: List<ChatTurn>, system: String?, think: Boolean = false): Reply {
        val msgs = JSONArray()
        Turns.normalize(turns).forEach { t ->
            val content = JSONArray()
            t.images.forEach { b64 ->
                content.put(
                    JSONObject().put("type", "image").put(
                        "source",
                        JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", b64),
                    )
                )
            }
            content.put(JSONObject().put("type", "text").put("text", t.text.ifBlank { "(ảnh)" }))
            msgs.put(JSONObject().put("role", t.role).put("content", content))
        }
        val body = JSONObject().put("model", apiId(model)).put("max_tokens", if (think) 16000 else 8192).put("messages", msgs)
        if (!system.isNullOrBlank()) body.put("system", system)
        // Không gửi tham số "thinking": model Claude 5.x tự điều chỉnh suy luận (adaptive), gửi sai dạng sẽ bị lỗi 400.
        val res = Http.postJson("https://api.anthropic.com/v1/messages", headersBase + ("x-api-key" to key), body)
        val content = res.optJSONArray("content")
        val sb = StringBuilder()
        val th = StringBuilder()
        if (content != null) for (i in 0 until content.length()) {
            val b = content.getJSONObject(i)
            when (b.optString("type")) {
                "text" -> sb.append(b.optString("text", ""))
                "thinking" -> th.append(b.optString("thinking", ""))
            }
        }
        val t = sb.toString().trim()
        val thinking = th.toString().trim()
        return Reply(if (t.isEmpty()) "(Mô hình không trả về nội dung)" else t, thinking.ifEmpty { null })
    }

    fun ping(key: String) {
        Http.getJson("https://api.anthropic.com/v1/models", headersBase + ("x-api-key" to key))
    }
}
