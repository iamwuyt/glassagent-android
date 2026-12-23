package com.glassagent.android.agent.local

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.glassagent.android.agent.local.LocalMath.fold
import com.glassagent.android.bridge.SharedFiles
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

private const val CARDS = "Từ vựng.csv"
private const val MAX_CARDS = 5000
private const val HARD = "x"
private const val PAGE_WIDE = 1240
private const val MAX_PDF = 200L shl 20
private val COLUMNS = listOf("Từ", "Nghĩa", "Khó", "Lần xem")
private val MEANS = Regex("\\s+(?:nghĩa là|là|=)\\s+", RegexOption.IGNORE_CASE)

private data class Card(val word: String, val means: String, val hard: Boolean = false, val seen: Int = 0)

/** Đọc CSV có ô bọc ngoặc kép. */
internal fun csvRows(text: String): List<List<String>> {
    val rows = ArrayList<List<String>>()
    var row = ArrayList<String>()
    val cell = StringBuilder()
    var quoted = false
    var i = 0
    fun endRow() {
        row += cell.toString()
        cell.clear()
        if (row.any { it.isNotEmpty() }) rows += row
        row = ArrayList()
    }
    while (i < text.length) {
        val c = text[i++]
        when {
            quoted && c == '"' && text.getOrNull(i) == '"' -> cell.append(text[i++])
            c == '"' && (quoted || cell.isEmpty()) -> quoted = !quoted
            quoted -> cell.append(c)
            c == ',' -> {
                row += cell.toString()
                cell.clear()
            }
            c == '\n' -> endRow()
            c != '\r' -> cell.append(c)
        }
    }
    endRow()
    return rows
}

private object Deck {
    /** Từ trên thẻ đang mở. */
    var shown = ""

    private fun paper(ctx: Context) = Storage.papers(ctx, CARDS).firstOrNull { it.folder.isEmpty() && it.name == CARDS }

    fun read(ctx: Context): List<Card> = paper(ctx)?.let { p ->
        csvRows(Storage.read(ctx, p).removePrefix("\uFEFF")).drop(1).map { it + listOf("", "", "") }.filter { it[0].isNotEmpty() }
            .map { Card(it[0], it[1], it[2].isNotBlank(), it[3].toIntOrNull() ?: 0) }
    }.orEmpty()

    fun table(cards: List<Card>) = "\uFEFF" + csvRow(COLUMNS) + cards.joinToString("") { csvRow(listOf(it.word, it.means, if (it.hard) HARD else "", it.seen.toString())) }

    fun save(ctx: Context, cards: List<Card>) {
        val old = paper(ctx)
        if (old != null) Storage.write(ctx, old, table(cards)) else Storage.save(ctx, CARDS, "text/csv") { it.write(table(cards).toByteArray()) }
    }

    fun need(ctx: Context) = read(ctx).ifEmpty { throw LocalError("Bạn chưa có thẻ từ nào. Ví dụ: \"thêm từ mới resilient là kiên cường\".") }
}

private fun cards(m: LocalMatch, ctx: Context): LocalReply {
    val found = Deck.need(ctx)
    if (m.op == "export") {
        val hard = found.filter { it.hard }.ifEmpty { throw LocalError("Chưa có từ nào được đánh dấu khó. Lúc ôn thẻ bạn nói \"từ này khó\" nhé.") }
        val name = "Từ khó ${LocalDate.now()}.csv"
        val saved = Storage.save(ctx, name, "text/csv") { it.write(Deck.table(hard).toByteArray()) }
        Undo.push("Xuất từ khó") { saved.delete() }
        return LocalReply("Đã xuất ${hard.size} từ khó vào ${Storage.shown("", name)}")
    }
    val here = found.firstOrNull { it.word == Deck.shown }
    if (m.op == "next") {
        // Từ khó được hỏi lại sớm hơn: coi như đã xem ít hơn ba lần.
        fun turn(c: Card) = c.seen - if (c.hard) 3 else 0
        val pool = found.filter { it !== here }.ifEmpty { found }
        val low = pool.minOf(::turn)
        val card = pool.filter { turn(it) == low }.random()
        Deck.save(ctx, found.map { if (it === card) it.copy(seen = it.seen + 1) else it })
        Deck.shown = card.word
        return LocalReply("${card.word}\nBạn thử nhớ nghĩa, rồi nói \"lật thẻ\" để xem.")
    }
    if (here == null) throw LocalError("Chưa có thẻ nào đang mở. Bạn nói \"thẻ tiếp theo\" trước nhé.")
    if (m.op == "flip") return LocalReply("${here.word}: ${here.means}")
    Deck.save(ctx, found.map { if (it === here) it.copy(hard = true) else it })
    return LocalReply("Đã đánh dấu \"${here.word}\" là từ khó, mình sẽ hỏi lại sớm hơn.")
}

private fun addCard(m: LocalMatch, ctx: Context): LocalReply {
    val parts = m.args.getValue("text").split(MEANS, 2).map { it.trim(' ', '.', '"', '\'') }
    if (parts.size < 2 || parts.any { it.isEmpty() }) throw LocalError("Bạn nói đủ từ và nghĩa, ví dụ: \"thêm từ mới resilient là kiên cường\".")
    val word = parts[0].take(120)
    val means = parts[1].take(500)
    val found = Deck.read(ctx)
    val old = found.firstOrNull { fold(it.word) == fold(word) }
    if (old == null && found.size >= MAX_CARDS) throw LocalError("Bộ thẻ đã có $MAX_CARDS từ, bạn xóa bớt trong tệp $CARDS nhé.")
    val new = if (old != null) found.map { if (it === old) it.copy(means = means) else it } else found + Card(word, means)
    Deck.save(ctx, new)
    Undo.push("Thêm từ mới") { Deck.save(ctx, found) }
    return LocalReply(if (old != null) "Đã sửa nghĩa của \"$word\" thành $means." else "Đã thêm \"$word\": $means. Bộ thẻ có ${new.size} từ.")
}

private fun bookPage(m: LocalMatch, ctx: Context): LocalReply {
    val now = DayBook.kept(ctx, "page") as? JSONObject
    if (m.op == "view") {
        if (now == null) throw LocalError("Bạn chưa lưu trang nào. Ví dụ: \"lưu trang sách 120\".")
        val day = LocalDate.parse(now.getString("day"))
        return LocalReply("Bạn đang đọc tới trang ${now.getInt("page")}" + now.optString("book").let { if (it.isEmpty()) "" else " của $it" } + ", lưu ngày %02d/%02d.".format(day.dayOfMonth, day.monthValue))
    }
    val page = m.args.getValue("first").toInt()
    val name = m.args["text"].orEmpty().trim().take(120).ifEmpty { now?.optString("book").orEmpty() }
    return DayBook.keep(
        ctx, "Lưu trang sách", "page", JSONObject().put("page", page).put("book", name).put("day", DayBook.today()),
        LocalReply("Đã nhớ trang $page" + if (name.isEmpty()) "." else " của $name."),
    )
}

/** Vẽ một trang PDF thành ảnh để đọc ngay trong khung chat. null nếu tệp không có trang đó hoặc có mật khẩu. */
private fun pagePicture(ctx: Context, pdf: File, page: Int): String? = runCatching {
    PdfRenderer(ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)).use { book ->
        if (page !in 1..book.pageCount) return null
        book.openPage(page - 1).use { sheet ->
            val bmp = Bitmap.createBitmap(PAGE_WIDE, PAGE_WIDE * sheet.height / sheet.width, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            sheet.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            val out = File(File(ctx.filesDir, "images").apply { mkdirs() }, "trang_${page}_${System.currentTimeMillis()}.jpg")
            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            out.path
        }
    }
}.getOrNull()

private suspend fun textbook(m: LocalMatch, ctx: Context): LocalReply {
    if (m.op == "save") {
        val page = m.args.getValue("first").toInt()
        return PickActivity.use(ctx, Pick.PDFS) { uris ->
            // Giữ một bản trong app, vì quyền đọc tệp người dùng chọn hết hạn khi trình chọn đóng.
            val dir = File(ctx.filesDir, "giao-trinh").apply { mkdirs() }
            val name = Storage.cleanName(Storage.nameOf(ctx, uris[0]).removeSuffix(".pdf")).ifEmpty { "Giáo trình" } + ".pdf"
            val file = File(dir, name)
            val size = ctx.contentResolver.openInputStream(uris[0])?.use { from -> file.outputStream().use { from.copyTo(it) } } ?: throw LocalError("Không đọc được tệp PDF này.")
            if (size > MAX_PDF) {
                file.delete()
                throw LocalError("Tệp PDF nặng hơn ${LocalFiles.size(MAX_PDF)} nên mình không giữ bản sao.")
            }
            dir.listFiles().orEmpty().filter { it != file }.forEach { it.delete() }
            DayBook.keep(ctx, "Nhớ trang PDF", "pdf", JSONObject().put("name", name).put("page", page), LocalReply("Đã nhớ trang $page của \"$name\". Nói \"mở lại giáo trình\" để đọc tiếp."))
        }
    }
    val now = DayBook.kept(ctx, "pdf") as? JSONObject ?: throw LocalError("Bạn nói một lần: \"nhớ giáo trình này trang 45\" rồi chọn tệp PDF nhé.")
    val file = File(ctx.filesDir, "giao-trinh/${now.getString("name")}")
    if (!file.isFile) throw LocalError("Không còn thấy tệp ${now.getString("name")}. Bạn lưu lại giúp mình nhé.")
    val page = now.getInt("page")
    val picture = pagePicture(ctx, file, page)
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(SharedFiles.uri(ctx, file), "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val opened = open(ctx, view)
    if (picture == null && !opened) throw LocalError("Máy chưa có ứng dụng nào đọc được PDF.")
    return LocalReply("Bạn đang học tới trang $page của \"${file.name}\"." + if (opened) " Android không cho mở thẳng đúng trang, nên bạn gõ số trang $page trong ứng dụng đọc PDF nhé." else "", opened, picture)
}

/** Nhóm 38: học từ vựng, đọc sách, bảng điểm. Thẻ từ nằm trong Tài liệu/GlassAgent/Từ vựng.csv, cùng dạng với PC. */
internal val studyActions: Map<String, LocalHandler> = mapOf(
    "371" to { m, ctx -> cards(m, ctx) },
    "372" to { m, ctx -> addCard(m, ctx) },
    "374" to { m, ctx -> bookPage(m, ctx) },
    "376" to { _, ctx ->
        LocalReply(LocalSums.gpa(Clips.read(ctx)) ?: throw LocalError("Mình chưa đọc được bảng điểm vừa copy. Mỗi dòng một môn, cuối dòng là số tín chỉ và điểm, ví dụ: \"Toán 3 8,5\"."))
    },
    "379" to { m, ctx -> textbook(m, ctx) },
)
