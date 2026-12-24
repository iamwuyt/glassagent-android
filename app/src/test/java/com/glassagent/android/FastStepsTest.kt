package com.glassagent.android

import com.glassagent.android.agent.AgentAction
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.FollowUps
import com.glassagent.android.agent.RunLog
import com.glassagent.android.agent.UiNode
import com.glassagent.android.ai.ChatTurn
import com.glassagent.android.ai.Endpoints
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.MemoryKeySource
import com.glassagent.android.ai.ModelQuota
import com.glassagent.android.ai.ThinkLevel
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** Mỗi bước của Agent phải nhanh: không để model tự suy nghĩ dài, và một lần hỏi làm được vài thao tác. */
class FastStepsTest {
    private val server = MockWebServer()
    private val sent = CopyOnWriteArrayList<Pair<String, JSONObject>>()
    private var reply: (JSONObject) -> MockResponse = { good }
    private val good = MockResponse().setBody(
        """{"candidates":[{"content":{"parts":[{"text":"{\"action\":\"back\"}"}]}}],"choices":[{"message":{"content":"{\"action\":\"back\"}"}}]}""",
    )

    @Before fun open() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = JSONObject(request.body.readUtf8())
                sent.add(request.path!! to body)
                return reply(body)
            }
        }
        server.start()
        val at = server.url("").toString().trimEnd('/')
        Endpoints.gemini = at
        Endpoints.groq = at
        Endpoints.openrouter = at
        clear()
    }

    @After fun close() {
        server.shutdown()
        Endpoints.reset()
        clear()
    }

    private fun clear() {
        LlmGateway.limiter.clear()
        LlmGateway.quota.clear()
        ThinkLevel.forget()
    }

    private fun ask(provider: String, kind: String) = LlmGateway.completeBlocking(
        ModelQuota.AUTO.getValue(provider), listOf(ChatTurn("user", "x")), "sys", false, false,
        MemoryKeySource(mapOf(provider to listOf("k"))), json = kind != ModelQuota.CHAT, kind = kind,
    )

    private fun level(b: JSONObject) = b.optJSONObject("generationConfig")?.optJSONObject("thinkingConfig")?.optString("thinkingLevel")

    @Test fun gemmaIsToldNotToThinkForATap() {
        assertTrue(ask("gemini", ModelQuota.TAP).model.startsWith("gemma-4"))
        assertEquals("minimal", level(sent.single().second))
        assertEquals("cả khi trò chuyện", "minimal", ThinkLevel.of("gemini", "gemma-4-26b-a4b-it", ModelQuota.CHAT))
        for (m in ModelQuota.HARD_ORDER) assertNull("trò chuyện bằng model mạnh giữ mức của hãng", ThinkLevel.of("gemini", m, ModelQuota.CHAT))
    }

    @Test fun everyGeminiModelOnlyGetsALevelItAccepts() {
        val takes = mapOf(
            "gemini-helium" to setOf("minimal", "low", "medium", "high", "xhigh"), "gemini-4-hydrogen" to setOf("low", "medium", "high", "xhigh"),
            "gemini-3.8-flash" to setOf("low", "medium", "high"), "gemma-4-31b-it" to setOf("minimal", "high"), "gemma-4-26b-a4b-it" to setOf("minimal", "high"),
        )
        for (m in ModelQuota.modelsOf("gemini")) for (k in listOf(ModelQuota.TAP, ModelQuota.STEP, ModelQuota.PLAN, ModelQuota.DEEP, ModelQuota.CHAT)) {
            val sent = ThinkLevel.of("gemini", m.id, k) ?: continue
            assertTrue("${m.id} $k $sent", sent in (takes[m.id] ?: setOf("minimal", "low", "medium", "high")))
        }
        for (k in listOf(ModelQuota.TAP, ModelQuota.STEP)) for (m in ModelQuota.HARD_ORDER) assertEquals("low", ThinkLevel.of("gemini", m, k))
        assertNull(ThinkLevel.of("gemini", ModelQuota.FREE_SEARCH, ModelQuota.TAP))
    }

    @Test fun groqAndOpenRouterGetTheirOwnFormat() {
        ask("groq", ModelQuota.TAP)
        assertEquals("openai/gpt-oss-20b low", sent.last().second.let { it.getString("model") + " " + it.getString("reasoning_effort") })
        ask("openrouter", ModelQuota.TAP)
        assertEquals("low", sent.last().second.getJSONObject("reasoning").getString("effort"))
        assertFalse(sent.last().second.has("reasoning_effort"))
        assertEquals("none", ThinkLevel.of("groq", "qwen/qwen3.8-27b", ModelQuota.STEP))
    }

    @Test fun refusedLevelIsDroppedOnceAndRemembered() {
        reply = { b ->
            if (level(b) == null) good
            else MockResponse().setResponseCode(400).setBody("""{"error":{"code":400,"message":"Thinking level is not supported for this model."}}""")
        }
        val first = ask("gemini", ModelQuota.TAP).model
        assertEquals(2, sent.size)
        assertEquals("vẫn là model đó", first, ask("gemini", ModelQuota.TAP).model)
        assertEquals("lần sau không gửi hụt nữa", 3, sent.size)
    }

    // ---------------- Thao tác nối tiếp ----------------
    private fun node(text: String, id: String = "", edit: Boolean = false, click: Boolean = true) =
        UiNode(text, "", id, "", 0, 0, 10, 10, clickable = click, editable = edit, scrollable = false)

    private fun then(vararg a: AgentAction) = AgentAction("tap", then = a.toList())

    @Test fun readsFollowUpsFromTheAnswer() {
        val act = AgentRuntime.parseAction("""{"action":"tap","index":2,"then":[{"action":"input","on":"Tìm kiếm","text":"phở"},{"action":"TAP","index":1}]}""")!!
        val list = FollowUps.of(act, listOf(node("Hủy"), node("Tìm")))
        assertEquals(listOf("input Tìm kiếm phở", "tap Tìm "), list.map { "${it.action} ${it.on} ${it.text}" })
        assertEquals(emptyList<AgentAction>(), FollowUps.of(AgentRuntime.parseAction("""{"action":"tap","index":2,"then":null}""")!!, emptyList()))
        // Thao tác không cho phép thì bỏ nó và mọi thao tác sau nó.
        val cut = then(AgentAction("tap", on = "A"), AgentAction("done"), AgentAction("tap", on = "B"))
        assertEquals(listOf("A"), FollowUps.of(cut, emptyList()).map { it.on })
        assertEquals(FollowUps.MAX, FollowUps.of(then(*Array(9) { AgentAction("tap", on = "$it") }), emptyList()).size)
    }

    @Test fun aimsOnlyWhenExactlyOneElementMatches() {
        val screen = listOf(node("Tìm"), node("Mở"), node("mở "), node("Tìm nâng cao"), node("Chỉ là chữ", click = false), node("", "app:id/query", edit = true))
        assertEquals(0, FollowUps.aim(AgentAction("tap", on = " tìm"), screen)?.index)
        assertNull("hai nút cùng tên", FollowUps.aim(AgentAction("tap", on = "Mở"), screen))
        assertNull(FollowUps.aim(AgentAction("tap", on = "Lưu"), screen))
        assertNull(FollowUps.aim(AgentAction("tap", on = "Chỉ là chữ"), screen))
        assertEquals("một ô nhập duy nhất", 5, FollowUps.aim(AgentAction("input", text = "phở", on = "Ô tìm"), screen)?.index)
        assertNull("hai ô nhập, không rõ ô nào", FollowUps.aim(AgentAction("input", text = "phở"), screen + node("Ghi chú", edit = true)))
    }

    @Test fun sensitiveButtonsAreNeverPressedWithoutLooking() {
        for (name in listOf("Gửi", "Đăng", "Xóa", "Thanh toán", "Chuyển tiền", "Send")) {
            assertFalse(name, FollowUps.harmless(AgentAction("tap", on = name), node(name), "com.vidu"))
        }
        assertFalse(FollowUps.harmless(AgentAction("tap", on = "OK"), node("OK", "app:id/btn_send"), "com.vidu"))
        assertTrue(FollowUps.harmless(AgentAction("tap", on = "Tìm"), node("Tìm"), "com.vidu"))
        assertTrue(FollowUps.harmless(AgentAction("input", on = "Tìm kiếm", text = "phở"), node("Tìm kiếm", edit = true), "com.vidu"))
    }

    @Test fun runLogSaysHowLongTheAiTook() {
        fun entry(think: Long) = RunLog.Entry(1, "Bước", "Chạm", true, 5, "", null, thinkMs = think)
        val run = RunLog.Run("a", "b", 1, entries = mutableListOf(entry(1000), entry(0), entry(2500)))
        assertEquals("AI trả lời trung bình 1,8 giây, hỏi 2 lần cho 3 bước", RunLog.thinking(run))
        assertEquals(listOf(1000L, 0L, 2500L), RunLog.fromJson(RunLog.toJson(run)).entries.map { it.thinkMs })
        assertEquals("", RunLog.thinking(RunLog.Run("a", "b", 1, entries = mutableListOf(entry(0)))))
    }
}
