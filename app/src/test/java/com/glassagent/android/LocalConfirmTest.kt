package com.glassagent.android

import com.glassagent.android.agent.local.Choice
import com.glassagent.android.agent.local.LocalActionExecutor
import com.glassagent.android.agent.local.LocalActionExecutor.Decision
import com.glassagent.android.agent.local.LocalActionRegistry
import com.glassagent.android.agent.local.LocalAsk
import com.glassagent.android.agent.local.LocalGuess
import com.glassagent.android.agent.local.LocalTimers
import com.glassagent.android.assist.Assistant
import com.glassagent.android.data.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lumi hỏi lại trước khi chạy lệnh nhanh dễ nhầm: ba chế độ, chọn lệnh gần nghĩa, và trả lời bằng lời. */
class LocalConfirmTest : LocalDevice() {
    @After
    fun back() {
        AppState.localConfirm.set(LocalGuess.AUTO)
        Assistant.onClose()
    }

    /** Hiểu câu này rồi trả lời thẻ hỏi lại, null: không được hỏi. */
    private fun decide(said: String, answer: Choice?): Pair<Decision, List<String>?> {
        val g = LocalActionRegistry.router.guess(said)!!
        var others: List<String>? = null
        val job = CoroutineScope(Dispatchers.IO).async { LocalActionExecutor.decide(ctx, g, said, "s1") }
        until(said) {
            LocalAsk.now?.let {
                if (answer == null) throw AssertionError("$said: hỏi ngoài ý muốn: ${it.text}")
                others = it.others
                LocalAsk.reply(answer)
            }
            job.isCompleted
        }
        assertNull(LocalAsk.now)
        return job.getCompleted() to others
    }

    private fun ran(d: Decision) = (d as Decision.Run).m

    @Test fun clearCommandsAreNotAsked() {
        assertEquals("01", ran(decide("tăng âm lượng lên 80%", null).first).id)
        AppState.localConfirm.set(LocalGuess.OFF)
        listOf("tắt wifi", "tang am luong len 80%", "đặt báo thức 6 giờ").forEach { decide(it, null) }
    }

    @Test fun choosesAmongTheClosest() {
        val (first, others) = decide("hẹn giờ", Choice.RUN)
        assertEquals("300", ran(first).args["sec"])
        assertEquals(listOf("hẹn giờ 10 phút", "hẹn giờ 30 phút"), others)
        assertEquals("1800", ran(decide("hẹn giờ", Choice.OTHER_2).first).args["sec"])
        val morning = ran(decide("đặt báo thức 6 giờ", Choice.RUN).first).args["time"]
        assertNotEquals(morning, ran(decide("đặt báo thức 6 giờ", Choice.OTHER_1).first).args["time"])
        assertTrue(decide("tắt wifi", Choice.AI).first is Decision.ToAi)
        val stop = decide("tắt wifi", Choice.NO).first as Decision.Stop
        assertTrue(stop.out.stopped && !stop.out.ok && "chưa làm gì" in stop.out.text)
    }

    @Test fun alwaysAsksEvenForClearCommands() {
        AppState.localConfirm.set(LocalGuess.ALWAYS)
        assertEquals(emptyList<String>(), decide("tăng âm lượng lên 80%", Choice.RUN).second)
    }

    /** Nói với trợ lý, Lumi hỏi lại, người dùng trả lời bằng lời. Trả về lúc thẻ hỏi đã đóng. */
    private fun talk(command: String, vararg answers: String, asking: (String) -> Unit = {}) {
        Assistant.onOpen()
        Assistant.phase = Assistant.Phase.LISTENING
        Assistant.handle(ctx, command, spoken = true) {}
        until("Lumi hỏi lại") { LocalAsk.now != null && Assistant.phase == Assistant.Phase.ASK }
        assertTrue(LocalTimers.all(ctx).isEmpty())
        answers.forEach {
            Assistant.listening()
            Assistant.handle(ctx, it, spoken = true) {}
            idle()
            asking(it)
        }
    }

    @Test fun sayingYesRunsIt() {
        talk("hẹn giờ", "đúng rồi")
        until("đã hẹn giờ") { Assistant.phase == Assistant.Phase.ANSWER }
        assertEquals(1, LocalTimers.all(ctx).size)
        assertEquals("hẹn giờ", Assistant.heard)
    }

    @Test fun sayingNoStops() {
        talk("hẹn giờ", "hủy")
        until("đã dừng") { Assistant.phase == Assistant.Phase.ANSWER }
        assertTrue(LocalTimers.all(ctx).isEmpty() && "chưa làm gì" in Assistant.reply)
    }

    @Test fun unclearAnswerKeepsWaitingThenAskAiHandsOver() {
        talk("hẹn giờ", "trời đẹp quá", "hỏi AI") {
            if (it == "trời đẹp quá") {
                assertTrue(LocalAsk.now != null && Assistant.phase == Assistant.Phase.ASK && "chưa rõ" in Assistant.reply)
            }
        }
        // Máy kiểm thử không có API Key: báo thiếu key nghĩa là câu đã sang phần AI, và chưa có gì chạy tại máy.
        until("chuyển sang AI") { Assistant.phase == Assistant.Phase.PROBLEM }
        assertEquals(Assistant.Fix.KEY, Assistant.fix)
        assertTrue(LocalTimers.all(ctx).isEmpty() && LocalAsk.now == null)
    }

    @Test fun orangeIsNeverApprovedBySpeech() {
        Assistant.onOpen()
        Assistant.phase = Assistant.Phase.LISTENING
        val job = CoroutineScope(Dispatchers.IO).async { LocalAsk.allowed(ctx, "Xóa 3 tệp") }
        until("xin phép") { LocalAsk.now != null }
        Assistant.phase = Assistant.Phase.THINKING // đang chờ thẻ Tầng Cam
        Assistant.handle(ctx, "đúng rồi", spoken = true) {}
        idle()
        assertTrue(LocalAsk.now != null && !job.isCompleted)
        LocalAsk.reply(Choice.NO)
        until("đã từ chối") { job.isCompleted }
        assertEquals(false, job.getCompleted())
    }
}
