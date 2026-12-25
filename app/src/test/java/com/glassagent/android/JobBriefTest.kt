package com.glassagent.android

import com.glassagent.android.agent.JobBrief
import com.glassagent.android.agent.JobPace
import com.glassagent.android.agent.JobReader
import com.glassagent.android.agent.JobReport
import com.glassagent.android.agent.RunLog
import com.glassagent.android.agent.StopRule
import com.glassagent.android.ai.ContextPacker
import com.glassagent.android.ai.TokenBudget
import com.glassagent.android.data.Msg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Đọc câu trả lời của bước đọc hiểu và kể lại một lần chạy, cho nhiều loại việc khác nhau. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JobBriefTest {
    private fun read(said: String, answer: String) = JobReader.parse(answer, said)

    @Test fun differentKindsOfJobs() {
        val jobs = listOf(
            Triple("lướt TikTok và thả tim giống người thật, chạy trong 10 phút", """{"kind":"job","minutes":10}""", StopRule(600)),
            Triple("nghe nhạc trên YouTube nửa tiếng", """{"kind":"job","minutes":30}""", StopRule(1800)),
            Triple("đọc báo tới 9 giờ thì thôi", """```json
                {"kind":"job","minutes":"45"}```""", StopRule(2700)),
            Triple("thả tim 20 video", """{"kind":"job","count":20,"unit":"video"}""", StopRule(0, 20, "video")),
            Triple("xóa mười ảnh mờ gần nhất", """{"kind":"job","count":10,"unit":"ảnh"}""", StopRule(0, 10, "ảnh")),
            Triple("lướt 5 phút hoặc đủ 8 bài thì dừng", """{"kind":"job","minutes":5,"count":8,"unit":"bài"}""", StopRule(300, 8, "bài")),
            Triple("tìm quán phở gần đây rồi gửi địa chỉ cho Nam", """{"kind":"job","minutes":0,"count":0,"unit":"","add":false}""", StopRule()),
            Triple("đặt báo thức 6 giờ sáng", """{"kind":"job"}""", StopRule()),
        )
        for ((said, answer, stop) in jobs) assertEquals(said, JobBrief(stop = stop), read(said, answer))
        assertEquals(JobBrief(chat = true), read("vừa rồi gặp vấn đề gì", """{"kind":"chat","goal":"báo cáo","minutes":10}"""))
        assertEquals("một lần thì không phải đếm", StopRule(), read("gửi 1 tin", """{"kind":"job","count":1}""")!!.stop)
    }

    @Test fun limitsTheUserNeverSaidAreDropped() {
        assertEquals(StopRule(), read("mở Zalo rồi nhắn cho mẹ", """{"kind":"job","minutes":10,"count":5}""")!!.stop)
        val more = read("làm tiếp đi", """{"kind":"job","goal":"Lướt TikTok và thả tim thêm 4 phút","minutes":4}""")!!
        assertEquals("làm tiếp thì lấy phần còn lại của việc cũ", 240, more.stop.seconds)
        assertEquals("làm tiếp đi\nHiểu theo cuộc trò chuyện: Lướt TikTok và thả tim thêm 4 phút", more.prompt("làm tiếp đi"))
        assertEquals("mở Zalo", JobBrief().prompt("mở Zalo"))
        assertEquals("quá dài thì chặn ở 2 giờ", 7200, read("chạy 5 tiếng", """{"kind":"job","minutes":300}""")!!.stop.seconds)
    }

    @Test fun brokenAnswersAreRefused() {
        listOf("", "chat", "{}", """{"kind":"khác"}""", """{"kind":"job",""", """{"action":"tap"}""").forEach { assertNull(it, read("mở Zalo", it)) }
    }

    @Test fun theReaderSeesTheTalkAndStaysSmall() {
        val long = "Nội dung rất dài được chép lại nhiều lần để thử giới hạn. "
        val before = (1..30).map { Msg(if (it % 2 == 1) "user" else "ai", "Tin $it. " + long.repeat(40)) } + Msg("ai", "Đã đủ 10 phút.")
        val p = JobReader.prompt("làm tiếp đi", before, long.repeat(200))
        assertTrue("Lumi: Đã đủ 10 phút." in p && p.endsWith("làm tiếp đi"))
        assertFalse("Tin 2." in p)
        val total = TokenBudget.estimate(JobReader.SYSTEM) + TokenBudget.estimate(p)
        assertTrue("$total", total + ContextPacker.AGENT_OUTPUT < ContextPacker.TOTAL / 2)
    }

    @Test fun aRunIsToldFromItsLog() {
        fun e(n: Int, action: String, ok: Boolean = true, note: String = "") = RunLog.Entry(n * 1000L, "Bước $n", action, ok, 5, note, null, n = n)
        val r = RunLog.Run(
            "run_1", "lướt TikTok", 1000, 605_000, "Đã đủ 10 phút.",
            mutableListOf(e(1, "Mở ứng dụng TikTok"), e(2, "Vuốt lên"), e(3, "Vuốt lên"), e(4, "Chạm Thích", false, "nút bị che"), e(5, "Chạm Thích"), e(6, "Chờ màn hình")),
        )
        assertEquals("Trong 10 phút 04 giây, Lumi làm 6 bước, nhiều nhất là vuốt lên 2 lần, mở ứng dụng TikTok 1 lần, chạm Thích 1 lần. Có 1 bước không thành công.", JobReport.spoken(r))
        val full = JobReport.full(r)
        listOf("Việc: lướt TikTok", "Kết thúc: Đã đủ 10 phút.", "Vuốt lên 2 lần", "1 bước không thành công", "bước 4 Chạm Thích (hỏng) (nút bị che)").forEach { assertTrue("$it | $full", it in full) }
        assertTrue("đang chạy được" in JobReport.full(r.copy(endedAt = 0), 61_000))
        assertEquals("", JobReport.spoken(RunLog.Run("run_2", "chưa làm gì", 0, 5)))
    }

    @Test fun paceTellsOnlyWhatTheJobNeeds() {
        val plain = JobPace.line(StopRule(), 65_000, 0, 0, 4)
        assertEquals("Tiến độ: Đã chạy 1 phút 5 giây, đang ở bước 4.", plain)
        assertTrue("Còn 6 phút." in JobPace.line(StopRule(600), 240_000, 360_000, 0, 9))
        assertTrue("7/20 video" in JobPace.line(StopRule(0, 20, "video"), 1000, 0, 7, 9))
        assertTrue("0/5 lần" in JobPace.line(StopRule(0, 5), 1000, 0, 0, 1))
    }
}
