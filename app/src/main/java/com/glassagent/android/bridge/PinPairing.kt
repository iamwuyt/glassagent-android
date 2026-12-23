package com.glassagent.android.bridge

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.NetworkInterface

/**
 * Ghép với PC bằng địa chỉ và mã PIN khi không quét được QR (docs/giao-thuc-mobile-bridge.md 2.1b).
 * Lúc này chưa biết chứng chỉ của PC nên chỉ kết nối đổi PIN này chấp nhận chứng chỉ bất kỳ, và nội dung nhận về
 * phải khớp đúng chứng chỉ vừa thấy.
 */
object PinPairing {
    sealed class Result {
        /** Nội dung giống mã QR, đưa thẳng cho [PcBridge.connect]. */
        class Ok(val json: String) : Result()
        class Failed(val message: String) : Result()
    }

    data class Address(val host: String, val port: Int)

    /** "192.168.1.42" hoặc "192.168.1.42:3777"; null nếu chưa đúng dạng. */
    fun parseAddress(raw: String): Address? {
        val m = Regex("^(\\d{1,3}(?:\\.\\d{1,3}){3})(?::(\\d{1,5}))?$").find(raw.trim()) ?: return null
        val host = m.groupValues[1]
        val port = m.groupValues[2].ifEmpty { "3777" }.toInt()
        return if (host.split(".").all { it.toInt() <= 255 } && port in 1..65533) Address(host, port) else null
    }

    /** Điện thoại và PC khác lớp mạng, ví dụ 192.168.1.x và 192.168.31.x: hai bộ phát Wi-Fi tách rời hoặc Wi-Fi khách. */
    fun otherNetwork(host: String, mine: List<String> = localIps()): String? {
        val net = host.substringBeforeLast(".")
        return if (mine.isEmpty() || mine.any { it.substringBeforeLast(".") == net }) null else mine.first()
    }

    /** [phone] rỗng nghĩa là điện thoại chưa vào Wi-Fi nào, chỉ có mạng di động. */
    data class Apart(val pc: String, val phone: String)

    /** So với mọi địa chỉ PC đã biết; null khi có ít nhất một địa chỉ cùng dải mạng. */
    fun apart(hosts: List<String>, mine: List<String> = localIps()): Apart? {
        val lan = hosts.filter { parseAddress(it) != null }
        if (lan.isEmpty() || (mine.isNotEmpty() && lan.any { otherNetwork(it, mine) == null })) return null
        return Apart(lan.first(), mine.firstOrNull().orEmpty())
    }

    fun localIps(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
            .flatMap { it.inetAddresses.toList() }.mapNotNull { a -> a.hostAddress?.takeIf { a.isSiteLocalAddress && ':' !in it } }
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun redeem(client: OkHttpClient, at: Address, pin: String, deviceName: String, mine: List<String> = localIps()): Result {
        val seen = java.util.concurrent.atomic.AtomicReference("")
        val answer = CompletableDeferred<Result>()
        val ws = PinnedTls.anyCertificate(client) { seen.set(it) }.newWebSocket(
            Request.Builder().url("wss://${at.host}:${at.port + 2}/mobile-bridge").build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(JSONObject().put("type", "pin_hello").put("payload", JSONObject().put("pin", pin).put("deviceName", deviceName)).toString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val o = runCatching { JSONObject(text) }.getOrNull() ?: return
                    val payload = o.optJSONObject("payload") ?: JSONObject()
                    when (o.optString("type")) {
                        "pin_ok" -> answer.complete(
                            if (PairingCodec.parse(payload.toString())?.fp?.takeIf { it.isNotEmpty() } == seen.get()) Result.Ok(payload.toString())
                            else Result.Failed("Máy trả lời không phải PC vừa tạo mã PIN. Hãy kiểm tra lại địa chỉ."),
                        )
                        "auth_error" -> answer.complete(Result.Failed(payload.optString("message").ifBlank { "Mã PIN không đúng." }))
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    answer.complete(Result.Failed("PC đã đóng kết nối. Tạo mã PIN mới trên PC rồi thử lại."))
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    answer.complete(Result.Failed(unreachable(at, mine)))
                }
            },
        )
        return try {
            withTimeoutOrNull(8_000) { answer.await() } ?: Result.Failed(unreachable(at, mine))
        } finally {
            if (!ws.close(1000, "bye")) ws.cancel()
        }
    }

    private fun unreachable(at: Address, mine: List<String>): String {
        val other = otherNetwork(at.host, mine)
        return if (other != null) {
            "Điện thoại ở mạng $other, PC ở mạng ${at.host}. Hãy nối cả hai vào cùng một Wi-Fi, không dùng Wi-Fi khách."
        } else {
            "Không tới được ${at.host}. Trên PC, vào Cài đặt, Kết nối điện thoại rồi bấm \"Tự mở cổng ${at.port}\"."
        }
    }
}
