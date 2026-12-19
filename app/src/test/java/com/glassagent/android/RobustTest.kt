package com.glassagent.android

import com.glassagent.android.agent.Checkpoint
import com.glassagent.android.agent.ElementMatcher
import com.glassagent.android.agent.Gray
import com.glassagent.android.agent.LongPressDetector
import com.glassagent.android.agent.RecoveryPlan
import com.glassagent.android.agent.ScreenSig
import com.glassagent.android.agent.ShakeDetector
import com.glassagent.android.agent.StableTracker
import com.glassagent.android.agent.StuckDetector
import com.glassagent.android.agent.TapZones
import com.glassagent.android.agent.TemplateMatcher
import com.glassagent.android.agent.UiNode
import com.glassagent.android.agent.VendorGuide
import com.glassagent.android.data.Skill
import com.glassagent.android.data.SkillRepository
import com.glassagent.android.data.SkillStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class RobustTest {
    private fun node(text: String, id: String, l: Int, t: Int, r: Int, b: Int, click: Boolean = true, checked: Boolean = false) =
        UiNode(text, "", id, "Button", l, t, r, b, click, false, false, checked)

    @Test fun matcherPrefersIdAndTextNearRecordedSpot() {
        val w = 1000
        val h = 2000
        val nodes = listOf(
            node("Thích", "app:id/like", 100, 400, 200, 450), // bài 1
            node("Thích", "app:id/like", 100, 1400, 200, 1450), // bài 2, gần chỗ đã ghi
            node("Bình luận", "app:id/comment", 300, 1400, 400, 1450),
        )
        val n = ElementMatcher.pick(nodes, "Thích", "app:id/like", 0.15, 0.71, w, h)
        assertEquals(1425, n!!.cy)
        // Bố cục đổi (nút dời chỗ) vẫn tìm ra nhờ chữ.
        val moved = listOf(node("Thích", "app:id/like_v2", 600, 900, 700, 950))
        assertNotNull(ElementMatcher.pick(moved, "thích", "app:id/like", 0.15, 0.71, w, h))
        // Không có chữ/id khớp thì không đoán bừa.
        assertNull(ElementMatcher.pick(nodes, "Chia sẻ", "", 0.5, 0.5, w, h))
        assertNull(ElementMatcher.pick(nodes, "", "", 0.5, 0.5, w, h))
    }

    @Test fun textMatchIsLenientButNotTooShort() {
        assertTrue(ElementMatcher.textMatches("Gửi tin nhắn", "gửi"))
        assertTrue(ElementMatcher.textMatches("OK", "ok"))
        assertFalse(ElementMatcher.textMatches("OK", "o"))
        assertFalse(ElementMatcher.textMatches("", "abc"))
    }

    @Test fun screenSignatureChangesWithContentAndToggle() {
        val a = listOf(node("Thích", "id", 0, 0, 10, 10))
        val b = listOf(node("Thích", "id", 0, 0, 10, 10, checked = true))
        assertEquals(ScreenSig.of("p", a), ScreenSig.of("p", a.toList()))
        assertNotEquals(ScreenSig.of("p", a), ScreenSig.of("p", b))
        assertNotEquals(ScreenSig.of("p", a), ScreenSig.of("q", a))
    }

    @Test fun stableAndStuckDetection() {
        val st = StableTracker()
        assertFalse(st.offer(1))
        assertFalse(st.offer(2))
        assertTrue(st.offer(2))
        val sd = StuckDetector(5)
        repeat(4) { assertFalse(sd.offer(7)) }
        assertTrue(sd.offer(7))
        assertFalse(sd.offer(8))
        sd.reset()
        assertFalse(sd.offer(8))
    }

    private fun noise(w: Int, h: Int, seed: Int): Gray {
        val r = Random(seed)
        // Ảnh có cấu trúc: khối và nhiễu để mỗi vùng khác nhau.
        return Gray(w, h, IntArray(w * h) { i -> val x = i % w; val y = i / w; ((x * 7 + y * 3) % 50 + r.nextInt(150)).coerceIn(0, 255) })
    }

    private fun crop(g: Gray, x0: Int, y0: Int, s: Int) = Gray(s, s, IntArray(s * s) { i -> g[x0 + i % s, y0 + i / s] })

    @Test fun templateMatcherFindsAnchorEvenWithBrightnessShift() {
        val screen = noise(120, 200, 3)
        val tpl = crop(screen, 50, 130, TemplateMatcher.ANCHOR_SIZE)
        val m = TemplateMatcher.find(screen, tpl)
        assertNotNull(m)
        assertEquals(50 + 12, m!!.cx)
        assertEquals(130 + 12, m.cy)
        assertTrue(TemplateMatcher.accept(m))
        // Màn hình sáng hơn 30 mức vẫn khớp (trừ độ sáng trung bình).
        val brighter = Gray(screen.w, screen.h, IntArray(screen.px.size) { (screen.px[it] + 30).coerceAtMost(255) })
        val m2 = TemplateMatcher.find(brighter, tpl, hintX = 60, hintY = 140, radius = 40)
        assertTrue(abs(m2!!.cx - 62) <= 1 && abs(m2.cy - 142) <= 1)
        assertTrue(TemplateMatcher.accept(m2))
        // Ảnh neo không có trên màn hình khác → bị loại.
        val other = noise(120, 200, 99)
        assertFalse(TemplateMatcher.accept(TemplateMatcher.find(other, tpl)))
    }

    @Test fun anchorBytesRoundTrip() {
        val g = noise(24, 24, 1)
        val back = Gray.fromBytes(24, 24, g.toBytes())
        assertTrue(g.px.contentEquals(back.px))
    }

    @Test fun tapZonesBlockSystemBars() {
        val z = TapZones.systemZones(1080, 2400, 80, 130)
        assertNotNull(TapZones.hit(z, 500f, 40f))
        assertNotNull(TapZones.hit(z, 500f, 2350f))
        assertNull(TapZones.hit(z, 500f, 1200f))
        assertTrue(TapZones.systemZones(1080, 2400, 80, 0).size == 1) // điều hướng cử chỉ: không chặn đáy
    }

    @Test fun recoveryPlanOrder() {
        assertEquals(
            listOf(RecoveryPlan.Action.BACK, RecoveryPlan.Action.BACK, RecoveryPlan.Action.BACK, RecoveryPlan.Action.RELAUNCH, RecoveryPlan.Action.AI_LOCATE),
            RecoveryPlan.steps(3, hasPackage = true, aiAllowed = true),
        )
        assertEquals(3, RecoveryPlan.steps(3, hasPackage = false, aiAllowed = false).size)
    }

    @Test fun volumeLongPressFiresOnceAfterTwoSeconds() {
        val d = LongPressDetector(2000)
        assertFalse(d.onEvent(true, 0))
        assertFalse(d.onEvent(true, 1000))
        assertTrue(d.onEvent(true, 2050))
        assertFalse(d.onEvent(true, 2500))
        assertFalse(d.onEvent(false, 2600))
        assertFalse(d.onEvent(true, 3000)) // nhấn mới: đếm lại
        assertFalse(d.onEvent(false, 3500)) // nhả sớm: không dừng
    }

    @Test fun shakeNeedsThreeStrongShakesInWindow() {
        val s = ShakeDetector()
        val strong = 9.81f * 3f
        assertFalse(s.onSample(0f, 0f, 9.81f, 0)) // đứng yên
        assertFalse(s.onSample(strong, 0f, 0f, 100))
        assertFalse(s.onSample(strong, 0f, 0f, 150)) // cùng 1 cú lắc
        assertFalse(s.onSample(strong, 0f, 0f, 400))
        assertTrue(s.onSample(strong, 0f, 0f, 700))
        val slow = ShakeDetector()
        assertFalse(slow.onSample(strong, 0f, 0f, 0))
        assertFalse(slow.onSample(strong, 0f, 0f, 2000))
        assertFalse(slow.onSample(strong, 0f, 0f, 4000))
    }

    @Test fun vendorGuides() {
        assertTrue(VendorGuide.steps("Xiaomi").any { it.contains("Autostart") })
        assertTrue(VendorGuide.steps("samsung").first().contains("Không hạn chế"))
        assertTrue(VendorGuide.steps("Google").isNotEmpty())
    }

    @Test fun skillKeepsAnchorWaitAndPackage() {
        val s = Skill(
            id = "sk", name = "x", steps = listOf(
                SkillStep(1, "tap", xRatio = 0.4, yRatio = 0.6, anchor = "AAEC", waitText = "Đã tải", timeoutMs = 7000),
                SkillStep(2, "wait", waitText = "Xong"),
            ),
            memories = emptyList(), appPackage = "com.zing.zalo",
        )
        val back = SkillRepository.importJson(SkillRepository.exportJson(s))
        assertEquals("com.zing.zalo", back.appPackage)
        assertEquals("AAEC", back.steps[0].anchor)
        assertEquals("Đã tải", back.steps[0].waitText)
        assertEquals(7000, back.steps[0].timeoutMs)
        assertEquals("Xong", back.steps[1].waitText)
    }

    @Test fun checkpointPointHoldsPosition() {
        val p = Checkpoint.Point("sk", 4, 2, 10L)
        assertEquals(4, p.stepIndex)
        assertEquals(2, p.round)
    }
}
