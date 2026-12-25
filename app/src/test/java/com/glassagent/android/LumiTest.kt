package com.glassagent.android

import com.glassagent.android.data.GlassMode
import com.glassagent.android.data.Mode
import com.glassagent.android.data.Themes
import com.glassagent.android.ui.lumi.LanScene
import com.glassagent.android.ui.lumi.LumiFaces
import com.glassagent.android.ui.lumi.LumiMood
import com.glassagent.android.ui.lumi.LumiMotion
import com.glassagent.android.ui.lumi.LumiTone
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class LumiTest {
    private fun run(m: LumiMotion, from: Long, to: Long, mood: LumiMood? = null): Long {
        for (t in from..to step 16) m.step(t, mood)
        return to
    }

    @Test fun faceChangesOnlyWhileEyesAreClosed() {
        val m = LumiMotion(0) { 0.0 }
        m.step(0)
        assertEquals(LumiMood.HAPPY, m.frame.mood)
        m.step(1_000, LumiMood.ASK)
        m.step(1_080, LumiMood.ASK)
        assertEquals(LumiMood.HAPPY, m.frame.mood)
        assertTrue(m.frame.lidY < 0.4)
        m.step(1_096, LumiMood.ASK)
        assertEquals(LumiMood.ASK, m.frame.mood)
        assertTrue(m.frame.lidY < 0.15)
        m.step(1_300, LumiMood.ASK)
        assertEquals(1.0, m.frame.lidY, 0.0)
    }

    @Test fun idleFacesFollowTheChainsThenLumiSleepsAndWakes() {
        val m = LumiMotion(0) { 0.0 }
        val seen = LinkedHashSet<Int>()
        for (t in 0L..60_000L step 16) { m.step(t); seen += m.frame.face }
        assertEquals(LumiFaces.CHAINS[1], seen.toList().take(8))
        assertTrue("đi hết chuỗi thì sang chuỗi khác", seen.size > 12)
        val asleep = run(m, 60_016, LumiMotion.SLEEP_AFTER_MS + 1_000)
        assertTrue(m.asleep)
        assertEquals(-1, m.frame.face)
        m.wake(asleep)
        run(m, asleep + 16, asleep + 1_000)
        assertTrue(m.frame.face >= 0)
    }

    @Test fun workingLumiNeverLooksSleepy() {
        val m = LumiMotion(0) { 0.99 }
        for (t in 0L..400_000L step 16) {
            m.step(t, LumiMood.AGENT_TIMER)
            if (t > 300) assertTrue(m.frame.face !in LumiFaces.CHAINS[0])
        }
    }

    @Test fun squashSettlesAndRingNeverJumps() {
        val m = LumiMotion(0) { 0.5 }
        var flow = 0.0
        for (t in 0L..20_000L step 16) {
            if (t == 4_000L) m.kick()
            m.step(t, if (t in 5_000..6_000) LumiMood.VOICE else null)
            assertTrue(m.frame.squash in -0.3..0.3 && m.frame.flow - flow in 0.0..0.08)
            flow = m.frame.flow
        }
    }

    /** Xong việc, cảnh báo và chạm vào thì nảy rõ hơn đổi nét thường, rồi về yên. */
    @Test fun lumiBouncesForNewsAndTaps() {
        fun peak(mood: LumiMood, tap: Boolean = false): Double {
            val m = LumiMotion(0) { 0.5 }
            for (t in 0L..2_000L step 16) m.step(t, LumiMood.VOICE)
            if (tap) m.kick()
            var top = 0.0
            for (t in 2_016L..5_000L step 16) {
                m.step(t, mood)
                top = maxOf(top, abs(m.frame.squash))
            }
            assertEquals("$mood chưa về yên", 0.0, m.frame.squash, 0.005)
            return top
        }
        val calm = peak(LumiMood.THINK)
        LumiFaces.LOUD.forEach { assertTrue("$it", peak(it) > calm * 2) }
        assertTrue(peak(LumiMood.VOICE, tap = true) > calm * 2)
    }

    private fun JSONArray.doubles() = DoubleArray(length()) { getDouble(it) }

    /** Bảng do bản PC xuất ra (desktop/tests/faces.test.mjs); lệch nghĩa là ba app không còn vẽ giống nhau. */
    @Test fun facesMatchThePcTable() {
        val o = JSONObject(File("../lumi-doi-chieu/faces.json").readText())
        val chains = o.getJSONArray("chains")
        assertEquals(LumiFaces.CHAINS, List(chains.length()) { chains.getJSONArray(it).doubles().map(Double::toInt) })
        val lids = o.getJSONArray("lids")
        for (i in 0 until lids.length()) lids.getJSONObject(i).run {
            val (x, y) = LumiFaces.lidAt(getDouble("ms"))
            assertEquals(getDouble("x"), x, 1e-4)
            assertEquals(getDouble("y"), y, 1e-4)
        }
        val poses = o.getJSONArray("poses")
        assertEquals(LumiFaces.COUNT * 3, poses.length())
        for (i in 0 until poses.length()) {
            val p = poses.getJSONObject(i)
            val face = p.getInt("face")
            val t = p.getDouble("t")
            assertEquals(p.getDouble("sway"), LumiFaces.sway(face, t), 1e-4)
            val want = p.getJSONArray("items")
            val got = LumiFaces.items(face, t, p.getDouble("open"), p.getDouble("sym"))
            assertEquals("nét $face", want.length(), got.size)
            got.forEachIndexed { k, item ->
                val w = want.getJSONObject(k)
                assertEquals("nét $face", w.getString("k") + w.getString("c") + w.optString("s"), item.kind.name.lowercase() + item.ink.name.lowercase() + item.text)
                assertEquals(w.getDouble("a"), item.alpha, 1e-4)
                assertArrayEquals("nét $face", w.getJSONArray("n").doubles(), item.n, 1e-4)
            }
        }
    }

    @Test fun lanSceneMatchesThePcTable() {
        val rows = JSONArray(File("../lumi-doi-chieu/lanScene.json").readText())
        for (i in 0 until rows.length()) {
            val r = rows.getJSONObject(i)
            val s = LanScene.at(r.getInt("count"), r.getDouble("e"))
            assertEquals(r.getDouble("beam"), s.beam, 1e-4)
            assertEquals(r.getDouble("beamY"), s.beamY, 1e-4)
            assertEquals(r.getBoolean("linked"), s.linked)
            val lumis = r.getJSONArray("lumis")
            assertEquals(lumis.length(), s.lumis.size)
            s.lumis.forEachIndexed { k, l ->
                val w = lumis.getJSONObject(k)
                val want = listOf("x", "y", "size", "face", "rot", "sx", "sy", "labelY").map { w.getDouble(it) }.toDoubleArray()
                assertArrayEquals(want, doubleArrayOf(l.x, l.y, l.size, l.face.toDouble(), l.rot, l.sx, l.sy, l.labelY), 1e-4)
            }
        }
    }

    @Test fun tones() {
        assertEquals(LumiTone.CRIMSON, LumiMood.RED_LOCK.tone)
        listOf(LumiMood.ASK, LumiMood.VOICE, LumiMood.DONE).forEach { assertEquals(LumiTone.PRISM, it.tone) }
        assertEquals(LumiTone.PRISM, LumiMood.THINK.tone)
    }

    @Test fun lightWhiteIsTheDefaultLook() {
        assertEquals(GlassMode.LIGHT, GlassMode.fromKey("khong-co"))
        assertEquals("white", Themes.byKey("khong-co").key)
        assertTrue(Themes.byKey("white").light)
        assertEquals(15, Themes.all.map { it.key }.distinct().size)
        Mode.values().forEach { m -> assertEquals(Themes.keyForMode(m), Themes.byKey(Themes.keyForMode(m)).key) }
        listOf("morning", "afternoon", "evening", "night").forEach { assertEquals(Themes.keyForSlot(it), Themes.byKey(Themes.keyForSlot(it)).key) }
    }
}
