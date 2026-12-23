package com.glassagent.android.ai

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory

/**
 * Lấy chữ trong tệp đính kèm: Word, Excel, PowerPoint và mọi tệp văn bản. Trình bày giống bản PC (backend/file_analyzer.py)
 * và iPhone (GlassCore/DocText.swift). Không dùng gì của Android nên kiểm thử được trên JVM; PDF nằm ở data/AttachReader.kt.
 */
object DocText {
    const val MAX_CHARS = 14_000
    private const val MAX_ROWS = 120
    private const val MAX_SHEETS = 4
    /** Tệp nén nhỏ có thể bung ra rất lớn, nên chỉ đọc tới mức này cho mỗi phần. */
    private const val MAX_PART = 24 * 1024 * 1024

    /** null là loại tệp không có chữ để đọc. */
    fun read(name: String, bytes: ByteArray): String? = when (name.substringAfterLast('.', "").lowercase()) {
        "docx" -> docx(bytes)
        "xlsx" -> xlsx(bytes)
        "pptx" -> pptx(bytes)
        else -> plain(bytes)
    }?.let(::clip)

    fun clip(text: String): String =
        text.trim().let { if (it.length > MAX_CHARS) it.take(MAX_CHARS) + "\n...(đã rút gọn bớt phần cuối)" else it }

    /** Đoạn gửi kèm câu hỏi để AI biết phần nào là nội dung tệp. */
    fun block(name: String, text: String): String = "\n\n=== NỘI DUNG TỆP ĐÍNH KÈM ($name) ===\n$text\n=== HẾT TỆP ĐÍNH KÈM ==="

    private fun plain(bytes: ByteArray): String? = if (bytes.take(4096).any { it == 0.toByte() }) null else bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")

    private fun docx(bytes: ByteArray): String? {
        val out = StringBuilder()
        xml(parts(bytes) { it == "word/document.xml" }.values.firstOrNull() ?: return null, text = setOf("w:t")) { tag, _, text ->
            when (tag) {
                "w:t" -> out.append(text)
                "w:tab" -> out.append('\t')
                "w:p" -> out.append('\n')
            }
        }
        return out.lines().filter { it.isNotBlank() }.joinToString("\n")
    }

    private fun xlsx(bytes: ByteArray): String? {
        val parts = parts(bytes) { it == "xl/sharedStrings.xml" || it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
        val shared = ArrayList<String>()
        parts["xl/sharedStrings.xml"]?.let { data ->
            val item = StringBuilder()
            xml(data, text = setOf("t")) { tag, _, text ->
                if (tag == "t") item.append(text)
                if (tag == "si") { shared += item.toString(); item.clear() }
            }
        }
        val sheets = numbered(parts.keys - "xl/sharedStrings.xml").take(MAX_SHEETS).ifEmpty { return null }
        val out = ArrayList<String>()
        sheets.forEachIndexed { i, name ->
            out += "--- Sheet ${i + 1} ---"
            var row = ArrayList<String>()
            var cell = ""
            var rows = 0
            xml(parts.getValue(name), text = setOf("v", "t")) { tag, attrs, text ->
                when (tag) {
                    "v", "t" -> cell += text
                    "c" -> {
                        val word = if (attrs["t"] == "s") cell.toIntOrNull()?.let(shared::getOrNull) else null
                        row += (word ?: cell).trim()
                        cell = ""
                    }
                    "row" -> {
                        if (row.any { it.isNotEmpty() }) {
                            rows++
                            if (rows <= MAX_ROWS) out += row.joinToString(" | ") else if (rows == MAX_ROWS + 1) out += "...(đã rút gọn)"
                        }
                        row = ArrayList()
                    }
                }
            }
        }
        return out.joinToString("\n")
    }

    private fun pptx(bytes: ByteArray): String? {
        val parts = parts(bytes) { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }
        if (parts.isEmpty()) return null
        return numbered(parts.keys).mapIndexedNotNull { i, name ->
            val words = ArrayList<String>()
            xml(parts.getValue(name), text = setOf("a:t")) { tag, _, text -> if (tag == "a:t" && text.isNotBlank()) words += text.trim() }
            if (words.isEmpty()) null else "[Slide ${i + 1}] " + words.joinToString(" ")
        }.joinToString("\n")
    }

    private fun numbered(names: Collection<String>) = names.sortedBy { it.filter(Char::isDigit).toIntOrNull() ?: 0 }

    private fun parts(bytes: ByteArray, wanted: (String) -> Boolean): Map<String, ByteArray> {
        val out = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (!wanted(e.name)) continue
                val buf = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(64 * 1024)
                while (buf.size() < MAX_PART) {
                    val n = zip.read(chunk)
                    if (n < 0) break
                    buf.write(chunk, 0, n)
                }
                out[e.name] = buf.toByteArray()
            }
        }
        return out
    }

    /** Gọi [end] mỗi khi một thẻ đóng lại, kèm thuộc tính và chữ của chính nó (chỉ lấy chữ của các thẻ trong [text]). */
    private fun xml(data: ByteArray, text: Set<String>, end: (tag: String, attrs: Map<String, String>, text: String) -> Unit) {
        val open = ArrayDeque<Map<String, String>>()
        val words = StringBuilder()
        var reading = false
        val factory = SAXParserFactory.newInstance()
        listOf("general", "parameter").forEach { runCatching { factory.setFeature("http://xml.org/sax/features/external-$it-entities", false) } }
        factory.newSAXParser().parse(ByteArrayInputStream(data), object : DefaultHandler() {
            override fun startElement(uri: String?, local: String?, tag: String, a: Attributes) {
                open.addLast((0 until a.length).associate { a.getQName(it) to a.getValue(it) })
                if (tag in text) { reading = true; words.clear() }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) { if (reading) words.append(ch, start, length) }
            override fun endElement(uri: String?, local: String?, tag: String) {
                end(tag, open.removeLast(), if (tag in text) words.toString() else "")
                if (tag in text) reading = false
            }
        })
    }
}
