package com.glassagent.android

import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.ai.Endpoints
import com.glassagent.android.ai.KeySources
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.MemoryKeySource
import com.glassagent.android.data.AppState
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.overlay.MiniBarService
import com.glassagent.android.overlay.MiniBarView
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
import org.robolectric.android.controller.ServiceController
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Một màn hình có hai nút, ghi lại nút nào được bấm. */
class TwoButtons : GlassAccessibilityService() {
    companion object {
        val log = CopyOnWriteArrayList<String>()
    }

    override fun getRootInActiveWindow(): AccessibilityNodeInfo {
        fun node(name: String, y: Int) = AccessibilityNodeInfo.obtain().also { n ->
            n.text = name
            n.setBoundsInScreen(Rect(0, y, 200, y + 40))
            n.isVisibleToUser = true
            n.isClickable = true
            shadowOf(n).setOnPerformActionListener { a: Int, _: Bundle? -> if (a == AccessibilityNodeInfo.ACTION_CLICK) log.add(name); true }
        }
        val root = AccessibilityNodeInfo.obtain()
        root.packageName = "com.hai.nut"
        root.isVisibleToUser = true
        root.setBoundsInScreen(Rect(0, 0, 400, 800))
        (listOf(node("Trà", 100), node("Cà phê", 160)) + List(8) { node("Món ${it + 1}", 220 + it * 45) }).forEach { shadowOf(root).addChild(it) }
        ReflectionHelpers.callInstanceMethod<Any>(root, "setSealed", ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, true))
        return root
    }
}

/** Ô chat ẩn của Mini-Bar: lời nhắn thêm phải tới đúng việc Agent đang làm. */
class MiniBarChatTest : LocalDevice() {
    private lateinit var ai: MockWebServer
    private val asked = CopyOnWriteArrayList<String>()
    private val answers = ArrayDeque<String>()
    private var hold: CountDownLatch? = null
    private val sid = "phiên-mini-bar"
    private var bar: ServiceController<MiniBarService>? = null

    @Before fun open() {
        ai = MockWebServer()
        ai.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                // Bộ não có bài kiểm riêng (AgentTalkTest), ở đây tin nào cũng là việc cần làm.
                val reading = "bạn là bộ não của Lumi" in body
                if (!reading) asked.add(body)
                val gate = hold
                if (!reading) gate?.await(10, TimeUnit.SECONDS)
                val text = if (reading) """{"calls":[{"tool":"run_ui_task"}]}""" else synchronized(answers) { answers.removeFirst() }
                return MockResponse().setBody(JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", text)))).toString())
            }
        }
        ai.start()
        Endpoints.groq = ai.url("").toString().trimEnd('/')
        KeySources.default = MemoryKeySource(mapOf("groq" to listOf("gsk_A")))
        LlmGateway.limiter.clear()
        AppState.roleAgent.set("openai/gpt-oss-120b")
        AppState.wifiLost.set(false)
        AppState.skills.clear()
        AppState.skillOffers.clear()
        TwoButtons.log.clear()
        Settings.Secure.putString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, ctx.packageName + "/GlassAccessibilityService")
        val phone = Robolectric.buildService(TwoButtons::class.java).get()
        shadowOf(phone).setTakeScreenshotErrorCode(1)
        GlassAccessibilityService.instance = phone
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        AppForeground.inApp.value = false
    }

    @After fun close() {
        hold?.countDown()
        AgentRuntime.stop()
        AgentRuntime.setWriting(false)
        bar?.destroy()
        GlassAccessibilityService.instance = null
        ai.shutdown()
        Endpoints.reset()
        KeySources.default = null
    }

    private fun say(vararg lines: String) = synchronized(answers) { answers.addAll(lines) }
    /** Nhắn cho việc đang chạy và chờ lời tới tay Agent. */
    private fun tell(text: String) = ChatController.tellRunning(ctx, text).also { until("bộ não đọc xong") { sid !in AppState.busySessions } }
    private fun words() = AppState.session(sid)?.messages.orEmpty().map { it.role + ": " + it.text }
    private fun done() = until("chạy xong") { !AgentRuntime.ui.value.running }

    @Test fun aMessageSentWhileAiThinksReplacesTheStepItWasAboutToDo() {
        hold = CountDownLatch(1)
        say("""{"action":"tap","index":0}""", """{"action":"tap","index":1}""", """{"action":"done","text":"Đã chọn cà phê"}""")
        AgentRuntime.startPrompt(ctx, "Chọn trà", sid)
        until("AI đang nghĩ") { asked.size == 1 }
        assertTrue(tell("à không, cà phê nhé"))
        hold!!.countDown()
        done()
        assertEquals("không bấm nút của yêu cầu cũ", listOf("Cà phê"), TwoButtons.log.toList())
        assertFalse("cà phê nhé" in asked[0])
        assertTrue("Chọn trà" in asked[1] && "cà phê nhé" in asked[1])
        assertTrue("nhớ tới bước sau", "cà phê nhé" in asked[2])
        idle()
        assertTrue("lời nhắn nằm trong đúng cuộc trò chuyện", "user: à không, cà phê nhé" in words())
        assertNull("câu nhờ đầu không còn đúng với việc đã làm", AppState.skillOffers[sid])
        assertFalse("xong việc thì lời nhắn là việc mới", ChatController.tellRunning(ctx, "thêm nữa"))
    }

    @Test fun oneAnswerDoesSeveralTapsAndAMessageCancelsTheRest() {
        say("""{"action":"tap","index":0,"then":[{"action":"tap","on":"Cà phê"},{"action":"tap","on":"Món 1"}]}""", """{"action":"done","text":"Xong"}""")
        AgentRuntime.startPrompt(ctx, "Chọn trà, cà phê và món 1", sid)
        done()
        assertEquals(listOf("Trà", "Cà phê", "Món 1"), TwoButtons.log.toList())
        assertEquals("ba lần chạm, một lần hỏi, thêm lần báo xong", 2, asked.size)

        TwoButtons.log.clear()
        asked.clear()
        say("""{"action":"tap","index":0,"then":[{"action":"tap","on":"Cà phê"},{"action":"tap","on":"Không có nút này"},{"action":"tap","on":"Món 2"}]}""", """{"action":"done","text":"Xong"}""")
        AgentRuntime.startPrompt(ctx, "Chọn trà, cà phê", sid)
        done()
        assertEquals("không thấy nút thì hỏi lại, không đoán", listOf("Trà", "Cà phê"), TwoButtons.log.toList())

        TwoButtons.log.clear()
        asked.clear()
        say("""{"action":"tap","index":0,"then":[{"action":"tap","on":"Món 1"},{"action":"tap","on":"Món 2"},{"action":"tap","on":"Món 3"}]}""", """{"action":"done","text":"Xong"}""")
        AgentRuntime.startPrompt(ctx, "Chọn trà rồi ba món", sid)
        until("đã chạm trà") { TwoButtons.log.isNotEmpty() }
        assertTrue(tell("thôi, chỉ trà"))
        done()
        assertFalse("nhắn thêm thì bỏ các thao tác còn chờ", "Món 3" in TwoButtons.log)
        assertTrue("thôi, chỉ trà" in asked.last())
    }

    @Test fun aMessageThatArrivesAsAiFinishesKeepsTheRunGoing() {
        hold = CountDownLatch(1)
        say("""{"action":"done","text":"Xong trà"}""", """{"action":"tap","index":1}""", """{"action":"done","text":"Xong cả hai"}""")
        AgentRuntime.startPrompt(ctx, "Chọn trà", sid)
        until("AI đang nghĩ") { asked.size == 1 }
        tell("thêm cà phê")
        hold!!.countDown()
        done()
        assertEquals(listOf("Cà phê"), TwoButtons.log.toList())
        assertEquals(3, asked.size)
    }

    @Test fun agentWaitsWhileTheUserIsTyping() {
        hold = CountDownLatch(1)
        say("""{"action":"tap","index":0}""", """{"action":"tap","index":0}""", """{"action":"done","text":"Xong"}""")
        AgentRuntime.startPrompt(ctx, "Chọn trà", sid)
        until("AI đang nghĩ") { asked.size == 1 }
        AgentRuntime.setWriting(true)
        hold!!.countDown()
        Thread.sleep(1200)
        assertEquals("đang gõ thì không bấm gì", emptyList<String>(), TwoButtons.log.toList())
        AgentRuntime.setWriting(false) // đóng mà không gửi
        done()
        assertEquals(listOf("Trà"), TwoButtons.log.toList())
    }

    @Test fun answeringAQuestionKeepsTheFirstRequest() {
        say("""{"action":"ask","text":"Nóng hay lạnh?"}""", """{"action":"done","text":"Xong"}""")
        AgentRuntime.startPrompt(ctx, "Chọn trà", sid)
        done()
        until("có câu hỏi") { AgentRuntime.isAsking(sid) }
        val box = openBar()
        type(box, "lạnh")
        until("hỏi AI lần hai") { shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)); asked.size == 2 }
        assertTrue("Chọn trà" in asked[1] && "Nóng hay lạnh?" in asked[1] && "lạnh" in asked[1])
        done()
    }

    @Test fun barStaysAfterTheTaskForTheNextOneUntilPutAway() {
        say("""{"action":"tap","index":0}""", """{"action":"done","text":"Đã chọn trà"}""", """{"action":"tap","index":1}""", """{"action":"done","text":"Đã chọn cà phê"}""")
        AgentRuntime.startPrompt(ctx, "Chọn trà", sid)
        val box = openBar()
        done()
        restWell()
        assertTrue("xong việc vẫn còn Mini-Bar", AgentRuntime.ui.value.visible && box.isAttachedToWindow)
        assertFalse(shadowOf(bar!!.get()).isStoppedBySelf)
        assertTrue("nghỉ thì đứng yên cho đỡ tốn pin", box.orb.resting)
        type(box, "giờ chọn cà phê")
        until("việc mới chạy xong") { later(1); TwoButtons.log.size == 2 && !AgentRuntime.ui.value.running }
        assertEquals(listOf("Trà", "Cà phê"), TwoButtons.log.toList())
        restWell()
        assertTrue("việc sau xong cũng vẫn còn", box.isAttachedToWindow)
        button(box, "Cất Mini-Bar").performClick()
        idle()
        assertFalse(AgentRuntime.ui.value.visible)
        assertTrue("bấm X thì cất hẳn", shadowOf(bar!!.get()).isStoppedBySelf)
    }

    @Test fun stoppingByHandStillPutsTheBarAway() {
        hold = CountDownLatch(1)
        say("""{"action":"done","text":"Xong"}""")
        AgentRuntime.startPrompt(ctx, "Chọn trà", sid)
        val box = openBar()
        button(box, "Dừng").performClick()
        until("tự cất") { later(1); !AgentRuntime.ui.value.visible }
    }

    @Test fun chatStaysHiddenUntilTappedAndGivesTheKeyboardBack() {
        MiniBarService.pin(ctx, false)
        val box = openBar()
        val field = field(box)
        fun focusable() = ShadowDialog.getLatestDialog().window!!.attributes.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0
        assertFalse(field.isShown || focusable())
        button(box, "Nhắn thêm cho Lumi").performClick()
        assertTrue(field.isShown && focusable())
        field.setText("đang viết dở")
        field.onKeyPreIme(KeyEvent.KEYCODE_BACK, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        assertFalse("Quay lại thì đóng", field.isShown || focusable())
        button(box, "Nhắn thêm cho Lumi").performClick()
        assertEquals("chữ viết dở còn nguyên", "đang viết dở", field.text.toString())
        box.bubble = true
        assertFalse("thu nhỏ thì đóng", focusable())
        box.bubble = false
        assertFalse(field.isShown)
        MiniBarService.unpin(ctx)
    }

    @Test fun sendingFromTheBarReachesTheRunningAgent() {
        hold = CountDownLatch(1)
        say("""{"action":"tap","index":0}""", """{"action":"tap","index":1}""", """{"action":"done","text":"Xong"}""")
        AgentRuntime.startPrompt(ctx, "Chọn trà", sid)
        until("AI đang nghĩ") { asked.size == 1 }
        val box = openBar()
        type(box, "đổi sang cà phê")
        assertFalse("gửi xong thì ô chat tự ẩn", field(box).isShown)
        assertEquals("", field(box).text.toString())
        until("bộ não đọc xong") { sid !in AppState.busySessions }
        hold!!.countDown()
        done()
        assertEquals(listOf("Cà phê"), TwoButtons.log.toList())
    }

    // ---------------- Tay người dùng ----------------
    /** Đồng hồ của Agent là giờ thật, nên phải chờ thật cho qua mốc 5 giây. */
    private fun restWell() {
        Thread.sleep(6000)
        later(1)
    }

    private fun later(seconds: Long) = shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(seconds))

    private fun openBar(): MiniBarView {
        bar = Robolectric.buildService(MiniBarService::class.java).create().startCommand(0, 1)
        idle()
        return find(ShadowDialog.getLatestDialog().window!!.decorView) { it is MiniBarView } as MiniBarView
    }

    private fun type(box: MiniBarView, text: String) {
        button(box, "Nhắn thêm cho Lumi").performClick()
        field(box).setText(text)
        field(box).onEditorAction(EditorInfo.IME_ACTION_SEND)
    }

    private fun field(box: MiniBarView) = find(box) { it is EditText } as EditText
    private fun button(box: MiniBarView, name: String) = find(box) { it.contentDescription == name }!!

    private fun find(v: View, ok: (View) -> Boolean): View? {
        if (ok(v)) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), ok)?.let { return it }
        return null
    }
}
