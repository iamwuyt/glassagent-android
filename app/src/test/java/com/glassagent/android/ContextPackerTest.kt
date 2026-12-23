package com.glassagent.android

import com.glassagent.android.agent.AgentPrompt
import com.glassagent.android.agent.UiNode
import com.glassagent.android.agent.UiTree
import com.glassagent.android.agent.UiTreeParser
import com.glassagent.android.ai.ChatTurn
import com.glassagent.android.ai.ContextPacker
import com.glassagent.android.ai.TokenBudget
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ContextPackerTest {
    private val long = "Hôm nay mình muốn kể lại chuyến đi Đà Lạt cùng cả nhà, có nhiều chỗ đẹp và món ngon. "

    // ---------------- Bộ ước lượng token ----------------

    @Test fun estimateMatchesPcAndIphone() {
        val rows = JSONArray(File("../lumi-doi-chieu/tokens.json").readText())
        assertTrue(rows.length() >= 5)
        for (i in 0 until rows.length()) {
            val o = rows.getJSONObject(i)
            assertEquals(o.getString("text").take(60), o.getInt("estimate"), TokenBudget.estimate(o.getString("text")))
            assertTrue(o.getInt("estimate") >= o.getInt("o200k"))
        }
        assertEquals(0, TokenBudget.estimate(""))
    }

    @Test fun cutFitsAndNeverSplitsEmoji() {
        val text = "😀".repeat(500)
        for (limit in listOf(1, 20, 21, 50, 333)) {
            for (ends in listOf(false, true)) {
                val s = TokenBudget.cut(text, limit, ends)
                assertTrue(TokenBudget.estimate(s) <= limit)
                assertEquals(s, String(s.toByteArray(), Charsets.UTF_8))
            }
        }
        val both = TokenBudget.cut("ĐẦU " + long.repeat(50) + " CUỐI", 200, ends = true)
        assertTrue(both.startsWith("ĐẦU") && both.endsWith("CUỐI"))
    }

    // ---------------- Hội thoại ----------------

    private fun talk(n: Int, size: Int) = (1..n).flatMap {
        listOf(ChatTurn("user", "Câu hỏi số $it. "), ChatTurn("assistant", "Trả lời số $it. " + long.repeat(size)))
    }

    private fun total(system: String, sent: List<ChatTurn>) = ContextPacker.size(system, sent) + ContextPacker.CHAT_OUTPUT

    @Test fun twentyLongTurnsStayUnderBudgetForEveryProvider() {
        val system = ContextPacker.chatSystem("Quýt")
        for (provider in listOf("groq", "gemini", "anthropic", "deepseek")) {
            for (size in listOf(1, 10, 80)) {
                val sent = ContextPacker.fit(system, talk(20, size) + ChatTurn("user", "Câu mới nhất"), provider)
                assertTrue("$provider $size: ${total(system, sent)}", total(system, sent) <= ContextPacker.TOTAL)
                assertEquals("Câu mới nhất", sent.last().text)
                assertEquals("user", sent.first().role)
            }
        }
    }

    @Test fun threeLatestTurnsAreVerbatimAndOlderOnesAreSummarized() {
        val turns = talk(6, 2)
        val sent = ContextPacker.fit("S", turns + ChatTurn("user", "Tiếp đi"), "groq")
        assertEquals(7, sent.size)
        assertEquals(turns.takeLast(5).map { it.text.trim() }, sent.subList(1, 6).map { it.text })
        assertTrue(sent[0].text.startsWith("(Tóm tắt phần trò chuyện trước"))
        assertTrue(sent[0].text.contains("Câu hỏi số 3.") && sent[0].text.endsWith("Câu hỏi số 4."))
        // Ngắn thì không thêm bớt gì.
        val short = listOf(ChatTurn("user", "a"), ChatTurn("assistant", "b"), ChatTurn("user", "c"))
        assertEquals(short, ContextPacker.fit("S", short, "groq"))
    }

    @Test fun longPasteIsCutOnlyForSmallWindow() {
        val paste = "ĐẦU " + long.repeat(500) + "CUỐI"
        val groq = ContextPacker.fit("S", talk(2, 1) + ChatTurn("user", paste), "groq")
        assertTrue(total("S", groq) <= ContextPacker.TOTAL)
        assertTrue(groq.last().text.startsWith("ĐẦU") && groq.last().text.endsWith("CUỐI"))
        val gemini = ContextPacker.fit("S", talk(2, 1) + ChatTurn("user", paste), "gemini")
        assertEquals(paste, gemini.last().text)
        assertTrue(total("S", ContextPacker.fit("S", listOf(ChatTurn("user", paste.repeat(9))), "gemini")) <= ContextPacker.WIDE)
    }

    @Test fun imagesCountTowardTheBudget() {
        val sent = ContextPacker.fit("S", talk(6, 40) + ChatTurn("user", "Ảnh gì đây", listOf("QUJD", "QUJD")), "gemini")
        assertEquals(2, sent.last().images.size)
        assertTrue(total("S", sent) <= ContextPacker.TOTAL)
    }

    // ---------------- Cây giao diện ----------------

    private class Fake(
        val text: String = "", val click: Boolean = false, val edit: Boolean = false, val scroll: Boolean = false, val check: Boolean = false,
        val on: Boolean = false, val id: String = "", val box: List<Int> = listOf(0, 0, 100, 40), val visible: Boolean = true, val kids: List<UiTree> = emptyList(),
    ) : UiTree {
        override fun read() = if (!visible) null else
            UiNode(text, "", id, "View", box[0], box[1], box[2], box[3], click, edit, scroll, on, false, check)
        override val childCount get() = kids.size
        override fun child(i: Int): UiTree? = kids[i]
    }

    private fun wrap(depth: Int, inner: UiTree): UiTree = (1..depth).fold(inner) { t, _ -> Fake(kids = listOf(t)) }

    /** Màn hình tin nhắn 600 phần tử, ô nhập và nút Gửi nằm cuối cùng, mỗi dòng bọc trong nhiều khung rỗng. */
    private fun bigScreen(): UiTree {
        val rows = (1..200).map { i ->
            wrap(3, Fake(click = true, id = "app:id/row", box = listOf(0, i * 10, 1080, i * 10 + 10), kids = listOf(
                Fake("Người gửi số $i", box = listOf(100, i * 10, 500, i * 10 + 5)),
                Fake("Nội dung tin nhắn thứ $i khá dài để vượt quá mức gộp vào nút bọc ngoài", box = listOf(100, i * 10 + 5, 900, i * 10 + 10)),
            )))
        }
        val bar = listOf(
            Fake("Nhập tin nhắn", edit = true, id = "app:id/input", box = listOf(0, 2300, 900, 2400)),
            Fake(click = true, id = "app:id/send", box = listOf(900, 2300, 1080, 2400), kids = listOf(Fake("Gửi", box = listOf(920, 2320, 1060, 2380)))),
        )
        return Fake(kids = listOf(Fake(scroll = true, kids = rows)) + bar)
    }

    @Test fun treeOver300NodesFitsAndKeepsWhatMatters() {
        val nodes = UiTreeParser.collect(bigScreen())
        assertTrue("${nodes.size}", nodes.size > 300)
        val text = UiTreeParser.toPrompt(nodes, 1080, 2400)
        val size = TokenBudget.estimate(text)
        assertTrue("$size", size in 1500..UiTreeParser.MAX_TOKENS)
        val send = nodes.indexOfFirst { it.resId.endsWith("send") }
        assertTrue(text.contains("[$send] bấm \"Gửi\" @92,98"))
        assertTrue(text.contains("nhập \"Nhập tin nhắn\" id=input"))
        assertTrue(text.contains("Người gửi số 1\""))
        assertTrue(text.contains("ít quan trọng chưa ghi"))
        // Số trong ngoặc luôn trỏ đúng phần tử.
        for (m in Regex("\\[(\\d+)] \\S+ \"([^\"]+)\"").findAll(text)) {
            assertTrue(m.value, nodes[m.groupValues[1].toInt()].title.startsWith(m.groupValues[2].trimEnd('…')))
        }
    }

    @Test fun hundredsOfButtonsStillLeaveRoomForText() {
        val buttons = (1..400).map { Fake("Nút bấm số $it", click = true) }
        val texts = (1..50).map { Fake("Giá món số $it là ${it}5.000 đồng") }
        val text = UiTreeParser.toPrompt(UiTreeParser.collect(Fake(kids = buttons + texts)), 1080, 2400)
        assertTrue(TokenBudget.estimate(text) <= UiTreeParser.MAX_TOKENS)
        assertTrue(text.contains("Nút bấm số 1\"") && text.contains("Giá món số 30"))
    }

    @Test fun deepNodesAreFoundAndEmptyWrappersDropped() {
        val nodes = UiTreeParser.collect(wrap(120, Fake("Đồng ý", click = true)))
        assertEquals(listOf("Đồng ý"), nodes.map { it.label })
        val hidden = Fake(visible = false, kids = listOf(Fake("Vẫn thấy")))
        assertEquals(listOf("Vẫn thấy"), UiTreeParser.collect(hidden).map { it.label })
    }

    @Test fun endlessTreeStops() {
        val loop = object : UiTree {
            override fun read() = null
            override val childCount = 1
            override fun child(i: Int): UiTree = this
        }
        assertTrue(UiTreeParser.collect(loop).isEmpty())
    }

    @Test fun switchesAndIconButtonsReadClearly() {
        val nodes = UiTreeParser.collect(Fake(kids = listOf(
            Fake("Wi-Fi", click = true, check = true, on = true),
            Fake(click = true, id = "app:id/btn_back"),
            Fake(click = true, box = listOf(0, 50, 1080, 90), kids = listOf(Fake("Thanh toán", box = listOf(10, 55, 90, 85)))),
        )))
        val lines = UiTreeParser.toPrompt(nodes, 1000, 1000).lines()
        assertEquals("[0] công tắc đang bật \"Wi-Fi\" @5,2", lines[0])
        assertEquals("[1] bấm id=btn_back @5,2", lines[1])
        assertEquals(3, lines.size)
        // Nút bọc ngoài mang tên chữ bên trong, để bước soát an toàn thấy được.
        assertEquals("Thanh toán", nodes[2].title)
        assertEquals("", nodes[2].label)
        assertFalse(UiTreeParser.isBare(nodes))
        assertTrue(UiTreeParser.isBare(UiTreeParser.collect(Fake(scroll = true, kids = listOf(Fake(scroll = true), Fake(scroll = true))))))
        assertNull(UiTreeParser.nodeAt(emptyList(), 1, 1))
    }

    // ---------------- Prompt của Agent ----------------

    @Test fun agentStepStaysUnderBudgetInTheWorstCase() {
        val nodes = UiTreeParser.collect(bigScreen())
        val history = (1..30).map { "Bước $it: tap Người gửi số $it (" + long.repeat(3).take(240) + ")" }
        val prompt = AgentPrompt.build("Mục tiêu " + long.repeat(200) + " CUỐI", "com.zing.zalo", 1080, 2400, List(5) { long.repeat(20) }, history, nodes)
        val total = TokenBudget.estimate(AgentPrompt.SYSTEM) + TokenBudget.estimate(prompt) + ContextPacker.AGENT_OUTPUT
        assertTrue("$total", total <= ContextPacker.TOTAL)
        assertTrue(history.takeLast(3).all { it in prompt })
        assertTrue(prompt.contains("Bước 27:") && prompt.contains("việc đầu tiên đã lược bớt"))
        assertTrue(prompt.contains("bấm \"Gửi\""))
    }

    @Test fun percentCoordinatesAreUnderstood() {
        fun at(json: String) = com.glassagent.android.agent.AgentRuntime.parseAction(json)!!.let { it.x to it.y }
        assertEquals(0.92f to 0.98f, at("{\"action\":\"tap\",\"index\":-1,\"x\":92,\"y\":98}"))
        assertEquals(0.5f to 1f, at("{\"action\":\"tap\",\"x\":0.5,\"y\":1}"))
        assertEquals(-1f to -1f, at("{\"action\":\"tap\",\"index\":3}"))
    }

    @Test fun personaIsSharedAndSafetyStaysInCode() {
        assertTrue(AgentPrompt.SYSTEM.startsWith(ContextPacker.LUMI_CORE))
        assertTrue(ContextPacker.chatSystem("").startsWith(ContextPacker.LUMI_CORE))
        // AI không được tự khai tầng an toàn.
        assertFalse(AgentPrompt.SYSTEM.contains("tier", true))
        assertTrue(AgentPrompt.SYSTEM.contains("GlassAgent tự kiểm tra từng thao tác bằng mã"))
    }
}
