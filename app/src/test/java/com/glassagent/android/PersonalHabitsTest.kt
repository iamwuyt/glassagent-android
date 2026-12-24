package com.glassagent.android

import com.glassagent.android.agent.local.Choice
import com.glassagent.android.agent.local.Habit
import com.glassagent.android.agent.local.LocalActionExecutor
import com.glassagent.android.agent.local.LocalActionExecutor.Decision
import com.glassagent.android.agent.local.LocalActionRegistry
import com.glassagent.android.agent.local.LocalAsk
import com.glassagent.android.agent.local.LocalGuess
import com.glassagent.android.agent.local.LocalGuesser
import com.glassagent.android.agent.local.PersonalHabits
import com.glassagent.android.assist.VoiceRouter
import com.glassagent.android.data.AppState
import com.glassagent.android.data.SettingsPage
import com.glassagent.android.ui.components.GuideLinks
import com.glassagent.android.ui.lumi.Welcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

/** Lumi học thói quen nói: nhớ lựa chọn trên thẻ hỏi lại, nhớ câu để AI, xóa và hoàn tác, không bao giờ vượt Tầng Cam. Kèm Trung tâm Hướng dẫn. */
class PersonalHabitsTest : LocalDevice() {
    private val router get() = LocalActionRegistry.router
    private val habits get() = AppState.habits

    @After
    fun back() {
        AppState.localConfirm.set(LocalGuess.AUTO)
        AppState.tempSession = null
        AppState.settingsSpot = null
    }

    /** Lumi hiểu câu này theo thói quen đã học rồi hỏi lại nếu cần. */
    private fun decide(said: String, answer: Choice?): Decision {
        val g = router.guess(said, habits = habits)!!
        val job = CoroutineScope(Dispatchers.IO).async { LocalActionExecutor.decide(ctx, g, said, "s1") }
        until(said) {
            LocalAsk.now?.let {
                if (answer == null) throw AssertionError("$said: hỏi ngoài ý muốn: ${it.text}")
                LocalAsk.reply(answer)
            }
            job.isCompleted
        }
        return job.getCompleted()
    }

    private fun ran(d: Decision) = LocalGuesser.label((d as Decision.Run).m)
    private fun learned() = habits.rows().associate { it.said to habits.name(it) }

    /** Cùng bảng với PC và iPhone. */
    @Test fun learnsLikeThePc() {
        val data = JSONObject(File("../lumi-doi-chieu/local_phrases.json").readText())
        val now = LocalDateTime.parse(data.getString("now"))
        val rows = data.getJSONArray("habits").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        assertTrue(rows.size > 30)
        for (c in rows) {
            habits.clear()
            val say = c.getString("say")
            val g = router.guess(say, now)
            val all = g?.let { listOf(it.best) + it.others }.orEmpty()
            val pick = c.getString("pick")
            val picked = if (pick == "ai") null else all.getOrNull(if (pick == "run") 0 else pick.toInt())
            var got: List<String>? = null
            if ((pick == "ai" || picked != null) && habits.learn(say, picked)) {
                val h = habits.find(say)!!
                got = listOf(h.to, h.op, h.say)
                router.guess(say, now, habits = habits)?.let {
                    assertTrue(say, it.learned && it.confidence == 100)
                    got = got!! + listOf(LocalGuesser.label(it.best, now)) + listOf(LocalGuess.AUTO, LocalGuess.ALWAYS).map { m -> if (it.mustAsk(m)) "1" else "0" }
                }
            }
            assertEquals("$say, $pick", c.optJSONArray("android")?.let { a -> (0 until a.length()).map { a.get(it).toString() } }, got)
        }
    }

    @Test fun secondChoiceIsRememberedThenRunsAtOnce() {
        assertEquals("hẹn giờ 10 phút", ran(decide("hẹn giờ", Choice.OTHER_1)))
        assertEquals(mapOf("hẹn giờ" to "Hẹn giờ 10 phút"), learned())
        assertEquals("hẹn giờ 10 phút", ran(decide("Hẹn  giờ!", null)))
        assertEquals(2, habits.rows().single().count)
        AppState.localConfirm.set(LocalGuess.ALWAYS)
        assertEquals("hẹn giờ 10 phút", ran(decide("hẹn giờ", Choice.RUN)))
    }

    @Test fun askAiIsRemembered() {
        assertTrue(decide("tắt wifi", Choice.AI) is Decision.ToAi)
        assertEquals(mapOf("tắt wifi" to "Hỏi AI"), learned())
        assertNull(router.guess("tắt wifi", habits = habits))
        assertNull(VoiceRouter.instant("tắt wifi", emptyList(), habits = habits))
        assertTrue(VoiceRouter.instant("tắt wifi", emptyList()) != null)
    }

    @Test fun nothingToLearn() {
        decide("tắt wifi", Choice.NO)
        AppState.localConfirm.set(LocalGuess.ALWAYS)
        decide("tăng âm lượng lên 80%", Choice.RUN) // câu vốn đã rõ
        AppState.localConfirm.set(LocalGuess.AUTO)
        AppState.tempSession = "s1"
        decide("tắt wifi", Choice.RUN)
        decide("hẹn giờ", Choice.OTHER_1)
        assertEquals(emptyMap<String, String>(), learned())
    }

    @Test fun forgetUndoClearAndRestart() {
        decide("tat wifi", Choice.RUN)
        habits.learn("khóa máy tính", null)
        val h = habits.find("tat wifi")!!
        habits.forget("tat wifi")
        assertEquals(setOf("khóa máy tính"), learned().keys)
        assertTrue(router.guess("tat wifi", habits = habits)!!.mustAsk(LocalGuess.AUTO))
        assertTrue(habits.restore(h))
        val again = PersonalHabits(File(ctx.filesDir, "habits.json")) { router }
        assertEquals(habits.rows(), again.rows())
        habits.clear()
        assertEquals(emptyList<Habit>(), habits.rows() + PersonalHabits(File(ctx.filesDir, "habits.json")) { router }.rows())
    }

    @Test fun keepsTheMostRecentAndSurvivesABrokenFile() {
        repeat(PersonalHabits.MOST + 3) { habits.learn("câu số $it", null) }
        assertEquals(PersonalHabits.MOST, habits.rows().size)
        assertTrue(habits.find("câu số 0") == null && habits.find("câu số ${PersonalHabits.MOST + 2}") != null)
        val file = File(ctx.cacheDir, "hong.json")
        listOf("", "{", "{}", "[1]", """[{"said":"a"}]""", """[{"said":"tat wifi","to":"9999"}]""", """[{"said":"","to":"05"}]""").forEach {
            file.writeText(it)
            assertEquals(it, emptyList<Habit>(), PersonalHabits(file) { router }.rows())
        }
    }

    /** Thói quen chỉ giúp chọn đúng lệnh: việc Tầng Cam vẫn hiện thẻ xin phép, từ chối thì không có gì chạy. */
    @Test fun orangeStillAsksAndRedIsNeverLearned() {
        val said = "khoa may tinh"
        val orange = router.guess(said)!!
        assertEquals("orange", orange.best.tier)
        assertTrue(habits.learn(said, orange.best))
        val g = router.guess(said, habits = habits)!!
        assertTrue(g.learned && g.mustAsk(LocalGuess.AUTO, orangeAsks = false) && g.mustAsk(LocalGuess.ALWAYS, orangeAsks = false))
        assertFalse(habits.learn("tắt wifi", router.match("tắt wifi")!!.copy(tier = "red")))
        // Sửa tệp bằng tay cũng không hạ được tầng, vì tầng luôn đọc từ rules.json.
        val file = File(ctx.cacheDir, "gia.json").apply { writeText("""[{"said":"làm việc kia","to":"${orange.best.id}","op":"${orange.best.op}","say":"khóa máy tính","tier":"green"}]""") }
        assertEquals("orange", router.guess("làm việc kia", habits = PersonalHabits(file) { router })!!.best.tier)
    }

    // ---------- Trung tâm Hướng dẫn ----------
    @Test fun guideIsCompleteAndEveryLinkOpensAPage() {
        val guide = Welcome.guide(ctx)
        assertEquals(listOf("lumi", "quick", "call", "skills", "safety", "lan", "tips", "fix"), guide.map { it.id })
        val raw = ctx.assets.open("guide.json").bufferedReader().use { it.readText() }
        assertFalse(raw.any { it in "&\u2014\u2013" || Character.getType(it) == Character.OTHER_SYMBOL.toInt() || it.isSurrogate() })
        for (s in guide) {
            assertTrue(s.id, s.links.isNotEmpty() && s.blocks.all { it.text.isNotEmpty() || it.rows.isNotEmpty() || it.say.isNotEmpty() })
            for (b in s.blocks) for (say in b.say) assertTrue(say, router.match(say) != null)
        }
        val tabs = guide.flatMap { it.links }.map { it.second }.distinct().associateWith { GuideLinks.open(it); AppState.settingsPage }
        assertEquals(
            mapOf(
                "look" to SettingsPage.LOOK, "sound" to SettingsPage.LOOK, "assist" to SettingsPage.ASSIST, "habits" to SettingsPage.HABITS,
                "safety" to SettingsPage.SAFETY, "link" to SettingsPage.DEVICES, "access" to SettingsPage.ACCESS, "model" to SettingsPage.KEYS,
                "skills" to SettingsPage.SKILLS, "mcp" to SettingsPage.MCP, "log" to SettingsPage.LOG, "bugs" to SettingsPage.BUGS,
            ), tabs,
        )
    }}
