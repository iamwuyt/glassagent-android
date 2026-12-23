package com.glassagent.android.agent.local

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaRouter2
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import com.glassagent.android.bridge.MediaSaver
import java.io.ByteArrayOutputStream

private const val PDF_EDGE = 2000
private const val ALBUM = "Ảnh/GlassAgent"

/** Android không cho ứng dụng tự đổi nơi phát tiếng của cả máy, chỉ mở được bảng chọn. */
private fun output(ctx: Context): LocalReply {
    val shown = Build.VERSION.SDK_INT >= 34 && runCatching { MediaRouter2.getInstance(ctx).showSystemOutputSwitcher() }.getOrDefault(false)
    if (!shown) {
        val pages = listOfNotNull(
            Intent(Settings.Panel.ACTION_VOLUME).takeIf { Build.VERSION.SDK_INT >= 29 }, Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
        )
        if (!open(ctx, *pages.toTypedArray())) throw LocalError("Máy này không cho mở bảng chọn nơi phát tiếng.")
    }
    return LocalReply("Android không cho ứng dụng tự đổi nơi phát tiếng. Mình đã mở sẵn bảng chọn, bạn chạm vào tai nghe hoặc loa muốn dùng nhé.", opened = true)
}

internal fun unread(n: Int) = if (n > 0) " Có $n ảnh bị hỏng nên mình bỏ qua." else ""

/** Làm bản mới của từng ảnh trong Ảnh/GlassAgent, ảnh gốc giữ nguyên. [kind] rỗng: giữ định dạng gốc. [change] sửa từng ảnh, [wrote] nhận cỡ tệp cũ và mới. */
internal suspend fun convert(
    ctx: Context, label: String, edge: Int, kind: String, tail: String = if (edge > 0) " ${edge}px" else "", quality: Int = 88,
    wrote: (Long, Long) -> Unit = { _, _ -> }, change: (Bitmap) -> Bitmap = { it },
): Pair<Int, Int> = PickActivity.use(ctx, Pick.IMAGES) { uris ->
    val made = ArrayList<Uri>()
    var done = 0
    var missed = 0
    for (uri in uris) {
        try {
            val bmp = Photos.load(ctx, uri, edge)
            val type = kind.ifEmpty { mapOf("image/png" to "png", "image/webp" to "webp")[ctx.contentResolver.getType(uri)] ?: "jpg" }
            val name = Storage.nameOf(ctx, uri).substringBeforeLast('.') + "$tail.$type"
            val sink = MediaSaver.open(ctx, name, if (type == "jpg") "image/jpeg" else "image/$type")
            try {
                val new = change(bmp)
                Photos.write(new, type, sink.out, quality)
                if (new !== bmp) new.recycle()
                sink.commit()?.let {
                    made += it
                    wrote(Photos.bytes(ctx, uri), Photos.bytes(ctx, it))
                }
                done++
            } catch (e: Throwable) {
                sink.abort()
                throw e
            } finally {
                bmp.recycle()
            }
        } catch (_: java.io.IOException) {
            missed++
        } catch (_: OutOfMemoryError) {
            missed++
        }
    }
    if (done == 0) throw LocalError("Không đọc được ảnh nào.")
    Undo.push(label) { made.forEach { ctx.contentResolver.delete(it, null, null) } }
    done to missed
}

private suspend fun toPdf(ctx: Context): LocalReply = PickActivity.use(ctx, Pick.IMAGES) { uris ->
    var pages = 0
    var missed = 0
    val name = "Ảnh ghép ${Storage.stamp()}.pdf"
    val saved = Storage.save(ctx, name, "application/pdf") { out ->
        val book = JpegPdf(out)
        // Từng trang một để nhiều ảnh lớn không chiếm hết bộ nhớ.
        for (uri in uris) {
            try {
                val bmp = Photos.load(ctx, uri, PDF_EDGE)
                val jpeg = ByteArrayOutputStream().also { Photos.writeJpeg(bmp, it, 82) }.toByteArray()
                book.add(jpeg, bmp.width, bmp.height)
                bmp.recycle()
                pages++
            } catch (_: java.io.IOException) {
                missed++
            } catch (_: OutOfMemoryError) {
                missed++
            }
        }
        if (pages == 0) throw LocalError("Không đọc được ảnh nào.")
        book.finish()
    }
    Undo.push("Ghép ảnh thành PDF") { saved.delete() }
    LocalReply("Đã ghép $pages ảnh thành ${Storage.SHOWN}/$name (${LocalFiles.size(saved.size)}).${unread(missed)}")
}

private suspend fun scan(ctx: Context): LocalReply = try {
    PickActivity.use(ctx, Pick.SCAN) { uris ->
        val name = "Quét tài liệu ${Storage.stamp()}.pdf"
        val saved = Storage.save(ctx, name, "application/pdf") { out -> ctx.contentResolver.openInputStream(uris[0])?.use { it.copyTo(out) } ?: throw LocalError("Không đọc được bản quét.") }
        Undo.push("Quét tài liệu") { saved.delete() }
        LocalReply("Đã lưu bản quét vào ${Storage.SHOWN}/$name (${LocalFiles.size(saved.size)}).")
    }
} catch (_: NoScanner) {
    if (!open(ctx, Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))) throw LocalError("Máy này không có trình quét giấy tờ của Google.")
    LocalReply("Máy này không có trình quét giấy tờ của Google. Mình đã mở máy ảnh, bạn chụp xong nói \"ghép ảnh thành PDF\" nhé.", opened = true)
}

/** Nhóm 7 (63 đến 69): nơi phát tiếng, ảnh, ghi âm, quét giấy tờ. */
internal val mediaActions: Map<String, LocalHandler> = mapOf(
    "63" to { _, ctx -> output(ctx) },
    "64" to { m, ctx ->
        val edge = m.args.getValue("px").toInt().coerceAtLeast(16)
        val (done, missed) = convert(ctx, "Thu nhỏ ảnh", edge, "")
        LocalReply("Đã thu nhỏ $done ảnh về cạnh dài ${edge}px, để ở $ALBUM. Ảnh gốc giữ nguyên.${unread(missed)}")
    },
    "65" to { m, ctx ->
        val (done, missed) = convert(ctx, "Đổi định dạng ảnh", 0, m.op)
        LocalReply("Đã đổi $done ảnh sang ${m.op.uppercase()}, để ở $ALBUM. Ảnh gốc giữ nguyên.${unread(missed)}")
    },
    "66" to { _, ctx -> toPdf(ctx) },
    "68" to { m, ctx -> if (m.op == "start") MemoService.begin(ctx) else MemoService.finish(ctx) },
    "69" to { _, ctx -> scan(ctx) },
)
