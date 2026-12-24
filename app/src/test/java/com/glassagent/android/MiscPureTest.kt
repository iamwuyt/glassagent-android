package com.glassagent.android

import com.glassagent.android.agent.VisionFallbackEngine
import com.glassagent.android.ai.ProviderRouter
import com.glassagent.android.data.Greetings
import com.glassagent.android.data.ScheduleRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class MiscPureTest {
    @Test fun thirtyGreetings() = assertEquals(30, Greetings.total())

    @Test fun greetingSlots() {
        assertEquals("morning", Greetings.slotOf(7))
        assertEquals("afternoon", Greetings.slotOf(14))
        assertEquals("evening", Greetings.slotOf(19))
        assertEquals("night", Greetings.slotOf(2))
    }

    @Test fun greetingsFitOneLine() {
        for (g in Greetings.morning + Greetings.afternoon + Greetings.evening + Greetings.night) {
            assertTrue(g, "{name}" in g && g.replace("{name}", "Quýt").length <= 30)
        }
    }

    @Test fun greetingUsesName() {
        val g = Greetings.pick("Quýt", "morning", 0)
        assertFalse(g.contains("{name}"))
    }

    @Test fun routerFallsBackToProviderWithKey() {
        val r = ProviderRouter.resolveChat("gemini-2.5-flash") { p -> if (p == "groq") "k" else null }
        assertNotNull(r)
        assertEquals("groq", r!!.provider)
    }

    @Test fun routerNullWithoutKeys() = assertNull(ProviderRouter.resolveChat("gemini-2.5-flash") { null })

    @Test fun imageChainSkipsGeminiWithoutKey() {
        val c = ProviderRouter.imageChain("gemini-2.5-flash-image", false)
        assertEquals(listOf("pollinations-flux", "ai-horde-sdxl"), c)
    }

    @Test fun imageChainEndsWithGeminiWhenKeyed() {
        val c = ProviderRouter.imageChain("pollinations-flux", true)
        assertEquals("gemini-3.1-flash-image", c.last())
    }

    @Test fun weekdaysSkipWeekend() {
        val c = Calendar.getInstance()
        c.clear()
        c.set(2026, Calendar.DECEMBER, 19, 10, 0, 0) // Thứ 7
        val t = ScheduleRepository.nextTrigger(9, 0, "weekdays", c.timeInMillis)
        val r = Calendar.getInstance()
        r.timeInMillis = t
        assertEquals(Calendar.MONDAY, r.get(Calendar.DAY_OF_WEEK))
        assertEquals(9, r.get(Calendar.HOUR_OF_DAY))
    }

    @Test fun dailyGoesToNextDayWhenPassed() {
        val c = Calendar.getInstance()
        c.clear()
        c.set(2026, Calendar.DECEMBER, 18, 10, 0, 0)
        val t = ScheduleRepository.nextTrigger(9, 0, "daily", c.timeInMillis)
        assertTrue(t > c.timeInMillis)
        val r = Calendar.getInstance()
        r.timeInMillis = t
        assertEquals(19, r.get(Calendar.DAY_OF_MONTH))
    }

    @Test fun parseXyInRange() {
        val p = VisionFallbackEngine.parseXY("Kết quả: {\"x\":0.4,\"y\":0.7}")
        assertNotNull(p)
        assertEquals(0.4f, p!!.first, 0.001f)
    }

    @Test fun parseXyRejectsNotFound() = assertNull(VisionFallbackEngine.parseXY("{\"x\":-1,\"y\":-1}"))
}
