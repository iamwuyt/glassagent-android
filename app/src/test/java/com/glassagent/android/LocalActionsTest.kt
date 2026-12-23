package com.glassagent.android

import com.glassagent.android.agent.local.LocalActionRegistry
import com.glassagent.android.agent.local.LocalActionRouter
import com.glassagent.android.agent.local.LocalClock
import com.glassagent.android.agent.local.LocalMath
import com.glassagent.android.agent.local.LocalMatch
import com.glassagent.android.assist.VoiceRouter
import com.glassagent.android.data.DailySkills
import com.glassagent.android.data.Skill
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

/** Tác vụ chạy tại máy, không tốn token AI. Câu mẫu dùng chung với PC và iPhone (lumi-doi-chieu/local_phrases.json). */
class LocalActionsTest {
    private val rules = File("../local-actions/rules.json").readText()
    private val router = LocalActionRouter(rules)
    private val data = JSONObject(File("../lumi-doi-chieu/local_phrases.json").readText())

    private fun rows(key: String) = data.getJSONArray(key).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun strings(a: JSONArray) = (0 until a.length()).map { a.getString(it) }
    private fun map(o: JSONObject?) = o?.keys()?.asSequence()?.associateWith { o.getString(it) } ?: emptyMap()

    @Test fun understandsNaturalSentences() {
        val mine = rows("say").filter { !it.has("on") || "android" in strings(it.getJSONArray("on")) }
        assertTrue("chỉ có ${mine.size} câu", mine.size >= 40)
        mine.forEach { c ->
            val m = router.match(c.getString("say"))
            assertNotNull(c.getString("say"), m)
            assertEquals(c.getString("say"), listOf(c.getString("id"), c.optString("op"), map(c.optJSONObject("args"))), listOf(m!!.id, m.op, m.args))
        }
    }

    @Test fun leavesTheRestToAi() {
        val texts = strings(data.getJSONArray("ai"))
        assertTrue(texts.size >= 15)
        texts.forEach { assertNull(it, router.match(it)) }
        assertNull(router.match("tắt tiếng\nrồi gửi mail"))
        assertNull(router.match("tắt tiếng máy tính"))
        assertNull(router.match("mở zalo " + "a".repeat(200)))
    }

    @Test fun neverHangs() {
        listOf("nhắc tôi " + "a ".repeat(55), "1+".repeat(59), "không một ".repeat(12), "cho tôi ".repeat(15), "cứ mỗi một hai ba ".repeat(6)).forEach {
            val t = System.nanoTime()
            router.match(it)
            assertTrue(it, System.nanoTime() - t < 1_500_000_000L)
        }
    }

    @Test fun mathAndClockMatchThePc() {
        data.getJSONArray("math").let { a -> (0 until a.length()).map { a.getJSONArray(it) } }
            .forEach { assertEquals(it.getString(0), it.opt(1).takeIf { v -> v != JSONObject.NULL }, LocalMath.calculate(it.getString(0))) }
        val now = LocalDateTime.parse(data.getString("now"))
        rows("clock").forEach { assertEquals(it.toString(), LocalDateTime.parse(it.getString("at")), LocalClock.at(map(it.getJSONObject("args")), now, it.optBoolean("guess"))) }
        assertEquals("1 giờ 30 phút", LocalClock.spokenLength(5400))
        assertEquals("06:30 ngày mai", LocalClock.spokenTime(LocalDateTime.parse("2026-12-24T06:30"), now))
    }

    /** Mỗi mã có trong luật phải có đúng một hàm làm việc, và 30 tác vụ cốt lõi đều có mặt. */
    @Test fun registryIsComplete() {
        assertEquals(router.tiers.keys, LocalActionRegistry.handlers.keys)
        val core = ((1..10) + (41..50) + (81..90)).map { "%02d".format(it) }
        assertTrue(router.tiers.keys.containsAll(core))
        assertEquals(setOf("84", "86"), router.tiers.filterValues { it == "orange" }.keys)
    }

    @Test fun everyChipRunsWithoutAi() {
        for (hour in 0..23) {
            router.chips(hour, linked = false).also { assertEquals(4, it.size) }.forEach { assertNotNull(it.second, router.match(it.second)) }
        }
        assertEquals("tắt tiếng", router.chips(9, linked = true).last().second)
    }

    @Test fun userSkillAndPcCommandComeFirst() {
        val mine = Skill(id = "mine", name = "Việc sáng", trigger = "phát nhạc")
        fun quick(s: String, own: List<Skill> = emptyList()) = VoiceRouter.instant(s, own + DailySkills.all, router)
        assertNull(quick("phát nhạc", listOf(mine)))
        assertEquals("61", quick("phát nhạc")?.id)
        assertNull(quick("tắt tiếng trên máy tính"))
        assertNull(quick("dừng lại"))
        // Quy trình có sẵn phải nhờ AI, nên việc làm được tại máy đi trước.
        assertEquals("44", quick("Đặt báo thức 6:30 sáng mai.")?.id)
        assertEquals(LocalMatch("171", "Mở ứng dụng", "green", "", mapOf("app" to "Zalo")), quick("Mở Zalo"))
        assertNull(quick("Mở YouTube tìm nhạc Trịnh"))
    }
}
