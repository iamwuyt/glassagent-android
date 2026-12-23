package com.glassagent.android.agent.local

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import com.glassagent.android.agent.RunLog
import com.glassagent.android.data.AppState
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.ui.lumi.AppLock

private fun clearClipboard(ctx: Context): LocalReply {
    val old = runCatching { Clips.read(ctx) }.getOrDefault("")
    Clips.wipe(ctx)
    Clips.forget(old)
    return LocalReply(if (old.isEmpty()) "Clipboard không còn chữ, mình đã dọn lại cho chắc." else "Đã xóa trắng clipboard.")
}

/** Android không cho ứng dụng tắt máy ảnh, và micro chỉ tắt được với cuộc gọi, nên phần còn lại mở đúng trang cho người dùng gạt. */
private fun eyesAndEars(ctx: Context): LocalReply {
    AppState.micToPc = false
    AppState.camToPc = false
    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val before = am.isMicrophoneMute
    am.isMicrophoneMute = true
    if (!before) Undo.push("Tắt micro") { am.isMicrophoneMute = false }
    val opened = open(ctx, Intent("android.settings.PRIVACY_CONTROLS"), Intent(Settings.ACTION_PRIVACY_SETTINGS))
    return LocalReply(
        "Đã tắt micro trong cuộc gọi và ngừng gửi hình, tiếng sang máy tính. Android không cho ứng dụng tắt hẳn máy ảnh và micro của máy" +
            if (opened) ", nên mình mở sẵn trang Quyền riêng tư, bạn gạt tắt \"Truy cập máy ảnh\" và \"Truy cập micrô\" nhé." else ", bạn kéo bảng cài đặt nhanh xuống để tắt hai công tắc đó nhé.",
        opened,
    )
}

private suspend fun lock(m: LocalMatch, ctx: Context): LocalReply {
    val on = m.op == "on"
    if (AppState.appLock.value == on) return LocalReply(if (on) "GlassAgent đang được khóa rồi." else "GlassAgent đang không khóa.")
    if (on) {
        if (!AppLock.ready(ctx)) {
            open(ctx, Intent(Settings.ACTION_SECURITY_SETTINGS))
            throw NeedsGrant("Máy này chưa đặt khóa màn hình. Mình đã mở trang Bảo mật, bạn cài vân tay, khuôn mặt hoặc mã PIN rồi thử lại nhé.")
        }
        AppState.appLock.set(true) // không ghi đường hoàn tác: gỡ khóa phải xác nhận lại
        return LocalReply("Từ lần mở app sau, GlassAgent hỏi vân tay, khuôn mặt hoặc mã khóa máy trước khi hiện nội dung. Khóa này che giao diện, không mã hóa tệp trên máy.")
    }
    if (!AppForeground.inApp.value) throw LocalError("Bạn mở GlassAgent rồi nói lại, mình cần xác nhận đúng là bạn trước khi bỏ khóa.")
    if (!AppLock.prove("Bỏ khóa GlassAgent")) throw LocalError("Chưa xác nhận được bạn nên mình giữ nguyên khóa.")
    AppState.appLock.set(false)
    return LocalReply("Đã bỏ khóa GlassAgent.")
}

private fun forgetCommands(ctx: Context): Plan {
    val logs = RunLog.count(ctx)
    return Plan(
        "Xóa $logs nhật ký chạy, 10 đoạn clipboard gần nhất và danh sách hoàn tác. Tin nhắn trong các cuộc trò chuyện vẫn còn. Việc này không hoàn tác được.",
    ) {
        RunLog.clear(ctx)
        Clips.forget()
        Undo.clear()
        LocalReply("Đã xóa $logs nhật ký chạy và danh sách clipboard.")
    }
}

private fun fleeting(m: LocalMatch): LocalReply {
    if (m.op == "off") return LocalReply(if (AppState.dropTemp()) "Đã xóa phiên tạm." else "Hiện không có phiên tạm nào.")
    AppState.startTemp()
    return LocalReply("Đã mở phiên tạm. Tin nhắn và nhật ký của phiên này bị xóa khi bạn đóng app.")
}

/** Nhóm 42: riêng tư. Che, khóa và xóa dấu vết ngay trên máy này. */
internal val privacyActions: Map<String, LocalHandler> = mapOf(
    "411" to { _, ctx -> clearClipboard(ctx) },
    "413" to { _, ctx -> eyesAndEars(ctx) },
    "415" to { m, ctx -> lock(m, ctx) },
    "417" to { m, _ -> fleeting(m) },
)

internal val privacyPlans: Map<String, LocalPlanner> = mapOf("416" to { _, ctx -> forgetCommands(ctx) })
