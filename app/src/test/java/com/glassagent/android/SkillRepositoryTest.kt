package com.glassagent.android

import com.glassagent.android.data.MemoryItem
import com.glassagent.android.data.Skill
import com.glassagent.android.data.SkillRepository
import com.glassagent.android.data.SkillStep
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillRepositoryTest {
    private val sample = Skill(
        id = "sk_test", name = "Cuộn feed", trigger = "cuộn", mode = "hybrid", humanize = true,
        steps = listOf(
            SkillStep(1, "tap", xRatio = 0.5, yRatio = 0.9, targetText = "Trang chủ", riskTier = "green"),
            SkillStep(2, "swipe", fromX = 0.5, fromY = 0.78, toX = 0.5, toY = 0.25, durationMs = 420),
        ),
        memories = listOf(MemoryItem("Tự học", "Nút nằm ở dưới")),
    )

    @Test fun exportHasSchemaVersion() {
        val o = JSONObject(SkillRepository.exportJson(sample, "2026-12-18T00:00:00Z"))
        assertEquals("1.0", o.getString("schemaVersion"))
        assertEquals("Cuộn feed", o.getJSONObject("skill").getString("name"))
    }

    @Test fun roundTripKeepsSteps() {
        val back = SkillRepository.importJson(SkillRepository.exportJson(sample))
        assertEquals(sample.name, back.name)
        assertEquals(2, back.steps.size)
        assertEquals("tap", back.steps[0].type)
        assertEquals("swipe", back.steps[1].type)
        assertEquals(0.5, back.steps[0].xRatio, 0.01)
        assertEquals(1, back.memories.size)
    }

    @Test fun importAcceptsBareSkillObject() {
        val bare = SkillRepository.skillToJson(sample).toString()
        assertTrue(SkillRepository.importJson(bare).steps.isNotEmpty())
    }

    // PC gửi trả bản sao (skill_sync source "pc"): phải nhận lại đúng Kĩ Năng gốc.
    @Test fun restoredCopyFromPcKeepsSteps() {
        val payload = JSONObject().put("source", "pc").put("skill", SkillRepository.skillToJson(sample))
        val back = SkillRepository.skillFromJson(payload.getJSONObject("skill"))
        assertEquals(sample.id, back.id)
        assertEquals(sample.steps.size, back.steps.size)
        assertEquals(0.25, back.steps[1].toY, 0.01)
    }

    @Test fun parsesPcPlaybookList() {
        val p = JSONObject("""{"source":"pc","playbooks":[{"id":"a1","title":"Tin tức","steps":["Mở báo","Tóm tắt"],"mode":"browser_cdp"},{"id":"x","title":""}]}""")
        val list = SkillRepository.parsePlaybookList(p)
        assertEquals(1, list.size)
        assertEquals("Tin tức", list[0].title)
        assertEquals(2, list[0].steps.size)
        assertEquals("[Chạy quy trình đã lưu: Tin tức]", SkillRepository.playbookRunCommand(list[0].title))
    }
}
