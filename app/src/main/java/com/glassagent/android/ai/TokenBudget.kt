package com.glassagent.android.ai

/**
 * Ước lượng hơi dư số token (so với bộ đếm o200k thì dư khoảng 5 đến 30%).
 * PC (context_packer.py) và iPhone (ContextPacker.swift) dùng đúng công thức này; dữ liệu đối chiếu ở lumi-doi-chieu/tokens.json.
 */
object TokenBudget {
    private const val LETTERS = 1
    private const val DIGITS = 2
    private const val OTHER = 3

    private fun kind(c: Int): Int = when (c) {
        in 0x30..0x39 -> DIGITS
        in 0x61..0x7A, in 0x41..0x5A, in 0xC0..0x24F, in 0x300..0x36F, in 0x1E00..0x1EFF -> LETTERS
        else -> OTHER
    }

    private fun single(c: Int): Int = when {
        c == 0x0A -> 60
        c <= 0x20 || c == 0xA0 -> 8
        c <= 0xBF || c in 0x2000..0x2E7F -> 85
        c < 0x2000 -> 70
        c < 0x10000 -> 125
        else -> 300
    }

    fun estimate(text: String): Int {
        var cost = 0L
        var i = 0
        while (i < text.length) {
            val first = text.codePointAt(i)
            val k = kind(first)
            if (k == OTHER) {
                cost += single(first)
                i += Character.charCount(first)
                continue
            }
            // Chữ cái và chữ số ở đây đều nằm gọn trong 1 đơn vị char.
            var len = 0
            var ascii = true
            while (i < text.length && kind(text[i].code) == k) {
                if (text[i].code > 0x7F) ascii = false
                len++
                i++
            }
            cost += when {
                k == DIGITS -> maxOf(100, len * 55)
                !ascii -> maxOf(135, len * 34)
                len > 16 -> len * 50
                else -> maxOf(105, len * 25)
            }
        }
        return ((cost + 99) / 100).toInt()
    }

    /** Cắt chữ cho vừa số token. [ends] giữ cả đầu và cuối (câu hỏi thường nằm ở một trong hai đầu). */
    fun cut(text: String, limit: Int, ends: Boolean = false): String {
        if (estimate(text) <= limit) return text
        val mark = if (ends) "\n… (đã rút gọn phần giữa) …\n" else "… (đã rút gọn)"
        if (limit <= estimate(mark)) return ""
        fun build(size: Int): String {
            val tail = if (ends) size / 3 else 0
            return head(text, size - tail).trimEnd() + mark + if (tail > 0) tail(text, tail).trimStart() else ""
        }
        var low = 0
        var high = text.length
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (estimate(build(mid)) <= limit) low = mid else high = mid - 1
        }
        return if (low == 0) "" else build(low)
    }

    /** Lấy phần đầu mà không cắt đôi một ký tự ghép (biểu tượng cảm xúc). */
    fun head(s: String, n: Int): String =
        if (n >= s.length) s else s.substring(0, if (n > 0 && s[n - 1].isHighSurrogate()) n - 1 else n)

    private fun tail(s: String, n: Int): String {
        val from = s.length - n
        return if (from <= 0) s else s.substring(if (s[from].isLowSurrogate()) from + 1 else from)
    }
}
