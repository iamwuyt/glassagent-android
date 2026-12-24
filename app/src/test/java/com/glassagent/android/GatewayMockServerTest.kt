package com.glassagent.android

import com.glassagent.android.ai.AllProvidersFailedException
import com.glassagent.android.ai.ChatTurn
import com.glassagent.android.ai.Endpoints
import com.glassagent.android.ai.Http
import com.glassagent.android.ai.KeyRef
import com.glassagent.android.ai.KeyRouter
import com.glassagent.android.ai.LiveModels
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.MemoryKeySource
import com.glassagent.android.ai.RateWait
import com.glassagent.android.ai.RateWaitHook
import com.glassagent.android.ai.SubAgentSlot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Kiểm thử đầu-cuối với máy chủ API giả (không gọi mạng thật): định dạng yêu cầu từng hãng,
 * xoay key khi 429, ghi thời điểm hồi hạn mức, Chế độ Key API, tự đổi model bị khai tử.
 */
class GatewayMockServerTest {
    private lateinit var server: MockWebServer
    private val seen = CopyOnWriteArrayList<Pair<String, String>>() // (auth/key, path)
    private val bodies = CopyOnWriteArrayList<JSONObject>()
    private var route: (RecordedRequest, String) -> MockResponse = { _, _ -> MockResponse().setResponseCode(500) }
    private var clockNow = 1_000_000L
    private val sleeps = ArrayList<Long>()

    private fun keyOf(r: RecordedRequest): String =
        r.getHeader("x-api-key") ?: r.getHeader("x-goog-api-key") ?: r.getHeader("Authorization")?.removePrefix("Bearer ") ?: ""

    private fun ok(text: String) = MockResponse().setResponseCode(200).setBody(
        JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("role", "assistant").put("content", text)))).toString()
    )

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val key = keyOf(request)
                seen.add(key to (request.path ?: ""))
                val b = request.body.readUtf8()
                if (b.isNotBlank()) bodies.add(JSONObject(b))
                return route(request, key)
            }
        }
        server.start()
        val base = server.url("").toString().trimEnd('/')
        Endpoints.gemini = "$base/gm"
        Endpoints.anthropic = "$base/an"
        Endpoints.deepseek = "$base/ds"
        Endpoints.groq = "$base/gq"
        Http.sleeper = { }
        LlmGateway.clock = { clockNow }
        LlmGateway.sleeper = { sleeps.add(it); clockNow += it }
        LiveModels.clearCache()
        LlmGateway.limiter.clear()
        LlmGateway.quota.clear()
    }

    @After fun tearDown() {
        server.shutdown()
        Endpoints.reset()
        Http.sleeper = { Thread.sleep(it) }
        LlmGateway.clock = { System.currentTimeMillis() }
        LlmGateway.sleeper = { Thread.sleep(it) }
        LiveModels.clearCache()
        LlmGateway.limiter.clear()
        LlmGateway.quota.clear()
    }

    private fun ask(model: String, src: MemoryKeySource) =
        LlmGateway.completeBlocking(model, listOf(ChatTurn("user", "xin chào")), "sys", false, false, src)

    @Test fun groqRotatesToNextKeyOn429AndRemembersRecoveryTime() {
        route = { _, key ->
            if (key == "gsk_A") MockResponse().setResponseCode(429).setHeader("retry-after", "30")
                .setBody("{\"error\":{\"message\":\"Rate limit reached. Please try again in 30s\"}}")
            else ok("chào từ B")
        }
        val src = MemoryKeySource(mapOf("groq" to listOf("gsk_A", "gsk_B")))
        val r = ask("openai/gpt-oss-120b", src)
        assertEquals("chào từ B", r.text)
        assertEquals("groq", r.provider)
        // Groq tính lượt theo từng model nên key A được thử thêm một model khác rồi mới tới key B.
        assertEquals(listOf("gsk_A", "gsk_A", "gsk_B"), seen.map { it.first })
        assertTrue(seen.all { it.second == "/gq/v1/chat/completions" })
        assertEquals(listOf(30_500L, 30_500L), listOf("openai/gpt-oss-120b", "qwen/qwen3.8-27b").map { LlmGateway.quota.blockedFor(KeyRef("groq", "gsk_A").ref, it) })

        // Lần gọi sau: key A đang chờ hồi hạn mức nên B được gọi ngay, A không bị gọi.
        seen.clear()
        ask("openai/gpt-oss-120b", src)
        assertEquals(listOf("gsk_B"), seen.map { it.first })

        // Hết 30 giây: A quay lại hàng đầu.
        clockNow += 31_000
        seen.clear()
        route = { _, _ -> ok("A ổn") }
        ask("openai/gpt-oss-120b", src)
        assertEquals(listOf("gsk_A"), seen.map { it.first })
    }

    @Test fun invalidKeyFailsOverToOtherProvider() {
        route = { req, _ ->
            if (req.path!!.startsWith("/ds")) MockResponse().setResponseCode(401).setBody("{\"error\":{\"message\":\"Authentication Fails, Your api key is invalid\"}}")
            else MockResponse().setResponseCode(200).setBody(
                "{\"content\":[{\"type\":\"thinking\",\"thinking\":\"...\"},{\"type\":\"text\",\"text\":\"Claude trả lời\"}]}"
            )
        }
        val src = MemoryKeySource(mapOf("deepseek" to listOf("sk-ds"), "anthropic" to listOf("sk-ant-1")))
        val r = ask("deepseek-flash", src)
        assertEquals("Claude trả lời", r.text)
        assertEquals("anthropic", r.provider)
        assertEquals("invalid", src.health(KeyRef("deepseek", "sk-ds").id).status)
        // DeepSeek: tắt thinking; Claude: không gửi tham số thinking, có system riêng.
        val ds = bodies[0]
        assertEquals("deepseek-flash", ds.getString("model"))
        assertEquals("disabled", ds.getJSONObject("thinking").getString("type"))
        val cl = bodies[1]
        assertFalse(cl.has("thinking"))
        assertEquals("sys", cl.optString("system"))
        assertTrue(cl.getString("model").startsWith("claude"))
        val req = server.takeRequest(); server.takeRequest().also { assertEquals("2023-06-01", it.getHeader("anthropic-version")) }
        assertEquals("Bearer sk-ds", req.getHeader("Authorization"))
    }

    @Test fun roleModeCoordinatorFirstSubAgentOnlyOnQuota() {
        val coord = KeyRef("groq", "gsk_COORD")
        val src = MemoryKeySource(
            mapOf("groq" to listOf("gsk_SUB", "gsk_COORD")), roleMode = true, coordinatorRef = coord.ref,
        )
        route = { _, key -> ok("từ $key") }
        repeat(3) { assertEquals(KeyRouter.ROLE_COORDINATOR, ask("openai/gpt-oss-120b", src).role) }
        assertEquals(List(3) { "gsk_COORD" }, seen.map { it.first })

        seen.clear()
        route = { _, key -> if (key == "gsk_COORD") MockResponse().setResponseCode(429).setBody("{\"error\":{\"message\":\"quota\"}}") else ok("sub") }
        val r = ask("openai/gpt-oss-120b", src)
        assertEquals(KeyRouter.ROLE_SUBAGENT, r.role)
        assertEquals(listOf("gsk_COORD", "gsk_COORD", "gsk_SUB"), seen.map { it.first })
    }

    @Test fun shortQuotaOnEveryKeyWaitsThenRetriesOnce() {
        var calls = 0
        route = { _, _ ->
            calls++
            if (calls <= 6) MockResponse().setResponseCode(429).setHeader("retry-after", "3").setBody("{}") else ok("xong")
        }
        val src = MemoryKeySource(mapOf("groq" to listOf("gsk_1", "gsk_2")))
        assertEquals("xong", ask("openai/gpt-oss-120b", src).text)
        assertEquals(7, calls) // 3 model trên mỗi key, rồi gọi lại đúng 1 lần
        assertTrue(sleeps.sum() in 2_500L..3_600L)
    }

    @Test fun longQuotaDoesNotBlockAndReportsAllErrors() {
        route = { _, _ -> MockResponse().setResponseCode(429).setHeader("retry-after", "600").setBody("{\"error\":{\"message\":\"daily limit\"}}") }
        val src = MemoryKeySource(mapOf("groq" to listOf("gsk_1", "gsk_2")))
        try {
            ask("openai/gpt-oss-120b", src)
            fail("phải báo lỗi")
        } catch (e: AllProvidersFailedException) {
            assertTrue(e.message!!.contains("429"))
        }
        assertTrue(sleeps.isEmpty())
    }

    @Test fun retiredModelIsReplacedFromLiveList() {
        route = { req, _ ->
            when {
                req.path == "/ds/models" -> MockResponse().setResponseCode(200)
                    .setBody("{\"data\":[{\"id\":\"deepseek-v4-pro\"},{\"id\":\"deepseek-flash\"}]}")
                req.method == "POST" && bodies.last().getString("model") == "deepseek-chat-v9" ->
                    MockResponse().setResponseCode(400).setBody("{\"error\":{\"message\":\"Model Not Exist\"}}")
                else -> ok("model mới chạy")
            }
        }
        val src = MemoryKeySource(mapOf("deepseek" to listOf("sk-1")))
        val r = ask("deepseek-chat-v9", src)
        assertEquals("model mới chạy", r.text)
        assertEquals("deepseek-flash", r.model)
        assertEquals("ok", src.health(KeyRef("deepseek", "sk-1").id).status)
        assertEquals("deepseek-flash", src.health(KeyRef("deepseek", "sk-1").id).model)
    }

    @Test fun geminiRequestShape() {
        route = { _, _ ->
            MockResponse().setResponseCode(200).setBody(
                "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"nghĩ\",\"thought\":true},{\"text\":\"Gemini OK\"}]}}]}"
            )
        }
        val src = MemoryKeySource(mapOf("gemini" to listOf("AIzaTEST")))
        val r = ask("gemini-4-hydrogen", src)
        assertEquals("Gemini OK", r.text)
        val req = server.takeRequest()
        assertTrue(req.path!!.startsWith("/gm/v1beta/models/gemini-4-hydrogen:generateContent"))
        assertEquals("AIzaTEST", keyOf(req))
    }

    private fun askJson(model: String, src: MemoryKeySource, web: Boolean = false) =
        LlmGateway.completeBlocking(model, listOf(ChatTurn("user", "xin chào")), "sys", web, false, src, json = true)

    @Test fun jsonModeIsSentTheWayEachProviderWants() {
        val answer = "{\"action\":\"done\"}"
        route = { r, _ ->
            when {
                r.path!!.contains("generateContent") -> MockResponse().setBody("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{}\"}]}}]}")
                r.path!!.endsWith("/messages") -> MockResponse().setBody("{\"content\":[{\"type\":\"text\",\"text\":\"{}\"}]}")
                else -> ok(answer)
            }
        }
        askJson("openai/gpt-oss-120b", MemoryKeySource(mapOf("groq" to listOf("k"))))
        assertEquals("json_object", bodies.last().getJSONObject("response_format").getString("type"))
        askJson("deepseek-flash", MemoryKeySource(mapOf("deepseek" to listOf("k"))))
        assertEquals("json_object", bodies.last().getJSONObject("response_format").getString("type"))
        askJson("gemini-4-hydrogen", MemoryKeySource(mapOf("gemini" to listOf("k"))))
        assertEquals("application/json", bodies.last().getJSONObject("generationConfig").getString("responseMimeType"))
        // Tìm web không đi chung với chế độ JSON; Claude chỉ nhắc trong prompt.
        askJson("gemini-4-hydrogen", MemoryKeySource(mapOf("gemini" to listOf("k"))), web = true)
        assertFalse(bodies.last().has("generationConfig"))
        askJson("claude-sonnet-5", MemoryKeySource(mapOf("anthropic" to listOf("k"))))
        assertFalse(bodies.last().has("response_format"))
        assertEquals(5, bodies.size)
    }

    @Test fun rejectedOrBlankJsonModeAsksOnceMoreWithoutIt() {
        for (first in listOf(
            MockResponse().setResponseCode(400).setBody("{\"error\":{\"message\":\"Failed to generate JSON\",\"code\":\"json_validate_failed\"}}"),
            MockResponse().setResponseCode(400).setBody("{\"error\":{\"message\":\"response_format is not supported by this model\"}}"),
            ok(""),
        )) {
            bodies.clear()
            route = { _, _ -> if (bodies.last().has("response_format")) first else ok("{\"action\":\"done\"}") }
            val r = askJson("openai/gpt-oss-120b", MemoryKeySource(mapOf("groq" to listOf("k"))))
            assertEquals("{\"action\":\"done\"}", r.text)
            assertEquals("openai/gpt-oss-120b", r.model)
            assertEquals(2, bodies.size)
        }
    }

    @Test fun longChatIsPackedPerProvider() {
        route = { _, _ -> ok("ok") }
        val turns = (1..20).flatMap { listOf(ChatTurn("user", "hỏi $it"), ChatTurn("assistant", "đáp $it " + "chuyện dài ".repeat(400))) } + ChatTurn("user", "câu cuối")
        LlmGateway.completeBlocking("openai/gpt-oss-120b", turns, "sys", false, false, MemoryKeySource(mapOf("groq" to listOf("k"))), fit = true)
        val sent = bodies.last().getJSONArray("messages")
        assertEquals("câu cuối", sent.getJSONObject(sent.length() - 1).getString("content"))
        val size = (0 until sent.length()).sumOf { com.glassagent.android.ai.TokenBudget.estimate(sent.getJSONObject(it).getString("content")) }
        assertTrue("$size", size <= 6000)
    }

    @Test fun serverErrorRetriedOnceThenSucceeds() {
        var n = 0
        route = { _, _ -> n++; if (n == 1) MockResponse().setResponseCode(503).setBody("{}") else ok("sau khi thử lại") }
        val src = MemoryKeySource(mapOf("groq" to listOf("gsk_1")))
        assertEquals("sau khi thử lại", ask("openai/gpt-oss-120b", src).text)
        assertEquals(2, n)
    }

    private fun limited(rpm: Int, subRpm: Int, autoRotate: Boolean = true) = MemoryKeySource(
        mapOf("groq" to listOf("gsk_COORD", "gsk_SUB")), roleMode = true, coordinatorRef = KeyRef("groq", "gsk_COORD").ref,
        autoRotate = autoRotate, coordinatorRpm = rpm, subAgents = listOf(SubAgentSlot(rpm = subRpm)),
    )

    @Test fun fullKeyHandsOverThenWaitsInsteadOfFailing() {
        route = { _, _ -> ok("ok") }
        val src = limited(rpm = 2, subRpm = 1)
        repeat(3) { ask("openai/gpt-oss-120b", src) }
        assertEquals(listOf("gsk_COORD", "gsk_COORD", "gsk_SUB"), seen.map { it.first })
        assertTrue(sleeps.isEmpty())
        // Cả hai key đã đủ số lần: chờ đúng 1 phút rồi gọi lại key Điều phối, không báo lỗi.
        val t0 = clockNow
        ask("openai/gpt-oss-120b", src)
        assertEquals("gsk_COORD", seen.last().first)
        assertTrue(clockNow - t0 in 60_000L..62_000L)
    }

    @Test fun waitsOnSameKeyWhenRotationIsOff() {
        route = { _, _ -> ok("ok") }
        val src = limited(rpm = 1, subRpm = 0, autoRotate = false)
        repeat(2) { ask("openai/gpt-oss-120b", src) }
        assertEquals(listOf("gsk_COORD", "gsk_COORD"), seen.map { it.first })
        assertTrue(sleeps.sum() >= 60_000L)
    }

    @Test fun resendAfterServerErrorCountsAsARequest() {
        var n = 0
        route = { _, _ -> n++; if (n == 1) MockResponse().setResponseCode(503).setBody("{}") else ok("ok") }
        val src = limited(rpm = 2, subRpm = 0, autoRotate = false)
        ask("openai/gpt-oss-120b", src)
        assertTrue(sleeps.isEmpty())
        ask("openai/gpt-oss-120b", src)
        assertTrue(sleeps.sum() >= 60_000L)
    }

    @Test fun waitingIsReportedAndStopsWhenCancelled() {
        route = { _, _ -> ok("ok") }
        val src = limited(rpm = 1, subRpm = 0, autoRotate = false)
        ask("openai/gpt-oss-120b", src)
        val events = ArrayList<RateWait?>()
        val scope = CoroutineScope(Dispatchers.Default + RateWaitHook { events.add(it) })
        lateinit var job: Job
        LlmGateway.sleeper = { clockNow += it; job.cancel() }
        job = scope.launch(start = CoroutineStart.LAZY) {
            LlmGateway.complete("openai/gpt-oss-120b", listOf(ChatTurn("user", "x")), null, source = src)
        }
        runBlocking { withTimeout(10_000) { job.join() } }
        assertTrue(job.isCancelled)
        assertEquals(1, seen.size)
        assertEquals(2, events.size)
        assertEquals(1, events[0]!!.rpm)
        assertEquals(null, events[1])
    }
}
