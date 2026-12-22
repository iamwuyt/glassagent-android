package com.glassagent.android

import com.glassagent.android.sound.Cue
import com.glassagent.android.sound.Cues
import com.glassagent.android.sound.RunEnd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SoundTest {
    private val dir = File("../sounds")
    private val catalog = File(dir, "catalog.json").readText().split("\"tracks\"")
    private fun ids(part: String) = Regex("\"id\": \"(\\w+)\"").findAll(part).map { it.groupValues[1] }.toList()
    private val sfx = ids(catalog[0])
    private val tracks = ids(catalog[1])

    @Test fun everySoundHasItsFiles() {
        assertEquals(40, sfx.size)
        assertEquals(10, tracks.size)
        val want = sfx.flatMap { id -> listOf("glass", "water", "minimal").map { "${it}_$id.m4a" } } + tracks.map { "track_$it.m4a" }
        assertEquals(emptyList<String>(), want.filter { File(dir, it).length() < 500 })
    }

    /** Gõ sai tên thì app chỉ im lặng, nên bắt lỗi ở đây. */
    @Test fun codeOnlyAsksForSoundsThatExist() {
        val code = File("src/main/java").walk().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        val asked = Regex("Sounds\\.sfx\\(([^\\n]*)").findAll(code).flatMap { Regex("\"([a-z_]+)\"").findAll(it.groupValues[1]).map { m -> m.groupValues[1] } }.toSet()
        assertTrue(asked.size > 15)
        assertEquals(emptyList<String>(), asked.filter { it !in sfx })
        val music = Regex("Sounds\\.track\\(\"(\\w+)\"").findAll(code).map { it.groupValues[1] }.toSet()
        assertEquals(emptyList<String>(), music.filter { it !in tracks })
    }

    @Test fun longerRunsGetABiggerCelebration() {
        assertEquals(Cue("done"), Cues.runEnd(RunEnd.DONE, 59_000))
        assertEquals(Cue("celebrate_long"), Cues.runEnd(RunEnd.DONE, 60_000))
        assertEquals(Cue("sunset", music = true), Cues.runEnd(RunEnd.DONE, 300_000))
        for (e in RunEnd.values()) Cues.runEnd(e, 0).let { assertTrue(it.id in if (it.music) tracks else sfx) }
    }

    @Test fun ticksOnlyInTheLastFiveSeconds() {
        assertTrue(Cues.ticks(5) && Cues.ticks(1))
        assertFalse(Cues.ticks(6) || Cues.ticks(0))
    }

    @Test fun pokingLumiCyclesThroughRealSounds() {
        assertEquals(4, (0..3).map(Cues::poke).onEach { assertTrue(it in sfx) }.toSet().size)
        assertEquals(Cues.poke(0), Cues.poke(4))
    }
}
