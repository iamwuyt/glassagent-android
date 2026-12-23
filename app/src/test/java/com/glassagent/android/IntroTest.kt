package com.glassagent.android

import com.glassagent.android.ui.lumi.IntroPose
import com.glassagent.android.ui.lumi.LumiScript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class IntroTest {
    private fun read(path: String) = File("..", path).readText()
    private val intros = LumiScript.intros(read("lumi/intros.json"))
    private val steps = LumiScript.tour(read("lumi/tour.json"))
    private val sounds = Regex("\"id\": \"(\\w+)\"").findAll(read("sounds/catalog.json")).map { it.groupValues[1] }.toSet()

    @Test fun fiveIntrosWithRealSoundsAndOrderedLines() {
        assertEquals(listOf("minimal", "dynamic", "cute", "cinematic", "interactive"), intros.map { it.id })
        for (i in intros) {
            assertTrue(i.sec in 6.5..8.5)
            assertTrue(i.track in sounds)
            assertEquals(i.beats.map { it.at }.sorted(), i.beats.map { it.at })
            i.beats.forEachIndexed { n, b -> assertEquals(n, i.beatAt(b.at)); assertTrue(b.sfx, b.sfx in sounds) }
        }
    }

    @Test fun lumiMovesSmoothlyAndStaysInFrame() {
        for (i in intros) {
            var before: IntroPose? = null
            for (n in 0..(i.sec * 60).toInt()) {
                val p = IntroPose.at(i.id, n / 60.0)
                assertTrue(p.scaleX in 0.3..1.2 && p.scaleY in 0.3..1.2 && abs(p.y) <= 45 && p.eyes in 0.0..1.0 && p.arc in 0.0..1.0)
                before?.let { assertTrue("${i.id} giật ở ${n / 60.0}", abs(p.scaleY - it.scaleY) < 0.04 && abs(p.y - it.y) < 6) }
                before = p
            }
        }
    }

    @Test fun neverRepeatsTheLastIntro() {
        for (last in intros.map { it.id }) for (r in listOf(0.0, 0.3, 0.6, 0.999)) assertNotEquals(last, LumiScript.pick(intros, last, r).id)
        assertEquals("minimal", LumiScript.pick(intros, "", 0.0).id)
    }

    @Test fun eightStepsPointAtRealButtons() {
        assertEquals(8, steps.size)
        val code = File("src/main/java").walk().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        for (s in steps) {
            assertTrue(s.sfx, s.sfx in sounds)
            s.target?.let { assertTrue(it, "tourSpot(\"$it\")" in code) }
        }
    }

    @Test fun wordingFollowsTheRules() {
        val words = intros.flatMap { i -> i.beats.flatMap { listOf(it.title, it.sub) } + i.button } + steps.flatMap { listOf(it.title, it.body, it.tip) }
        for (w in words) assertFalse(w, w.isBlank() || '&' in w || w.codePoints().anyMatch { it in 0x1F000..0x1FFFF || it in 0x2600..0x27BF })
    }

    /** Số đo lấy từ bản PC (introPose.mjs), để ba app chuyển động giống hệt nhau. */
    @Test fun movesExactlyLikeThePcVersion() {
        val rows = """
            minimal 0.7 0.858501 0.858501 0 0 0 0.65601 1 2.2 0.55 0
            minimal 2.5 1 1 0 0 0 1 1 3.8 0.8 0
            minimal 4.3 1.02 1.02 0 0 0.389711 1 1 4.2 0.85 0
            minimal 6 1 1 0 0 0 1 1 3.6 0.78 0
            dynamic 0.6 0.924554 0.924554 0 0 0 0.828532 1 4.4 1.45 0.859392
            dynamic 2.4 1.02673 1.02673 0 0 0 1 1 4.2 1.5 0.888381
            dynamic 4.2 1.019151 1.019151 0 0 0 1 1 4 1.35 0.784
            dynamic 6 1 1 0 0 0 1 1 3.6 1 0
            cute 0.4 0.951873 1.050561 13.02237 0 0 0.998628 1 4.6 1.15 0
            cute 2.6 1 1 -1.700432 0.074819 0.557742 1 1 4.5 1 0
            cute 4.7 0.990117 1.009982 -7.440867 0 0 1 1 4.6 1.1 0
            cute 6.9 1 1 -2.293595 0.033323 0 1 1 4.2 0.92 0
            cinematic 1 0.975657 0.975657 0 0 0 0 0.837716 2 0.65 0
            cinematic 3 1 1 0 0 0 0.875 1 4.4 0.9 0
            cinematic 5.5 1.03 1.03 0 0 0 1 1 4.8 1.3 0
            cinematic 7.5 1 1 0 0 0 1 1 3.8 0.85 0
            interactive 0.9 0.965 0.965 0 0 0 0.875 1 3 0.6 0
            interactive 3 1 1 0 0 0 1 1 4.5 0.9 0
            interactive 5 1 1 0 0 0 1 1 4.8 1 0
        """.trimIndent().lines()
        for (row in rows) {
            val (id, e) = row.split(' ')
            val p = IntroPose.at(id, e.toDouble())
            val mine = listOf(p.scaleX, p.scaleY, p.y, p.tilt, p.gaze, p.eyes, p.arc, p.wobble, p.speed, p.pulse)
            row.split(' ').drop(2).forEachIndexed { i, v -> assertEquals("$row, cột $i", v.toDouble(), mine[i], 1e-5) }
        }
    }
}
