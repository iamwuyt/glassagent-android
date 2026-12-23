package com.glassagent.android

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.glassagent.android.ui.components.markdown
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTextTest {
    private fun md(s: String) = markdown(s, Color.Gray)
    private fun bold(s: String) = md(s).let { t -> t.spanStyles.filter { it.item.fontWeight == FontWeight.Bold }.map { t.text.substring(it.start, it.end) } }

    @Test fun dropsMarksAndKeepsWords() {
        assertEquals("3 ý tưởng:\n1. Một\n•  Hai\n  •  Ba", md("**3 ý tưởng:**\n1. Một\n- Hai\n  * Ba").text)
        assertEquals(listOf("3 ý tưởng:"), bold("**3 ý tưởng:** xong"))
        assertEquals(listOf("Việc cần làm"), bold("## Việc cần làm"))
        assertEquals("nghiêng và Trang chủ (https://a.vn)", md("*nghiêng* và [Trang chủ](https://a.vn)").text)
    }

    @Test fun leavesPlainStarsAndHalfWrittenMarksAlone() {
        for (s in listOf("2 * 3 * 4 = 24", "2*3*4", "đang viết **dở", "a_b_c", "#het-luot", "", "a\n\nb")) assertEquals(s, md(s).text)
    }

    @Test fun codeStaysExact() {
        val t = md("Chạy:\n```bash\n# ghi chú\necho **x** * 2\n```\nxong `a*b*c`")
        assertEquals("Chạy:\n# ghi chú\necho **x** * 2\nxong a*b*c", t.text)
        assertEquals(3, t.spanStyles.count { it.item.fontFamily == FontFamily.Monospace })
    }
}
