package com.glassagent.android.ai

import org.json.JSONArray
import org.json.JSONObject

/** Dùng chung cho DeepSeek và Groq (giao thức tương thích OpenAI). */
object OpenAICompatClient {
    fun chat(url: String, key: String, model: String, turns: List<ChatTurn>, system: String?): Reply {
        val msgs = JSONArray()
        if (!system.isNullOrBlank()) msgs.put(JSONObject().put("role", "system").put("content", system))
        turns.forEach { msgs.put(JSONObject().put("role", it.role).put("content", it.text)) }
        val body = JSONObject().put("model", model).put("messages", msgs)
        val res = Http.postJson(url, mapOf("Authorization" to "Bearer $key"), body)
        val msg = res.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
        val text = msg?.optString("content", "")?.trim() ?: ""
        val reasoning = msg?.optString("reasoning_content", "")?.trim()
        return Reply(
            if (text.isEmpty()) "(Mô hình không trả về nội dung)" else text,
            if (reasoning.isNullOrEmpty()) null else reasoning,
        )
    }

    fun ping(modelsUrl: String, key: String) {
        Http.getJson(modelsUrl, mapOf("Authorization" to "Bearer $key"))
    }
}
