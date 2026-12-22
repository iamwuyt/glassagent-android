package com.glassagent.android

import com.glassagent.android.agent.ActionReader
import com.glassagent.android.agent.RunQueue
import com.glassagent.android.agent.RunRequest
import com.glassagent.android.agent.Rounds
import com.glassagent.android.data.Skill
import com.glassagent.android.data.SkillRepository
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunQueueTest {
    private fun req(prompt: String? = null, skill: Skill? = null, rounds: Int = 1, mode: String = "hybrid", infinite: Boolean = false) =
        RunRequest("x", prompt, skill, mode, humanize = false, infinite = infinite, durationSec = 60, targetLimit = null, rounds = rounds)

    @Test fun queueRunsInOrderAndSkipsDuplicates() {
        val q = RunQueue<RunRequest>(maxSize = 2) { a, b -> a.sameJob(b) }
        assertEquals(RunQueue.Added.QUEUED, q.add(req("mở Zalo")))
        assertEquals(RunQueue.Added.DUPLICATE, q.add(req("mở Zalo")))
        assertEquals(RunQueue.Added.QUEUED, q.add(req(skill = Skill("a", "A"))))
        assertEquals(RunQueue.Added.FULL, q.add(req("mở TikTok")))
        assertEquals("mở Zalo", q.next()?.prompt)
        assertEquals("a", q.next()?.skill?.id)
        assertNull(q.next())
    }

    @Test fun clearReturnsWhatWasDropped() {
        val q = RunQueue<String> { a, b -> a == b }
        q.add("1")
        q.add("2")
        assertEquals(listOf("1", "2"), q.clear())
        assertEquals(0, q.size)
    }

    @Test fun countedRunIsNotCutByTheTimer() {
        assertTrue(req(rounds = 3).noDeadline)
        assertFalse(req(rounds = Rounds.LOOP).noDeadline)
        assertTrue(req(rounds = Rounds.LOOP, infinite = true).noDeadline)
        assertFalse(req(rounds = 3, mode = "ai").noDeadline)
    }

    @Test fun roundsDefaultToOneAndSurviveExport() {
        assertEquals(1, SkillRepository.skillFromJson(JSONObject("{\"id\":\"a\",\"name\":\"cũ\"}")).rounds)
        val s = Skill("a", "A", rounds = 7)
        assertEquals(7, SkillRepository.importJson(SkillRepository.exportJson(s)).rounds)
        assertEquals(Rounds.MAX, SkillRepository.skillFromJson(JSONObject("{\"rounds\":9999}")).rounds)
        assertEquals("Lặp liên tục", Rounds.label(Rounds.clamp(-1)))
    }

    @Test fun brokenReplyIsAskedAgain() = runBlocking {
        val replies = ArrayDeque(listOf("{\"action\":\"tap\",\"ind", "{\"action\":\"nhảy\"}", "{\"action\":\"done\",\"text\":\"xong\"}"))
        val reminders = ArrayList<String>()
        val act = ActionReader.read { reminders.add(it); replies.removeFirst() }
        assertEquals("done", act?.action)
        assertEquals("", reminders[0])
        assertTrue(reminders[1].contains("sai định dạng"))
    }

    @Test fun givesUpAfterThreeBrokenReplies() = runBlocking {
        var n = 0
        assertNull(ActionReader.read { n++; "không phải JSON" })
        assertEquals(ActionReader.MAX_ASKS, n)
    }
}
