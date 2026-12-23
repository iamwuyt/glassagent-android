package com.glassagent.android.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

private val HEADING = Regex("""^#{1,6}\s+""")
private val BULLET = Regex("""^(\s*)[-*]\s+""")

/** Mã trong dấu `, chữ đậm, chữ nghiêng, liên kết. Dấu sao đứng cạnh khoảng trắng (2 * 3) là chữ thường. */
private val INLINE = Regex("""`([^`]+)`|\*\*(\S(?:.*?\S)?)\*\*|(?<![*\w])\*([^*\s](?:[^*]*[^*\s])?)\*(?![*\w])|\[([^\]]+)]\((https?://[^)\s]+)\)""")

/** Đổi Markdown trong câu trả lời của AI thành chữ có kiểu, cùng cách với bản iPhone. Khối mã giữ nguyên từng ký tự. */
fun markdown(source: String, codeBack: Color): AnnotatedString = buildAnnotatedString {
    var code = false
    var first = true
    for (raw in source.split("\n")) {
        if (raw.trimStart().startsWith("```")) {
            code = !code
            continue
        }
        if (!first) append('\n')
        first = false
        if (code) {
            withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBack)) { append(raw) }
            continue
        }
        val heading = HEADING.find(raw)
        val line = raw.substring(heading?.value?.length ?: 0).replace(BULLET, "$1•  ")
        if (heading != null) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { inline(line, codeBack) } else inline(line, codeBack)
    }
}

private fun AnnotatedString.Builder.inline(line: String, codeBack: Color) {
    var at = 0
    for (m in INLINE.findAll(line)) {
        append(line.substring(at, m.range.first))
        val (mono, bold, italic, label) = m.destructured
        when {
            mono.isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBack)) { append(mono) }
            bold.isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { inline(bold, codeBack) }
            italic.isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(italic) }
            // Địa chỉ vẫn hiện để người dùng thấy sẽ đi đâu.
            else -> append(label + " (" + m.groupValues[5] + ")")
        }
        at = m.range.last + 1
    }
    append(line.substring(at))
}
