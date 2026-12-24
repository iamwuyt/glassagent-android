package com.glassagent.android

import com.glassagent.android.ai.AiProblem
import com.glassagent.android.ai.AllProvidersFailedException
import com.glassagent.android.ai.ChatTurn
import com.glassagent.android.ai.Endpoints
import com.glassagent.android.ai.Http
import com.glassagent.android.ai.KeyHints
import com.glassagent.android.ai.KeyRef
import com.glassagent.android.ai.KeyRouter
import com.glassagent.android.ai.KeyTester
import com.glassagent.android.ai.LiveModels
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.MemoryKeySource
import com.glassagent.android.ai.ModelCatalog
import com.glassagent.android.ai.ModelQuota
import com.glassagent.android.ai.ProviderRouter
import com.glassagent.android.ai.QuotaRow
import com.glassagent.android.ai.QuotaReport
import com.glassagent.android.ai.Reply
import java.io.File
import java.time.Instant
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** Xoay model trong một key: đối chiếu với PC, iPhone và chạy với máy chủ Google, Groq, OpenRouter giả có đúng bảng giới hạn. */
class ModelQuotaTest {
    private val shared = JSONObject(File("../lumi-doi-chieu/model_quota.json").readText())
    private val start = Instant.parse("2026-12-24T10:00:00Z").toEpochMilli()
    private var now = start
    private val google = FakeGoogle()
    private val GEMINI = ModelQuota.modelsOf("gemini")

    /** Máy chủ Google giả: đếm lượt theo từng cặp key, model và từ chối khi quá bảng. */
    private inner class FakeGoogle : Dispatcher() {
        var silent = setOf<String>()
        val calls = ArrayList<String>()
        val refused = ArrayList<String>()
        val bodies = ArrayList<JSONObject>()
        val sent = HashMap<String, ArrayList<Long>>()
        val busy = HashSet<String>()
        val missing = HashSet<String>()
        val badKeys = HashSet<String>()
        var searchOut = false
        var rejects: (String) -> Boolean = { false }

        private fun error(code: Int, message: String, quotaId: String = "", retry: String = ""): MockResponse {
            val details = JSONArray()
            if (quotaId.isNotEmpty()) details.put(JSONObject().put("violations", JSONArray().put(JSONObject().put("quotaId", quotaId))))
            if (retry.isNotEmpty()) details.put(JSONObject().put("retryDelay", retry))
            return MockResponse().setResponseCode(code)
                .setBody(JSONObject().put("error", JSONObject().put("code", code).put("message", message).put("details", details)).toString())
        }

        @Synchronized
        override fun dispatch(request: RecordedRequest): MockResponse {
            val model = request.path!!.substringAfter("/models/").substringBefore(":")
            val key = request.getHeader("x-goog-api-key") ?: ""
            val body = JSONObject(request.body.readUtf8())
            calls.add(model)
            bodies.add(body)
            val limits = GEMINI.firstOrNull { it.id == model }
            val log = sent.getOrPut("$key|$model") { ArrayList() }
            val quota = "You exceeded your current quota, please check your plan and billing details. " + "x".repeat(400)
            return when {
                model in silent -> MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE)
                key in badKeys -> error(400, "API key not valid. Please pass a valid API key.")
                model in missing -> error(404, "models/$model is not found")
                model in busy -> error(503, "The model is overloaded.")
                rejects(model) -> error(400, "Request contains an invalid argument.")
                searchOut && body.has("tools") -> error(429, quota, "GroundingRequestsPerDayPerProject", "20s").also { refused.add(model) }
                limits != null && log.count { it > now - 24 * 3600_000L } >= limits.rpd ->
                    error(429, quota, "GenerateRequestsPerDayPerProjectPerModel-FreeTier", "20s").also { refused.add(model) }
                limits != null && log.count { it > now - 60_000L } >= limits.rpm ->
                    error(429, quota, "GenerateRequestsPerMinutePerProjectPerModel-FreeTier", "34s").also { refused.add(model) }
                else -> {
                    log.add(now)
                    MockResponse().setBody("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"từ $model\"}]}}]}")
                }
            }
        }
    }

    private lateinit var server: MockWebServer

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = google
        server.start()
        Endpoints.gemini = server.url("").toString().trimEnd('/')
        Http.sleeper = { fail("Còn model khác thì không được đứng chờ để gửi lại") }
        LlmGateway.clock = { now }
        LlmGateway.sleeper = { now += it }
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
        LlmGateway.quota.onChange = null
    }

    private fun one(rotate: Boolean = true) = MemoryKeySource(mapOf("gemini" to listOf("k1")), autoRotate = rotate)

    private fun ask(
        src: MemoryKeySource, model: String = ModelQuota.GEMINI_AUTO, kind: String = "", json: Boolean = false, web: Boolean = false, text: String = "xin chào",
    ): Reply = LlmGateway.completeBlocking(model, listOf(ChatTurn("user", text)), "sys", web, false, src, json = json, kind = kind)

    @Test fun tableAndLadderMatchPc() {
        val models = shared.getJSONArray("models")
        assertEquals(
            (0 until models.length()).map { models.getJSONArray(it).toList().map { v -> v.toString() } },
            ModelQuota.MODELS.map { listOf(it.provider, it.id, it.tier, "${it.rpm}", "${it.tpm}", "${it.rpd}", "${it.vision}") },
        )
        val cases = shared.getJSONArray("ladder")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val spent = c.optJSONObject("spent") ?: JSONObject()
            val got = ModelQuota.ladder(c.getString("provider"), c.getString("kind"), c.getInt("tokens"), c.optBoolean("web"), c.optBoolean("image")) {
                spent.optInt(it, 0)
            }
            val want = c.getJSONArray("want")
            assertEquals(c.getString("name"), (0 until want.length()).map { want.getJSONArray(it).let { w -> ModelQuota.Step(w.getString(0), w.getInt(1)) } }, got)
        }
    }

    @Test fun errorsAndMidnightMatchPc() {
        val chats = shared.getJSONArray("chat")
        for (i in 0 until chats.length()) {
            val c = chats.getJSONObject(i)
            val said = c.getJSONArray("said").toList().map { it.toString() }
            assertEquals(said.lastOrNull()?.take(60), c.getString("want"), ModelQuota.chatKind(said, c.getBoolean("think")))
        }
        val errors = shared.getJSONArray("errors")
        for (i in 0 until errors.length()) {
            val e = errors.getJSONObject(i)
            assertEquals(e.getString("name"), e.getBoolean("daily"), ModelQuota.isDaily(e.getString("body")))
            assertEquals(e.getString("name"), e.getBoolean("search"), ModelQuota.isSearchLimit(e.getString("body")))
            assertEquals(e.getString("name"), if (e.isNull("retry")) null else e.getDouble("retry"), ModelQuota.retrySec(e.getString("body")))
        }
        val nights = shared.getJSONArray("midnight")
        for (i in 0 until nights.length()) {
            val n = nights.getJSONObject(i)
            val at = Instant.parse(n.getString("now")).toEpochMilli()
            val p = n.getString("provider")
            assertEquals(n.getString("day"), ModelQuota.quotaDay(p, at))
            assertEquals(Instant.parse(n.getString("next")).toEpochMilli(), ModelQuota.nextMidnight(p, at))
        }
        val large = shared.getJSONArray("too_large")
        for (i in 0 until large.length()) large.getJSONArray(i).let { assertEquals(it.getBoolean(1), ModelQuota.isTooLarge(it.getString(0))) }
    }

    @Test fun whoRestsAfterA429MatchesPc() {
        val hits = shared.getJSONArray("hits")
        for (i in 0 until hits.length()) {
            val h = hits.getJSONObject(i)
            val q = ModelQuota { Instant.parse(h.getString("now")).toEpochMilli() }
            val key = h.getString("key")
            if (h.optBoolean("search")) q.hitSearch(key, h.getString("model"), h.getString("body"))
            else q.hitLimit(key, h.getString("model"), h.getString("body"))
            val rest = h.getJSONObject("rest")
            rest.keys().forEach { assertEquals(h.getString("name") + " " + it, Math.round(rest.getDouble(it) * 1000), q.blockedFor(key, it)) }
            assertEquals(h.getString("name"), Math.round(h.getDouble("out") * 1000), q.keyOutFor(key))
        }
    }

    @Test fun oneFreeKeyRunsAWholeDayWithoutBeingRefused() {
        val src = one()
        repeat(400) {
            ask(src, json = true, text = "bước $it")
            now += 3_000
        }
        repeat(60) {
            ask(src, kind = ModelQuota.DEEP, text = "câu khó $it")
            now += 3_000
        }
        assertEquals(emptyList<String>(), google.refused)
        assertEquals(460, google.calls.size)
        // 60 câu khó đều được model mạnh trả lời vì các bước của Agent không đụng tới.
        assertEquals(60, google.calls.takeLast(60).count { ModelQuota.tierOf("gemini", it) == "strong" })
    }

    @Test fun refusedModelRestsAndTheKeyKeepsWorking() {
        val src = one()
        // Lượt đã dùng ở nơi khác: máy không biết, chỉ Google biết.
        google.sent["k1|gemini-helium"] = ArrayList(List(20) { now - 3_600_000L })
        google.sent["k1|gemini-4-hydrogen"] = ArrayList(List(5) { now - 30_000L })
        assertEquals("từ gemini-3.8-flash", ask(src, kind = ModelQuota.DEEP).text)
        assertEquals(listOf("gemini-helium", "gemini-4-hydrogen", "gemini-3.8-flash"), google.calls)
        assertEquals("ok", src.health(KeyRef("gemini", "k1").id).status)

        google.calls.clear()
        assertEquals("gemini-3.8-flash", ask(src, kind = ModelQuota.DEEP).model) // không gọi hụt lần nữa
        now += 35_000
        assertEquals("gemini-4-hydrogen", ask(src, kind = ModelQuota.DEEP).model) // hết hạn chờ ngắn thì dùng lại
        assertEquals(listOf("gemini-3.8-flash", "gemini-4-hydrogen"), google.calls)
        now = Instant.parse("2026-12-25T10:00:00Z").toEpochMilli()
        assertEquals("gemini-helium", ask(src, kind = ModelQuota.DEEP).model) // sang ngày mới
    }

    @Test fun keyIsOutOnlyWhenEveryModelIsOutAndComesBackAtMidnight() {
        val src = one()
        GEMINI.forEach { m -> google.sent["k1|${m.id}"] = ArrayList(List(m.rpd) { now - 3_600_000L }) }
        try {
            ask(src)
            fail("phải báo hết lượt")
        } catch (e: AllProvidersFailedException) {
            val p = AiProblem.of(e, now)
            assertEquals(AiProblem.Kind.QUOTA, p.kind)
            assertEquals(Instant.parse("2026-12-25T08:00:00Z").toEpochMilli(), p.retryAt)
        }
        assertEquals(10, google.calls.size)
        val h = src.health(KeyRef("gemini", "k1").id)
        assertEquals("quota", h.status)
        assertEquals(Instant.parse("2026-12-25T08:00:00Z").toEpochMilli(), h.cooldownUntil)
        now = Instant.parse("2026-12-25T10:00:00Z").toEpochMilli()
        assertEquals("gemini-helium", ask(src).model)
    }

    @Test fun pickedModelGoesFirstThenTheLadder() {
        google.sent["k1|gemini-3.6-flash"] = ArrayList(List(20) { now - 3_600_000L })
        assertEquals("gemini-helium", ask(one(), "gemini-3.6-flash").model)
        assertEquals("gemini-3.6-flash", google.calls.first())
    }

    @Test fun agentStepsSaveThePickedStrongModelForHardMoments() {
        val src = one(rotate = false)
        val screen = "Nút Mua ngay ở giữa màn hình. ".repeat(300) // khoảng 3.000 token, như một màn hình thật
        val used = (1..300).map { ask(src, "gemini-helium", kind = ModelQuota.TAP, json = true, text = screen).model.also { now += 3_000L } }
        assertEquals("15 phút, 300 bước, không bị từ chối lượt nào", emptyList<String>(), google.refused)
        assertEquals("dùng cả hai Gemma, dư mới sang Flash-Lite", listOf("gemma-4-31b-it", "gemma-4-26b-a4b-it"), used.distinct().take(2))
        assertTrue(used.distinct().toString(), used.all { ModelQuota.tierOf("gemini", it) != "strong" })
        val lite = used.indexOfFirst { "lite" in it }
        assertTrue("sang phút sau quay lại Gemma", lite > 0 && "gemma-4-31b-it" in used.drop(lite))
        assertEquals("nhìn ảnh thì dùng Flash-Lite", "gemini-3.5-flash-lite", ask(src, "gemini-helium", kind = ModelQuota.STEP).model)
        assertEquals("gemini-helium", ask(src, "gemini-helium", kind = ModelQuota.DEEP).model)
        for (m in GEMINI.filter { it.tier != "strong" }) google.missing.add(m.id)
        assertEquals("hết model nhiều lượt thì theo thứ tự bước khó", "gemini-3-flash-preview", ask(src, "gemini-helium", kind = ModelQuota.STEP).model)
    }

    @Test fun aStuckStepClimbsFromGemmaToFlashLiteToStrong() {
        val src = one()
        val used = LinkedHashSet<String>()
        repeat(7) {
            used.add(LlmGateway.completeBlocking(ModelQuota.GEMINI_AUTO, listOf(ChatTurn("user", "x")), "sys", false, false, src, json = true, kind = ModelQuota.TAP, avoid = ModelQuota.outgrown(used)).model)
        }
        assertEquals(listOf("gemma-4-31b-it", "gemini-3.5-flash-lite") + ModelQuota.HARD_ORDER, used.toList())
    }

    @Test fun changingModelsInsideAKeyDoesNotNeedTheKeySwitch() {
        google.sent["k1|gemini-3.6-flash"] = ArrayList(List(20) { now - 3_600_000L })
        google.sent["k1|gemini-helium"] = ArrayList(List(20) { now - 3_600_000L })
        assertEquals("gemini-4-hydrogen", ask(one(rotate = false), "gemini-3.6-flash").model)
        assertEquals("gemini-3.6-flash", google.calls.first())
        assertEquals("gemini-4-hydrogen", ask(one(rotate = false)).model)
    }

    @Test fun busyOrMissingModelIsSkippedAtOnce() {
        google.busy.add("gemini-helium")
        google.missing.add("gemini-4-hydrogen")
        assertEquals("gemini-3.8-flash", ask(one()).model)
        google.calls.clear()
        now += 31_000
        google.busy.clear()
        assertEquals("gemini-helium", ask(one()).model)
        assertEquals(1, google.calls.size)
    }

    @Test fun badKeyIsTriedOnceAndTheOtherKeyAnswers() {
        google.badKeys.add("k1")
        val src = MemoryKeySource(mapOf("gemini" to listOf("k1", "k2")))
        assertEquals("gemini-helium", ask(src).model)
        assertEquals(2, google.calls.size)
        assertEquals("invalid", src.health(KeyRef("gemini", "k1").id).status)
    }

    @Test fun rejectedRequestIsNotRepeatedOnTheSameKindOfModel() {
        google.rejects = { ModelQuota.tierOf("gemini", it) == "strong" }
        assertEquals("gemini-3.5-flash-lite", ask(one()).model)
        assertEquals(2, google.calls.size)
    }

    @Test fun otherKeysAreTriedBeforeTheWeakestModels() {
        val strongAndLite = GEMINI.filter { it.tier != "small" }
        strongAndLite.forEach { m -> google.sent["k1|${m.id}"] = ArrayList(List(m.rpd) { now - 3_600_000L }) }
        val src = MemoryKeySource(mapOf("gemini" to listOf("k1", "k2")))
        assertEquals("gemini-helium", ask(src).model)
        assertFalse(google.calls.any { it.startsWith("gemma") })
    }

    @Test fun searchOutStillAnswersAndSaysSo() {
        google.searchOut = true
        val r = ask(one(), web = true)
        assertTrue(r.text, r.text.startsWith("từ gemini-helium") && r.text.contains("hết lượt tìm Google"))
        // Lượt tìm tính theo đời model: một lần cho đời 2.5, một lần cho các đời mới.
        assertEquals(listOf("gemini-2.5-flash-lite", "gemini-4-hydrogen"), google.refused)
        google.calls.clear()
        ask(one(), web = true)
        assertEquals(1, google.calls.size) // nhớ là hết lượt tìm, không hỏi lại
        google.searchOut = false
        LlmGateway.quota.clear()
        assertEquals("từ gemini-2.5-flash-lite", ask(one(), web = true).text)
    }

    @Test fun gemmaGetsThePromptInTheFirstMessageWithoutJsonMode() {
        ask(one(), "gemma-4-31b-it", json = true)
        val b = google.bodies.last()
        assertFalse(b.has("systemInstruction") || b.getJSONObject("generationConfig").has("responseMimeType"))
        assertEquals("sys", b.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text"))
    }

    @Test fun countsSurviveRestart() {
        var saved = ""
        LlmGateway.quota.onChange = { saved = it }
        google.sent["k1|gemini-helium"] = ArrayList(List(20) { now - 3_600_000L })
        ask(one())
        val again = ModelQuota { now }
        again.load(saved)
        val id = KeyRef("gemini", "k1").ref
        assertEquals(1, again.spent(id, "gemini-4-hydrogen"))
        assertTrue(again.blockedFor(id, "gemini-helium") > 3_600_000L)
        assertFalse("không lưu key ra tệp", saved.contains("k1"))
        again.load("{hỏng")
        assertEquals(0, again.spent(id, "gemini-4-hydrogen"))
    }

    @Test fun keyTestSparesTheStrongModelsAndSurvivesOneModelBeingOut() {
        google.sent["k1|gemini-3.5-flash-lite"] = ArrayList(List(500) { now - 3_600_000L })
        val r = KeyTester.test("gemini", "k1", ModelQuota.GEMINI_AUTO, listFn = { _, _ -> GEMINI.map { it.id } })
        assertTrue(r.error, r.ok)
        assertEquals("gemini-3.1-flash-lite", r.modelTested)
    }

    /** Groq hoặc OpenRouter giả: [limit] nhận model và số lượt đã trả lời, trả về mã lỗi kèm câu báo lỗi, hoặc null. */
    private fun compat(provider: String, vararg keys: String = arrayOf("x1"), limit: (String, Int) -> Pair<Int, String>? = { _, _ -> null }): MemoryKeySource {
        server.dispatcher = object : Dispatcher() {
            @Synchronized
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = JSONObject(request.body.readUtf8())
                val model = body.getString("model")
                google.bodies.add(body)
                limit(model, google.calls.size)?.let { (code, text) ->
                    google.refused.add(model)
                    return MockResponse().setResponseCode(code).setBody(JSONObject().put("error", JSONObject().put("message", text).put("code", code)).toString())
                }
                google.calls.add(model)
                return MockResponse().setBody("{\"choices\":[{\"message\":{\"content\":\"từ $model\"}}]}")
            }
        }
        val url = server.url("").toString().trimEnd('/')
        if (provider == "groq") Endpoints.groq = url else Endpoints.openrouter = url
        return MemoryKeySource(mapOf(provider to keys.toList()))
    }

    private fun message(hit: String): String {
        val hits = shared.getJSONArray("hits")
        val body = (0 until hits.length()).map { hits.getJSONObject(it) }.first { hit in it.getString("name") }.getString("body")
        return JSONObject(body).getJSONObject("error").getString("message")
    }

    @Test fun groqKeyKeepsWorkingWhenOneModelIsOut() {
        val out = message("Groq hết token trong ngày")
        val src = compat("groq") { m, _ -> if (m == "openai/gpt-oss-120b") 429 to out else null }
        repeat(3) { assertEquals("qwen/qwen3.8-27b", ask(src).model) }
        assertEquals(listOf("openai/gpt-oss-120b"), google.refused)
        assertEquals("ok", src.health(KeyRef("groq", "x1").id).status)
    }

    @Test fun groqSpreadsABusyMinuteAndNeverMakesTheUserWait() {
        val src = compat("groq")
        repeat(18) { ask(src, json = true) }
        assertEquals(3, google.calls.distinct().size)
        assertEquals(start, now)
        repeat(20) { ask(src) } // bảng nói đã đủ, nhưng chỉ Groq mới biết chắc nên vẫn gọi ngay
        assertEquals(start, now)
    }

    @Test fun groqQuestionTooLongIsNotRepeatedOnEveryModel() {
        val src = compat("groq") { _, _ -> 413 to JSONObject(shared.getJSONArray("too_large").getJSONArray(0).getString(0)).getJSONObject("error").getString("message") }
        try {
            ask(src)
            fail("phải báo lỗi")
        } catch (e: AllProvidersFailedException) {
            assertEquals(listOf("openai/gpt-oss-120b"), google.refused)
        }
    }

    @Test fun pictureGoesToAModelThatSees() {
        val turns = listOf(ChatTurn("user", "ảnh gì đây", listOf("QUJD")))
        val groq = compat("groq")
        assertEquals("qwen/qwen3.8-27b", LlmGateway.completeBlocking(ModelQuota.GEMINI_AUTO, turns, null, false, false, groq, vision = true).model)
        val parts = google.bodies.last().getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals("data:image/jpeg;base64,QUJD", parts.getJSONObject(1).getJSONObject("image_url").getString("url"))
        val router = compat("openrouter")
        assertEquals("nvidia/nemotron-3.5-super-vl:free", LlmGateway.completeBlocking(ModelQuota.GEMINI_AUTO, turns, null, false, false, router, vision = true).model)
    }

    @Test fun openRouterChangesAJammedModelAndStopsWhenTheAccountIsOut() {
        val day = message("OpenRouter hết lượt trong ngày")
        val src = compat("openrouter") { m, done ->
            when {
                done >= 3 -> 429 to day
                m == "z-ai/glm-5.3:free" -> 404 to "No endpoints found for z-ai/glm-5.3:free."
                "ultra" in m -> 429 to "Provider returned error: temporarily rate-limited upstream"
                else -> null
            }
        }
        repeat(3) { assertEquals("nvidia/nemotron-3.5-super-vl:free", ask(src).model) }
        assertEquals(2, google.refused.size)
        google.refused.clear()
        try {
            ask(src)
            fail("phải báo hết lượt")
        } catch (e: AllProvidersFailedException) {
            val midnight = Instant.parse("2026-12-25T00:00:00Z").toEpochMilli()
            assertEquals(1, google.refused.size) // hết lượt của cả tài khoản thì không gọi hụt từng model
            assertEquals(midnight, AiProblem.of(e, now).retryAt)
            assertEquals(midnight, src.health(KeyRef("openrouter", "x1").id).cooldownUntil)
        }
    }

    @Test fun openRouterOnlyOffersModelsStillListed() {
        val src = compat("openrouter")
        ModelCatalog.cached = { p -> if (p == "openrouter") listOf("google/gemma-4-31b-it:free") else emptyList() }
        try {
            assertEquals("google/gemma-4-31b-it:free", ask(src).model)
        } finally {
            ModelCatalog.cached = { emptyList() }
        }
    }

    @Test fun modelThatDidNotHelpGoesLast() {
        val src = one()
        fun step(vararg avoid: String) = LlmGateway.completeBlocking(
            ModelQuota.GEMINI_AUTO, listOf(ChatTurn("user", "x")), "sys", false, false, src, json = true, kind = ModelQuota.DEEP, avoid = avoid.toSet(),
        ).model
        assertEquals("gemini-helium", step())
        assertEquals("gemini-3.8-flash", step("gemini-helium", "gemini-4-hydrogen"))
        assertEquals("tránh hết thì vẫn phải trả lời", "gemini-helium", step(*GEMINI.map { it.id }.toTypedArray()))
        // Model người dùng tự chọn cũng nhường khi nó đang làm kẹt.
        assertEquals("gemini-helium", LlmGateway.completeBlocking(
            "gemini-3.6-flash", listOf(ChatTurn("user", "x")), "sys", false, false, src, kind = ModelQuota.DEEP, avoid = setOf("gemini-3.6-flash"),
        ).model)
    }

    @Test fun silentModelIsReplacedButADeadNetworkDoesNotTryTheWholeTable() {
        val src = one()
        google.silent = setOf("gemini-helium")
        Http.hardWaitSec = 1
        try {
            assertEquals("gemini-4-hydrogen", ask(src, kind = ModelQuota.DEEP, json = true).model)
            now += 60_000
            google.calls.clear()
            google.silent = GEMINI.map { it.id }.toSet()
            try {
                ask(src, kind = ModelQuota.DEEP, json = true)
                fail("phải báo mất kết nối")
            } catch (e: AllProvidersFailedException) {
                assertEquals(AiProblem.Kind.NETWORK, AiProblem.of(e, now).kind)
            }
            assertEquals(2, google.calls.size)
        } finally {
            Http.hardWaitSec = 60
        }
    }

    @Test fun reportShowsUsedModelsLimitsAndRests() {
        val src = MemoryKeySource(mapOf("gemini" to listOf("k1", "k2"), "deepseek" to listOf("d1")))
        google.sent["k1|gemini-helium"] = ArrayList(List(20) { now - 3_600_000L })
        google.sent["k2|gemini-helium"] = ArrayList(List(20) { now - 3_600_000L })
        repeat(3) { ask(src, kind = ModelQuota.DEEP) }
        val g = QuotaReport.of(src, LlmGateway.quota, now)
        assertEquals(listOf("gemini", "deepseek"), g.map { it.provider })
        assertEquals(3, g[0].used)
        val helium = g[0].rows.first { it.model == "gemini-helium" }
        assertEquals(listOf(0, 40), listOf(helium.used, helium.limit))
        assertEquals("k2 chưa hỏi Helium lần nào nên chưa báo nghỉ", 0L, helium.restUntil)
        val alone = QuotaReport.of(one(), LlmGateway.quota, now).single()
        assertEquals(alone.resetAt, alone.rows.first { it.model == "gemini-helium" }.restUntil)
        assertEquals(3, g[0].rows.first { it.model == "gemini-4-hydrogen" }.used)
        assertEquals(emptyList<QuotaRow>(), g[1].rows)
        assertEquals(0L, LlmGateway.untilFree(ModelQuota.GEMINI_AUTO, src))
        assertEquals(null, LlmGateway.untilFree(ModelQuota.GEMINI_AUTO, MemoryKeySource(emptyMap())))
    }

    @Test fun reportKeepsOpenRouterAccountAndEachModel() {
        val src = compat("openrouter")
        repeat(2) { ask(src) }
        val g = QuotaReport.of(src, LlmGateway.quota, now).single()
        assertEquals(listOf(2, 50), listOf(g.shared!!.used, g.shared!!.limit))
        assertEquals(listOf("z-ai/glm-5.3:free" to 2), g.rows.filter { it.used > 0 }.map { it.model to it.used })
    }

    @Test fun groqAgentFollowsItsOwnOrder() {
        val src = compat("groq")
        fun next(kind: String, image: Boolean = false) = LlmGateway.completeBlocking(
            "openai/gpt-oss-120b", listOf(ChatTurn("user", "x", if (image) listOf("QUJD") else emptyList())), "sys", false, false, src, vision = image, kind = kind,
        ).model
        assertEquals("openai/gpt-oss-120b", next(ModelQuota.PLAN))
        assertEquals("qwen/qwen3.8-27b", next(ModelQuota.STEP, image = true))
        assertEquals("openai/gpt-oss-20b", next(ModelQuota.TAP))
        LlmGateway.quota.note("groq:" + src.allKeys().single().ref.substringAfter(':'), "openai/gpt-oss-20b", 6500)
        assertEquals("hết token phút này", "openai/gpt-oss-120b", next(ModelQuota.TAP))
        now += 61_000
        assertEquals("openai/gpt-oss-20b", next(ModelQuota.TAP))
        assertEquals("groq", LlmGateway.leads("openai/gpt-oss-120b", src))
    }

    @Test fun openRouterKeyAndModelsAreRecognised() {
        assertEquals("openrouter", KeyHints.guess("sk-or-v1-0123456789abcdef0123456789abcdef"))
        assertEquals("openrouter", ProviderRouter.providerOf("z-ai/glm-5.3:free"))
        assertEquals("openrouter", ProviderRouter.providerOf("ai-do/model-la:free"))
        assertEquals("groq", ProviderRouter.providerOf("openai/gpt-oss-120b"))
        assertEquals("groq-auto", KeyRouter.modelFor("groq", ModelQuota.GEMINI_AUTO, MemoryKeySource(mapOf("groq" to listOf("x1")))))
    }
}
