package com.glassagent.android.mcp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.bridge.Peer
import com.glassagent.android.data.AppState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class McpTool(val server: String, val name: String, val description: String, val args: List<String>, val tier: String)

/** Một máy chủ MCP: nối thẳng từ điện thoại, hoặc ([onPc]) đang nối trên máy tính và gọi nhờ qua mạng LAN. */
data class McpServer(val name: String, val onPc: Boolean, val state: String, val tools: List<McpTool> = emptyList(), val error: String = "")

/** Mọi công cụ MCP dùng được trên điện thoại này. Tầng an toàn do mã quyết định, AI không tự duyệt được. */
object McpHub {
    private const val RESULT_CHARS = 6000
    private const val PC_WAIT_MS = 90_000L

    /** Bộ kiểm thử dùng máy chủ giả không có https. */
    internal var allowPlain = false

    var servers by mutableStateOf<List<McpServer>>(emptyList())
        private set

    private class Own(val url: String, val token: String) {
        var client: McpClient? = null
        var tools: List<JSONObject> = emptyList()
        var state = "connecting"
        var error = ""
    }

    private val own = LinkedHashMap<String, Own>()
    private var pc: List<McpServer> = emptyList()
    private val asking = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ---------------- Quản lý ----------------
    fun init() {
        synchronized(own) {
            own.clear()
            try {
                val saved = JSONObject(AppState.keys.mcpServers)
                saved.keys().forEach { n -> saved.getJSONObject(n).let { own[n] = Own(it.getString("url"), it.optString("token", "")) } }
            } catch (_: JSONException) {
            }
        }
        publish()
        refresh()
    }

    /** Thêm máy chủ rồi nối ngay. Báo [McpException] nếu địa chỉ chưa đúng. */
    fun add(name: String, url: String, token: String) {
        val u = try {
            URI(url.trim())
        } catch (_: Exception) {
            null
        }
        if (u?.host == null || !(u.scheme == "https" || allowPlain && u.scheme == "http")) throw McpException("Địa chỉ phải bắt đầu bằng https://")
        val n = name.trim().take(40).ifEmpty { u.host }
        synchronized(own) { own[n] = Own(url.trim(), token.trim().removePrefix("Bearer ").trim()) }
        save()
        open(n)
    }

    fun remove(name: String) {
        synchronized(own) { own.remove(name) }
        save()
        publish()
    }

    private fun save() {
        val o = JSONObject()
        synchronized(own) { own.forEach { (n, s) -> o.put(n, JSONObject().put("url", s.url).put("token", s.token)) } }
        AppState.keys.mcpServers = o.toString()
    }

    /** Dữ liệu mẫu cho ảnh xem trước. */
    internal fun preview(list: List<McpServer>) { servers = list }

    /** Nối lại các máy chủ chưa nối được và hỏi lại PC. */
    fun refresh() {
        synchronized(own) { own.filterValues { it.client == null }.keys.toList() }.forEach(::open)
        askPc()
    }

    private fun open(name: String) {
        val s = synchronized(own) { own[name] } ?: return
        s.state = "connecting"
        publish()
        scope.launch {
            try {
                connect(s)
            } catch (_: McpException) {
            }
        }
    }

    private fun connect(s: Own): McpClient {
        try {
            synchronized(s) {
                s.client?.let { return it }
                val c = McpClient(s.url, s.token)
                s.tools = c.connect()
                s.client = c
                s.state = "on"
                s.error = ""
                return c
            }
        } catch (e: McpException) {
            s.state = "error"
            s.error = scrub(e.message.orEmpty(), s)
            throw McpException(s.error)
        } finally {
            publish()
        }
    }

    private fun publish() {
        val mine = synchronized(own) {
            own.map { (n, s) -> McpServer(n, false, s.state, s.tools.map { McpTool(n, it.getString("name"), oneLine(it), argNames(it), McpSafety.tierOf(it)) }, s.error) }
        }
        AppState.onMain { servers = mine + pc }
    }

    // ---------------- Qua máy tính ----------------
    private fun askPc() {
        if (PcBridge.peers.any { it.id == Peer.PC && it.can("mcp") }) PcBridge.send("mcp_list_request", JSONObject())
    }

    fun onPeers() = askPc()

    fun onPcGone() {
        pc = emptyList()
        asking.values.forEach { it.complete(JSONObject().put("state", "error").put("text", "Mất kết nối với máy tính.")) }
        publish()
    }

    fun onPcList(p: JSONObject) {
        pc = p.optJSONArray("servers")?.objects().orEmpty().map { s ->
            val name = s.optString("name", "")
            val tools = s.optJSONArray("tools")?.objects().orEmpty().map { t ->
                val args = t.optJSONArray("args")
                McpTool(name, t.optString("name", ""), t.optString("description", ""), args?.let { a -> (0 until a.length()).map { a.optString(it, "") } }.orEmpty(), t.optString("tier", McpSafety.ORANGE))
            }
            McpServer(name, true, s.optString("state", "off"), tools)
        }
        publish()
        if (pc.any { it.state == "connecting" }) scope.launch {
            kotlinx.coroutines.delay(3000)
            askPc()
        }
    }

    fun onPcResult(p: JSONObject) {
        asking.remove(p.optString("id", ""))?.complete(p)
    }

    private suspend fun callPc(server: String, tool: String, arguments: JSONObject, allow: suspend (String) -> Boolean): String {
        var code = ""
        repeat(2) {
            val id = UUID.randomUUID().toString()
            val reply = CompletableDeferred<JSONObject>()
            asking[id] = reply
            val sent = PcBridge.send("mcp_call", JSONObject().put("id", id).put("server", server).put("tool", tool).put("arguments", arguments).put("ask", code))
            val got = if (sent) withTimeoutOrNull(PC_WAIT_MS) { reply.await() } else null
            asking.remove(id)
            if (!sent) throw McpException("Chưa kết nối với máy tính.")
            if (got == null) throw McpException("Máy tính không trả lời.")
            val text = got.optString("text", "")
            when (got.optString("state", "")) {
                "done" -> return text.take(RESULT_CHARS)
                "ask" -> if (code.isEmpty() && allow(text)) code = got.optString("ask", "") else throw McpException(NOT_ALLOWED)
                else -> throw McpException(text.ifEmpty { "Máy tính chưa gọi được công cụ này." })
            }
        }
        throw McpException(NOT_ALLOWED)
    }

    // ---------------- Gọi ----------------
    /** Công cụ AI được biết, bỏ Tầng Đỏ. */
    fun tools(): List<McpTool> = servers.filter { it.state in setOf("on", "idle") }.flatMap { it.tools }.filter { it.tier != McpSafety.RED }

    /** Gọi một công cụ, trả về chữ. Tầng Cam thì [allow] hỏi người dùng trước, Tầng Đỏ không bao giờ chạy. */
    suspend fun call(server: String, tool: String, arguments: JSONObject, allow: suspend (String) -> Boolean): String {
        val hits = servers.flatMap { s -> s.tools.filter { it.name == tool }.map { s to it } }
        // AI ghi nhầm tên máy chủ mà công cụ chỉ có ở một nơi thì vẫn nhận.
        val (at, _) = hits.firstOrNull { it.first.name.equals(server.trim(), true) } ?: hits.singleOrNull() ?: throw McpException("Không có công cụ “$server/$tool”.")
        if (at.onPc) return callPc(at.name, tool, arguments, allow)
        val s = synchronized(own) { own[at.name] } ?: throw McpException("Máy chủ này vừa bị xóa.")
        val spec = s.tools.first { it.getString("name") == tool }
        val missing = spec.optJSONObject("inputSchema")?.optJSONArray("required")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty().filter { !arguments.has(it) }
        if (missing.isNotEmpty()) throw McpException("Công cụ $tool còn thiếu ${missing.joinToString(", ")}. ${schema(spec)}")
        val tier = McpSafety.tierOfCall(spec, arguments)
        if (tier == McpSafety.RED) throw McpException("Công cụ này đụng tới tiền, mật khẩu hoặc quyền quản trị nên Lumi không được gọi.")
        if (tier != McpSafety.GREEN && !allow(describe(at.name, tool, arguments))) throw McpException(NOT_ALLOWED)
        return runInterruptible(Dispatchers.IO) { callOwn(s, spec, arguments, tier) }
    }

    private fun callOwn(s: Own, spec: JSONObject, arguments: JSONObject, tier: String): String {
        for (last in listOf(false, true)) {
            val c = connect(s)
            try {
                val r = c.call(spec.getString("name"), arguments)
                val text = scrub(resultText(r), s).take(RESULT_CHARS)
                if (r.optBoolean("isError")) throw McpException("$text\n${schema(spec)}")
                return text
            } catch (e: McpLost) {
                s.client = null
                // Việc ghi có thể đã làm xong trước khi đứt nên không tự gọi lại, trừ khi chắc chắn chưa gửi.
                if (last || e.sent && tier != McpSafety.GREEN) throw McpException(e.message.orEmpty())
            }
        }
        throw McpException("Không gọi được công cụ này.")
    }

    // ---------------- Chữ ----------------
    /** Lời xin phép: ghi đủ công cụ sẽ nhận những gì. */
    fun describe(server: String, tool: String, arguments: JSONObject): String =
        (listOf("Dùng công cụ $tool của $server") + arguments.keys().asSequence().map { "$it: ${arguments.opt(it).toString().replace("\\/", "/")}" }).joinToString("\n")

    fun resultText(r: JSONObject): String {
        val parts = r.optJSONArray("content")?.objects().orEmpty().map { c ->
            val res = c.optJSONObject("resource")
            when (c.optString("type", "")) {
                "text" -> c.optString("text", "")
                "resource" -> res?.optString("text", "").orEmpty().ifEmpty { "(tệp ${res?.optString("uri", "").orEmpty()})" }
                "resource_link" -> "(liên kết ${c.optString("name", "")}: ${c.optString("uri", "")})"
                "image" -> "(ảnh)"
                "audio" -> "(âm thanh)"
                else -> ""
            }
        }.filter { it.isNotBlank() }
        return parts.joinToString("\n").ifEmpty { r.opt("structuredContent")?.toString() ?: "(Xong, không có nội dung trả về)" }
    }

    /** Che mã truy cập nếu máy chủ lỡ in ra. */
    private fun scrub(text: String, s: Own): String = if (s.token.length >= 8) text.replace(s.token, "•••") else text

    private fun schema(t: JSONObject): String = "Lược đồ của ${t.getString("name")}: " + t.optJSONObject("inputSchema").toString().take(2400)

    private fun oneLine(t: JSONObject): String =
        t.optString("description", "").ifEmpty { t.optString("title", "") }.trim().split(Regex("(?<=[.!?])\\s|\\n"), 2)[0].replace(Regex("\\s+"), " ").take(140)

    private fun argNames(t: JSONObject): List<String> {
        val schema = t.optJSONObject("inputSchema") ?: return emptyList()
        val must = schema.optJSONArray("required")?.let { a -> (0 until a.length()).map { a.optString(it, "") } }.orEmpty()
        return (must + schema.optJSONObject("properties")?.keys()?.asSequence()?.filter { it !in must }?.map { "$it?" }?.toList().orEmpty()).take(8)
    }

    const val NOT_ALLOWED = "Người dùng không cho phép dùng công cụ này."
}
