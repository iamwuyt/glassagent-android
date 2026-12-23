package com.glassagent.android.agent.local

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

private const val MAX_PAGES = 1000
private const val MAX_TEXT = 20 * 1024 * 1024

/** Mở một tệp PDF. Dùng tệp tạm thay vì bộ nhớ để tệp lớn không làm app bị đóng. */
private fun <T> pdf(ctx: Context, uri: Uri, job: (PDDocument) -> T): T {
    PDFBoxResourceLoader.init(ctx)
    val name = Storage.nameOf(ctx, uri)
    val from = ctx.contentResolver.openInputStream(uri) ?: throw LocalError("Không đọc được \"$name\".")
    val doc = try {
        from.use { PDDocument.load(it, MemoryUsageSetting.setupTempFileOnly()) }
    } catch (_: InvalidPasswordException) {
        throw LocalError("\"$name\" đang khóa bằng mật khẩu, bạn mở khóa trước nhé.")
    } catch (_: IOException) {
        throw LocalError("\"$name\" không phải tệp PDF hoặc bị hỏng.")
    }
    return doc.use(job)
}

private fun stem(ctx: Context, uri: Uri) = Storage.nameOf(ctx, uri).substringBeforeLast('.').take(80)

private suspend fun <T> onePdf(ctx: Context, job: (Uri) -> T): T = PickActivity.use(ctx, Pick.PDFS) { uris ->
    if (uris.size > 1) throw LocalError("Việc này mình làm từng tệp một, bạn chọn một tệp PDF thôi nhé.")
    job(uris[0])
}

private fun keepPdf(ctx: Context, label: String, name: String, doc: PDDocument): Storage.Saved =
    Storage.save(ctx, name, "application/pdf") { doc.save(it) }.also { saved -> Undo.push(label) { saved.delete() } }

private suspend fun merge(ctx: Context): LocalReply = PickActivity.use(ctx, Pick.PDFS) { uris ->
    if (uris.size < 2) throw LocalError("Bạn chọn từ hai tệp PDF trở lên để gộp nhé.")
    val sorted = uris.sortedWith(compareBy(LocalFiles.NATURAL) { Storage.nameOf(ctx, it) })
    val name = "Gộp ${Storage.stamp()}.pdf"
    PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { out ->
        val tool = PDFMergerUtility()
        // Trang trong tệp gộp còn dùng dữ liệu của tệp gốc nên phải lưu xong mới đóng các tệp gốc.
        fun add(i: Int) {
            if (i < sorted.size) return pdf(ctx, sorted[i]) {
                tool.appendDocument(out, it)
                add(i + 1)
            }
            keepPdf(ctx, "Gộp tệp PDF", name, out)
        }
        add(0)
        LocalReply("Đã gộp ${sorted.size} tệp thành ${Storage.SHOWN}/$name, ${out.numberOfPages} trang, xếp theo tên tệp.")
    }
}

private suspend fun split(m: LocalMatch, ctx: Context): LocalReply = onePdf(ctx) { uri ->
    pdf(ctx, uri) { doc ->
        val total = doc.numberOfPages
        val base = stem(ctx, uri)
        if (m.op == "all") {
            if (total < 2) throw LocalError("Tệp này chỉ có một trang.")
            if (total > MAX_PAGES) throw LocalError("Tệp có $total trang, mình chỉ tách tối đa $MAX_PAGES trang một lần.")
            val name = "$base tách trang.zip"
            val saved = Storage.save(ctx, name, "application/zip") { out ->
                val zip = ZipOutputStream(out)
                for (i in 0 until total) PDDocument().use { one ->
                    one.importPage(doc.getPage(i))
                    zip.putNextEntry(ZipEntry("$base trang ${(i + 1).toString().padStart(total.toString().length, '0')}.pdf"))
                    one.save(object : java.io.FilterOutputStream(zip) {
                        override fun write(b: ByteArray, off: Int, len: Int) = zip.write(b, off, len)
                        override fun close() = flush()
                    })
                    zip.closeEntry()
                }
                zip.finish()
            }
            Undo.push("Tách trang PDF") { saved.delete() }
            return@pdf LocalReply("Đã tách $total trang, mỗi trang một tệp, gói trong ${Storage.SHOWN}/$name")
        }
        val first = m.args.getValue("first").toInt()
        val last = (m.args["last"] ?: m.args.getValue("first")).toInt()
        if (first > last || last > total) throw LocalError("Tệp này có $total trang, bạn chọn lại số trang nhé.")
        PDDocument().use { out ->
            for (i in first - 1 until last) out.importPage(doc.getPage(i))
            val name = "$base trang ${if (first == last) "$first" else "$first-$last"}.pdf"
            keepPdf(ctx, "Tách trang PDF", name, out)
            LocalReply("Đã tách ${last - first + 1} trang ra ${Storage.SHOWN}/$name. Tệp gốc giữ nguyên.")
        }
    }
}

private suspend fun rotate(m: LocalMatch, ctx: Context): LocalReply = onePdf(ctx) { uri ->
    pdf(ctx, uri) { doc ->
        val turn = m.args.getValue("deg").toInt()
        val only = m.args["first"]?.toInt()
        if (only != null && only > doc.numberOfPages) throw LocalError("Tệp này chỉ có ${doc.numberOfPages} trang.")
        for (i in 0 until doc.numberOfPages) if (only == null || i == only - 1) doc.getPage(i).let { it.rotation = (it.rotation + turn) % 360 }
        val name = "${stem(ctx, uri)} đã xoay.pdf"
        keepPdf(ctx, "Xoay trang PDF", name, doc)
        LocalReply("Đã xoay ${if (only == null) "${doc.numberOfPages} trang" else "trang $only"} $turn°, lưu thành ${Storage.SHOWN}/$name. Tệp gốc giữ nguyên.")
    }
}

private suspend fun info(ctx: Context): LocalReply = onePdf(ctx) { uri ->
    pdf(ctx, uri) { doc ->
        val about = doc.documentInformation
        val box = doc.getPage(0).mediaBox
        fun cm(points: Float) = LocalMath.pretty((points / 72 * 25.4 / 10 * 10).roundToInt() / 10.0)
        val made = about.creationDate?.let { LocalDateTime.ofInstant(it.toInstant(), ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm 'ngày' d/M/yyyy")) }
        LocalReply(
            listOfNotNull(
                "\"${Storage.nameOf(ctx, uri)}\" có ${doc.numberOfPages} trang, khổ ${cm(box.width)} x ${cm(box.height)} cm.",
                about.title?.takeIf { it.isNotBlank() }?.let { "Tiêu đề: $it." }, about.author?.takeIf { it.isNotBlank() }?.let { "Tác giả: $it." }, made?.let { "Tạo lúc $it." },
            ).joinToString("\n"),
        )
    }
}

/** Đọc tệp chữ, nhận UTF-8 có hoặc không có BOM và UTF-16 của Excel. */
private fun readText(ctx: Context, uri: Uri): String {
    val raw = ctx.contentResolver.openInputStream(uri)?.use { from ->
        val out = java.io.ByteArrayOutputStream()
        val part = ByteArray(64 * 1024)
        while (true) {
            val n = from.read(part)
            if (n < 0) break
            if (out.size() + n > MAX_TEXT) throw LocalError("Tệp nặng quá, mình chỉ đọc tệp chữ dưới 20 MB.")
            out.write(part, 0, n)
        }
        out.toByteArray()
    } ?: throw LocalError("Không đọc được tệp này.")
    if (raw.size > 1 && (raw[0].toInt() and 0xFF) + (raw[1].toInt() and 0xFF) == 0xFF + 0xFE) return String(raw, Charsets.UTF_16)
    return try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString()
    } catch (_: CharacterCodingException) {
        throw LocalError("Tệp này không phải tệp chữ hoặc dùng bảng mã cũ. Bạn lưu lại dạng CSV UTF-8 rồi thử lại nhé.")
    }
}

private suspend fun dropRepeats(m: LocalMatch, ctx: Context): LocalReply {
    fun gone(old: String, new: String) = old.split("\n").size - new.split("\n").size
    if (m.op == "clip") {
        val old = Clips.read(ctx)
        val new = LocalText.uniqueLines(old)
        return swap(ctx, "Lọc dòng trùng", "Đã bỏ ${gone(old, new)} dòng trùng, sẵn sàng để dán:", "Đoạn vừa copy không có dòng nào trùng.") { new }
    }
    return PickActivity.use(ctx, Pick.FILES) { uris ->
        val name = Storage.nameOf(ctx, uris[0])
        val kind = name.substringAfterLast('.', "").lowercase()
        if (kind !in listOf("csv", "txt", "tsv")) throw LocalError("Trên điện thoại mình lọc được tệp .csv, .tsv và .txt. Tệp Excel bạn nhờ máy tính nhé.")
        val old = readText(ctx, uris[0])
        // Ô có xuống dòng bên trong dấu nháy thì cắt theo dòng sẽ hỏng bảng.
        if (old.split("\n").any { line -> line.count { it == '"' } % 2 != 0 }) throw LocalError("Bảng này có ô nhiều dòng, bạn nhờ máy tính lọc để không hỏng dữ liệu nhé.")
        val new = LocalText.uniqueLines(old)
        val n = gone(old.replace("\r\n", "\n"), new)
        if (n == 0) return@use LocalReply("\"$name\" không có dòng nào trùng.")
        val out = "${name.substringBeforeLast('.')} đã lọc.$kind"
        val saved = Storage.save(ctx, out, "text/plain") { it.write(((if (old.startsWith("\uFEFF")) "" else "\uFEFF") + new).toByteArray()) }
        Undo.push("Lọc dòng trùng") { saved.delete() }
        LocalReply("Đã bỏ $n dòng trùng, lưu thành ${Storage.SHOWN}/$out. Tệp gốc giữ nguyên.")
    }
}

private fun coded(m: LocalMatch, ctx: Context): LocalReply {
    val bad = LocalError(if (m.op == "dec64") "Đoạn vừa copy không phải Base64 của một đoạn chữ." else "Đoạn vừa copy có mã URL bị hỏng.")
    val done = mapOf("enc64" to "Đã mã hóa Base64", "dec64" to "Đã giải mã Base64", "encurl" to "Đã mã hóa URL", "decurl" to "Đã giải mã URL").getValue(m.op)
    return swap(ctx, "Mã hóa Base64 hoặc URL", "$done, sẵn sàng để dán:", "Đoạn vừa copy không có gì để đổi.") {
        when (m.op) {
            "enc64" -> LocalText.toBase64(it)
            "dec64" -> LocalText.fromBase64(it) ?: throw bad
            "encurl" -> LocalText.toUrl(it)
            else -> LocalText.fromUrl(it) ?: throw bad
        }
    }
}

private fun unix(m: LocalMatch, ctx: Context): LocalReply {
    val said = m.args["stamp"] ?: Clips.read(ctx)
    val seconds = LocalText.unixSeconds(said) ?: throw LocalError("Mốc Unix có 10 chữ số (giây) hoặc 13 chữ số (mili giây). Bạn copy đúng số đó rồi ra lệnh lại nhé.")
    val at = LocalDateTime.ofInstant(Instant.ofEpochMilli((seconds * 1000).toLong()), ZoneId.systemDefault())
    return LocalReply("${said.trim()} là ${at.format(DateTimeFormatter.ofPattern("HH:mm:ss"))}, ${LocalClock.weekday(at.toLocalDate()).lowercase()} ngày ${at.format(DateTimeFormatter.ofPattern("d/M/yyyy"))} (giờ của máy này).")
}

/** Nhóm 11 và 15: tài liệu PDF, bảng dữ liệu và công cụ cho người viết mã. */
internal val docActions: Map<String, LocalHandler> = mapOf(
    "101" to { _, ctx -> merge(ctx) },
    "102" to { m, ctx -> split(m, ctx) },
    "103" to { m, ctx -> rotate(m, ctx) },
    "106" to { m, ctx -> dropRepeats(m, ctx) },
    "107" to { m, ctx ->
        val down = m.op == "za"
        swap(ctx, "Sắp xếp dòng", "Đã xếp theo ${if (down) "Z đến A" else "A đến Z"}, sẵn sàng để dán:", "Các dòng đã đúng thứ tự rồi.") { LocalText.sortLines(it, down) }
    },
    "110" to { _, ctx -> info(ctx) },
    "142" to { _, ctx ->
        swap(ctx, "Định dạng JSON", "Đã xếp lại JSON cho dễ đọc, sẵn sàng để dán:", "JSON này đã gọn đẹp rồi.") {
            LocalText.json(it, pretty = true) ?: throw LocalError("Đoạn vừa copy không phải JSON đúng cú pháp.")
        }
    },
    "144" to { m, ctx -> coded(m, ctx) },
    "145" to { _, ctx ->
        val id = UUID.randomUUID().toString()
        Clips.write(ctx, id, "Tạo mã UUID")
        LocalReply("Đã tạo và chép mã $id")
    },
    "146" to { m, ctx -> unix(m, ctx) },
)
