package com.glassagent.android

import com.glassagent.android.agent.Orchestrator
import com.glassagent.android.agent.RunCard
import com.glassagent.android.agent.RunLog
import com.glassagent.android.agent.Situation
import com.glassagent.android.agent.StopRule
import com.glassagent.android.agent.ToolCall
import com.glassagent.android.agent.UiTask
import com.glassagent.android.ai.ContextPacker
import com.glassagent.android.ai.TokenBudget
import com.glassagent.android.data.Msg
import com.glassagent.android.data.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Bộ não đọc câu trả lời của AI, giữ điều AI không được tự quyết, và gói cuộc trò chuyện cho gọn. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OrchestratorTest {
    private fun task(fields: String, said: String, before: List<Msg> = emptyList(), card: String = ""): UiTask =
        Orchestrator.settle((Orchestrator.parse("""{"calls":[{"tool":"run_ui_task"$fields}]}""")!!.calls.single() as ToolCall.Run).task, said, before, card)

    @Test fun differentKindsOfJobs() {
        fun stop(s: String) = ""","stop_condition":{$s}"""
        val jobs = listOf(
            Triple("lướt TikTok và thả tim giống người thật, chạy trong 10 phút", stop(""""minutes":10"""), StopRule(600)),
            Triple("nghe nhạc trên YouTube nửa tiếng", stop(""""minutes":30"""), StopRule(1800)),
            Triple("đọc báo tới 9 giờ thì thôi", stop(""""minutes":"45""""), StopRule(2700)),
            Triple("thả tim 20 video", stop(""""count":20,"unit":"video""""), StopRule(0, 20, "video")),
            Triple("xóa mười ảnh mờ gần nhất", stop(""""count":10,"unit":"ảnh""""), StopRule(0, 10, "ảnh")),
            Triple("lướt 5 phút hoặc đủ 8 bài thì dừng", stop(""""minutes":5,"count":8,"unit":"bài""""), StopRule(300, 8, "bài")),
            Triple("tìm quán phở gần đây rồi gửi địa chỉ cho Nam", stop(""""minutes":0,"count":0,"unit":"","add":false"""), StopRule()),
            Triple("đặt báo thức 6 giờ sáng", "", StopRule()),
            Triple("gửi 1 tin", stop(""""count":1"""), StopRule()),
            Triple("chạy 5 tiếng", stop(""""minutes":300"""), StopRule(7200)),
        )
        for ((said, fields, want) in jobs) assertEquals(said, want, task(fields, said).stop)
    }

    @Test fun aiCannotInventLimitsOrPermission() {
        val timed = ""","goal":"Lướt tiếp","stop_condition":{"minutes":4}"""
        assertEquals("người dùng không nêu thì bỏ", StopRule(), task(timed, "lướt tiếp đi").stop)
        assertEquals("làm tiếp thì lấy phần còn lại của việc cũ", 240, task(timed, "làm tiếp đi", listOf(Msg("user", "lướt 10 phút"))).stop.seconds)
        assertEquals(240, task(timed, "làm tiếp đi", card = """{"stop":{"minutes":10}}""").stop.seconds)

        val send = ""","text":"Chào Nam","to":"Nam","send":true"""
        val card = """{"draft":"Chào"}"""
        for (said in listOf("gửi đi", "ok gửi luôn nhé", "Đăng đi", "gui di", "send it")) assertTrue(said, task(send, said, card = card).send)
        for (said in listOf("ok", "đừng gửi", "khoan hãy gửi", "chưa cần gửi vội", "gửi chưa?", "đã gửi chưa", "đang làm gì đó")) assertFalse(said, task(send, said, card = card).send)
        assertFalse("không có bản nháp nào trong chat", task(send, "gửi đi").send)
        assertFalse("không có nội dung thì không biết gửi gì", task(""","send":true""", "gửi đi", card = card).send)
    }

    @Test fun notSendingIsKeptEvenWhenAiForgets() {
        for (said in listOf("soạn tin cho mẹ nhưng đừng gửi", "viết bài chưa đăng vội", "soan tin cho Nam, chua gui")) assertTrue(said, task("", said).hold)
        assertTrue(task(""","constraints":["không được gửi tin"]""", "xem tin rồi soạn câu trả lời").hold)
        for (said in listOf("gửi tin cho mẹ", "đang rảnh, mở nhạc đi", "không mở được Zalo, thử lại")) assertFalse(said, task("", said).hold)
    }

    @Test fun answersFromManyModelsAreRead() {
        assertEquals(listOf(ToolCall.Reply("Chào")), Orchestrator.parse("""```json
            {"calls":[{"tool":"reply_chat","message":"Chào"}]}```""")!!.calls)
        assertEquals("một lệnh không bọc", listOf(ToolCall.Search("giá vàng")), Orchestrator.parse("""{"tool":"search_web","query":"giá vàng"}""")!!.calls)
        assertEquals("hỏi rồi thì chưa làm", listOf(ToolCall.Ask("Gửi ai?")), Orchestrator.parse("""{"calls":[{"tool":"run_ui_task"},{"tool":"ask_user","question":"Gửi ai?"}]}""")!!.calls)
        assertEquals("a\nb\nc", Orchestrator.parse("""{"calls":[{"tool":"reply_chat","message":"Chào"}],"memo":"a\nb\n\nc\nd"}""")!!.memo)
        for (bad in listOf("", "chào bạn", "{}", """{"calls":[]}""", """{"calls":[{"tool":"xóa máy"}]}""", """{"calls":[{"tool":"reply_chat","message":""}]}""", """{"calls":[{"tool":"""))
            assertNull(bad, Orchestrator.parse(bad))
    }

    @Test fun theJobKeepsTheUsersWordsAndTheAgreedText() {
        assertEquals("mở Zalo", UiTask().prompt("mở Zalo"))
        val p = UiTask(goal = "Gửi tin cho Nam", limits = listOf("không gọi điện"), until = "đã gửi", text = "Mai  10h\nhọp nhé", to = "Nam").prompt("gửi đi")
        assertEquals("gửi đi\nHiểu theo cuộc trò chuyện: Gửi tin cho Nam\nXong khi: đã gửi\nKhông được làm: không gọi điện\nNội dung phải nhập đúng nguyên văn, gửi tới Nam:\nMai  10h\nhọp nhé", p)
        assertTrue("không bấm Gửi" in UiTask(hold = true).prompt("soạn tin"))
    }

    @Test fun oldTalkIsShortenedAndSummedUpOnlyWhenThereIsEnough() {
        fun talk(n: Int, memo: String = "", at: Int = 0) = Session("s", "agent", "", false, 0, (1..n).map { Msg(if (it % 2 == 1) "user" else "ai", "Tin số $it. " + "dài ".repeat(100)) }, memo = memo, memoAt = at)
        val short = Orchestrator.context(talk(9), Situation())
        assertTrue("6 tin gần nhất nguyên văn", (4..9).all { "Tin số $it. " + "dài ".repeat(100).trim() in short })
        assertTrue("tin cũ hơn chỉ còn đoạn đầu", "Tin số 3." in short && "Tin số 3. " + "dài ".repeat(100).trim() !in short)
        assertFalse("ba tin cũ thì chưa cần tóm tắt", "\"memo\"" in short)
        assertTrue("\"memo\"" in Orchestrator.context(talk(10), Situation()))
        val later = Orchestrator.context(talk(12, "Đang hẹn Nam họp", 6), Situation())
        assertTrue("Đang hẹn Nam họp" in later && "Tin số 7." in later)
        assertFalse("phần đã tóm tắt không gửi lại", "Tin số 6." in later || "\"memo\"" in later)
    }

    @Test fun theBrainStaysSmallAndItsFixedPartComesFirst() {
        val long = "Nội dung rất dài được chép lại nhiều lần để thử giới hạn. ".repeat(200)
        val talk = Session("s", "agent", "", false, 0, (1..40).map { Msg(if (it % 2 == 1) "user" else "ai", long) }, memo = "Tóm tắt")
        val fixed = TokenBudget.estimate(Orchestrator.SYSTEM)
        val total = fixed + TokenBudget.estimate(Orchestrator.context(talk, Situation(RunCard.of(run(), long, StopRule(600), draft = "Chào".repeat(50)), "Trạng thái: giờ 1:00")))
        assertTrue("cố định $fixed, cả lượt $total", total + ContextPacker.AGENT_OUTPUT < ContextPacker.TOTAL)
        assertTrue(Orchestrator.SYSTEM.startsWith(ContextPacker.LUMI_CORE))
        assertFalse("không có gì thay đổi theo lúc gọi", Regex("\\d{2}:\\d{2}").containsMatchIn(Orchestrator.SYSTEM))
        assertTrue(ContextPacker.chatSystem("Quýt").substringAfter(ContextPacker.TEXT_GUARD).contains("Bây giờ:"))
    }

    private fun run() = RunLog.Run("run_1", "lướt TikTok", 1000, 605_000)
}
