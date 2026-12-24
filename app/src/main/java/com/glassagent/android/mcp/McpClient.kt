package com.glassagent.android.mcp

import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Lỗi kèm lời giải thích cho người dùng. */
open class McpException(message: String) : Exception(message)

/** Rớt kết nối hoặc máy chủ quên phiên. [sent]: yêu cầu có thể đã tới nơi. */
class McpLost(message: String, val sent: Boolean) : McpException(message)

private class McpRpc(val code: Int, message: String, val data: JSONObject) : McpException(message)
private class McpStatus(val code: Int) : McpException(
    if (code == 401 || code == 403) "Máy chủ MCP từ chối mã truy cập. Hãy kiểm tra lại mã." else "Máy chủ MCP báo lỗi $code.",
)

/**
 * Nối một máy chủ MCP qua Streamable HTTP, nói được cả hai đời giao thức như backend/mcp/client.py: 2026-07-28 (không bắt tay, mỗi lượt gọi
 * tự khai phiên bản) và 2025-11-25 trở về trước (bắt tay bằng `initialize`). Mọi hàm đều chờ mạng, gọi ngoài luồng chính.
 */
class McpClient(private val url: String, private val token: String) {
    var tools: List<JSONObject> = emptyList()
        private set
    private var modern = false
    private var version = ""
    private var session = ""
    private var lastId = 0

    fun connect(): List<JSONObject> {
        if (!discover()) initialize()
        val found = ArrayList<JSONObject>()
        var cursor = ""
        for (page in 0 until MAX_PAGES) {
            val r = request("tools/list", if (cursor.isEmpty()) JSONObject() else JSONObject().put("cursor", cursor))
            r.optJSONArray("tools")?.objects()?.filterTo(found) { it.optString("name", "").isNotEmpty() && headersOf(it.optJSONObject("inputSchema")) != null }
            cursor = r.optString("nextCursor", "")
            if (cursor.isEmpty()) break
        }
        tools = found
        return found
    }

    fun call(tool: String, arguments: JSONObject): JSONObject {
        val r = request("tools/call", JSONObject().put("name", tool).put("arguments", arguments))
        if (r.optString("resultType", "") == "input_required") throw McpException("Công cụ này cần hỏi thêm thông tin theo cách GlassAgent chưa hỗ trợ.")
        return r
    }

    /** Hỏi thử kiểu mới. False: máy chủ chỉ hiểu kiểu cũ. */
    private fun discover(): Boolean {
        modern = true
        version = MODERN
        repeat(2) {
            val versions = try {
                request("server/discover", JSONObject()).optJSONArray("supportedVersions")
            } catch (e: McpRpc) {
                if (e.code != WRONG_VERSION) return false
                e.data.optJSONArray("supported")
            } catch (e: McpStatus) {
                if (e.code == 401 || e.code == 403) throw e
                return false
            }
            val all = versions?.let { a -> (0 until a.length()).map { a.optString(it, "") } }.orEmpty()
            if (version in all) return true
            version = all.firstOrNull { it >= MODERN } ?: return false
        }
        return false
    }

    private fun initialize() {
        modern = false
        version = ""
        val hello = JSONObject().put("protocolVersion", LEGACY).put("capabilities", JSONObject()).put("clientInfo", CLIENT)
        val r = try {
            request("initialize", hello)
        } catch (e: McpStatus) {
            throw if (e.code in listOf(400, 404, 405)) McpException("Địa chỉ này không phải máy chủ MCP.") else e
        }
        version = r.optString("protocolVersion", LEGACY)
        notify(JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized"))
    }

    private fun request(method: String, params: JSONObject): JSONObject {
        val id = ++lastId
        val head = HashMap<String, String>()
        if (modern) {
            params.put(
                "_meta",
                JSONObject().put("$META/protocolVersion", version).put("$META/clientInfo", CLIENT).put("$META/clientCapabilities", JSONObject()),
            )
            head["Mcp-Method"] = method
            if (method == "tools/call") {
                val name = params.getString("name")
                head["Mcp-Name"] = headerValue(name)
                headersOf(tools.firstOrNull { it.optString("name") == name }?.optJSONObject("inputSchema"))?.forEach { (h, path) ->
                    path.fold<String, Any?>(params.getJSONObject("arguments")) { at, key -> (at as? JSONObject)?.opt(key) }
                        ?.takeIf { it != JSONObject.NULL }?.let { head["Mcp-Param-$h"] = headerValue(it.toString()) }
                }
            }
        }
        val got = post(JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params), id, head)
        got.optJSONObject("error")?.let { throw rpc(it) }
        return got.optJSONObject("result") ?: JSONObject()
    }

    private fun rpc(e: JSONObject) = McpRpc(e.optInt("code"), e.optString("message", "").ifEmpty { "Máy chủ MCP báo lỗi." }, e.optJSONObject("data") ?: JSONObject())

    private fun send(msg: JSONObject, head: Map<String, String> = emptyMap()): Response {
        val b = Request.Builder().url(url).post(msg.toString().toRequestBody(JSON)).header("Accept", "application/json, text/event-stream")
        if (token.isNotEmpty()) b.header("Authorization", "Bearer $token")
        if (version.isNotEmpty()) b.header("MCP-Protocol-Version", version)
        if (session.isNotEmpty()) b.header("Mcp-Session-Id", session)
        head.forEach { (k, v) -> b.header(k, v) }
        return http.newCall(b.build()).execute()
    }

    private fun notify(msg: JSONObject) {
        try {
            send(msg).close()
        } catch (_: IOException) {
        }
    }

    private fun post(msg: JSONObject, id: Int, head: Map<String, String>): JSONObject {
        val resp = try {
            send(msg, head)
        } catch (e: java.io.InterruptedIOException) {
            throw McpException("Máy chủ MCP không trả lời.")
        } catch (e: IOException) {
            throw McpLost("Không nối được tới máy chủ MCP. Hãy kiểm tra địa chỉ và mạng.", sent = e !is java.net.ConnectException && e !is java.net.UnknownHostException)
        }
        try {
            resp.use { r ->
                if (r.code >= 400) {
                    val error = try {
                        JSONObject(r.body?.string().orEmpty()).optJSONObject("error")
                    } catch (_: JSONException) {
                        null
                    }
                    if (error != null && error.optInt("code") in MODERN_ERRORS) throw rpc(error)
                    if (r.code == 404 && session.isNotEmpty()) throw McpLost("Máy chủ MCP đã quên phiên này.", sent = false)
                    throw McpStatus(r.code)
                }
                r.header("Mcp-Session-Id")?.let { session = it }
                if ("text/event-stream" !in r.header("Content-Type").orEmpty()) {
                    try {
                        return JSONObject(r.body?.string().orEmpty())
                    } catch (_: JSONException) {
                        throw McpException("Địa chỉ này không phải máy chủ MCP.")
                    }
                }
                return fromStream(r, id)
            }
        } catch (e: java.io.InterruptedIOException) {
            throw McpException("Máy chủ MCP không trả lời.")
        } catch (e: IOException) {
            throw McpLost("Đường truyền tới máy chủ MCP bị ngắt giữa chừng.", sent = true)
        }
    }

    /** Đọc luồng SSE tới khi gặp câu trả lời của yêu cầu [id]. */
    private fun fromStream(r: Response, id: Int): JSONObject {
        val source = r.body!!.source()
        val data = StringBuilder()
        while (true) {
            val line = source.readUtf8Line() ?: throw McpLost("Máy chủ MCP ngắt giữa chừng, chưa trả kết quả.", sent = true)
            if (line.startsWith("data:")) data.append(if (data.isEmpty()) "" else "\n").append(line.substring(5).removePrefix(" "))
            if (line.isNotEmpty() || data.isEmpty()) continue
            val got = try {
                JSONObject(data.toString())
            } catch (_: JSONException) {
                null
            }
            data.clear()
            if (got == null) continue
            if (got.has("method")) {
                if (got.has("id")) notify(answer(got)) // máy chủ đời cũ hỏi ngược lại
            } else if (got.opt("id")?.toString() == id.toString()) return got
        }
    }

    private fun answer(q: JSONObject): JSONObject {
        val head = JSONObject().put("jsonrpc", "2.0").put("id", q.get("id"))
        return if (q.optString("method") == "ping") head.put("result", JSONObject()) else head.put("error", JSONObject().put("code", -32601).put("message", "Not supported"))
    }

    companion object {
        const val MODERN = "2026-07-28"
        const val LEGACY = "2025-11-25"
        private const val META = "io.modelcontextprotocol"
        private const val WRONG_VERSION = -32022
        private val MODERN_ERRORS = setOf(-32020, -32021, WRONG_VERSION)
        private const val MAX_PAGES = 20
        private val CLIENT get() = JSONObject().put("name", "GlassAgent").put("version", "1.4")
        private val JSON = "application/json".toMediaType()

        /** Mã truy cập đi kèm mỗi lượt gọi, nên không theo chuyển hướng từ https xuống http. */
        private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).followSslRedirects(false).build()

        private fun headerValue(text: String): String =
            if (text.all { it == '\t' || it in ' '..'~' } && text == text.trim() && !(text.startsWith("=?base64?") && text.endsWith("?="))) text
            else "=?base64?" + Base64.encodeToString(text.toByteArray(), Base64.NO_WRAP) + "?="

        /** Tham số mà máy chủ muốn nhắc lại ở phần đầu yêu cầu: tên và đường tới tham số. Khai báo sai thì null, bỏ công cụ đó. */
        internal fun headersOf(schema: JSONObject?): Map<String, List<String>>? {
            val found = LinkedHashMap<String, List<String>>()
            fun walk(node: Any?, path: List<String>, reachable: Boolean): Boolean {
                if (node is JSONArray) return (0 until node.length()).all { walk(node.opt(it), path, false) }
                if (node !is JSONObject) return true
                node.opt("x-mcp-header")?.let { name ->
                    val ok = reachable && path.isNotEmpty() && name is String && Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+").matches(name) &&
                        node.optString("type") in setOf("string", "integer", "boolean") && found.keys.none { it.equals(name, true) }
                    if (!ok) return false
                    found[name as String] = path
                }
                return node.keys().asSequence().all { key ->
                    val inner = node.opt(key)
                    if (key == "properties" && inner is JSONObject) inner.keys().asSequence().all { walk(inner.opt(it), path + it, reachable) }
                    else key in setOf("default", "enum", "const", "examples", "x-mcp-header") || walk(inner, path, false)
                }
            }
            return if (walk(schema, emptyList(), true)) found else null
        }
    }
}

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
