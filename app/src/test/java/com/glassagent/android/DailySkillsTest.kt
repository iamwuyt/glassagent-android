package com.glassagent.android

import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.OpenTarget
import com.glassagent.android.agent.RiskConfig
import com.glassagent.android.agent.RiskGuard
import com.glassagent.android.agent.RiskTier
import com.glassagent.android.agent.SkillGuide
import com.glassagent.android.assist.VoiceIntent
import com.glassagent.android.assist.VoiceRouter
import com.glassagent.android.data.DailySkills
import com.glassagent.android.data.Skill
import com.glassagent.android.data.SkillRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DailySkillsTest {
    private val all = DailySkills.all

    private fun local(s: String) = VoiceRouter.local(s, all)

    private fun run(id: String, detail: String = "") = VoiceIntent.RunSkill(DailySkills.PREFIX + id, detail)

    @Test fun has100CompleteSkills() {
        assertEquals(100, all.size)
        assertEquals(100, all.map { it.id }.toSet().size)
        assertEquals(100, all.map { it.name }.toSet().size)
        all.forEach { s ->
            assertTrue(s.id, s.guide.isNotEmpty() && s.guide.all { it.length > 10 })
            assertTrue(s.id, VoiceRouter.triggers(s).isNotEmpty())
            assertEquals("${s.id}: có câu hỏi thì phải có ví dụ", s.ask.isEmpty(), s.example.isEmpty())
            val specs = s.open.split("|").filter { it.isNotBlank() }
            assertEquals("${s.id}: có đích mở sẵn không hợp lệ", specs.size, SkillGuide.targets(s, "x").size)
        }
    }

    /** Nói đúng tên hoặc từ khóa của quy trình nào thì chạy đúng quy trình đó, không cần hỏi AI. */
    @Test fun everyNameAndTriggerReachesItsOwnSkill() {
        val seen = HashMap<String, String>()
        all.forEach { s ->
            VoiceRouter.triggers(s).forEach { t ->
                val old = seen.put(RiskGuard.normalize(t), s.id)
                assertTrue("\"$t\" dùng cho cả $old và ${s.id}", old == null || old == s.id)
            }
            (VoiceRouter.triggers(s) + s.name).forEach { assertEquals(it, s.id, (local(it) as? VoiceIntent.RunSkill)?.skillId) }
            if (s.example.isNotEmpty()) VoiceRouter.triggers(s).forEach {
                assertEquals("$it ${s.example}", VoiceIntent.RunSkill(s.id, s.example), local("$it ${s.example}"))
            }
        }
    }

    @Test fun detailKeepsWhatWasSaid() {
        assertEquals(run("alarm_set", "6:30 sáng mai"), local("Đặt báo thức 6:30 sáng mai."))
        assertEquals(run("directions", "chợ Bến Thành"), local("Hãy chỉ đường đến chợ Bến Thành"))
        assertEquals(run("go_home"), local("Chỉ đường về nhà"))
        assertEquals(run("lottery", "miền Nam"), local("xổ số miền Nam"))
        assertEquals(run("youtube_search", "nhạc Trịnh"), local("Mở YouTube tìm nhạc Trịnh"))
        assertEquals(run("wifi"), local("Tắt wifi đi"))
        // Thiếu thông tin: vẫn chọn đúng quy trình để hỏi lại.
        assertEquals(run("alarm_set"), local("đặt báo thức đi"))
        assertTrue(SkillGuide.missingDetail(DailySkills.find("daily_alarm_set")!!, ""))
        // Câu khác nghĩa không bị quy trình có sẵn giành mất.
        listOf("Đừng tắt wifi", "Mở YouTube rồi đăng video mới", "Kiểm tra pin dự phòng loại nào tốt").forEach { assertNull(it, local(it)) }
        assertEquals(VoiceIntent.OpenApp("zalo"), local("Mở Zalo"))
        assertEquals(VoiceIntent.Pc("đọc email"), local("Đọc email trên máy tính"))
    }

    @Test fun userSkillWins() {
        val mine = Skill(id = "mine", name = "Việc sáng", trigger = "đọc email")
        assertEquals(VoiceIntent.RunSkill("mine"), VoiceRouter.local("đọc email", listOf(mine) + all))
    }

    @Test fun promptStaysShort() {
        val own = Skill(id = "mine", name = "Việc của tôi")
        val list = VoiceRouter.shortlist("ngày mai trời có mưa ở Huế không", listOf(own) + all)
        assertTrue(list.size <= 16)
        assertEquals("mine", list.first().id)
        assertTrue(list.any { it.id == "daily_weather_place" })
        val r = VoiceRouter.parse("{\"kind\":\"skill\",\"skill\":\"daily_weather_place\",\"text\":\"Huế ngày mai\"}", "x", all)
        assertEquals(run("weather_place", "Huế ngày mai"), r)
    }

    @Test fun opensRightScreen() {
        fun first(id: String, d: String = "") = SkillGuide.targets(DailySkills.find("daily_$id")!!, d).firstOrNull()
        assertEquals(OpenTarget.Action("android.settings.WIFI_SETTINGS"), first("wifi"))
        assertEquals(OpenTarget.QuickSettings, first("flashlight"))
        assertEquals(
            OpenTarget.Web("https://www.google.com/maps/dir/?api=1&destination=A%26B%20Hu%E1%BA%BF"), first("directions", "A&B Huế"),
        )
        // Chưa biết đi đâu thì không mở trang trống.
        assertNull(first("directions"))
        val bad = Skill(id = "x", name = "x", guide = listOf("y"), open = "act:android.intent.action.CALL|http://a.vn|app:Zalo")
        assertEquals(listOf<OpenTarget>(OpenTarget.App("Zalo")), SkillGuide.targets(bad, ""))
    }

    @Test fun goalHasStepsAndUserWords() {
        val s = DailySkills.find("daily_wifi")!!
        val g = SkillGuide.goal(s, "", "Tắt wifi")
        assertTrue(g.contains("Tắt wifi") && g.contains("1. ") && !g.contains("Còn thiếu"))
        assertTrue(SkillGuide.goal(DailySkills.find("daily_call")!!, "", "").contains("Bạn muốn gọi cho ai?"))
        assertTrue(AgentRuntime.parseAction("{\"action\":\"tap\",\"index\":1,\"last\":true}")!!.last)
    }

    @Test fun exportKeepsGuide() {
        val s = DailySkills.find("daily_directions")!!
        assertEquals(s, SkillRepository.importJson(SkillRepository.exportJson(s)))
    }

    @Test fun batteryIsNotPinCode() {
        fun tier(t: String, pkg: String? = null) = RiskGuard.classify(t, pkg, RiskConfig())
        assertEquals(RiskTier.GREEN, tier("Đèn pin", "com.android.systemui"))
        assertEquals(RiskTier.GREEN, tier("Tiết kiệm pin"))
        assertEquals(RiskTier.GREEN, tier("Pin", "com.android.settings"))
        assertEquals(RiskTier.GREEN, tier("Pin và hiệu suất", "com.android.settings"))
        listOf("Mã PIN", "Nhập mã pin", "Đổi pin", "PIN", "Enter your pin").forEach {
            assertEquals(it, RiskTier.RED, tier(it, "com.android.settings"))
            assertEquals(it, RiskTier.RED, tier(it))
        }
        assertEquals(RiskTier.RED, tier("Pin", "com.example.app"))
        assertEquals(RiskTier.RED, tier("Đèn pin", "com.vietcombank.app"))
        assertEquals(RiskTier.ORANGE, tier("Đặt xe"))
        assertFalse(tier("Đặt lại") != RiskTier.GREEN)
    }
}
