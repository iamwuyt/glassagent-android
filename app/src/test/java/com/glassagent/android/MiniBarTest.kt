package com.glassagent.android

import com.glassagent.android.agent.RunUi
import com.glassagent.android.data.ScheduleItem
import com.glassagent.android.overlay.LumiOrbView
import com.glassagent.android.sound.RunEnd
import com.glassagent.android.ui.lumi.LumiMood
import com.glassagent.android.ui.lumi.SplashPose
import com.glassagent.android.widget.LumiWidgets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class MiniBarTest {
    private val run = RunUi(visible = true, running = true, remainingSec = 167)

    @Test
    fun `bong bong chi hien con so`() {
        assertEquals("02:47", LumiOrbView.numberOf(run))
        assertEquals("2/5", LumiOrbView.numberOf(run.copy(totalRounds = 5, rounds = 1)))
        assertEquals("5/5", LumiOrbView.numberOf(run.copy(totalRounds = 5, rounds = 5)))
        assertEquals("∞", LumiOrbView.numberOf(run.copy(infinite = true)))
        assertEquals("4", LumiOrbView.numberOf(RunUi(visible = true, recording = true, dotCount = 3, swipeCount = 1)))
    }

    @Test
    fun `net mat theo viec dang lam, xin duyet duoc uu tien`() {
        assertEquals(LumiMood.AGENT_TIMER, LumiOrbView.moodOf(run))
        assertEquals(LumiMood.PAUSE, LumiOrbView.moodOf(run.copy(paused = true)))
        assertEquals(LumiMood.INFINITE, LumiOrbView.moodOf(run.copy(infinite = true)))
        assertEquals(LumiMood.ASK, LumiOrbView.moodOf(run.copy(paused = true, approvalText = "Gửi tin")))
        val ended = run.copy(running = false)
        assertEquals(LumiMood.RED_LOCK, LumiOrbView.moodOf(ended.copy(end = RunEnd.LOCKED)))
        assertEquals(LumiMood.FREEZE, LumiOrbView.moodOf(ended.copy(end = RunEnd.HALTED)))
        assertEquals(LumiMood.DONE, LumiOrbView.moodOf(ended.copy(end = RunEnd.DONE)))
        assertEquals(LumiWidgets.Status.ASKING, LumiWidgets.statusOf(run.copy(paused = true, approvalText = "Gửi tin")))
        assertEquals(LumiWidgets.Status.READY, LumiWidgets.statusOf(RunUi()))
    }

    @Test
    fun `widget chon lich chay som nhat, het lich bat thi giu lich dau de bat lai`() {
        val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 22, 12, 0, 0) }.timeInMillis
        val morning = ScheduleItem("a", "x", "Sáng", 8, 0, "daily")
        val evening = ScheduleItem("b", "x", "Tối", 18, 0, "daily")
        assertEquals("b", LumiWidgets.nextSchedule(listOf(morning, evening), now)?.id)
        assertEquals("a", LumiWidgets.nextSchedule(listOf(morning, evening.copy(enabled = false)), now)?.id)
        assertEquals("a", LumiWidgets.nextSchedule(listOf(morning, evening).map { it.copy(enabled = false) }, now)?.id)
        assertNull(LumiWidgets.nextSchedule(emptyList(), now))
    }

    @Test
    fun `man chao tang dan den 100 phan tram o moc 600 ms roi mo di`() {
        val bars = (0..60).map { SplashPose.bar(it * 10f) }
        assertTrue(bars.zipWithNext().all { (a, b) -> b >= a })
        assertEquals(0.08f, bars.first(), 0.001f)
        assertEquals(1f, SplashPose.bar(SplashPose.READY), 0.001f)
        assertEquals(1f, SplashPose.fade(SplashPose.READY), 0.001f)
        assertEquals(0f, SplashPose.fade(SplashPose.END), 0.001f)
    }
}
