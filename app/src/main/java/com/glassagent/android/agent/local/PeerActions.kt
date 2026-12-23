package com.glassagent.android.agent.local

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.glassagent.android.agent.NoticeService
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.bridge.PcFiles
import com.glassagent.android.data.AppState

private const val MIRROR = "Đưa thông báo lên máy tính"

private suspend fun mirror(m: LocalMatch, ctx: Context): Plan {
    if (m.op == "off") return Plan("") {
        val was = AppState.noticeToPc.value
        AppState.noticeToPc.set(false)
        LocalReply(if (was) "Đã ngừng gửi thông báo sang máy tính." else "Điện thoại đang không gửi thông báo sang máy tính.")
    }
    return Plan("Gửi tên ứng dụng, tiêu đề và nội dung thông báo mới của điện thoại này sang máy tính đã ghép, chỉ trong mạng nhà. Người ngồi cạnh máy tính có thể đọc được. Tin có mã xác minh thì không gửi.") {
        NoticeService.quietUntil = 0
        val was = AppState.noticeToPc.value
        AppState.noticeToPc.set(true)
        if (!was) Undo.push(MIRROR) { AppState.noticeToPc.set(false) }
        if (!NoticeService.granted(ctx)) {
            open(ctx, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            throw NeedsGrant("Bạn bật Truy cập thông báo cho GlassAgent ở trang vừa mở là xong. Máy tính cần bật hiện thông báo điện thoại: nói \"đưa thông báo điện thoại lên máy tính\" trên máy tính.")
        }
        LocalReply("Thông báo mới của điện thoại sẽ hiện ở góc màn hình máy tính." + if (PcBridge.connected) "" else " Hiện chưa nối máy tính nên mình bắt đầu gửi khi nối xong.")
    }
}

private fun hush(m: LocalMatch): LocalReply {
    if (!AppState.noticeToPc.value) throw LocalError("Bạn chưa bật đưa thông báo lên máy tính nên không có gì để tạm dừng.")
    val before = NoticeService.quietUntil
    Undo.push("Tạm dừng gửi thông báo") { NoticeService.quietUntil = before }
    if (m.op == "resume") {
        NoticeService.quietUntil = 0
        return LocalReply("Điện thoại gửi lại thông báo sang máy tính rồi.")
    }
    val sec = m.args.getValue("sec").toInt()
    NoticeService.quietUntil = System.currentTimeMillis() + sec * 1000L
    return LocalReply("Tạm không gửi thông báo sang máy tính trong ${LocalClock.spokenLength(sec)}.")
}

private suspend fun focusTogether(m: LocalMatch, ctx: Context): LocalReply {
    val sec = m.args.getValue("sec")
    val here = LocalActionRegistry.handlers.getValue("41")(LocalMatch("41", m.name, "green", "", mapOf("sec" to sec, "what" to "focus")), ctx)
    return LocalReply(here.text + also(PcBridge.tell("tập trung ${LocalClock.spokenLength(sec.toInt())}")))
}

/** Giữ bản quét trong Tài liệu rồi gửi, vì tệp tạm của máy quét bị dọn ngay khi quét xong. */
private suspend fun scanToPc(ctx: Context): LocalReply {
    needPc()
    return try {
        PickActivity.use(ctx, Pick.SCAN) { uris ->
            val name = "Quét tài liệu ${Storage.stamp()}.pdf"
            val saved = Storage.save(ctx, name, "application/pdf") { out -> ctx.contentResolver.openInputStream(uris[0])?.use { it.copyTo(out) } ?: throw LocalError("Không đọc được bản quét.") }
            Undo.push("Quét tài liệu") { saved.delete() }
            PcFiles.send(ctx, listOf(saved.uri))
            LocalReply("Đang gửi bản quét sang máy tính (${LocalFiles.size(saved.size)}). Điện thoại vẫn giữ một bản ở ${Storage.shown("", name)}.")
        }
    } catch (_: NoScanner) {
        throw LocalError("Máy này không có trình quét giấy tờ của Google. Bạn chụp ảnh rồi nói \"gửi ảnh vừa chụp sang máy tính\" nhé.")
    }
}

private suspend fun speed(): LocalReply {
    needPc()
    val found = PcBridge.speed() ?: throw LocalError("Máy tính không trả lời khi đo. Bạn thử lại sau ít giây nhé.")
    return LocalReply("Tốc độ truyền thực tế với ${PcBridge.pcName.ifBlank { "máy tính" }}: ${LocalMath.pretty(Math.round(found / 1024 / 1024 * 10) / 10.0)} MB/s.")
}

private fun linkState(): LocalReply {
    if (!PcBridge.connected) {
        return LocalReply(
            if (PcBridge.connecting || PcBridge.wanted) "Đang nối lại với máy tính. ${PcBridge.statusMsg}".trim()
            else "Điện thoại chưa nối với máy tính. Mở Cài đặt, mục Kết nối PC để quét mã QR nhé.",
        )
    }
    val lock = if (PcBridge.secure) "Kết nối được mã hóa." else "Kết nối chưa mã hóa vì máy tính dùng bản cũ."
    return LocalReply("Đang nối với ${PcBridge.pcName.ifBlank { "máy tính" }}" + (if (PcBridge.address.isBlank()) "" else " (${PcBridge.address})") + ". $lock\n" + latency())
}

/** Nhóm 47: nhiều máy cùng nối qua mạng nhà. */
internal val peerActions: Map<String, LocalHandler> = mapOf(
    "466" to { m, _ -> hush(m) },
    "467" to { m, ctx -> focusTogether(m, ctx) },
    "468" to { _, ctx -> scanToPc(ctx) },
    "469" to { _, _ -> speed() },
    "486" to { _, _ -> linkState() },
)

internal val peerPlans: Map<String, LocalPlanner> = mapOf(
    "420" to netPlans.getValue("139"),
    "465" to { m, ctx -> mirror(m, ctx) },
)
