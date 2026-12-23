package com.glassagent.android

import com.glassagent.android.agent.local.LocalActionRegistry
import com.glassagent.android.agent.local.LocalActionRouter
import com.glassagent.android.agent.local.LocalClock
import com.glassagent.android.agent.local.LocalMath
import com.glassagent.android.agent.local.LocalMatch
import com.glassagent.android.agent.local.LocalText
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
        assertEquals("182", router.match("tắt tiếng máy tính")?.id)
        assertNull(router.match("mở chrome trên máy tính"))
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
        assertEquals(router.tiers.keys, LocalActionRegistry.handlers.keys + LocalActionRegistry.plans.keys)
        assertEquals(emptySet<String>(), LocalActionRegistry.handlers.keys intersect LocalActionRegistry.plans.keys)
        assertEquals(router.tiers.filterValues { it == "orange" }.keys, LocalActionRegistry.plans.keys)
        assertEquals(setOf("22", "79", "84", "86", "139", "184"), LocalActionRegistry.plans.keys)
    }

    /** Đủ mã 01 đến 200 trong danh sách, không trùng mã; mã nào không có trên Android thì có ở máy khác. */
    @Test fun actionsAreListedOnce() {
        val a = JSONObject(rules).getJSONArray("actions")
        val ids = (0 until a.length()).map { a.getJSONObject(it).getString("id") }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.containsAll((1..200).map { "%02d".format(it) }))
    }

    @Test fun textToolsMatchThePc() {
        data.getJSONArray("text").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.filter { it.getString("do") != "suggest" }.forEach { c -> // điện thoại gợi ý mà không đọc nội dung
            val t = c.getString("in")
            val out: Any? = when (val op = c.getString("do")) {
                "plain" -> LocalText.plain(t)
                "tidy" -> LocalText.tidy(t)
                "ampersand" -> LocalText.ampersand(t)
                "links" -> LocalText.links(t)
                "clean_links" -> LocalText.cleanLinks(t)
                "count" -> LocalText.count(t).let { listOf(it.words, it.chars, it.solid, it.lines) }
                "sort", "sort_down" -> LocalText.sortLines(t, op == "sort_down")
                "unique" -> LocalText.uniqueLines(t)
                "pretty_json", "small_json" -> LocalText.json(t, op == "pretty_json")
                "small_css" -> LocalText.smallCss(t)
                "to_base64" -> LocalText.toBase64(t)
                "from_base64" -> LocalText.fromBase64(t)
                "to_url" -> LocalText.toUrl(t)
                "from_url" -> LocalText.fromUrl(t)
                "unix" -> LocalText.unixSeconds(t)
                else -> LocalText.recase(t, op)
            }
            val want: Any? = when (val o = c.get("out")) {
                JSONObject.NULL -> null
                is Number -> o.toDouble()
                is JSONArray -> (0 until o.length()).map { o.get(it) }
                else -> o
            }
            assertEquals(c.toString(), want, out)
        }
    }

    @Test fun everyChipRunsWithoutAi() {
        for (hour in 0..23) {
            router.chips(hour, linked = false).also { assertEquals(4, it.size) }.forEach { assertNotNull(it.second, router.match(it.second)) }
        }
        assertEquals("71", router.match(router.chips(9, linked = true).last().second)?.id)
        val copied = listOf("Mở link" to "mở link vừa copy", "Tạo mã QR" to "tạo mã qr")
        assertEquals(copied, router.chips(9, linked = false, copied).also { assertEquals(4, it.size) }.take(2))
    }

    @Test fun userSkillAndPcCommandComeFirst() {
        val mine = Skill(id = "mine", name = "Việc sáng", trigger = "phát nhạc")
        fun quick(s: String, own: List<Skill> = emptyList()) = VoiceRouter.instant(s, own + DailySkills.all, router)
        assertNull(quick("phát nhạc", listOf(mine)))
        assertEquals("61", quick("phát nhạc")?.id)
        assertNull(quick("mở chrome trên máy tính"))
        assertEquals("182", quick("tắt tiếng trên máy tính")?.id)
        // Việc nối hai máy thì điện thoại tự lo, không gửi cả câu sang máy tính.
        assertEquals("72", quick("mở trang này trên máy tính")?.id)
        assertEquals("79", quick("khóa máy tính")?.id)
        assertNull(quick("dừng lại"))
        // Quy trình có sẵn phải nhờ AI, nên việc làm được tại máy đi trước.
        assertEquals("44", quick("Đặt báo thức 6:30 sáng mai.")?.id)
        assertEquals(LocalMatch("171", "Mở ứng dụng", "green", "", mapOf("app" to "Zalo")), quick("Mở Zalo"))
        assertNull(quick("Mở YouTube tìm nhạc Trịnh"))
    }
}
