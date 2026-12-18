package com.glassagent.android.ai

import org.json.JSONArray
import org.json.JSONObject

object ClaudeClient {
    private val headersBase = mapOf("anthropic-version" to "2023-06-01")

    /** Tên hiển thị trong ứng dụng khác tên gọi chính thức của API. */
    fun apiId(model: String): String = when (model) {
        "claude-sonnet-4" -> "claude-sonnet-4-0"
        "claude-3.5-haiku" -> "claude-3-5-haiku-latest"
        else -> model
    }

    fun chat(key: String, model: String, turns: List<ChatTurn>, system: String?): Reply {
        val msgs = JSONArray()
        turns.forEach { msgs.put(JSONObject().put("role", it.role).put("content", it.text)) }
        val body = JSONObject().put("model", apiId(model)).put("max_tokens", 4096).put("messages", msgs)
        if (!system.isNullOrBlank()) body.put("system", system)
        val res = Http.postJson("https://api.anthropic.com/v1/messages", headersBase + ("x-api-key" to key), body)
        val content = res.optJSONArray("content")
        val sb = StringBuilder()
        if (content != null) for (i in 0 until content.length()) sb.append(content.getJSONObject(i).optString("text", ""))
        val t = sb.toString().trim()
        return Reply(if (t.isEmpty()) "(Mô hình không trả về nội dung)" else t)
    }

    fun ping(key: String) {
        Http.getJson("https://api.anthropic.com/v1/models", headersBase + ("x-api-key" to key))
    }
}
