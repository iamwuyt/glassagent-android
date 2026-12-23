package com.glassagent.android.agent.local

import java.text.Normalizer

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

    /** Một dòng ngắn để nhắc lại đoạn chữ trong câu trả lời. */
    fun short(text: String, limit: Int = 160): String {
        val line = text.trim().split(Regex("\\s+")).joinToString(" ")
        return if (line.length <= limit) line else line.take(limit - 1) + "…"
    }
}
