package com.glassagent.android

import com.glassagent.android.agent.RiskTier
import com.glassagent.android.agent.UiNode
import com.glassagent.android.agent.local.LocalActionRouter
import com.glassagent.android.agent.skills.SkillCompiler
import com.glassagent.android.agent.skills.SkillHealer
import com.glassagent.android.agent.skills.SkillPhrase
import com.glassagent.android.data.Skill
import com.glassagent.android.data.SkillRepository
import com.glassagent.android.data.SkillStep
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Kĩ Năng Lumi tự học: câu gọi (đối chiếu với PC), biến chuỗi thao tác thành các bước chạy lại, tìm lại nút. */
class SkillPhraseTest {
    @Before fun setUp() { SkillPhrase.rules = LocalActionRouter(File("../local-actions/rules.json").readText()) }
    @After fun tearDown() { SkillPhrase.rules = null }

    private val data = JSONObject(File("../lumi-doi-chieu/ky-nang.json").readText())
    private fun rows(key: String) = data.getJSONArray(key).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    @Test fun readsLikeThePc() {
        rows("read").forEach { r ->
            val want = r.optJSONObject("values")?.let { o -> o.keys().asSequence().associateWith { o.getString(it) } }
            assertEquals(r.getString("said"), want, SkillPhrase.read(r.getString("phrase"), r.getString("said")))
        }
        rows("plain").forEach { assertEquals(it.getString("out"), SkillPhrase.plain(it.getString("text"))) }
        rows("words").forEach {
            assertEquals(it.getInt("n"), SkillPhrase.fixedWords(it.getString("phrase")))
            assertEquals(it.getString("skeleton"), SkillPhrase.skeleton(it.getString("phrase")))
        }
    }

    private fun node(text: String, id: String = "", y: Int = 100, x: Int = 100, editable: Boolean = false) =
        UiNode(text, "", id, "", x - 50, y - 20, x + 50, y + 20, true, editable, false)

    private fun tap(text: String, id: String = "", y: Int = 100, tier: RiskTier = RiskTier.GREEN) = SkillCompiler.touch("tap", node(text, id, y), 0.0, 0.0, 1000, 2000, tier)
    private fun type(text: String, hint: String = "Tìm kiếm") = SkillCompiler.touch("input", node(hint, "a:id/q", editable = true), 0.0, 0.0, 1000, 2000, RiskTier.GREEN, text)

    private val trace = listOf(SkillStep(0, "open_app", text = "Shopee"), tap("Tìm kiếm"), type("tai nghe"), SkillStep(0, "wait"), tap("tai nghe không dây"))
    private fun build(prompt: String = "Lumi ơi, tìm tai nghe trên Shopee giúp mình", steps: List<SkillStep> = trace, startIn: String = "") = SkillCompiler.build(prompt, steps, startIn, 5000, 1)

    @Test fun buildsWithSlots() {
        val s = build()!!
        assertEquals("tìm {{từ khóa}} trên Shopee", s.phrase)
        assertEquals(listOf("từ khóa" to "tai nghe"), s.params)
        assertEquals("Tìm tai nghe trên Shopee", s.name)
        assertEquals(listOf("open_app", "tap", "input", "tap"), s.steps.map { it.type })
        assertEquals("{{từ khóa}}", s.steps[2].text)
        assertEquals("{{từ khóa}} không dây", s.steps[3].targetText)
        val (_, values) = SkillPhrase.match("tìm loa kéo trên shopee", listOf(s))!!
        val run = SkillPhrase.fill(s, values)
        assertEquals("loa kéo", run.steps[2].text)
        assertEquals("loa kéo không dây", run.steps[3].targetText)
        assertEquals("tai nghe", SkillPhrase.fill(s, emptyMap()).steps[2].text)
        assertNull(SkillPhrase.match("tìm loa kéo trên shopee", listOf(s.copy(enabled = false))))
    }

    @Test fun startsFromTheRightPlace() {
        val steps = listOf(tap("Tìm kiếm"), type("tai nghe"), tap("Xem thêm"))
        assertEquals("home", build(steps = steps)!!.steps[0].type)
        assertEquals("com.shop", build(steps = steps, startIn = "com.shop")!!.steps[0].resourceId)
    }

    @Test fun refusesWhatShouldNotRepeat() {
        assertNull("quá ngắn", build(steps = trace.take(2)))
        assertNull("tiền", build(steps = trace + tap("Thanh toán")))
        assertNull("số thẻ", build(steps = trace + type("4111 1111 1111 1111")))
        assertNull("đã đỏ", build(steps = trace + tap("Tiếp tục", tier = RiskTier.RED)))
        assertNull("chữ AI tự soạn", build(steps = trace + type("a ".repeat(80))))
        assertNull("nhiều dòng", build(prompt = "tìm tai nghe trên Shopee\nrồi gửi cho mẹ"))
        assertNull("quá ít chữ", build(prompt = "Shopee"))
    }

    @Test fun findsOnlyTheSameButton() {
        fun find(step: SkillStep, vararg nodes: UiNode) = SkillCompiler.find(nodes.toList(), step, 1000, 2000)
        val cart = tap("Giỏ hàng, 3", "a:id/cart")
        assertEquals("Giỏ hàng, 5", find(cart, node("Giỏ hàng, 5", "a:id/cart"), node("Khác"))?.title)
        assertNull("mã trùng ở nhiều nút", find(cart, node("Một", "a:id/cart"), node("Hai", "a:id/cart")))
        assertNull("gần giống thì không nhận", find(tap("Tìm kiếm"), node("Tìm kiếm nâng cao")))
        assertEquals("gần chỗ cũ nhất", 900, find(tap("Mua lại", y = 880), node("Mua lại", y = 300), node("Mua lại", y = 900))?.cy)
        assertEquals("ô nhập đổi chữ", "áo", find(type("x"), node("áo", "a:id/q", editable = true))?.title)
        assertNull("chữ trùng nhưng không phải ô nhập", find(type("x"), node("Tìm kiếm")))
    }

    @Test fun healerPicksOnlyWhatAiIsSureOf() {
        val nodes = listOf(node("A"), node("B"))
        assertEquals("B", SkillHealer.read("""Đây: {"found":true,"index":1}""", nodes)?.title)
        assertNull(SkillHealer.read("""{"found":false,"index":1}""", nodes))
        assertNull(SkillHealer.read("""{"found":true,"index":9}""", nodes))
        assertNull(SkillHealer.read("""{"found":true}""", nodes))
        assertNull(SkillHealer.read("không biết", nodes))
    }

    @Test fun editingThePhrase() {
        val s = build()!!
        assertEquals("kiếm {{từ khóa}} ở Shopee", SkillPhrase.checked(s, "  kiếm {{ từ khóa }}  ở Shopee ", listOf(s)))
        fun why(text: String, others: List<Skill> = emptyList()) = try { SkillPhrase.checked(s, text, others); "" } catch (e: IllegalArgumentException) { e.message!! }
        assertTrue(why("tìm {{món}} trên Shopee").startsWith("Chỗ thay đổi phải giữ đúng tên"))
        assertTrue(why("tìm {{từ khóa}}").startsWith("Câu gọi cần ít nhất"))
        assertTrue(why("tìm {{từ khóa}} trên Shopee", listOf(s.copy(id = "khác", name = "Cũ"))).contains("“Cũ”"))
        assertTrue(why("bật đèn pin").startsWith("Câu này Lumi đã làm được"))
    }

    @Test fun savedSkillKeepsEverything() {
        val s = build()!!.copy(saved = 1200, runs = 3)
        val back = SkillRepository.skillFromJson(JSONObject(SkillRepository.skillToJson(s).toString()))
        assertEquals(s.phrase, back.phrase)
        assertEquals(s.params, back.params)
        assertEquals(s.tokens, back.tokens)
        assertEquals(s.steps.map { listOf(it.type, it.text, it.targetText, it.resourceId, it.riskTier) }, back.steps.map { listOf(it.type, it.text, it.targetText, it.resourceId, it.riskTier) })
        assertNotNull(SkillPhrase.read(back.phrase, "tìm loa trên shopee"))
    }
}
