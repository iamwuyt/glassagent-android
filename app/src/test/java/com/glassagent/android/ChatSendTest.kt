package com.glassagent.android

import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.glassagent.android.ai.AiProblem
import com.glassagent.android.ai.Endpoints
import com.glassagent.android.ai.KeySources
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.MemoryKeySource
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Mode
import com.glassagent.android.ui.ChatController
import com.glassagent.android.ui.lumi.Welcome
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowEnvironment
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Máy chủ AI giả: nhớ từng câu hỏi đã nhận, trả lời lần lượt theo danh sách, [hold] thì chờ. */
private class FakeAi {
    val asked = CopyOnWriteArrayList<JSONObject>()
    private val answers = ArrayDeque<MockResponse>()
    @Volatile var hold: CountDownLatch? = null
    private val server = MockWebServer()

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked.add(JSONObject(request.body.readUtf8()))
                hold?.await(10, TimeUnit.SECONDS)
                return synchronized(answers) { answers.removeFirstOrNull() } ?: MockResponse().setResponseCode(500)
            }
        }
        server.start()
        Endpoints.groq = server.url("").toString().trimEnd('/')
        key("gsk_A")
        LlmGateway.limiter.clear()
        listOf(AppState.roleChat, AppState.roleCode).forEach { it.set("openai/gpt-oss-120b") }
    }

    fun key(k: String) { KeySources.default = MemoryKeySource(mapOf("groq" to listOf(k))) }

    fun say(text: String) = synchronized(answers) {
        answers.add(MockResponse().setBody(JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", text)))).toString()))
    }

    fun refuse(code: Int) = synchronized(answers) { answers.add(MockResponse().setResponseCode(code).setBody("""{"error":{"message":"từ chối"}}""")) }

    fun close() {
        hold?.countDown()
        server.shutdown()
        Endpoints.reset()
        KeySources.default = null
        LlmGateway.limiter.clear()
    }
}

/** Đường đi của một tin nhắn trong app: gửi, AI trả lời, ghi đúng cuộc trò chuyện, báo lỗi và gửi lại. */
class ChatSendTest : LocalDevice() {
    private lateinit var ai: FakeAi

    @Before fun open() {
        ai = FakeAi()
        AppState.newSession()
        AppState.mode = Mode.CHAT
        AppState.composerDraft = ""
    }

    @After fun close() {
        AppState.problems.clear()
        ai.close()
        AppState.newSession()
        AppState.mode = Mode.CHAT
    }

    private fun send(text: String) { AppState.composerDraft = text; ChatController.send(ctx) }
    private fun words(sid: String) = AppState.session(sid)?.messages.orEmpty().map { it.role + ": " + it.text }
    private fun quiet(sid: String) = until("AI trả lời xong") { sid !in AppState.busySessions }

    @Test fun theAnswerLandsInTheChatAndTheNextQuestionRemembersIt() {
        val sid = AppState.currentSessionId
        ai.say("Chào bạn, mình là Lumi.")
        send("Viết một đoạn giới thiệu về bản thân bạn")
        assertEquals("gửi xong thì ô nhập trống", "", AppState.composerDraft)
        quiet(sid)
        assertEquals(listOf("user: Viết một đoạn giới thiệu về bản thân bạn", "ai: Chào bạn, mình là Lumi."), words(sid))
        assertNull(AppState.problems[sid])

        ai.say("Đoạn ngắn hơn đây.")
        send("Rút gọn đoạn vừa rồi thành một câu")
        quiet(sid)
        assertEquals("ai: Đoạn ngắn hơn đây.", words(sid).last())
        val sent = ai.asked[1].getJSONArray("messages").toString()
        assertTrue("câu sau phải kèm câu trước", "mình là Lumi" in sent && "Rút gọn" in sent)
        assertEquals(2, ai.asked.size)
    }

    @Test fun aRefusedKeyShowsTheCardAndRetryAnswersWithoutTypingAgain() {
        val sid = AppState.currentSessionId
        ai.refuse(401)
        send("Viết ba ý tưởng bài đăng cho cửa hàng")
        until("thẻ báo lỗi") { AppState.problems[sid] != null }
        assertEquals(AiProblem.Kind.AUTH, AppState.problems[sid]!!.problem.kind)
        assertFalse("lỗi rồi thì nút Gửi phải bấm được", AppState.busy)
        assertEquals(1, words(sid).size)

        ai.key("gsk_B")
        ai.say("Đây là ba ý tưởng.")
        ChatController.retry(sid)
        quiet(sid)
        assertNull("trả lời được thì cất thẻ", AppState.problems[sid])
        assertEquals(listOf("user: Viết ba ý tưởng bài đăng cho cửa hàng", "ai: Đây là ba ý tưởng."), words(sid))
    }

    @Test fun anAnswerGoesToTheChatThatAskedEvenAfterSwitching() {
        val first = AppState.currentSessionId
        val gate = CountDownLatch(1)
        ai.hold = gate
        ai.say("Trả lời cho cuộc đầu.")
        send("Viết một bài thơ ngắn về mùa thu")
        until("AI nhận câu đầu") { ai.asked.size == 1 }
        AppState.newSession()
        val second = AppState.currentSessionId
        assertFalse("cuộc mới không bị khóa theo cuộc cũ", AppState.busy)
        gate.countDown()
        quiet(first)
        assertEquals("ai: Trả lời cho cuộc đầu.", words(first).last())
        assertTrue(words(second).isEmpty())
        assertTrue("cuộc cũ có chấm tin mới", first in AppState.unseen)
    }

    @Test fun localCommandsNeverAskAi() {
        val sid = AppState.currentSessionId
        send("200 + 10% bằng bao nhiêu")
        until("tính tại máy") { words(sid).size == 2 }
        assertTrue(words(sid).last(), "220" in words(sid).last())
        assertTrue(ai.asked.isEmpty())
    }

    @Test fun codeModeKeepsThePageAndShowsTheRest() {
        val sid = AppState.currentSessionId
        AppState.mode = Mode.CODE
        ai.say("Trang của bạn đây.\n```html\n<!DOCTYPE html><h1>Sương Sớm</h1>\n```")
        send("Viết trang giới thiệu quán cà phê")
        quiet(sid)
        assertEquals("<!DOCTYPE html><h1>Sương Sớm</h1>", AppState.currentCodeHtml())
        assertEquals("ai: Trang của bạn đây.", words(sid).last())
    }
}

/** Cũng đường đi đó nhưng bấm trên màn hình thật của app: nút gửi, bong bóng trả lời, nút trên thẻ lỗi. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h873dp-440dpi")
class ChatScreenTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private lateinit var ai: FakeAi

    @Before fun open() {
        ShadowEnvironment.addExternalDir("sdcard")
        rule.mainClock.autoAdvance = false
        ai = FakeAi()
        rule.runOnUiThread {
            Welcome.replayIntro(rule.activity)
        }
        run()
        press("Bỏ qua")
        press("Bỏ qua")
        rule.runOnUiThread { AppState.newSession(); AppState.mode = Mode.CHAT }
        run()
    }

    @After fun close() {
        AppState.problems.clear()
        ai.close()
        AppState.newSession()
        AppState.tourDone.set(false)
    }

    private fun run(ms: Long = 800) = rule.mainClock.advanceTimeBy(ms)
    private fun press(text: String) { rule.onNodeWithText(text).performClick(); run() }
    private fun send(text: String) {
        rule.runOnUiThread { AppState.composerDraft = text }
        run()
        rule.onNodeWithContentDescription("Gửi, giữ để nói").performClick()
        run()
    }
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!ok()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Chờ mãi không thấy: $what")
            run(100)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        run()
    }

    @Test fun sendSeeTheAnswerThenRecoverFromAnError() {
        val sid = AppState.currentSessionId
        ai.say("Lumi nghe đây.")
        send("Viết một câu chúc buổi sáng")
        until("câu trả lời") { AppState.session(sid)?.messages?.size == 2 && !AppState.busy }
        rule.onNodeWithText("Viết một câu chúc buổi sáng").assertExists()
        rule.onNodeWithText("Lumi nghe đây.").assertExists()

        ai.refuse(401)
        send("Viết thêm một câu chúc buổi tối")
        until("thẻ lỗi") { AppState.problems[sid] != null && !AppState.busy }
        rule.onNodeWithText("Key Groq không dùng được").assertExists()
        ai.key("gsk_B")
        ai.say("Chúc ngủ ngon.")
        press(AppState.problems[sid]!!.again)
        until("trả lời sau khi gửi lại") { AppState.session(sid)?.messages?.size == 4 && !AppState.busy }
        rule.onNodeWithText("Chúc ngủ ngon.").assertExists()
        rule.onNodeWithText("Key Groq không dùng được").assertDoesNotExist()
    }
}
