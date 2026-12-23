package com.glassagent.android.agent.local

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.view.KeyEvent
import com.glassagent.android.agent.AgentRuntime
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

internal fun battery(ctx: Context): String {
    val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    return "Pin ${bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)}%, " + if (bm.isCharging) "đang sạc" else "không cắm sạc"
}

internal fun disk(): String {
    val s = StatFs(Environment.getDataDirectory().path)
    val gb = 1e9
    return "Bộ nhớ còn trống ${LocalMath.pretty((s.availableBytes / gb * 10).roundToInt() / 10.0)} GB trên ${(s.totalBytes / gb).roundToInt()} GB"
}

private fun network(ctx: Context): String {
    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "Mạng: chưa kết nối"
    val via = when {
        c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "dữ liệu di động"
        else -> "kết nối khác"
    }
    return "Mạng: đang dùng $via" + if (c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) "" else ", nhưng chưa vào được internet"
}

private fun status(m: LocalMatch, ctx: Context): LocalReply = LocalReply(
    when (m.args["what"]) {
        "pin" -> listOf(battery(ctx))
        "disk" -> listOf(disk())
        "net" -> listOf(network(ctx))
        else -> listOf(battery(ctx), disk(), network(ctx))
    }.joinToString("\n") { "$it." },
)

internal fun mediaKey(ctx: Context, code: Int) {
    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) am.dispatchMediaKeyEvent(KeyEvent(action, code))
}

private suspend fun music(m: LocalMatch, ctx: Context): LocalReply {
    if (m.op == "pause") {
        mediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PAUSE)
        return LocalReply("Đã tạm dừng nhạc.")
    }
    mediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PLAY)
    delay(900)
    val playing = (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager).isMusicActive
    return LocalReply(if (playing) "Đang phát nhạc." else "Mình đã gửi lệnh phát. Nếu chưa có tiếng, bạn mở ứng dụng nhạc một lần rồi thử lại nhé.")
}

private fun hotspot(ctx: Context): LocalReply {
    val page = Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.TetherSettings"))
    if (!open(ctx, page, Intent(Settings.ACTION_WIRELESS_SETTINGS))) throw LocalError("Máy này không cho mở cài đặt Điểm phát Wi-Fi.")
    return LocalReply("Đã mở cài đặt Điểm phát Wi-Fi, bạn gạt công tắc nhé.", opened = true)
}

/** Nhóm 7, 9 và 10: nhạc, tình trạng máy, điểm phát, tính nhanh, mở ứng dụng. */
internal val toolActions: Map<String, LocalHandler> = mapOf(
    "61" to { m, ctx -> music(m, ctx) },
    "62" to { m, ctx ->
        mediaKey(ctx, if (m.op == "next") KeyEvent.KEYCODE_MEDIA_NEXT else KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        LocalReply(if (m.op == "next") "Đã chuyển sang bài tiếp theo." else "Đã quay lại bài trước.")
    },
    "88" to { _, ctx -> hotspot(ctx) },
    "90" to { m, ctx -> status(m, ctx) },
    "99" to { m, _ -> LocalReply(if (m.op == "convert") m.args.getValue("out") else "${m.args["expr"]} = ${m.args["out"]}") },
    "171" to { m, ctx ->
        val app = m.args.getValue("app")
        if (!AgentRuntime.launchApp(ctx, app)) throw HandOver()
        LocalReply("Đã mở $app.", opened = true)
    },
)
