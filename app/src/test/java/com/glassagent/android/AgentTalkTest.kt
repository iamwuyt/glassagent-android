package com.glassagent.android

import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.agent.RunLog
import com.glassagent.android.ai.Endpoints
import com.glassagent.android.ai.KeySources
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.MemoryKeySource
import com.glassagent.android.data.AppState
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.sound.RunEnd
import com.glassagent.android.ui.ChatController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.CopyOnWriteArrayList

/** Nhắn trong khung Agent: hỏi thì trả lời, giao việc thì làm đúng giờ hoặc đúng số lần, và nhớ việc vừa làm. AI ở đây là giả. */
class AgentTalkTest : LocalDevice() {
    private lateinit var ai: MockWebServer
    /** Các câu hỏi AI nhận được, chia theo việc: bộ não chọn công cụ, Agent chọn thao tác, việc khác. */
    private val reads = CopyOnWriteArrayList<String>()
    private val steps = CopyOnWriteArrayList<String>()
    private val others = CopyOnWriteArrayList<String>()
    private val briefs = ArrayDeque<String>()
    private val acts = ArrayDeque<String>()
    /** Trả lời khi đã hết [acts]. */
    private var always = """{"action":"done","text":"Xong"}"""
    private val sid = "phiên-hỏi-đáp"

    @Before fun open() {
        ai = MockWebServer()
        ai.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val sent = JSONObject(request.body.readUtf8()).getJSONArray("messages").let { a -> List(a.length()) { a.getJSONObject(it).get("content").toString() } }.joinToString("\n")
                val text = when {
                    "bạn là bộ não của Lumi" in sent -> synchronized(briefs) { reads.add(sent); briefs.removeFirstOrNull() ?: job() }
                    "NHIỆM VỤ: điều khiển điện thoại" in sent -> synchronized(acts) { steps.add(sent); acts.removeFirstOrNull() ?: always }
                    else -> { others.add(sent); "Không ai được hỏi câu này" }
                }
                return MockResponse().setBody(JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", text)))).toString())
            }
        }
        ai.start()
        Endpoints.groq = ai.url("").toString().trimEnd('/')
        KeySources.default = MemoryKeySource(mapOf("groq" to listOf("gsk_A")))
        LlmGateway.limiter.clear()
        LlmGateway.quota.clear()
        listOf(AppState.roleAgent, AppState.roleChat).forEach { it.set("openai/gpt-oss-120b") }
        AppState.wifiLost.set(false)
        AppState.skills.clear()
        AppState.skillOffers.clear()
        AppState.busySessions = emptySet()
        RunLog.clear(ctx)
        TwoButtons.log.clear()
        Settings.Secure.putString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, ctx.packageName + "/GlassAccessibilityService")
        val phone = Robolectric.buildService(TwoButtons::class.java).get()
        shadowOf(phone).setTakeScreenshotErrorCode(1)
        GlassAccessibilityService.instance = phone
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        AppForeground.inApp.value = false
    }

    @After fun close() {
        AgentRuntime.stop()
        AgentRuntime.halted.value = null
        GlassAccessibilityService.instance = null
        ai.shutdown()
        Endpoints.reset()
        KeySources.default = null
        AppState.busySessions = emptySet()
        AppState.problems.clear()
    }

    private fun job(fields: String = "") = """{"calls":[{"tool":"run_ui_task"${if (fields.isEmpty()) "" else ",$fields"}}]}"""
    private fun reply(text: String) = JSONObject().put("calls", JSONArray().put(JSONObject().put("tool", "reply_chat").put("message", text))).toString()
    private fun stop(fields: String) = job(""""stop_condition":{$fields}""")
    private fun words() = AppState.session(sid)?.messages.orEmpty().map { it.role + ": " + it.text }
    private fun last() = words().last()

    /** Nhắn một câu rồi chờ tới khi Lumi làm hoặc trả lời xong. */
    private fun send(text: String) {
        ChatController.agent(ctx, text, sid)
        until("xong: $text") { sid !in AppState.busySessions && !AgentRuntime.ui.value.running && last().startsWith("ai: ") }
        idle()
    }

    @Test fun aTimedJobStopsWhenTheTimeIsUp() {
        briefs += stop(""""minutes":0.05""")
        always = """{"action":"tap","index":0}"""
        val t0 = System.currentTimeMillis()
        send("chạm trà trong 3 giây")
        val took = System.currentTimeMillis() - t0
        assertTrue("đúng 3 giây, không chạy tới khi kẹt: $took", took in 3000..6500)
        assertEquals("đủ giờ là làm xong, không phải lỗi", RunEnd.DONE, AgentRuntime.ui.value.end)
        assertTrue(last(), last().startsWith("ai: Đã đủ 3 giây.") && "chạm Trà" in last())
        assertTrue("AI biết còn bao lâu", "App tự dừng khi hết giờ" in steps[0] && "/0:03; bước 1; lỗi liền 0" in steps[0])
        assertNull("chạy lại các bước cũ không giữ được giờ hẹn", AppState.skillOffers[sid])
    }

    @Test fun aTimedJobIsNotCutShortByAnEarlyDone() {
        briefs += stop(""""minutes":0.05""")
        acts += listOf("""{"action":"tap","index":0}""", """{"action":"done","text":"Xong rồi"}""")
        always = """{"action":"tap","index":1}"""
        send("chạm qua lại trong 3 giây")
        assertTrue(last(), last().startsWith("ai: Đã đủ 3 giây."))
        assertTrue("chưa hết giờ" in steps[2])
    }

    @Test fun aLongWaitInATimedJobAsksAiOnlyOnce() {
        briefs += stop(""""minutes":0.05""")
        always = """{"action":"wait","sec":60}"""
        send("để yên màn hình 3 giây")
        assertTrue(last(), last().startsWith("ai: Đã đủ 3 giây."))
        assertEquals(1, steps.size)
    }

    @Test fun aCountedJobStopsAtTheCount() {
        briefs += stop(""""count":3,"unit":"video"""")
        acts += """{"action":"swipe","dir":"up"}"""
        always = """{"action":"tap","index":0,"plus":1}"""
        send("thả tim 3 video")
        assertEquals("đủ 3 thì không bấm thêm", 3, TwoButtons.log.size)
        assertTrue(last(), last().startsWith("ai: Đã đủ 3 video."))
        assertTrue("AI thấy bộ đếm của app", "đếm 2/3 video" in steps.last())
    }

    @Test fun aQuestionAboutTheLastJobIsAnsweredNotRun() {
        acts += listOf("""{"action":"tap","index":0}""", """{"action":"done","text":"Đã chọn trà"}""")
        send("chọn trà giúp tôi")
        assertEquals("không lặp lại lời giao", listOf("user: chọn trà giúp tôi", "ai: Đã chọn trà"), words())
        val asked = steps.size
        val run = RunLog.latestOf(ctx, sid)

        briefs += reply("Lúc nãy mình chạm được trà, không gặp trục trặc.")
        send("trong quá trình làm gặp vấn đề gì, khắc phục ra sao báo cáo cho tôi xem")
        assertEquals("ai: Lúc nãy mình chạm được trà, không gặp trục trặc.", last())
        assertEquals("câu hỏi không được động vào màn hình", asked, steps.size)
        assertEquals("câu hỏi không thành một lần chạy mới", run, RunLog.latestOf(ctx, sid))
        assertTrue("bộ não thấy việc trước và thẻ do app ghi", "chọn trà giúp tôi" in reads.last() && "Đã chọn trà" in reads.last() && "\"action\":\"Chạm Trà\",\"times\":1" in reads.last())
        assertEquals("trả lời ngay trong lượt đọc", 2, reads.size)
    }

    @Test fun keepGoingRemembersWhatTheJobWas() {
        acts += """{"action":"done","text":"Đã chọn trà"}"""
        send("chọn trà giúp tôi")
        briefs += job(""""goal":"Chọn thêm một ly trà nữa"""")
        acts += listOf("""{"action":"tap","index":0}""", """{"action":"done","text":"Đã chọn thêm"}""")
        send("làm tiếp đi")
        assertEquals(listOf("Trà"), TwoButtons.log.toList())
        assertTrue("làm tiếp đi" in steps.last() && "Chọn thêm một ly trà nữa" in steps.last())
    }

    @Test fun correctingAQuestionIsUnderstoodAsAQuestion() {
        acts += """{"action":"ask","text":"Bạn muốn Lumi mở ứng dụng nào?"}"""
        send("xem lại giúp tôi")
        until("đang chờ trả lời") { AgentRuntime.isAsking(sid) }
        val asked = steps.size
        briefs += reply("Mình chưa làm bước nào.")
        send("không phải công việc mà báo cáo lại quá trình làm")
        assertEquals(asked, steps.size)
        assertFalse(AgentRuntime.isAsking(sid))
        assertEquals("ai: Mình chưa làm bước nào.", last())
    }

    @Test fun aQuestionNeedsNoPermission() {
        GlassAccessibilityService.instance = null
        briefs += reply("Mình làm được nhiều việc.")
        send("bạn làm được những việc gì vậy Lumi")
        assertNull("hỏi thôi thì không đòi quyền", AgentRuntime.halted.value)
    }

    @Test fun whenReadingFailsTheMessageIsStillDone() {
        briefs += listOf("không phải JSON", "vẫn hỏng")
        acts += listOf("""{"action":"tap","index":1}""", """{"action":"done","text":"Đã chọn cà phê"}""")
        send("chọn cà phê")
        assertEquals(listOf("Cà phê"), TwoButtons.log.toList())
        assertEquals("ai: Đã chọn cà phê", last())
    }

    @Test fun addingTimeWhileRunningMovesTheStop() {
        briefs += listOf(stop(""""minutes":0.05"""), stop(""""minutes":0.05,"add":true"""))
        always = """{"action":"tap","index":0}"""
        val t0 = System.currentTimeMillis()
        ChatController.agent(ctx, "chạm trà trong 3 giây", sid)
        until("đang làm") { TwoButtons.log.isNotEmpty() }
        ChatController.agent(ctx, "thêm 3 giây nữa", sid)
        until("dừng") { !AgentRuntime.ui.value.running && last().startsWith("ai: ") }
        val took = System.currentTimeMillis() - t0
        assertTrue("$took", took in 6000..10_000)
        assertTrue(last(), last().startsWith("ai: Đã đủ 6 giây."))
        assertTrue("bộ não biết việc đang chạy", "Đang có việc chạy dở. Trạng thái: giờ" in reads.last())
    }

    // ---------------- Ba kịch bản trong yêu cầu ----------------
    /** Hẹn giờ, dừng đúng giờ và báo 0 token, rồi hỏi về lỗi. */
    @Test fun aTimedJobReportsForFreeThenItsErrorsAreAnswered() {
        briefs += stop(""""minutes":0.05""")
        acts += """{"action":"input","text":"không có ô nào để nhập"}"""
        always = """{"action":"tap","index":0}"""
        send("chạm trà trong 3 giây")
        assertTrue(last(), last().startsWith("ai: Đã đủ 3 giây.") && "Có 1 bước không thành công" in last())
        assertEquals("báo cáo không tốn lượt AI", 1, reads.size)

        val done = steps.size
        briefs += listOf("""{"calls":[{"tool":"read_run_log","detail_level":"errors"}]}""", reply("Bước 1 không nhập được chữ."))
        send("vừa rồi gặp lỗi gì")
        assertEquals("ai: Bước 1 không nhập được chữ.", last())
        assertEquals("không mở ứng dụng", done, steps.size)
        assertTrue("thẻ có lỗi và lý do", "\"end\":\"time_up\"" in reads[1] && "\"why\":\"Nhập chữ thất bại\"" in reads[1])
        assertTrue("đọc thêm nhật ký", "bước 1 Nhập chữ (hỏng) (Nhập chữ thất bại)" in reads[2])
        assertFalse("nhật ký không có chữ gõ hộ", reads.any { "không có ô nào để nhập" in it })
    }

    /** Đọc ba mục, kể lại, rồi làm tiếp với "cái thứ 2". */
    @Test fun whatWasReadIsReportedAndTheSecondOneCanBePickedLater() {
        briefs += job(""""report":true""")
        fun item(n: Int) = """"items":[{"title":"Bài $n","where":"Báo Mới, mục Tin nóng","note":"Ý chính $n"}]"""
        acts += listOf("""{"action":"swipe","dir":"up",${item(1)}}""", """{"action":"swipe","dir":"up",${item(2)}}""", """{"action":"done","text":"Đã đọc 3 bài",${item(3)}}""")
        briefs += reply("1. Bài 1\n2. Bài 2\n3. Bài 3")
        send("đọc và tóm tắt 3 bài báo mới")
        assertEquals("ai: 1. Bài 1\n2. Bài 2\n3. Bài 3", last())
        assertTrue("AI biết đã ghi gì", "Đã ghi lại: 1. Bài 1; 2. Bài 2" in steps[2])
        assertTrue("báo cáo viết từ thẻ", "\"title\":\"Bài 3\"" in reads[1] && "vừa chạy xong" in reads[1])
        assertFalse("nhật ký xuất ra không có nội dung đọc được", "Ý chính" in RunLog.exportAll(ctx))

        briefs += job(""""goal":"Mở Báo Mới, mục Tin nóng, tìm Bài 2 rồi lưu lại"""")
        acts += """{"action":"done","text":"Đã lưu Bài 2"}"""
        send("quay lại cái thứ 2 lưu lại")
        assertTrue("bộ não thấy mục 2 và chỗ của nó", "\"n\":2,\"title\":\"Bài 2\",\"where\":\"Báo Mới, mục Tin nóng\"" in reads.last())
        assertTrue("tìm Bài 2 rồi lưu lại" in steps.last())
        assertFalse("không gửi cuộc trò chuyện vào từng bước", "đọc và tóm tắt 3 bài" in steps.last() || "Ý chính" in steps.last())
    }

    @Test fun whenTheReportCannotBeWrittenTheItemsAreStillShown() {
        briefs += listOf(job(""""report":true"""), "hỏng", "vẫn hỏng")
        acts += """{"action":"done","text":"Đã đọc xong","items":[{"title":"Bài 1","where":"Báo Mới","note":"Ý chính"}]}"""
        send("có tin gì mới")
        assertEquals("ai: Đã đọc xong\n\n1. Bài 1. Ý chính (Báo Mới)", last())
    }

    /** Soạn mà chưa gửi, sửa ý trong chat, rồi ra lệnh gửi. */
    @Test fun aDraftIsHeldThenEditedThenSentExactly() {
        composer()
        briefs += job(""""draft_only":true,"constraints":["chưa gửi"]""")
        acts += listOf("""{"action":"input","index":1,"text":"Mai 9h họp nhé"}""", """{"action":"tap","index":2}""")
        send("soạn tin hẹn Nam họp mai, chưa gửi vội")
        assertEquals("chặn ngay trước nút Gửi", emptyList<String>(), Composer.sent.toList())
        assertTrue(last(), "chưa gửi đi" in last() && "Mai 9h họp nhé" in last())
        assertNull("không hỏi xin gửi", AgentRuntime.ui.value.approvalText)
        assertFalse("bản nháp không vào nhật ký", "Mai 9h" in RunLog.exportAll(ctx))

        briefs += reply("Mai 10h họp nhé")
        send("đổi thành 10h")
        assertTrue("bộ não có nguyên văn bản nháp", "\"draft\":\"Mai 9h họp nhé\"" in reads.last())

        briefs += job(""""goal":"Gửi tin cho Nam","text":"Mai 10h họp nhé","to":"Nam","send":true""")
        acts += listOf("""{"action":"input","index":1,"text":"Mai 10h họp nhé"}""", """{"action":"tap","index":2}""", """{"action":"done","text":"Đã gửi cho Nam"}""")
        send("ok gửi đi")
        assertEquals("gửi luôn đúng bản đã sửa", listOf("Mai 10h họp nhé"), Composer.sent.toList())
        assertEquals("ai: Đã gửi cho Nam", last())
    }

    @Test fun sendingWithoutAskingNeedsTheRightPersonAndTheRightWords() {
        composer()
        fun draft() {
            briefs += job(""""draft_only":true""")
            acts += listOf("""{"action":"input","index":1,"text":"Mai 10h họp nhé"}""", """{"action":"done","text":"Xong"}""")
            send("soạn tin hẹn họp mai nhưng chưa gửi")
            assertTrue(last(), "Mai 10h họp nhé" in last())
        }
        /** Lumi phải hỏi trước nút Gửi; trả về nội dung thẻ hỏi. */
        fun asks(said: String, order: String): String {
            briefs += job(order)
            acts += """{"action":"tap","index":2}"""
            ChatController.agent(ctx, said, sid)
            until("$said: hỏi trước khi gửi") { AgentRuntime.ui.value.approvalText != null }
            assertEquals(emptyList<String>(), Composer.sent.toList())
            val card = AgentRuntime.ui.value.approvalText!!
            AgentRuntime.resolveApproval(false)
            until("đã thôi") { !AgentRuntime.ui.value.running && last().startsWith("ai: ") }
            acts.clear()
            return card
        }
        draft()
        val card = asks("gửi đi", """"text":"Mai 10h họp nhé","to":"Lan","send":true""")
        assertTrue("màn hình là Nam chứ không phải Lan: $card", "Chạm Gửi" in card)
        draft()
        asks("để tôi nghĩ đã nhé", """"text":"Mai 10h họp nhé","to":"Nam","send":true""")

        // Chữ trong ô khác bản đã chốt: AI được nhắc nhập lại, không gửi nhầm.
        draft()
        briefs += job(""""text":"Mai 10h họp nhé","to":"Nam","send":true""")
        acts += listOf("""{"action":"input","index":1,"text":"Mai họp 10 giờ"}""", """{"action":"tap","index":2}""", """{"action":"input","index":1,"text":"Mai 10h họp nhé"}""", """{"action":"tap","index":2}""", """{"action":"done","text":"Đã gửi"}""")
        send("gửi luôn đi")
        assertEquals(listOf("Mai 10h họp nhé"), Composer.sent.toList())
    }

    @Test fun aSendOrderWithNoDraftInTheChatStillAsks() {
        composer()
        briefs += job(""""text":"Chào Nam","to":"Nam","send":true""")
        acts += listOf("""{"action":"input","index":1,"text":"Chào Nam"}""", """{"action":"tap","index":2}""", """{"action":"done","text":"Đã gửi"}""")
        ChatController.agent(ctx, "gửi cho Nam: Chào Nam", sid)
        until("hỏi trước khi gửi") { AgentRuntime.ui.value.approvalText != null }
        assertEquals("thẻ hỏi có đúng nội dung", "Chạm Gửi: \"Chào Nam\"", AgentRuntime.ui.value.approvalText)
        AgentRuntime.resolveApproval(true)
        until("đã gửi") { !AgentRuntime.ui.value.running }
        assertEquals(listOf("Chào Nam"), Composer.sent.toList())
    }

    // ---------------- Nhắn trong lúc đang làm ----------------
    @Test fun askingForProgressDoesNotDisturbTheJob() {
        briefs += listOf(stop(""""minutes":0.05"""), reply("Mình mới chạm trà được vài lần."))
        always = """{"action":"tap","index":0}"""
        ChatController.agent(ctx, "chạm trà trong 3 giây", sid)
        until("đang làm") { TwoButtons.log.isNotEmpty() }
        ChatController.agent(ctx, "tới đâu rồi", sid)
        until("trả lời") { "ai: Mình mới chạm trà được vài lần." in words() }
        assertTrue("việc vẫn chạy", AgentRuntime.ui.value.running)
        until("dừng") { !AgentRuntime.ui.value.running && !last().endsWith("vài lần.") }
        assertTrue(last(), last().startsWith("ai: Đã đủ 3 giây."))
        assertFalse("câu hỏi không lẫn vào việc", steps.any { "tới đâu rồi" in it })
    }

    @Test fun anotherJobWaitsForTheRunningOne() {
        briefs += listOf(stop(""""minutes":0.05"""), job(""""when":"after""""))
        always = """{"action":"tap","index":0}"""
        ChatController.agent(ctx, "chạm trà trong 3 giây", sid)
        until("đang làm") { TwoButtons.log.isNotEmpty() }
        ChatController.agent(ctx, "xong thì chọn cà phê", sid)
        until("xếp hàng") { words().any { "hàng chờ" in it } }
        assertFalse(steps.any { "cà phê" in it.substringBefore("Phần tử trên màn hình") })
        always = """{"action":"done","text":"Đã chọn cà phê"}"""
        until("việc sau xong") { last() == "ai: Đã chọn cà phê" }
    }

    @Test fun theResultIsInTheChatBeforeTheJobLooksFinished() {
        val seen = java.util.concurrent.atomic.AtomicReference<String>()
        var ran = false
        val watch = CoroutineScope(Dispatchers.Unconfined).launch {
            AgentRuntime.ui.collect {
                if (it.running) ran = true
                else if (ran) android.os.Handler(android.os.Looper.getMainLooper()).post { seen.compareAndSet(null, last()) }
            }
        }
        briefs += job()
        acts += """{"action":"done","text":"Đã mở xong"}"""
        send("mở Cài đặt")
        until("thấy việc dừng") { seen.get() != null }
        watch.cancel()
        assertEquals("ai: Đã mở xong", seen.get())
    }

    @Test fun aSpokenLineAndAJobCanComeTogether() {
        briefs += """{"calls":[{"tool":"reply_chat","message":"Lumi chọn trà nhé."},{"tool":"run_ui_task"}]}"""
        acts += """{"action":"done","text":"Đã chọn trà"}"""
        ChatController.agent(ctx, "chọn trà", sid)
        until("xong") { last() == "ai: Đã chọn trà" }
        assertEquals(listOf("user: chọn trà", "ai: Lumi chọn trà nhé.", "ai: Đã chọn trà"), words())
    }

    @Test fun anAnswerToTheBrainIsNotTakenAsALocalCommand() {
        briefs += """{"calls":[{"tool":"ask_user","question":"Bạn muốn bật gì?"},{"tool":"run_ui_task"}]}"""
        send("bật giúp tôi cái đó")
        assertEquals("hỏi rồi thì chưa làm", 0, steps.size)
        briefs += reply("Hiểu rồi.")
        send("bật đèn pin")
        assertEquals("ai: Hiểu rồi.", last())
    }

    private fun composer() {
        Composer.text = ""
        Composer.sent.clear()
        val phone = Robolectric.buildService(Composer::class.java).get()
        shadowOf(phone).setTakeScreenshotErrorCode(1)
        GlassAccessibilityService.instance = phone
    }
}

/** Màn hình nhắn tin với Nam: ô soạn thảo giữ chữ đã nhập, nút Gửi ghi lại chữ đã gửi. */
class Composer : GlassAccessibilityService() {
    companion object {
        @Volatile var text = ""
        val sent = CopyOnWriteArrayList<String>()
    }

    override fun getRootInActiveWindow(): AccessibilityNodeInfo {
        fun node(name: String, y: Int, id: String, editable: Boolean = false, act: (Int, Bundle?) -> Unit = { _, _ -> }) = AccessibilityNodeInfo.obtain().also { n ->
            n.text = name
            n.viewIdResourceName = "chat:id/$id"
            n.setBoundsInScreen(Rect(0, y, 200, y + 40))
            n.isVisibleToUser = true
            n.isClickable = true
            n.isEditable = editable
            shadowOf(n).setOnPerformActionListener { a: Int, b: Bundle? -> act(a, b); true }
        }
        val root = AccessibilityNodeInfo.obtain()
        root.packageName = "com.nhan.tin"
        root.isVisibleToUser = true
        root.setBoundsInScreen(Rect(0, 0, 400, 800))
        val box = node(text, 100, "message", editable = true) { a, b ->
            if (a == AccessibilityNodeInfo.ACTION_SET_TEXT) text = b!!.getCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE).toString()
        }
        val go = node("Gửi", 160, "go") { a, _ -> if (a == AccessibilityNodeInfo.ACTION_CLICK) { sent.add(text); text = "" } }
        (listOf(node("Nam", 40, "name"), box, go) + List(6) { node("Tin cũ ${it + 1}", 220 + it * 45, "old$it") }).forEach { shadowOf(root).addChild(it) }
        ReflectionHelpers.callInstanceMethod<Any>(root, "setSealed", ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, true))
        return root
    }
}
