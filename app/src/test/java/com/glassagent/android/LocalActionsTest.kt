package com.glassagent.android

import com.glassagent.android.agent.local.LocalActionRegistry
import com.glassagent.android.agent.local.LocalActionRouter
import com.glassagent.android.agent.local.LocalClock
import com.glassagent.android.agent.local.LocalMath
import com.glassagent.android.agent.local.LocalGuess
import com.glassagent.android.agent.local.LocalGuesser
import com.glassagent.android.agent.local.LocalMatch
import com.glassagent.android.agent.local.LocalSums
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
    private val MODES = listOf(LocalGuess.AUTO, LocalGuess.ALWAYS, LocalGuess.OFF)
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

    /** Cùng bảng điểm với PC và iPhone: một câu nói thì ba app hỏi lại giống nhau. */
    @Test fun guessesLikeThePc() {
        val now = LocalDateTime.parse(data.getString("now"))
        rows("guess").forEach { c ->
            val g = router.guess(c.getString("say"), now)
            val got = g?.let { listOf(it.confidence.toString(), if (it.exact) "1" else "0") + (listOf(it.best) + it.others).map { m -> LocalGuesser.label(m, now) } }
            assertEquals(c.getString("say"), c.optJSONArray("android")?.let { a -> (0 until a.length()).map { a.get(it).toString() } }, got)
        }
        rows("say").filter { !it.has("on") || "android" in strings(it.getJSONArray("on")) }.forEach { c ->
            val g = router.guess(c.getString("say"), now)!!
            assertTrue(c.getString("say"), g.exact && g.best.id == c.getString("id") && "{" !in LocalGuesser.question(g.best, now))
        }
        strings(data.getJSONArray("ai")).forEach { assertNull(it, router.guess(it, now)) }
    }

    @Test fun understandsSpokenAnswers() {
        val a = data.getJSONArray("answers")
        (0 until a.length()).map { a.getJSONArray(it) }.forEach { assertEquals(it.getString(0), it.getString(1), router.answer(it.getString(0))) }
    }

    @Test fun threeModes() {
        fun asks(s: String, mode: String, orange: Boolean = true) = router.guess(s)!!.mustAsk(mode, orange)
        assertEquals(listOf(false, true, false), MODES.map { asks("tăng âm lượng lên 80%", it) })
        assertEquals(listOf(true, true, false), MODES.map { asks("tang am luong len 80%", it) })
        assertEquals(listOf(true, true, false), MODES.map { asks("tắt wifi", it) })
        assertEquals(listOf(true, true, false), MODES.map { asks("đặt báo thức 6 giờ", it) })
        assertEquals(listOf(true, true, true), MODES.map { asks("hẹn giờ", it) }) // lệnh chỉ đoán thì không bao giờ tự chạy
        // Tầng Cam đã có thẻ duyệt riêng, không hỏi hai lần khi câu rõ ràng.
        val orange = rows("say").first { c -> router.match(c.getString("say"))?.tier == "orange" }.getString("say")
        assertEquals(listOf(false, false, false), MODES.map { asks(orange, it) })
        assertTrue(asks(orange, LocalGuess.AUTO, orange = false))
    }

    @Test fun halfSaidCommandsYieldToSkillsAndPc() {
        fun quick(s: String, near: Boolean = true, own: List<Skill> = emptyList()) = VoiceRouter.instant(s, own, near, router)
        assertEquals(false, quick("hẹn giờ")?.exact)
        assertNull(quick("hẹn giờ", near = false))
        assertNull(quick("hẹn giờ", own = listOf(Skill(id = "mine", name = "Hẹn giờ", trigger = "hẹn giờ"))))
        assertNull(quick("hẹn giờ trên máy tính"))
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

    /** Mỗi luật phải trỏ tới đúng một hàm làm việc, và việc Tầng Cam luôn đi qua bước xin phép. */
    @Test fun registryIsComplete() {
        val (asked, plain) = router.acts.partition { it.second == "orange" }
        assertEquals(asked.map { it.first }.toSet(), LocalActionRegistry.plans.keys)
        assertEquals(plain.map { it.first }.toSet(), LocalActionRegistry.handlers.keys)
        assertEquals(emptySet<String>(), LocalActionRegistry.handlers.keys intersect LocalActionRegistry.plans.keys)
        assertEquals(router.tiers.filterValues { it == "orange" }.keys, LocalActionRegistry.plans.keys)
        assertEquals(setOf("22", "79", "84", "86", "139", "184", "234", "416", "420", "465", "471", "500"), LocalActionRegistry.plans.keys)
    }

    /** Đủ mã 01 đến 500 trong danh sách, không trùng mã; mã nào không có trên Android thì có ở máy khác. */
    @Test fun actionsAreListedOnce() {
        val a = JSONObject(rules).getJSONArray("actions")
        val ids = (0 until a.length()).map { a.getJSONObject(it).getString("id") }
        assertEquals((1..500).map { "%02d".format(it) }, ids.sortedBy { it.toInt() })
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val name = o.getString("name")
            assertTrue(name, name.length in 3..80 && name == name.trim() && name[0].isUpperCase() && name.none { it in "&<>{}\u2014" })
            assertTrue(name, o.getString("tier") in setOf("green", "orange") && o.getInt("group") in 1..50)
        }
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
                "emails" -> LocalText.emails(t)
                "phones" -> LocalText.phones(t)
                "all_links" -> LocalText.allLinks(t)
                "no_tone" -> LocalText.noTone(t)
                "slug" -> LocalText.slug(t)
                "one_line" -> LocalText.oneLine(t)
                "number_lines" -> LocalText.numberLines(t)
                "no_html" -> LocalText.noHtml(t) { it.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&") }
                "numbers" -> LocalText.numbers(t).map { it.toString() }
                else -> LocalText.recase(t, op)
            }
            val want: Any? = when (val o = c.get("out")) {
                JSONObject.NULL -> null
                is Number -> o.toDouble()
                is JSONArray -> (0 until o.length()).map { if (c.getString("do") == "numbers") o.getDouble(it).toString() else o.get(it) }
                else -> o
            }
            assertEquals(c.toString(), want, out)
        }
    }

    private fun plain(v: Any?): Any? = when (v) {
        JSONObject.NULL -> null
        is JSONArray -> (0 until v.length()).map { plain(v.get(it)) }
        else -> v
    }

    /** Các phép tính phải ra đúng từng chữ như trên PC. */
    @Test fun sumsMatchThePc() {
        val cases = rows("sums")
        assertTrue(cases.size >= 80)
        for (c in cases) {
            val a = plain(c.getJSONArray("in")) as List<*>
            fun n(i: Int) = (a[i] as Number).toDouble()
            fun long(i: Int) = (a[i] as Number).toLong()
            fun int(i: Int) = (a[i] as Number).toInt()
            fun s(i: Int) = a[i] as String
            @Suppress("UNCHECKED_CAST") fun ints(i: Int) = a[i] as List<Int>
            val out: Any? = when (val what = c.getString("do")) {
                "margin" -> LocalSums.margin(long(0), long(1))
                "price" -> LocalSums.price(long(0), n(1))
                "saving" -> LocalSums.saving(long(0), n(1), n(2))
                "loan" -> LocalSums.loan(long(0), n(1), n(2))
                "per_unit" -> LocalSums.perUnit(long(0), n(1), s(2), long(3), n(4), s(5))
                "frame" -> LocalSums.frame(int(0), int(1))
                "side" -> LocalSums.side(int(0), int(1), int(2), s(3))
                "color" -> LocalSums.color(a.map { (it as Number).toInt() })
                "read_color" -> LocalSums.readColor(s(0))
                "column" -> LocalSums.column((a[0] as List<*>).map { (it as Number).toDouble() })
                "travel" -> LocalSums.travel(n(0), n(1)).toInt()
                "bmi" -> LocalSums.bmi(n(0), n(1))
                "water_need" -> LocalSums.waterNeed(n(0))
                "cycles" -> LocalSums.cycles(int(0), a[1] as Boolean)
                "streak" -> LocalSums.streak((a[0] as List<*>).map { it as String }, s(1))
                "contrast" -> LocalSums.contrast(ints(0), ints(1))
                "gpa" -> LocalSums.gpa(s(0))
                "money_words" -> LocalText.moneyWords(long(0))
                "around_lines" -> LocalText.aroundLines(s(0), s(1), a[2] as Boolean)
                "group_of" -> LocalSums.groupOf(s(0), router.spend)
                else -> error("thiếu $what")
            }
            assertEquals(c.toString(), plain(c.get("out")), out)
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
        fun quick(s: String, own: List<Skill> = emptyList()) = VoiceRouter.instant(s, own + DailySkills.all, near = true, router = router)?.best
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
        assertEquals(LocalMatch("171", "Mở ứng dụng", "green", "", mapOf("app" to "Zalo"), eg = "mở Zalo"), quick("Mở Zalo"))
        assertNull(quick("Mở YouTube tìm nhạc Trịnh"))
    }
}
