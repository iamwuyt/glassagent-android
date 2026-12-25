package com.glassagent.android

import android.provider.Settings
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
import java.util.concurrent.CopyOnWriteArrayList

/** Nhắn trong khung Agent: hỏi thì trả lời, giao việc thì làm đúng giờ hoặc đúng số lần, và nhớ việc vừa làm. AI ở đây là giả. */
class AgentTalkTest : LocalDevice() {
    private lateinit var ai: MockWebServer
    /** Các câu hỏi AI nhận được, chia theo việc: đọc hiểu lời giao, chọn thao tác, trả lời bằng chữ. */
    private val reads = CopyOnWriteArrayList<String>()
    private val steps = CopyOnWriteArrayList<String>()
    private val talks = CopyOnWriteArrayList<String>()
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
                    "đọc tin nhắn mới nhất" in sent -> synchronized(briefs) { reads.add(sent); briefs.removeFirstOrNull() ?: """{"kind":"job"}""" }
                    "NHIỆM VỤ: điều khiển điện thoại" in sent -> synchronized(acts) { steps.add(sent); acts.removeFirstOrNull() ?: always }
                    else -> { talks.add(sent); "Lúc nãy mình chạm được trà, không gặp trục trặc." }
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

    private fun words() = AppState.session(sid)?.messages.orEmpty().map { it.role + ": " + it.text }
    private fun last() = words().last()

    /** Nhắn một câu rồi chờ tới khi Lumi làm hoặc trả lời xong. */
    private fun send(text: String) {
        ChatController.agent(ctx, text, sid)
        until("xong: $text") { sid !in AppState.busySessions && !AgentRuntime.ui.value.running && last().startsWith("ai: ") }
        idle()
    }

    @Test fun aTimedJobStopsWhenTheTimeIsUp() {
        briefs += """{"kind":"job","minutes":0.05}"""
        always = """{"action":"tap","index":0}"""
        val t0 = System.currentTimeMillis()
        send("chạm trà trong 3 giây")
        val took = System.currentTimeMillis() - t0
        assertTrue("đúng 3 giây, không chạy tới khi kẹt: $took", took in 3000..6500)
        assertEquals("đủ giờ là làm xong, không phải lỗi", RunEnd.DONE, AgentRuntime.ui.value.end)
        assertTrue(last(), last().startsWith("ai: Đã đủ 3 giây.") && "chạm Trà" in last())
        assertTrue("AI biết còn bao lâu", "App tự dừng khi hết giờ" in steps[0])
        assertNull("chạy lại các bước cũ không giữ được giờ hẹn", AppState.skillOffers[sid])
    }

    @Test fun aTimedJobIsNotCutShortByAnEarlyDone() {
        briefs += """{"kind":"job","minutes":0.05}"""
        acts += listOf("""{"action":"tap","index":0}""", """{"action":"done","text":"Xong rồi"}""")
        always = """{"action":"tap","index":1}"""
        send("chạm qua lại trong 3 giây")
        assertTrue(last(), last().startsWith("ai: Đã đủ 3 giây."))
        assertTrue("chưa hết giờ" in steps[2])
    }

    @Test fun aLongWaitInATimedJobAsksAiOnlyOnce() {
        briefs += """{"kind":"job","minutes":0.05}"""
        always = """{"action":"wait","sec":60}"""
        send("để yên màn hình 3 giây")
        assertTrue(last(), last().startsWith("ai: Đã đủ 3 giây."))
        assertEquals(1, steps.size)
    }

    @Test fun aCountedJobStopsAtTheCount() {
        briefs += """{"kind":"job","count":3,"unit":"video"}"""
        acts += """{"action":"swipe","dir":"up"}"""
        always = """{"action":"tap","index":0,"plus":1}"""
        send("thả tim 3 video")
        assertEquals("đủ 3 thì không bấm thêm", 3, TwoButtons.log.size)
        assertTrue(last(), last().startsWith("ai: Đã đủ 3 video."))
        assertTrue("AI thấy bộ đếm của app", "Đã đếm được 2/3 video" in steps.last())
    }

    @Test fun aQuestionAboutTheLastJobIsAnsweredNotRun() {
        acts += listOf("""{"action":"tap","index":0}""", """{"action":"done","text":"Đã chọn trà"}""")
        send("chọn trà giúp tôi")
        assertEquals("không lặp lại lời giao", listOf("user: chọn trà giúp tôi", "ai: Đã chọn trà"), words())
        val asked = steps.size
        val run = RunLog.latestOf(ctx, sid)

        briefs += """{"kind":"chat"}"""
        send("trong quá trình làm gặp vấn đề gì, khắc phục ra sao báo cáo cho tôi xem")
        assertEquals("ai: Lúc nãy mình chạm được trà, không gặp trục trặc.", last())
        assertEquals("câu hỏi không được động vào màn hình", asked, steps.size)
        assertEquals("câu hỏi không thành một lần chạy mới", run, RunLog.latestOf(ctx, sid))
        assertTrue("đọc hiểu phải thấy việc trước", "chọn trà giúp tôi" in reads.last() && "Đã chọn trà" in reads.last())
        assertTrue("trả lời từ nhật ký thật", "Chạm Trà 1 lần" in talks[0] && "chọn trà giúp tôi" in talks[0])
    }

    @Test fun keepGoingRemembersWhatTheJobWas() {
        acts += """{"action":"done","text":"Đã chọn trà"}"""
        send("chọn trà giúp tôi")
        briefs += """{"kind":"job","goal":"Chọn thêm một ly trà nữa"}"""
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
        briefs += """{"kind":"chat"}"""
        send("không phải công việc mà báo cáo lại quá trình làm")
        assertEquals(asked, steps.size)
        assertFalse(AgentRuntime.isAsking(sid))
        assertEquals(1, talks.size)
    }

    @Test fun aQuestionNeedsNoPermission() {
        GlassAccessibilityService.instance = null
        briefs += """{"kind":"chat"}"""
        send("bạn làm được những việc gì vậy Lumi")
        assertNull("hỏi thôi thì không đòi quyền", AgentRuntime.halted.value)
        assertEquals(1, talks.size)
    }

    @Test fun whenReadingFailsTheMessageIsStillDone() {
        briefs += listOf("không phải JSON", "vẫn hỏng")
        acts += listOf("""{"action":"tap","index":1}""", """{"action":"done","text":"Đã chọn cà phê"}""")
        send("chọn cà phê")
        assertEquals(listOf("Cà phê"), TwoButtons.log.toList())
        assertEquals("ai: Đã chọn cà phê", last())
    }

    @Test fun addingTimeWhileRunningMovesTheStop() {
        briefs += listOf("""{"kind":"job","minutes":0.05}""", """{"kind":"job","minutes":0.05,"add":true}""")
        always = """{"action":"tap","index":0}"""
        val t0 = System.currentTimeMillis()
        ChatController.agent(ctx, "chạm trà trong 3 giây", sid)
        until("đang làm") { TwoButtons.log.isNotEmpty() }
        assertTrue(AgentRuntime.tellMore("thêm 3 giây nữa"))
        until("dừng") { !AgentRuntime.ui.value.running && last().startsWith("ai: ") }
        val took = System.currentTimeMillis() - t0
        assertTrue("$took", took in 6000..10_000)
        assertTrue(last(), last().startsWith("ai: Đã đủ 6 giây."))
    }
}
