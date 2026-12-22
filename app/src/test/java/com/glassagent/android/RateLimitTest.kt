package com.glassagent.android

import com.glassagent.android.ai.KeyHealth
import com.glassagent.android.ai.KeyRef
import com.glassagent.android.ai.KeyRouter
import com.glassagent.android.ai.KeySlots
import com.glassagent.android.ai.MemoryKeySource
import com.glassagent.android.ai.RateLimiter
import com.glassagent.android.ai.SubAgentSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RateLimitTest {
    private fun ref(k: String) = KeyRef("groq", k).ref

    private fun source(vararg slots: SubAgentSlot, n: Int = 8) = MemoryKeySource(
        mapOf("groq" to (listOf("c") + (1..n).map { "k$it" })), roleMode = true, coordinatorRef = ref("c"),
        coordinatorRpm = 20, reserveRpm = 3, subAgents = slots.toList(),
    )

    @Test fun fiveSlotsWithOwnKeyModelAndLimit() {
        val src = source(SubAgentSlot(ref("k4"), "openai/gpt-oss-20b", 5), SubAgentSlot(rpm = 7), SubAgentSlot(ref("k1"), rpm = 9))
        val a = KeySlots.assign(src)
        assertEquals(listOf("k4", "k2", "k1", "k3", "k5"), a.filled.map { it.key.key })
        assertEquals(listOf("k6", "k7", "k8"), a.reserves.map { it.key })
        fun rpm(k: String) = KeySlots.rpmFor(src, KeyRef("groq", k))
        assertEquals(listOf(20, 5, 7, 9, 0, 3), listOf("c", "k4", "k2", "k1", "k3", "k6").map { rpm(it) })

        val plan = KeyRouter.plan("openai/gpt-oss-120b", src, 0)
        assertEquals(listOf("c", "k4", "k2", "k1", "k3", "k5", "k6", "k7", "k8"), plan.map { it.key.key })
        assertEquals("openai/gpt-oss-20b", plan[1].model)
        assertEquals("openai/gpt-oss-120b", plan[2].model)
        assertEquals(KeyRouter.ROLE_RESERVE, plan.last().role)
    }

    @Test fun missingDuplicateOrCoordinatorKeyFallsBackToAuto() {
        val src = source(SubAgentSlot(ref("c"), "x"), SubAgentSlot(ref("k2")), SubAgentSlot(ref("k2"), "y"), SubAgentSlot(ref("gone")), n = 5)
        val a = KeySlots.assign(src)
        assertEquals(listOf("k1", "k2", "k3", "k4", "k5"), a.filled.map { it.key.key })
        assertTrue(a.filled.all { it.slot.model.isEmpty() })
    }

    @Test fun fewerKeysThanSlots() {
        assertEquals(listOf(0, 1), KeySlots.assign(source(n = 2)).filled.map { it.index })
    }

    @Test fun slotsSurviveSavingAndBadData() {
        val slots = KeySlots.normalize(listOf(SubAgentSlot("groq:ab", "m", 12), SubAgentSlot(rpm = -3)))
        assertEquals(slots, KeySlots.decode(KeySlots.encode(slots)))
        assertEquals(5, slots.size)
        assertEquals(0, slots[1].rpm)
        assertEquals(5, KeySlots.decode("rác").size)
    }

    @Test fun limitsIgnoredWhenKeyModeOff() {
        val src = MemoryKeySource(mapOf("groq" to listOf("c")), coordinatorRef = ref("c"), coordinatorRpm = 2)
        assertEquals(0, KeySlots.rpmFor(src, KeyRef("groq", "c")))
    }

    @Test fun slidingWindowNeverExceedsLimit() {
        var now = 0L
        val l = RateLimiter { now }
        val sent = ArrayList<Long>()
        while (sent.size < 40) {
            if (l.tryTake("a", 4)) sent.add(now) else now += minOf(l.waitMs("a", 4), 700L)
        }
        assertTrue(sent.all { t -> sent.count { it in t until t + 60_000 } <= 4 })
        assertTrue(l.tryTake("b", 4)) // key khác không bị ảnh hưởng
    }

    @Test fun clockMovedBackDoesNotBlock() {
        var now = 10_000_000L
        val l = RateLimiter { now }
        assertTrue(l.tryTake("a", 1))
        assertFalse(l.tryTake("a", 1))
        now = 1_000L
        assertTrue(l.tryTake("a", 1))
    }

    @Test fun imageKeyFollowsRolesAndSkipsFullOrBrokenKeys() {
        val g = (1..3).map { KeyRef("gemini", "g$it") }
        val src = MemoryKeySource(
            mapOf("gemini" to g.map { it.key }), roleMode = true, coordinatorRef = g[1].ref, coordinatorRpm = 1,
        )
        val l = RateLimiter { 5L }
        assertEquals("g2", KeyRouter.imageKey(src, l, 5L)!!.key)
        l.record(g[1].id)
        assertEquals("g1", KeyRouter.imageKey(src, l, 5L)!!.key)
        src.setHealth(g[0].id, KeyHealth(status = "invalid"))
        assertEquals("g3", KeyRouter.imageKey(src, l, 5L)!!.key)
        assertEquals(null, KeyRouter.imageKey(MemoryKeySource(emptyMap()), l, 5L))
    }
}
