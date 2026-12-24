package com.glassagent.android

import com.glassagent.android.ai.ApiException
import com.glassagent.android.ai.Http
import com.glassagent.android.ai.KeyHealth
import com.glassagent.android.ai.KeyHealthPolicy
import com.glassagent.android.ai.KeyRef
import com.glassagent.android.ai.KeyRouter
import com.glassagent.android.ai.KeyTester
import com.glassagent.android.ai.MemoryKeySource
import com.glassagent.android.ai.Reply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyRoutingTest {
    private val now = 1_000_000L

    @Test fun defaultModePrefersChosenProviderThenOthers() {
        val src = MemoryKeySource(mapOf("groq" to listOf("g1", "g2"), "gemini" to listOf("a1")))
        val plan = KeyRouter.plan("openai/gpt-oss-120b", src, now)
        assertEquals(listOf("g1", "g2", "a1"), plan.map { it.key.key })
        assertEquals(KeyRouter.ROLE_KEY, plan[0].role)
        // Hãng khác dùng model mặc định của chính hãng đó.
        assertEquals("gemini", plan[2].provider)
        assertTrue(plan[2].model.startsWith("gemini"))
    }

    @Test fun autoRotateOffUsesOnlyOneKey() {
        val src = MemoryKeySource(mapOf("groq" to listOf("g1", "g2")), autoRotate = false)
        assertEquals(1, KeyRouter.plan("openai/gpt-oss-20b", src, now).size)
    }

    @Test fun roleModeCoordinatorDoesEverythingSubAgentsOnlyAsBackup() {
        val coord = KeyRef("deepseek", "d1")
        val src = MemoryKeySource(
            mapOf("groq" to listOf("g1"), "deepseek" to listOf("d1")),
            roleMode = true, coordinatorRef = coord.ref,
        )
        val plan = KeyRouter.plan("openai/gpt-oss-120b", src, now)
        assertEquals("d1", plan[0].key.key)
        assertEquals(KeyRouter.ROLE_COORDINATOR, plan[0].role)
        assertEquals("deepseek", plan[0].provider)
        assertEquals(KeyRouter.ROLE_SUBAGENT, plan[1].role)
        // Sub-Agent dùng model đã chọn khi cùng hãng.
        assertEquals("openai/gpt-oss-120b", plan[1].model)

        val noRotate = MemoryKeySource(src.let { mapOf("groq" to listOf("g1"), "deepseek" to listOf("d1")) }, true, coord.ref, false)
        assertEquals(listOf("d1"), KeyRouter.plan("x", noRotate, now).map { it.key.key })
    }

    @Test fun unhealthyKeysMoveToTheEnd() {
        val src = MemoryKeySource(mapOf("groq" to listOf("bad", "cool", "fine")))
        src.setHealth(KeyRef("groq", "bad").id, KeyHealth(status = "invalid"))
        src.setHealth(KeyRef("groq", "cool").id, KeyHealth(status = "quota", cooldownUntil = now + 30_000))
        assertEquals(listOf("fine", "cool", "bad"), KeyRouter.plan("openai/gpt-oss-120b", src, now).map { it.key.key })
        // Hết thời gian chờ thì key trở lại hàng đầu theo thứ tự gốc.
        assertEquals(listOf("cool", "fine", "bad"), KeyRouter.plan("openai/gpt-oss-120b", src, now + 31_000).map { it.key.key })
    }

    @Test fun testedModelUsedForOtherProviders() {
        val src = MemoryKeySource(mapOf("deepseek" to listOf("d1")), tested = mapOf("deepseek" to "deepseek-v4-pro"))
        assertEquals("deepseek-v4-pro", KeyRouter.plan("claude-sonnet-5-6", src, now)[0].model)
        // Gemini, Groq, OpenRouter không bám vào model vừa kiểm tra mà tự xoay.
        val gem = MemoryKeySource(mapOf("gemini" to listOf("a1")), tested = mapOf("gemini" to "gemini-3.8-flash"))
        assertEquals("gemini-auto", KeyRouter.plan("claude-sonnet-5-6", gem, now)[0].model)
    }

    @Test fun healthPolicyRecordsQuotaRecoveryTime() {
        val q = KeyHealthPolicy.onFailure(KeyHealth(), ApiException(429, "rate limit", 7.0), now)
        assertEquals("quota", q.status)
        assertEquals(now + 7_000, q.cooldownUntil)
        val q2 = KeyHealthPolicy.onFailure(KeyHealth(), ApiException(429, "rate limit"), now)
        assertEquals(now + KeyHealthPolicy.DEFAULT_QUOTA_COOLDOWN_MS, q2.cooldownUntil)
        assertEquals("invalid", KeyHealthPolicy.onFailure(KeyHealth(), ApiException(401, "bad key"), now).status)
        assertEquals("no_credit", KeyHealthPolicy.onFailure(KeyHealth(), ApiException(402, "pay"), now).status)
        assertEquals("busy", KeyHealthPolicy.onFailure(KeyHealth(), ApiException(503, "overloaded"), now).status)
        val ok = KeyHealthPolicy.onSuccess(q, "m", 120, now)
        assertEquals("ok", ok.status)
        assertEquals(0L, ok.cooldownUntil)
        assertTrue(KeyHealthPolicy.label(q, now).startsWith("Chờ hạn mức 7"))
    }

    @Test fun retryAfterParsing() {
        assertEquals(12.0, Http.parseRetryAfter("12", "")!!, 0.001)
        assertEquals(1.5, Http.parseRetryAfter(null, "Please try again in 1.5s.")!!, 0.001)
        assertEquals(0.25, Http.parseRetryAfter(null, "try again in 250ms")!!, 0.001)
        assertEquals(31.0, Http.parseRetryAfter(null, "{\"retryDelay\": \"31s\"}")!!, 0.001)
        assertEquals(null, Http.parseRetryAfter(null, "no hint"))
    }

    @Test fun keyIdsAreStableAndHideKey() {
        val r = KeyRef("groq", "gsk_abcdefghijklmnop")
        assertEquals(r.id, KeyRef("groq", "gsk_abcdefghijklmnop").id)
        assertNotEquals(r.id, KeyRef("groq", "gsk_other").id)
        assertFalse(r.id.contains("abcdef"))
        assertEquals("gsk_••••mnop", r.masked)
    }

    @Test fun keyTesterFallsBackToAnotherChatModelWithWarning() {
        var t = 0L
        val res = KeyTester.test(
            "gemini", "k", "gemini-3.1-flash-image",
            clock = { t += 50; t },
            listFn = { _, _ -> listOf("gemini-3.1-flash-image", "gemini-4-hydrogen", "text-embedding-005") },
            chatFn = { r ->
                if (r.model.contains("image")) throw ApiException(400, "model does not support chat")
                Reply("OK", model = r.model)
            },
        )
        assertTrue(res.ok)
        assertEquals("gemini-4-hydrogen", res.modelTested)
        assertTrue(res.warning.isNotBlank())
        assertEquals(3, res.modelsCount)
    }

    @Test fun keyTesterReportsInvalidKey() {
        val res = KeyTester.test("groq", "bad", null, listFn = { _, _ -> throw ApiException(401, "Invalid API Key") })
        assertFalse(res.ok)
        assertEquals("invalid", res.status)
        assertTrue(res.summary().startsWith("Không kết nối được"))
    }
}
