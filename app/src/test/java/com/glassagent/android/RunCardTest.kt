package com.glassagent.android

import com.glassagent.android.agent.JobPace
import com.glassagent.android.agent.JobReport
import com.glassagent.android.agent.RiskGuard
import com.glassagent.android.agent.RunCard
import com.glassagent.android.agent.RunItem
import com.glassagent.android.agent.RunLog
import com.glassagent.android.agent.StopRule
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Thẻ và lời kể do app tự viết từ nhật ký, không cần AI. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RunCardTest {
    private fun e(n: Int, action: String, ok: Boolean = true, note: String = "") = RunLog.Entry(n * 1000L, "Bước $n", action, ok, 5, note, null, n = n)
    private val r = RunLog.Run(
        "run_1", "lướt TikTok", 1000, 605_000, "Đã đủ 10 phút.",
        mutableListOf(e(1, "Mở ứng dụng TikTok"), e(2, "Vuốt lên"), e(3, "Vuốt lên"), e(4, "Chạm Thích", false, "Chạm thất bại"), e(5, "Chạm Thích", false, "Chạm thất bại"), e(6, "Chờ màn hình")),
    )

    @Test fun theCardHoldsWhatTheNextQuestionNeeds() {
        val card = RunCard.of(r, "lướt TikTok 10 phút", StopRule(600, 20, "video"), 7, "time_up", 5, listOf(RunItem("Mèo mở cửa", "TikTok, kênh A", "Vui")), "Chào Nam")
        val o = JSONObject(card)
        assertEquals("""{"minutes":10,"count":20,"unit":"video"}""", o.getJSONObject("stop").toString())
        assertEquals(listOf(604, 5, 4, 2, 7), listOf("ran_sec", "paused_sec", "steps_ok", "steps_failed", "counted").map { o.getInt(it) })
        assertEquals("time_up", o.getString("end"))
        assertEquals("""{"action":"Vuốt lên","times":2}""", o.getJSONArray("did").getJSONObject(0).toString())
        assertEquals("lỗi giống nhau thì gộp", """[{"step":5,"what":"Chạm Thích","why":"Chạm thất bại","times":2}]""", o.getJSONArray("errors").toString())
        assertEquals("""{"n":1,"title":"Mèo mở cửa","where":"TikTok, kênh A","note":"Vui"}""", o.getJSONArray("items").getJSONObject(0).toString())
        assertEquals("Chào Nam", RunCard.draft(card))
        assertTrue(RunCard.limited(card))
        val plain = RunCard.of(r.copy(endedAt = 0), "mở đèn", StopRule(), now = 61_000)
        assertEquals("running", JSONObject(plain).getString("end"))
        assertFalse(RunCard.limited(plain) || RunCard.limited("") || RunCard.draft("hỏng").isNotEmpty())
    }

    @Test fun aRunIsToldFromItsLog() {
        assertEquals("Trong 10 phút 04 giây, Lumi làm 6 bước, nhiều nhất là vuốt lên 2 lần, mở ứng dụng TikTok 1 lần. Có 2 bước không thành công.", JobReport.spoken(r))
        val full = JobReport.full(r)
        listOf("Việc: lướt TikTok", "Kết thúc: Đã đủ 10 phút.", "Vuốt lên 2 lần", "2 bước không thành công", "bước 4 Chạm Thích (hỏng) (Chạm thất bại)").forEach { assertTrue("$it | $full", it in full) }
        assertEquals("bước 4 Chạm Thích (hỏng) (Chạm thất bại)\nbước 5 Chạm Thích (hỏng) (Chạm thất bại)", JobReport.errors(r))
        assertTrue("đang chạy được" in JobReport.full(r.copy(endedAt = 0), 61_000))
        assertEquals("", JobReport.spoken(RunLog.Run("run_2", "chưa làm gì", 0, 5)))
    }

    @Test fun theStatusLineIsShortAndRulesComeOnlyWhenNeeded() {
        assertEquals("Trạng thái: giờ 1:05; bước 4; lỗi liền 0", JobPace.line(StopRule(), 65_000, 0, 0, 4))
        assertEquals("Trạng thái: giờ 4:10/10:00; bước 52; lỗi liền 2; đếm 7/20 video", JobPace.line(StopRule(600, 20, "video"), 250_000, 350_000, 7, 52, 2))
        assertEquals("lệch vài phần nghìn giây vẫn ghi đúng giờ hẹn", "Trạng thái: giờ 0:00/0:03; bước 1; lỗi liền 0", JobPace.line(StopRule(3), 10, 2985, 0, 1))
        assertEquals("", JobPace.rule(StopRule()))
        assertTrue("sec" in JobPace.rule(StopRule(600)) && "plus" !in JobPace.rule(StopRule(600)))
        assertTrue("thêm một lần" in JobPace.rule(StopRule(0, 5)))
    }

    @Test fun onlyRealSendButtonsAreHeld() {
        for (b in listOf("Gửi", "Gửi tin nhắn", "GỬI", "Đăng", "Đăng bài", "Send", "Post", " Gửi ")) assertTrue(b, RiskGuard.sends(b))
        assertTrue(RiskGuard.sends("", "btn_send"))
        for (b in listOf("Bạn: đã gửi một ảnh", "Bài đăng", "Đăng nhập bằng tài khoản Google", "Đăng nhập", "Đăng ký", "Đăng xuất", "Xóa", "Đang gửi", "")) assertFalse(b, RiskGuard.sends(b))
    }
}
