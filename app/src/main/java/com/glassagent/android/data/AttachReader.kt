package com.glassagent.android.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Base64
import com.glassagent.android.ai.DocText
import com.glassagent.android.ui.ImageUtil
import java.io.ByteArrayOutputStream
import java.io.File

/** Tệp đã đọc xong, chờ gửi kèm câu hỏi: phần chữ, và ảnh từng trang khi tệp không có chữ để đọc. */
data class Attached(val name: String, val text: String = "", val images: List<String> = emptyList())

class UnreadableFile(message: String) : Exception(message)

/** Đọc tệp người dùng chọn từ trình chọn tệp. Chạy ngoài luồng giao diện. */
object AttachReader {
    private const val MAX_BYTES = 25L * 1024 * 1024
    private const val TEXT_PAGES = 25
    /** PDF dạng ảnh: gửi hình của các trang đầu cho model đọc được ảnh. */
    private const val IMAGE_PAGES = 6
    private const val PAGE_SIDE = 1280

    fun read(ctx: Context, uri: Uri): Attached {
        val (name, size) = describe(ctx, uri)
        if (size > MAX_BYTES) throw UnreadableFile("$name lớn hơn 25 MB, Lumi chưa đọc được.")
        val type = ctx.contentResolver.getType(uri).orEmpty()
        if (type.startsWith("image/")) {
            return Attached(name, images = listOf(ImageUtil.uriToBase64(ctx, uri) ?: throw UnreadableFile("Không mở được ảnh $name.")))
        }
        val found = try {
            if (type == "application/pdf" || name.endsWith(".pdf", true)) pdf(ctx, uri, name)
            else ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let { DocText.read(name, it) }?.let { Attached(name, it) }
        } catch (e: Exception) {
            throw UnreadableFile("Không mở được $name. Tệp có thể bị hỏng hoặc có mật khẩu.")
        }
        if (found == null || found.text.isBlank() && found.images.isEmpty()) throw UnreadableFile("Lumi chưa đọc được $name. Hãy thử PDF, Word, Excel, PowerPoint hoặc tệp văn bản.")
        return found
    }

    private fun describe(ctx: Context, uri: Uri): Pair<String, Long> =
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) (c.getString(0) ?: "tệp") to (if (c.isNull(1)) 0L else c.getLong(1)) else null
        } ?: ((uri.lastPathSegment ?: "tệp").substringAfterLast('/') to 0L)

    private fun pdf(ctx: Context, uri: Uri, name: String): Attached {
        // PdfRenderer cần một tệp tua tới lui được, nhiều nơi lưu trữ trên mạng không cho nên chép tạm vào máy.
        val copy = File.createTempFile("attach", ".pdf", ctx.cacheDir)
        try {
            ctx.contentResolver.openInputStream(uri)!!.use { from -> copy.outputStream().use(from::copyTo) }
            ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { doc ->
                    if (Build.VERSION.SDK_INT >= 35) {
                        val text = (0 until minOf(doc.pageCount, TEXT_PAGES)).joinToString("\n\n") { i ->
                            doc.openPage(i).use { page -> page.textContents.joinToString("\n") { it.text } }
                        }
                        if (text.isNotBlank()) return Attached(name, DocText.clip(text))
                    }
                    return Attached(name, images = (0 until minOf(doc.pageCount, IMAGE_PAGES)).map { i -> doc.openPage(i).use(::picture) })
                }
            }
        } finally {
            copy.delete()
        }
    }

    private fun picture(page: PdfRenderer.Page): String {
        val k = PAGE_SIDE.toFloat() / maxOf(page.width, page.height)
        val bmp = Bitmap.createBitmap((page.width * k).toInt().coerceAtLeast(1), (page.height * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
        bmp.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
