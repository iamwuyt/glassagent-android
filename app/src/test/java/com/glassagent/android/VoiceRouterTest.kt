package com.glassagent.android

import com.glassagent.android.assist.VoiceIntent
import com.glassagent.android.assist.VoiceRouter
import com.glassagent.android.data.Skill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceRouterTest {
    private val skills = listOf(
        Skill(id = "a", name = "Điểm danh Shopee", trigger = "điểm danh"),
        Skill(id = "b", name = "Dọn rác", enabled = false),
    )

    private fun local(s: String) = VoiceRouter.local(s, skills)

    @Test fun stops() {
        listOf("Dừng lại", "dừng", "Thôi.", "Hủy đi").forEach { assertEquals(it, VoiceIntent.Stop, local(it)) }
        // "Dùng", "đứng" không phải lệnh dừng; câu dài có chữ dừng cũng vậy.
        assertNull(local("dùng"))
        assertNull(local("Đặt hẹn giờ dừng nhạc sau 10 phút"))
    }

    @Test fun opensApps() {
        assertEquals(VoiceIntent.OpenApp("zalo"), local("Mở Zalo"))
        assertEquals(VoiceIntent.OpenApp("youtube"), local("Hãy mở ứng dụng YouTube lên giúp tôi"))
        assertEquals(VoiceIntent.OpenApp("máy ảnh"), local("mở máy ảnh đi"))
    }

    @Test fun multiStepGoesToAi() {
        assertNull(local("Mở YouTube tìm nhạc Trịnh"))
        assertNull(local("Mở Zalo rồi nhắn mẹ là con về muộn"))
        assertNull(local("Hôm nay thứ mấy"))
    }

    @Test fun skillsByNameOrTrigger() {
        listOf("Điểm danh", "chạy kĩ năng điểm danh Shopee", "Chạy kỹ năng điểm danh")
            .forEach { assertEquals(it, VoiceIntent.RunSkill("a"), local(it)) }
        assertNull("Kĩ Năng đang tắt không được chạy", local("chạy dọn rác"))
    }

    @Test fun pcCommands() {
        assertEquals(VoiceIntent.Pc("mở chrome"), local("Mở Chrome trên máy tính"))
        assertEquals(VoiceIntent.Pc("tắt nhạc"), local("trên PC tắt nhạc"))
        assertNull(local("so sánh giá pc và laptop"))
    }

    @Test fun parsesAi() {
        val p = { raw: String -> VoiceRouter.parse(raw, "nhắn mẹ về muộn", skills) }
        assertEquals(VoiceIntent.Answer("Hôm nay thứ Ba."), p("```json\n{\"kind\":\"answer\",\"text\":\"**Hôm nay** thứ Ba.\"}\n```"))
        assertEquals(VoiceIntent.RunSkill("a"), p("{\"kind\":\"skill\",\"skill\":\"a\"}"))
        val d = p("{\"kind\":\"do\",\"text\":\"Mở Zalo nhắn Mẹ: con về muộn\"}") as VoiceIntent.Do
        assertTrue(d.goal.startsWith("nhắn mẹ về muộn"))
        assertTrue(d.goal.contains("Mở Zalo"))
    }

    @Test fun unreadableAiNeverActs() {
        listOf("Xin chào bạn", "{hỏng", "", "{\"kind\":\"???\",\"text\":\"x\"}").forEach {
            assertTrue(it, VoiceRouter.parse(it, "abc", skills) is VoiceIntent.Answer)
        }
        // Kĩ Năng đang tắt hoặc không tồn tại: để Agent làm theo lời nói, không chạy Kĩ Năng khác.
        assertTrue(VoiceRouter.parse("{\"kind\":\"skill\",\"skill\":\"b\"}", "dọn rác", skills) is VoiceIntent.Do)
    }

    @Test fun speechText() = assertEquals("Xem trang này nhé", VoiceRouter.forSpeech("**Xem** [trang này](https://a.vn) nhé https://b.vn"))
}
