package com.glassagent.android.agent.local

import android.app.ActivityManager
import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.bridge.Peer
import com.glassagent.android.data.AppState
import com.glassagent.android.overlay.MiniBarService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.roundToInt

internal typealias Step = suspend (Context) -> LocalReply

private val MEETING = listOf("Zoom", "Google Meet", "Meet", "Microsoft Teams", "Teams")

private fun step(id: String, op: String = "", vararg args: Pair<String, String>): Step = { ctx ->
    LocalActionRegistry.handlers.getValue(id)(LocalMatch(id, LocalActionRegistry.router.names.getValue(id), "green", op, mapOf(*args)), ctx)
}

/** Chạy lần lượt, bước hỏng không chặn bước sau. Hoàn tác một lần là trả lại cả chuỗi. */
internal suspend fun chain(ctx: Context, name: String, steps: List<Step>, head: String = ""): LocalReply {
    val start = Undo.snapshot()
    var opened = false
    val done = steps.map { one ->
        try {
            LocalActionRegistry.call(ctx, name) { one(ctx) }.also { opened = opened || it.opened }.text
        } catch (_: HandOver) {
            "Chưa làm được: không tìm thấy ứng dụng."
        } catch (e: NeedsGrant) {
            opened = true
            e.message.orEmpty()
        } catch (e: LocalError) {
            "Chưa làm được: ${e.message}"
        }
    }
    Undo.merge(start, name)
    return LocalReply((listOf(head).filter { it.isNotEmpty() } + done.mapIndexed { i, t -> "${i + 1}. $t" }).joinToString("\n"), opened)
}

private suspend fun startDay(m: LocalMatch, ctx: Context): LocalReply {
    if (m.op == "save") {
        AppState.workApp.set(m.args.getValue("app").take(80))
        return LocalReply("Đã nhớ ứng dụng làm việc của bạn là ${AppState.workApp.value}. Mỗi lần nói \"bắt đầu ngày mới\" mình sẽ mở nó.")
    }
    val app = AppState.workApp.value
    val steps = listOf(step("08", "light"), step("49")) + if (app.isEmpty()) emptyList() else listOf(step("171", "", "app" to app))
    val r = chain(ctx, m.name, steps, "Chúc bạn ngày mới tốt lành.")
    return if (app.isEmpty()) LocalReply(r.text + "\nMuốn mở thêm ứng dụng làm việc, bạn gõ một lần, ví dụ: \"app làm việc là Google Sheets\".", r.opened) else r
}

private suspend fun focus(m: LocalMatch, ctx: Context): LocalReply {
    val r = chain(ctx, m.name, listOf(step("41", "", "sec" to m.args.getValue("sec"), "what" to "focus"), step("04", "on")))
    if (Settings.canDrawOverlays(ctx)) runCatching { MiniBarService.show(ctx) }
    return r
}

private suspend fun meeting(m: LocalMatch, ctx: Context): LocalReply = chain(
    ctx, m.name,
    listOf(
        step("04", "on"),
        { c ->
            val muted = (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).isMicrophoneMute
            LocalReply(if (muted) "Micro của máy đang bị tắt tiếng, bạn nhớ bật lại trước khi phát biểu." else "Micro của máy đang sẵn sàng.")
        },
        { c ->
            val app = MEETING.firstOrNull { AgentRuntime.launchApp(c, it) }
            if (app == null && !open(c, web("https://meet.google.com"))) throw LocalError("không tìm thấy ứng dụng họp nào.")
            LocalReply("Đã mở ${app ?: "Google Meet"}.", opened = true)
        },
    ),
)

private suspend fun lunch(m: LocalMatch, ctx: Context): LocalReply {
    val sec = m.args.getValue("sec").toInt()
    val alarm: Step = { c ->
        LocalTimers.add(c, "alarm", "Hết giờ nghỉ trưa", System.currentTimeMillis() + sec * 1000L)
        LocalReply("Mình gọi bạn dậy sau ${LocalClock.spokenLength(sec)}, chuông báo thức vẫn kêu dù đang tắt tiếng.")
    }
    val pc: Step = {
        if (PcBridge.tell("tắt màn hình", PcBridge.peers.filter { it.id == Peer.PC }) == 0) throw LocalError("máy tính chưa nhận lệnh tắt màn hình.")
        LocalReply("Đã nhờ máy tính tắt màn hình.")
    }
    return chain(ctx, m.name, listOf(alarm, step("02", "on")) + if (PcBridge.connected) listOf(pc) else emptyList())
}

private suspend fun night(m: LocalMatch, ctx: Context): LocalReply {
    val on = m.op == "on"
    return chain(ctx, m.name, listOf(step("08", if (on) "dark" else "light"), step("03", if (on) "down" else "up", "n" to "25"), step("04", m.op)))
}

private suspend fun savePower(m: LocalMatch, ctx: Context): LocalReply {
    val glass = AppState.glassMode.value == "liquid"
    return chain(ctx, m.name, listOfNotNull(if (glass) step("08", "light") else null, step("03", "set", "n" to "30"), step("10", "on")))
}

private fun internet(): String {
    for (host in listOf("1.1.1.1", "8.8.8.8")) {
        val from = System.nanoTime()
        try {
            Socket().use { it.connect(InetSocketAddress(host, 443), 1_500) }
            return "Internet phản hồi sau ${(System.nanoTime() - from) / 1_000_000} ms"
        } catch (_: Exception) {
            continue
        }
    }
    return "Không ra được Internet"
}

private suspend fun health(ctx: Context): LocalReply {
    val mem = ActivityManager.MemoryInfo().also { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
    val used = if (mem.totalMem > 0) ((mem.totalMem - mem.availMem) * 100.0 / mem.totalMem).roundToInt() else 0
    val lines = listOf("RAM đang dùng $used% của ${(mem.totalMem / 1e9).roundToInt()} GB", disk(), battery(ctx), withContext(Dispatchers.IO) { internet() })
    val lan = latency()
    return LocalReply(lines.joinToString("\n") { "$it." } + (if (lan.isEmpty()) "" else "\nMáy đang nối:\n$lan") + "\nAndroid không cho ứng dụng xem mức dùng CPU.")
}

/** Nhóm 10 (91 đến 100): chuỗi việc, khám máy và hoàn tác. Tính nhanh (99) nằm ở ToolActions. */
internal val macroActions: Map<String, LocalHandler> = mapOf(
    "91" to { m, ctx -> startDay(m, ctx) },
    "92" to { m, ctx -> focus(m, ctx) },
    "93" to { m, ctx -> meeting(m, ctx) },
    "94" to { m, ctx -> lunch(m, ctx) },
    "96" to { m, ctx -> night(m, ctx) },
    "97" to { m, ctx -> savePower(m, ctx) },
    "98" to { _, ctx -> health(ctx) },
    "100" to { _, _ -> Undo.last() },
)
