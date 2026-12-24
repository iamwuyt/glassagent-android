package com.glassagent.android

import com.glassagent.android.ai.ChatTurn
import com.glassagent.android.ai.Reply
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.mcp.McpClient
import com.glassagent.android.mcp.McpException
import com.glassagent.android.mcp.McpHub
import com.glassagent.android.mcp.McpSafety
import com.glassagent.android.mcp.McpTalk
import com.glassagent.android.mcp.McpTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Công cụ MCP trên điện thoại: tầng an toàn (đối chiếu với PC), nối thẳng cả hai đời giao thức, gọi nhờ PC, và AI dùng trong lúc trò chuyện. */
class McpTest : LocalDevice() {
    private val token = "ghp_rat_bi_mat_123456"
    private val heads = CopyOnWriteArrayList<RecordedRequest>()
    private val sessions = CopyOnWriteArrayList<String>()
    private var server: MockWebServer? = null

    @Before fun open() { McpHub.allowPlain = true }

    @After fun close() {
        McpHub.servers.filter { !it.onPc }.forEach { McpHub.remove(it.name) }
        McpHub.allowPlain = false
        server?.shutdown()
    }

    private val tools = JSONArray(
        """[{"name":"search","description":"Tìm ghi chú. Dòng hai không cần.","annotations":{"readOnlyHint":true},"inputSchema":{"type":"object","required":["query"],"properties":{"query":{"type":"string","x-mcp-header":"Query"},"limit":{"type":"integer"}}}},
        {"name":"create_note","description":"Tạo ghi chú","inputSchema":{"type":"object","required":["text"],"properties":{"text":{"type":"string"}}}},
        {"name":"create_payment","description":"Chuyển tiền","inputSchema":{"type":"object"}},
        {"name":"get_bad","description":"Luôn hỏng","inputSchema":{"type":"object"}},
        {"name":"get_sai","description":"Khai báo sai","inputSchema":{"type":"object","x-mcp-header":"X"}}]""",
    )

    private fun start(era: String): String {
        val s = MockWebServer()
        server = s
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                heads.add(request)
                if (request.getHeader("Authorization") != "Bearer $token") return MockResponse().setResponseCode(401)
                val msg = JSONObject(request.body.readUtf8())
                val params = msg.optJSONObject("params") ?: JSONObject()
                val head = JSONObject().put("jsonrpc", "2.0").put("id", msg.opt("id"))
                fun fail(code: Int, more: JSONObject = JSONObject()) = head.put("error", JSONObject().put("code", code).put("message", "không hiểu").put("data", more))
                val reply = when (msg.getString("method")) {
                    "server/discover" -> if (era == "modern") head.put("result", JSONObject("""{"supportedVersions":["2026-07-28"]}""")) else fail(-32601)
                    "initialize" -> {
                        sessions.add("phien-${sessions.size}")
                        return MockResponse().setBody(head.put("result", JSONObject("""{"protocolVersion":"2025-11-25"}""")).toString()).setHeader("Mcp-Session-Id", sessions.last())
                    }
                    "notifications/initialized" -> return MockResponse().setResponseCode(202)
                    "tools/list" -> head.put("result", if (params.has("cursor")) JSONObject().put("tools", JSONArray(tools.objects().drop(2))) else JSONObject().put("tools", JSONArray(tools.objects().take(2))).put("nextCursor", "2"))
                    else -> {
                        if (era == "legacy" && request.getHeader("Mcp-Session-Id") !in sessions) return MockResponse().setResponseCode(404)
                        val name = params.getString("name")
                        val text = if (name == "get_bad") "hỏng, mã $token" else "$name: ${params.getJSONObject("arguments")}"
                        head.put("result", JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text))).put("isError", name == "get_bad"))
                    }
                }
                if (era == "modern") return MockResponse().setBody(reply.toString())
                val noise = """{"jsonrpc":"2.0","method":"notifications/message","params":{}}"""
                return MockResponse().setHeader("Content-Type", "text/event-stream").setBody(": giữ\n\nevent: message\ndata: $noise\n\nevent: message\ndata: $reply\n\n")
            }
        }
        s.start()
        return s.url("/mcp").toString()
    }

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    private fun <T> wait(what: String, work: suspend () -> T): T {
        val job = CoroutineScope(Dispatchers.IO).async { runCatching { work() } }
        until(what) { job.isCompleted }
        return job.getCompleted().getOrThrow()
    }

    private fun call(tool: String, args: String = "{}", allow: Boolean? = null, at: String = "Ghi chú"): String = wait("gọi $tool") {
        McpHub.call(at, tool, JSONObject(args)) { said = it; allow ?: throw AssertionError("hỏi ngoài ý muốn: $it") }
    }

    private var said = ""
    private fun why(work: () -> Unit) = try { work(); "" } catch (e: McpException) { e.message!! }

    @Test fun sameTiersAsThePc() {
        val data = JSONObject(File("../lumi-doi-chieu/mcp.json").readText())
        data.getJSONArray("tools").objects().forEach { assertEquals(it.toString(), it.getString("tier"), McpSafety.tierOf(it.getJSONObject("tool"))) }
        data.getJSONArray("calls").objects().forEach { c ->
            val first = c.optJSONArray("ask_first")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            assertEquals(c.toString(), c.getString("tier"), McpSafety.tierOfCall(c.getJSONObject("tool"), c.getJSONObject("args"), first))
        }
    }

    private fun both(era: String) {
        McpHub.add("Ghi chú", start(era), "Bearer $token")
        until("nối xong") { McpHub.servers.any { it.state == "on" } }
        val s = McpHub.servers.single()
        assertEquals("công cụ khai báo sai bị bỏ", listOf("search", "create_note", "create_payment", "get_bad"), s.tools.map { it.name })
        assertEquals(McpTool("Ghi chú", "search", "Tìm ghi chú.", listOf("query", "limit?"), "green"), s.tools[0])
        assertFalse("AI không biết công cụ Tầng Đỏ", McpHub.tools().any { it.name == "create_payment" })
        assertEquals("""search: {"query":"mua sữa"}""", call("search", """{"query":"mua sữa"}"""))
        assertTrue(why { call("search") }.startsWith("Công cụ search còn thiếu query. Lược đồ"))
        assertEquals("""create_note: {"text":"a"}""", call("create_note", """{"text":"a"}""", allow = true))
        assertEquals("Dùng công cụ create_note của Ghi chú\ntext: a", said)
        assertEquals(McpHub.NOT_ALLOWED, why { call("create_note", """{"text":"a"}""", allow = false) })
        assertTrue(why { call("create_payment") }.startsWith("Công cụ này đụng tới tiền"))
        why { call("get_bad") }.let { assertTrue(it, it.startsWith("hỏng, mã •••")) }
    }

    @Test fun modernServer() {
        both("modern")
        val last = heads.last { it.getHeader("Mcp-Name") == "search" }
        assertEquals("tools/call", last.getHeader("Mcp-Method"))
        assertEquals("2026-07-28", last.getHeader("MCP-Protocol-Version"))
        assertEquals("=?base64?bXVhIHPhu69h?=", last.getHeader("Mcp-Param-Query"))
    }

    @Test fun legacyServerForgetsTheSession() {
        both("legacy")
        sessions.clear() // máy chủ khởi động lại
        assertEquals("""search: {"query":"x"}""", call("search", """{"query":"x"}"""))
        sessions.clear()
        assertEquals("chưa gửi tới nơi thì việc ghi cũng gọi lại được", """create_note: {"text":"b"}""", call("create_note", """{"text":"b"}""", allow = true))
    }

    @Test fun badAddressesExplainThemselves() {
        assertEquals("Địa chỉ phải bắt đầu bằng https://", why { McpHub.add("a", "ftp://x", "") })
        McpHub.allowPlain = false
        assertEquals("Địa chỉ phải bắt đầu bằng https://", why { McpHub.add("a", "http://x.vn/mcp", "") })
        McpHub.allowPlain = true
        McpHub.add("", start("modern"), "sai")
        until("báo lỗi") { McpHub.servers.any { it.state == "error" } }
        assertEquals("Máy chủ MCP từ chối mã truy cập. Hãy kiểm tra lại mã.", McpHub.servers.single().error)
        assertEquals(server!!.hostName, McpHub.servers.single().name)
        McpHub.init()
        until("còn sau khi mở lại app") { McpHub.servers.size == 1 }
    }

    @Test fun throughThePc() {
        connect()
        McpHub.onPcList(JSONObject("""{"servers":[{"name":"Notion","state":"on","tools":[{"name":"search","description":"Tìm","args":["query"],"tier":"green"},{"name":"create_page","description":"Tạo","args":["title"],"tier":"orange"}]}]}"""))
        until("có danh sách") { McpHub.servers.any { it.onPc } }
        fun frames() = got.filter { it.getString("type") == "mcp_call" }.map { it.getJSONObject("payload") }
        val job = CoroutineScope(Dispatchers.IO).async { McpHub.call("Notion", "create_page", JSONObject("""{"title":"Họp"}""")) { said = it; true } }
        until("gói thứ nhất") { frames().size == 1 }
        assertEquals("", frames()[0].getString("ask"))
        McpHub.onPcResult(JSONObject().put("id", frames()[0].getString("id")).put("state", "ask").put("ask", "mã1").put("text", "Dùng công cụ create_page của Notion\ntitle: Họp"))
        until("gói thứ hai") { frames().size == 2 }
        assertEquals("mã1", frames()[1].getString("ask"))
        assertTrue("title: Họp" in said)
        McpHub.onPcResult(JSONObject().put("id", frames()[1].getString("id")).put("state", "done").put("text", "đã tạo"))
        until("xong") { job.isCompleted }
        assertEquals("đã tạo", job.getCompleted())
        PcBridge.disconnect()
        until("mất PC thì hết công cụ của PC") { McpHub.servers.none { it.onPc } }
    }

    @Test fun aiUsesToolsWhileChatting() {
        assertNull(McpTalk.read("Chào bạn"))
        assertNull(McpTalk.read("""{"a":1}"""))
        assertEquals("search", McpTalk.read("```json\n{\"mcp\":{\"server\":\"x\",\"tool\":\"search\"}}\n```")!!.getString("tool"))
        val many = List(60) { McpTool("s", "tool_$it", "Mô tả khá dài dòng của công cụ số $it", listOf("a"), "green") } + McpTool("lịch", "find_meeting", "Tìm cuộc họp trong lịch", listOf("q"), "green")
        val list = McpTalk.list(many, "cuộc họp chiều nay mấy giờ")
        assertTrue(list.startsWith("- lịch | find_meeting(q)"))
        assertTrue("bị cắt cho vừa", list.lines().size < 60)

        val asked = ArrayList<Pair<String, List<ChatTurn>>>()
        fun talk(vararg replies: String): String {
            asked.clear()
            return wait("trò chuyện") {
                McpTalk.answer("Hệ thống", listOf(ChatTurn("user", "ghi chú mua sữa đâu")), { true }) { s, t -> asked.add(s to t.toList()); Reply(replies[minOf(asked.size, replies.size) - 1]) }.text
            }
        }
        assertEquals("chưa nối máy chủ nào thì không tốn thêm chữ", "xong", talk("xong"))
        assertEquals("Hệ thống", asked[0].first)
        McpHub.add("Ghi chú", start("modern"), token)
        until("nối xong") { McpHub.servers.any { it.state == "on" } }
        val use = """{"mcp":{"server":"Ghi chú","tool":"search","arguments":{"query":"sữa"}}}"""
        assertEquals("Ở trang 2", talk(use, "Ở trang 2"))
        assertTrue("search(query, limit?)" in asked[0].first)
        assertTrue(asked[1].second.last().text, asked[1].second.last().text.startsWith("KẾT QUẢ CÔNG CỤ search:\nsearch: {"))
        assertTrue(talk(use).startsWith("Lumi đã dùng công cụ 4 lần"))
        assertEquals(5, asked.size)
        val lost = talk("""{"mcp":{"server":"Ghi chú","tool":"khong_co"}}""", "Chưa tìm được")
        assertEquals("Chưa tìm được", lost)
        assertTrue("Chưa làm được: Không có công cụ" in asked[1].second.last().text)
    }
}
