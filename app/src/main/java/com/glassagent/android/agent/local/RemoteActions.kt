package com.glassagent.android.agent.local

import android.content.Context
import android.util.Base64
import com.glassagent.android.bridge.MediaSaver
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.data.AppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Nhóm 19: điều khiển máy tính từ điện thoại. Điện thoại gửi đúng câu lệnh mà bộ lệnh tại máy của PC hiểu,
 * nên PC tự kiểm tra an toàn và không câu nào chuyển cho AI. test_local_two_hundred.py kiểm tra các câu này.
 */
private fun loud(m: LocalMatch): String = when (m.op) {
    "set" -> "đặt âm lượng ${m.args["n"]}%"
    "up" -> "tăng âm lượng" + (m.args["n"]?.let { " thêm $it%" } ?: "")
    "down" -> "giảm âm lượng" + (m.args["n"]?.let { " $it%" } ?: "")
    "mute" -> "tắt tiếng"
    else -> "bật tiếng"
}

/** Ảnh máy tính gửi kèm, cất vào thư viện để xem lại và vẽ ngay trong khung chat. */
private suspend fun screen(ctx: Context): LocalReply {
    val r = pcReply("chụp màn hình gửi về điện thoại")
    if (r.image.isEmpty()) throw LocalError("Máy tính không gửi được ảnh màn hình. Bạn kiểm tra máy tính đã nối bằng mã QR mới chưa nhé.")
    return withContext(Dispatchers.IO) {
        val raw = try {
            Base64.decode(r.image, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            throw LocalError("Ảnh máy tính gửi về bị hỏng.")
        }
        val file = File(File(ctx.filesDir, "images").apply { mkdirs() }, "pc_${System.currentTimeMillis()}.jpg").apply { writeBytes(raw) }
        val name = "Màn hình máy tính ${Storage.stamp()}.jpg"
        val sink = MediaSaver.open(ctx, name, "image/jpeg")
        try {
            sink.out.write(raw)
            sink.commit()?.let { made -> Undo.push("Xem màn hình máy tính") { ctx.contentResolver.delete(made, null, null) } }
        } catch (e: Throwable) {
            sink.abort()
            throw e
        }
        LocalReply("${r.message}\nĐã lưu vào Ảnh/GlassAgent/$name", image = file.absolutePath)
    }
}

private suspend fun said(phrase: String) = LocalReply(askPc(phrase))

internal val remoteActions: Map<String, LocalHandler> = mapOf(
    "181" to { m, _ -> said(if (m.op == "pause") "tạm dừng nhạc" else "phát nhạc") },
    "182" to { m, _ -> said(loud(m)) },
    "183" to { _, _ -> said("tắt màn hình") },
    "185" to { _, ctx -> screen(ctx) },
    "186" to { m, _ -> said("mở dự án ${m.args["text"].orEmpty()}".trim()) },
    "187" to { m, _ -> said(if (m.op == "next") "slide tiếp theo" else "slide trước") },
    "188" to { m, _ -> said(if (m.op == "on") "tắt micro" else "bật micro") },
    "189" to { m, _ -> said(if (m.op == "pause") "tạm dừng agent" else "tiếp tục agent") },
    "190" to { _, _ -> said("khám máy tính") },
)

internal val remotePlans: Map<String, LocalPlanner> = mapOf(
    "184" to { m, _ ->
        needPc()
        if (m.op == "off") Plan("") { said("hủy tắt máy tính") }
        else {
            val seconds = m.args.getValue("sec").toInt()
            if (seconds !in 60..24 * 3600) throw LocalError("Bạn hẹn từ 1 phút đến 24 giờ nhé.")
            val length = LocalClock.spokenLength(seconds)
            Plan("Tắt ${PcBridge.pcName.ifBlank { "máy tính" }} sau $length. Tới giờ Windows đóng hết ứng dụng, việc chưa lưu sẽ mất.") {
                // Điện thoại vừa hỏi rồi nên không bắt ra tận máy tính bấm lần nữa. Đã tắt hỏi trên điện thoại thì máy tính vẫn tự hỏi.
                LocalReply(pcReply("tắt máy tính sau $length", allowed = AppState.riskOrange.value).message)
            }
        }
    },
)
