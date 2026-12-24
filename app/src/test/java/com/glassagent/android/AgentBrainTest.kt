package com.glassagent.android

import com.glassagent.android.agent.AgentBrain
import com.glassagent.android.ai.AiProblem
import com.glassagent.android.ai.AllProvidersFailedException
import com.glassagent.android.ai.ApiException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Việc của Agent không dừng giữa chừng khi AI trục trặc tạm thời, và đổi model khi đang kẹt. */
class AgentBrainTest {
    private val slept = ArrayList<Long>()
    private val told = ArrayList<AiProblem.Kind?>()
    private var free: Long? = 0L
    private var inTime = true
    private val brain = AgentBrain({ free }, { inTime }, { p, _ -> told.add(p?.kind) }, { slept.add(it) })

    private fun down(e: Exception) = AllProvidersFailedException("lỗi", listOf("gemini" to e))
    private val offline = down(java.net.UnknownHostException("x"))
    private val empty = down(ApiException(429, "quota", 90.0))

    private fun ask(vararg errors: Exception): String {
        val left = ArrayDeque(errors.toList())
        return runBlocking { brain.patient { left.removeFirstOrNull()?.let { throw it } ?: "xong" } }
    }

    private fun gaveUp(vararg errors: Exception) = try {
        ask(*errors)
        fail("phải dừng")
    } catch (_: AllProvidersFailedException) {
    }

    @Test fun lostNetworkWaitsLongerEachTimeThenGoesOn() {
        assertEquals("xong", ask(offline, offline, offline))
        assertEquals(listOf(5_000L, 15_000L, 30_000L), slept)
        assertEquals(listOf(AiProblem.Kind.NETWORK, null), told.take(2))
        gaveUp(offline, offline, offline, offline)
    }

    @Test fun shortQuotaIsWaitedLongQuotaIsReported() {
        free = 90_000L
        assertEquals("xong", ask(empty))
        assertEquals(listOf(90_000L), slept)
        free = 3 * 3_600_000L
        gaveUp(empty)
        free = null
        gaveUp(empty)
        assertEquals(1, slept.size)
    }

    @Test fun badKeyOrNoTimeLeftStopsAtOnce() {
        gaveUp(down(ApiException(401, "sai key")))
        inTime = false
        gaveUp(offline)
        assertEquals(emptyList<Long>(), slept)
    }

    @Test fun sameScreenThreeTimesAsksAnotherModel() {
        brain.see(1)
        brain.answeredBy("a")
        brain.did("chạm Mua")
        assertFalse(brain.see(1))
        assertFalse(brain.struggling)
        brain.answeredBy("a")
        brain.did("vuốt")
        assertFalse(brain.see(1))
        assertTrue(brain.struggling && brain.avoid == setOf("a"))
        assertTrue("2 bước" in brain.hint())
        brain.answeredBy("b")
        brain.did("chạm Giỏ")
        brain.see(2) // đã sang màn hình khác
        assertFalse(brain.struggling)
        assertEquals(emptySet<String>(), brain.avoid)
        assertEquals("", brain.hint())
    }

    @Test fun goingRoundInCirclesAlsoAsksAnotherModel() {
        for ((i, act) in listOf("chạm Mua", "quay lại", "chạm Mua", "quay lại").withIndex()) {
            brain.see(i % 2)
            assertFalse(brain.struggling)
            brain.answeredBy("a")
            brain.did(act)
        }
        brain.see(0)
        assertTrue(brain.struggling)
        assertEquals(setOf("a"), brain.avoid)
    }

    @Test fun scrollingALongListIsNotBeingStuck() {
        for (i in 0 until 8) {
            brain.see(i)
            assertFalse(brain.struggling)
            brain.answeredBy("a")
            brain.did("swipe")
        }
    }

    @Test fun stopsWhenOtherModelsDoNotHelpEither() {
        repeat(AgentBrain.MAX_SAME - 1) { assertFalse(brain.see(1)) }
        assertTrue(brain.see(1))
    }
}
