package com.glassagent.android

import com.glassagent.android.data.GlassMode
import com.glassagent.android.data.Mode
import com.glassagent.android.data.Themes
import com.glassagent.android.ui.lumi.LumiBrain
import com.glassagent.android.ui.lumi.LumiMood
import com.glassagent.android.ui.lumi.LumiTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LumiTest {
    private fun run(brain: LumiBrain, from: Long, to: Long, mood: LumiMood? = null): Long {
        for (t in from..to step 16) brain.step(t, mood)
        return to
    }

    @Test fun faceChangesOnlyWhileEyesAreClosed() {
        val b = LumiBrain(0) { 0f }
        b.step(0, null)
        assertEquals(LumiMood.HAPPY, b.shown)
        b.step(1_000, LumiMood.ASK)
        b.step(1_050, LumiMood.ASK)
        assertEquals(LumiMood.HAPPY, b.shown)
        assertTrue(b.blink > 0.4f)
        b.step(1_096, LumiMood.ASK)
        assertEquals(LumiMood.ASK, b.shown)
        assertTrue(b.blink > 0.9f)
        b.step(1_300, LumiMood.ASK)
        assertEquals(0f, b.blink)
    }

    @Test fun idleFacesRotateThenLumiSleepsAndWakes() {
        val b = LumiBrain(0) { 0f }
        run(b, 0, 7_000)
        assertEquals(LumiMood.BLINK_CALM, b.shown)
        val asleep = run(b, 7_016, LumiBrain.SLEEP_AFTER_MS + 1_000)
        assertEquals(LumiMood.SLEEP, b.shown)
        b.wake(asleep)
        run(b, asleep + 16, asleep + 1_000)
        assertTrue(b.shown in LumiBrain.IDLE)
    }

    @Test fun tones() {
        assertEquals(LumiTone.CRIMSON, LumiMood.RED_LOCK.tone)
        assertEquals(LumiTone.AMBER, LumiMood.ASK.tone)
        assertEquals(LumiTone.PRISM, LumiMood.THINK.tone)
    }

    @Test fun lightWhiteIsTheDefaultLook() {
        assertEquals(GlassMode.LIGHT, GlassMode.fromKey("khong-co"))
        assertEquals("white", Themes.byKey("khong-co").key)
        assertTrue(Themes.byKey("white").light)
        assertEquals(15, Themes.all.map { it.key }.distinct().size)
        Mode.values().forEach { m -> assertEquals(Themes.keyForMode(m), Themes.byKey(Themes.keyForMode(m)).key) }
    }
}
