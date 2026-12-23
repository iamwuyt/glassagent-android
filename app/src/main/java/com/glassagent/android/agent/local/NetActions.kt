package com.glassagent.android.agent.local

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.provider.Settings
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.data.AppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.Inet4Address
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

private const val LENGTH = 16
private const val SIGNS = "!@#$%&*-_=+?"

/** 16 ký tự có đủ chữ hoa, chữ thường, số và ký hiệu, bỏ các ký tự dễ nhìn nhầm. */
internal fun password(): String {
    val dice = SecureRandom()
    val kinds = listOf(('a'..'z').joinToString(""), ('A'..'Z').joinToString(""), ('0'..'9').joinToString("")).map { k -> k.filter { it !in "Il1O0o" } } + SIGNS
    val any = kinds.joinToString("")
    val out = kinds.map { it[dice.nextInt(it.length)] } + List(LENGTH - kinds.size) { any[dice.nextInt(any.length)] }
    return out.shuffled(dice).joinToString("")
}

private fun links(ctx: Context) = (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).let { cm -> cm.getLinkProperties(cm.activeNetwork) }

private fun where(ctx: Context): LocalReply {
    val found = links(ctx) ?: throw LocalError("Điện thoại chưa nối mạng nào.")
    val ip = found.linkAddresses.map { it.address }.filter { it is Inet4Address && !it.isLoopbackAddress }.map { it.hostAddress }
    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val wifi = cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    return LocalReply(
        (if (ip.isEmpty()) "Mạng này chỉ cấp địa chỉ IPv6." else "Địa chỉ IP của điện thoại: ${ip.joinToString(", ")}.") +
            if (wifi) "\nĐang nối qua Wi-Fi. Muốn xem tên Wi-Fi, bạn nói \"cài đặt wifi\"." else "\nĐang dùng dữ liệu di động nên máy khác trong nhà không thấy địa chỉ này.",
    )
}

private val PING = Regex("time[=<]([0-9.]+)")

private suspend fun signal(ctx: Context): LocalReply = withContext(Dispatchers.IO) {
    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    if (cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) throw LocalError("Điện thoại đang không nối Wi-Fi.")
    @Suppress("DEPRECATION") val rssi = (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).connectionInfo.rssi
    // Từ -100 dBm (mất sóng) đến -50 dBm (đầy sóng), giống cách Windows đổi ra phần trăm.
    val percent = (2 * (rssi + 100)).coerceIn(0, 100)
    val level = if (percent >= 80) "rất tốt" else if (percent >= 55) "ổn" else "yếu, bạn thử lại gần cục phát hơn"
    val router = links(ctx)?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
    val times = if (router == null) emptyList() else runCatching {
        val p = ProcessBuilder("ping", "-c", "3", "-W", "1", router).redirectErrorStream(true).start()
        PING.findAll(p.inputStream.bufferedReader().readText()).map { it.groupValues[1].toDouble() }.toList()
    }.getOrDefault(emptyList())
    LocalReply("Sóng Wi-Fi: $percent%, $level." + if (times.isEmpty()) "" else " Độ trễ tới cục phát $router: ${Math.round(times.average())} ms.")
}

/** Kiểm thử đổi thành máy chủ giả. */
internal var siteUrl: (String) -> String = { "https://$it" }

private suspend fun alive(m: LocalMatch): LocalReply = withContext(Dispatchers.IO) {
    val site = m.args.getValue("site")
    val url = siteUrl(site).toHttpUrlOrNull() ?: throw LocalError("$site không phải tên trang web hợp lệ.")
    val web = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()
    fun ask(kind: String) = web.newCall(Request.Builder().url(url).method(kind, null).header("User-Agent", "Mozilla/5.0").build()).execute().use { it.code }
    val from = System.nanoTime()
    val code = try {
        ask("HEAD").let { if (it >= 400) ask("GET") else it } // nhiều trang không nhận kiểu hỏi HEAD
    } catch (_: SSLException) {
        throw LocalError("Không vào được $site: chứng chỉ bảo mật của trang bị lỗi.")
    } catch (_: SocketTimeoutException) {
        throw LocalError("$site không trả lời sau 10 giây.")
    } catch (e: IOException) {
        throw LocalError(if (e.message == "timeout") "$site không trả lời sau 10 giây." else "Không vào được $site: sai tên miền, trang đang sập hoặc máy mất mạng.")
    }
    LocalReply(
        when {
            code < 400 -> "$site đang sống, trả lời sau ${(System.nanoTime() - from) / 1_000_000} ms (mã $code)."
            code in listOf(401, 403, 429) -> "$site đang sống nhưng từ chối câu hỏi tự động (mã $code)."
            else -> "$site có trả lời nhưng đang báo lỗi $code" + if (code >= 500) ", máy chủ của trang gặp sự cố." else "."
        },
    )
}

/** Nhóm 14: mạng và bảo mật. */
internal val netActions: Map<String, LocalHandler> = mapOf(
    "131" to { _, ctx -> where(ctx) },
    "134" to { _, ctx ->
        Clips.writeSecret(ctx, password())
        LocalReply("Đã tạo mật khẩu $LENGTH ký tự, bạn dán vào chỗ cần dùng và lưu lại ngay nhé. Mật khẩu chỉ nằm trong clipboard: mình không hiện, không ghi lại và không gửi sang máy khác.")
    },
    "136" to { _, ctx -> signal(ctx) },
    "137" to { m, ctx ->
        if (!open(ctx, Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS), Intent(Settings.ACTION_WIRELESS_SETTINGS))) throw LocalError("Máy này không cho mở cài đặt Chế độ máy bay.")
        LocalReply("Android không cho ứng dụng tự gạt công tắc này. Mình đã mở sẵn trang Chế độ máy bay, bạn chạm để ${if (m.op == "on") "bật" else "tắt"} nhé.", opened = true)
    },
    "138" to { m, _ -> alive(m) },
)

internal val netPlans: Map<String, LocalPlanner> = mapOf(
    "139" to { _, _ ->
        if (!PcBridge.connected && AppState.lastPairing.value.isEmpty()) Plan("") { LocalReply("Điện thoại này đang không nối với máy nào.") }
        else Plan("Ngắt kết nối và quên máy tính đã ghép. Muốn nối lại phải quét mã QR mới. Việc này không hoàn tác được.") {
            PcBridge.disconnect()
            AppState.lastPairing.set("")
            LocalReply("Đã ngắt mọi kết nối. Muốn nối lại, bạn quét mã QR ở mục Kết nối PC.")
        }
    },
)
