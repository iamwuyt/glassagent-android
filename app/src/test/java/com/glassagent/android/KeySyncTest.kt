package com.glassagent.android

import com.glassagent.android.bridge.KeySync
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class KeySyncTest {
    private val providers = listOf("gemini", "deepseek", "anthropic", "groq")

    private fun key(p: String, k: String) = JSONObject().put("provider", p).put("key", k)

    @Test
    fun onlyAddsMissingKeys() {
        val mine = mapOf("gemini" to listOf("AIzaOLD"))
        val incoming = JSONArray()
            .put(key("gemini", " AIzaOLD\n")) // trùng sau khi làm sạch
            .put(key("gemini", "AIzaNEW"))
            .put(key("groq", "Bearer gsk_1"))
            .put(key("groq", "gsk_1")) // trùng trong cùng gói
            .put(key("openai", "sk-x")) // điện thoại chưa hỗ trợ
            .put(key("mistral", "m1"))
            .put(key("gemini", ""))
            .put("rác")
        val plan = KeySync.plan(incoming, providers) { mine[it].orEmpty() }
        assertEquals(listOf("gemini" to "AIzaNEW", "groq" to "gsk_1"), plan.toAdd)
        assertEquals(2, plan.skipped)
        assertEquals(listOf("openai", "mistral"), plan.unsupported)
    }

    @Test
    fun exportListsAllKeys() {
        val mine = mapOf("gemini" to listOf("A", "B"), "groq" to listOf("C"))
        val a = KeySync.exportKeys(providers) { mine[it].orEmpty() }
        assertEquals(3, a.length())
        assertEquals("groq", a.getJSONObject(2).getString("provider"))
        assertEquals("C", a.getJSONObject(2).getString("key"))
    }

    @Test
    fun nullPayloadIsEmpty() {
        val plan = KeySync.plan(null, providers) { emptyList() }
        assertEquals(0, plan.toAdd.size)
        assertEquals("Đã thêm 0 key mới, bỏ qua 0 key trùng. Key đã có giữ nguyên.", KeySync.summary(0, 0, emptyList()))
    }
}
