package com.glassagent.android.agent.local

import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.text.Normalizer
import java.util.Base64

/** Sửa đoạn chữ vừa copy. PC (text.py) và iPhone (LocalText.swift) dùng cùng quy tắc, đối chiếu bằng local_phrases.json. */
object LocalText {
    class Count(val words: Int, val chars: Int, val solid: Int, val lines: Int)

    private val URL = Regex("https?://[^\\s\\u00A0<>\"']+", RegexOption.IGNORE_CASE)
    private val TRACKERS = setOf(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "yclid", "ttclid", "twclid", "igshid", "igsh", "mibextid", "srsltid",
        "mc_cid", "mc_eid", "_ga", "_gl", "_hsenc", "_hsmi", "ref_src", "ref_url", "vero_id", "oly_enc_id", "spm", "scm",
    )

    /** Nơi "si" chỉ là mã người chia sẻ. */
    private val SHARE_ID = Regex("https?://(?:[a-z0-9-]+\\.)*(?:youtube\\.com|youtu\\.be|spotify\\.com)/", RegexOption.IGNORE_CASE)
    private val AMP = Regex("(https?://\\S+)|[ \\t]*(?:&(?:amp;)?)+[ \\t]*")

    /** Chữ thuần: bỏ ký tự vô hình mà trang web và Word hay chèn. */
    fun plain(text: String): String = text.replace(Regex("[\\u00A0\\u202F]"), " ").replace(Regex("[\\u200B\\u2060\\uFEFF\\u00AD]"), "")

    fun recase(text: String, op: String): String {
        if (op == "upper") return text.uppercase()
        if (op == "lower") return text.lowercase()
        var fresh = true
        return buildString {
            for (c in text) {
                append(if (!c.isLetter()) c else if (fresh) c.uppercase() else c.lowercase())
                fresh = c.isWhitespace() || fresh && !c.isLetterOrDigit()
            }
        }
    }

    /** Bỏ dòng trống, gộp khoảng trắng thừa. */
    fun tidy(text: String): String =
        plain(text).split(Regex("\r\n|\r|\n")).map { it.replace(Regex("[ \t]+"), " ").trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    fun count(text: String): Count {
        val t = Normalizer.normalize(text, Normalizer.Form.NFC).replace("\r", "")
        fun length(s: String) = s.codePointCount(0, s.length)
        val words = t.map { if (it.isWhitespace()) ' ' else it }.joinToString("").split(' ')
        return Count(words.count { w -> w.any { it.isLetterOrDigit() } }, length(t.replace("\n", "")), length(t.filterNot { it.isWhitespace() }), t.trimEnd('\n').split("\n").size)
    }

    /** Đổi "&" thành "và", không đụng tới link. */
    fun ampersand(text: String): String = text.split("\n").joinToString("\n") { line ->
        AMP.replace(line) { m ->
            if (m.groupValues[1].isNotEmpty()) m.value
            else (if (m.range.first == 0) "" else " ") + "và" + if (m.range.last == line.lastIndex) "" else " "
        }
    }

    fun links(text: String): List<String> = URL.findAll(text).map { it.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}') }.toList()

    /** Bỏ tham số theo dõi khỏi mọi link trong đoạn, giữ nguyên phần còn lại. */
    fun cleanLinks(text: String): String = URL.replace(text) { m ->
        val anchor = m.value.indexOf('#').let { if (it < 0) "" else m.value.substring(it) }
        val url = m.value.removeSuffix(anchor)
        val page = url.substringBefore('?')
        val query = url.substringAfter('?', "")
        val keep = if (query.isEmpty()) emptyList() else query.split("&").filterNot { part ->
            val name = part.substringBefore('=').lowercase()
            name.startsWith("utm_") || name in TRACKERS || name == "si" && SHARE_ID.find(page)?.range?.first == 0
        }
        page + (if (keep.isEmpty()) "" else "?" + keep.joinToString("&")) + anchor
    }

    // ---------- dòng ----------
    private const val ALPHABET = "aăâbcdđeêfghijklmnoôơpqrstuưvwxyz"
    private const val TONES = "\u0300\u0309\u0303\u0301\u0323" // huyền, hỏi, ngã, sắc, nặng
    private val NEWLINE = Regex("\r\n|\r|\n")

    /** Khóa xếp theo bảng chữ cái tiếng Việt: so chữ trước, giống nhau hết mới so dấu. */
    private fun order(line: String): List<List<Int>> {
        val pairs = Normalizer.normalize(line.trim().lowercase(), Normalizer.Form.NFC).map { c ->
            val parts = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)
            val base = Normalizer.normalize(parts.filter { it !in TONES }, Normalizer.Form.NFC).firstOrNull() ?: c
            val at = ALPHABET.indexOf(base)
            (if (at >= 0) 1000 + at else if (base.code < 1000) base.code else 2000 + base.code) to (parts.firstOrNull { it in TONES }?.let { TONES.indexOf(it) + 1 } ?: 0)
        }
        return listOf(pairs.map { it.first }, pairs.map { it.second })
    }

    private val BY_LETTERS = Comparator<List<List<Int>>> { a, b ->
        for (k in a.indices) {
            for (i in 0 until minOf(a[k].size, b[k].size)) a[k][i].compareTo(b[k][i]).let { if (it != 0) return@Comparator it }
            a[k].size.compareTo(b[k].size).let { if (it != 0) return@Comparator it }
        }
        0
    }

    fun sortLines(text: String, down: Boolean = false): String {
        val lines = text.split(NEWLINE).filter { it.isNotBlank() }.map { it to order(it) }
        val by = compareBy(BY_LETTERS) { it: Pair<String, List<List<Int>>> -> it.second }
        return lines.sortedWith(if (down) by.reversed() else by).joinToString("\n") { it.first }
    }

    /** Giữ lần gặp đầu tiên của mỗi dòng; dòng trống để nguyên. */
    fun uniqueLines(text: String): String {
        val seen = HashSet<String>()
        return text.split(NEWLINE).filter { it.isBlank() || seen.add(it.trim()) }.joinToString("\n")
    }

    // ---------- mã ----------
    private val JSON_TOKEN = Regex("\"(?:[^\"\\\\]|\\\\.)*\"|[\\[\\]{},:]|[^\\s\\[\\]{},:\"]+")

    /** Xếp lại khoảng trắng của JSON, giữ nguyên thứ tự khóa và cách viết số. null nếu không phải JSON. */
    fun json(text: String, pretty: Boolean): String? {
        val body = text.trim().removePrefix("\uFEFF")
        if (!StrictJson.valid(body)) return null
        val tokens = JSON_TOKEN.findAll(body).map { it.value }.toList()
        if (!pretty) return tokens.joinToString("")
        var depth = 0
        fun line() = "\n" + "  ".repeat(depth)
        return buildString {
            tokens.forEachIndexed { i, t ->
                val after = tokens.getOrElse(i + 1) { "" }
                when {
                    t in OPEN && after !in CLOSE -> {
                        depth++
                        append(t + line())
                    }
                    t in CLOSE && tokens[i - 1] !in OPEN -> {
                        depth--
                        append(line() + t)
                    }
                    t == "," -> append("," + line())
                    t == ":" -> append(": ")
                    else -> append(t)
                }
            }
        }
    }

    private val OPEN = setOf("[", "{")
    private val CLOSE = setOf("]", "}")
    private val QUOTED = Regex("\"(?:[^\"\\\\]|\\\\.)*\"|'(?:[^'\\\\]|\\\\.)*'")

    /** Bỏ chú thích và khoảng trắng thừa của CSS, không đụng tới chữ trong dấu nháy. */
    fun smallCss(text: String): String {
        val css = text.replace(Regex("/\\*[\\s\\S]*?\\*/"), "")
        fun squeeze(s: String) = s.replace(Regex("\\s+"), " ").replace(Regex("\\s*([{};,>])\\s*"), "$1").replace(Regex(":\\s+"), ":").replace(";}", "}")
        var at = 0
        return buildString {
            QUOTED.findAll(css).forEach {
                append(squeeze(css.substring(at, it.range.first)) + it.value)
                at = it.range.last + 1
            }
            append(squeeze(css.substring(at)))
        }.trim()
    }

    fun toBase64(text: String): String = Base64.getEncoder().encodeToString(text.toByteArray())

    /** null nếu không phải Base64 của một đoạn chữ. */
    fun fromBase64(text: String): String? = try {
        strictUtf8(Base64.getDecoder().decode(text.replace(Regex("\\s"), "").replace('-', '+').replace('_', '/').trimEnd('=')))
    } catch (_: IllegalArgumentException) {
        null
    }

    fun toUrl(text: String): String = URLEncoder.encode(text, "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~")

    /** null nếu mã hỏng. */
    fun fromUrl(text: String): String? {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < text.length) {
            val code = if (text[i] == '%' && i + 2 < text.length) text.substring(i + 1, i + 3).takeIf { h -> h.all { it.digitToIntOrNull(16) != null } } else null
            if (code != null) {
                out.write(code.toInt(16))
                i += 3
            } else {
                val point = text.codePointAt(i)
                out.write((if (text[i] == '+') " " else String(Character.toChars(point))).toByteArray())
                i += Character.charCount(point)
            }
        }
        return strictUtf8(out.toByteArray())
    }

    private fun strictUtf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private val UNIX = Regex("\\s*([0-9]{9,10}|[0-9]{12,13})(?:\\.[0-9]+)?\\s*")

    /** Mốc Unix trong đoạn chữ, nhận cả giây lẫn mili giây. */
    fun unixSeconds(text: String): Double? = UNIX.matchEntire(text)?.groupValues?.get(1)?.let { it.toLong() / if (it.length > 10) 1000.0 else 1.0 }

    // ---------- lọc và xếp dòng ----------
    private val EMAIL = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+")
    private val PHONE = Regex("(?<![0-9])(?:\\+?84|0)(?:[ .()-]{0,2}[0-9]){9,10}(?![0-9])")
    private const val WORD = "\\p{L}\\p{N}_"
    private val NUMBER = Regex("(?<![$WORD.,/])(-?)([0-9][0-9.,]*)(?![0-9.,]) ?(k|tr|triệu|đ|vnđ|vnd|%)?(?![$WORD/])", RegexOption.IGNORE_CASE)

    fun addresses(text: String): List<String> = EMAIL.findAll(text).map { it.value.trimEnd('.', '-').lowercase() }.toList()

    fun emails(text: String): String = addresses(text).distinct().joinToString("\n")

    /** Các link trong đoạn, mỗi link một dòng, không lặp. */
    fun allLinks(text: String): String = links(text).distinct().joinToString("\n")

    /** Số điện thoại Việt Nam, viết lại dạng 0901234567. */
    fun phones(text: String): String = PHONE.findAll(text).map { m -> m.value.filter { it in '0'..'9' } }
        .map { if (it.startsWith("84")) "0" + it.drop(2) else it }.filter { it.length in 10..11 }.distinct().joinToString("\n")

    /** Bỏ dấu tiếng Việt, giữ chữ hoa, chữ thường. */
    fun noTone(text: String): String = Normalizer.normalize(
        Normalizer.normalize(text.replace('đ', 'd').replace('Đ', 'D'), Normalizer.Form.NFD).replace(Regex("[\u0300-\u036f]"), ""), Normalizer.Form.NFC,
    )

    fun slug(text: String): String = noTone(text).lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

    private fun full(text: String) = text.split(NEWLINE).map { it.trim() }.filter { it.isNotEmpty() }

    fun oneLine(text: String): String = full(text).joinToString(", ") { it.trimEnd(',', ';') }

    /** Đánh số các dòng có chữ. Dòng đã có số ở đầu thì đánh lại. */
    fun numberLines(text: String): String = full(text).mapIndexed { i, line -> "${i + 1}. ${line.replace(Regex("^[0-9]+[.)] +"), "")}" }.joinToString("\n")

    fun aroundLines(text: String, words: String, end: Boolean): String =
        text.split(NEWLINE).joinToString("\n") { if (it.isBlank()) it else if (end) "$it $words" else "$words $it" }

    private val HTML_SKIP = Regex("<!--[\\s\\S]*?-->|<(script|style)\\b[\\s\\S]*?</\\1\\s*>", RegexOption.IGNORE_CASE)
    private val HTML_BREAK = Regex("<br\\b[^>]*>|</(?:p|div|li|tr|h[1-6]|ul|ol|table|section|article)\\s*>", RegexOption.IGNORE_CASE)
    private val HTML_TAG = Regex("</?[a-z][^>]*>", RegexOption.IGNORE_CASE)

    /** Chữ trong một đoạn HTML, mỗi khối một dòng. [decode] đổi các mã như &amp;nbsp; thành chữ. */
    fun noHtml(text: String, decode: (String) -> String): String =
        tidy(decode(text.replace(HTML_SKIP, "").replace(Regex("\\s+"), " ").replace(HTML_BREAK, "\n").replace(HTML_TAG, "")))

    /** Các số đứng riêng trong đoạn, hiểu cả 1.250.000đ, 1.250,5 và 45k. */
    fun numbers(text: String): List<Double> = NUMBER.findAll(text).mapNotNull { m ->
        val (minus, digits, unit) = m.destructured
        val scale = when (unit.lowercase()) {
            "k" -> 1e3
            "tr", "triệu" -> 1e6
            else -> 1.0
        }
        LocalMath.written(digits.trimEnd('.', ','))?.let { (if (minus.isEmpty()) it else -it) * scale }
    }.toList()

    // ---------- đọc số ----------
    private val DIGITS = listOf("không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín")

    /** Đọc số dưới 1000. [full]: đứng sau một nhóm lớn hơn nên phải đọc cả "không trăm". */
    private fun three(n: Int, full: Boolean): List<String> {
        val hundred = n / 100
        val ten = n / 10 % 10
        val one = n % 10
        val out = ArrayList<String>()
        if (hundred > 0 || full) out += listOf(DIGITS[hundred], "trăm")
        if (ten > 0) out += if (ten == 1) listOf("mười") else listOf(DIGITS[ten], "mươi")
        else if (one > 0 && out.isNotEmpty()) out += "linh"
        if (one > 0) out += if (one == 1 && ten > 1) "mốt" else if (one == 5 && ten > 0) "lăm" else DIGITS[one]
        return out
    }

    private fun spoken(n: Long): List<String> {
        val out = ArrayList<String>()
        if (n >= 1_000_000_000) out += spoken(n / 1_000_000_000) + "tỷ"
        for ((size, name) in listOf(1_000_000L to "triệu", 1_000L to "nghìn", 1L to "")) {
            val part = (n % 1_000_000_000 / size % 1000).toInt()
            if (part > 0) out += three(part, out.isNotEmpty()) + listOf(name).filter { it.isNotEmpty() }
        }
        return out
    }

    /** 1250000 thành "Một triệu hai trăm năm mươi nghìn đồng". */
    fun moneyWords(n: Long): String = spoken(n).ifEmpty { listOf("không") }.joinToString(" ").replaceFirstChar { it.uppercase() } + " đồng"

    /** Một dòng ngắn để nhắc lại đoạn chữ trong câu trả lời. */
    fun short(text: String, limit: Int = 160): String {
        val line = text.trim().split(Regex("\\s+")).joinToString(" ")
        return if (line.length <= limit) line else line.take(limit - 1) + "…"
    }
}

/** Kiểm tra JSON đúng chuẩn; org.json bỏ qua nhiều lỗi như thiếu dấu nháy hoặc thừa dấu phẩy. */
private class StrictJson(private val s: String) {
    private var at = 0
    private var depth = 0

    private fun space() {
        while (at < s.length && s[at] in " \t\r\n") at++
    }

    private fun eat(re: Regex): Boolean = re.matchAt(s, at)?.let { at = it.range.last + 1 } != null

    private fun value(): Boolean {
        space()
        val ok = when (s.getOrNull(at)) {
            '{' -> many('}') { eat(STRING) && run { space(); s.getOrNull(at) == ':' } && run { at++; value() } }
            '[' -> many(']') { value() }
            '"' -> eat(STRING)
            else -> eat(PLAIN)
        }
        space()
        return ok
    }

    private fun many(end: Char, item: () -> Boolean): Boolean {
        if (++depth > 500) return false
        at++
        space()
        if (s.getOrNull(at) != end) while (true) {
            space()
            if (!item()) return false
            space()
            if (s.getOrNull(at) == end) break
            if (s.getOrNull(at) != ',') return false
            at++
        }
        at++
        depth--
        return true
    }

    companion object {
        private val STRING = Regex("\"(?:[^\"\\\\\\x00-\\x1f]|\\\\(?:[\"\\\\/bfnrt]|u[0-9a-fA-F]{4}))*+\"")
        private val PLAIN = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][-+]?[0-9]+)?|true|false|null")

        fun valid(text: String) = StrictJson(text).run { value() && at == s.length }
    }
}
