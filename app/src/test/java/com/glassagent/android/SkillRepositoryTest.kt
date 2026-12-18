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

    // Kĩ Năng do PC gửi xuống (backend/skill_sync.py playbook_to_skill).
    private val fromPc = """
        {"id":"pb_a1b2c3d4","name":"Tổng hợp tin tức nhanh","trigger":"tin tức","mode":"ai","humanize":true,
         "steps":[{"order":1,"type":"instruction","text":"Mở vnexpress.net","delayRangeSec":[0.8,1.8],"riskTier":"green"},
                  {"order":2,"type":"instruction","text":"Tóm tắt 5 tin đầu","delayRangeSec":[0.8,1.8],"riskTier":"green"}],
         "memories":[{"tag":"PC","text":"Nếu trang chậm thì thử tuoitre.vn"}]}
    """.trimIndent()

    @Test fun importsPcPlaybookAsInstructions() {
        val s = SkillRepository.importJson(fromPc)
        assertEquals("pb_a1b2c3d4", s.id)
        assertEquals("instruction", s.steps[0].type)
        assertEquals("Tóm tắt 5 tin đầu", s.steps[1].text)
        assertTrue(SkillRepository.needsAi(s))
        assertTrue(!SkillRepository.needsAi(sample))
    }

    @Test fun instructionTextSurvivesExport() {
        val s = SkillRepository.importJson(fromPc)
        val step = SkillRepository.skillToJson(s).getJSONArray("steps").getJSONObject(0)
        assertEquals("instruction", step.getString("type"))
        assertEquals("Mở vnexpress.net", step.getString("text"))
    }
}
