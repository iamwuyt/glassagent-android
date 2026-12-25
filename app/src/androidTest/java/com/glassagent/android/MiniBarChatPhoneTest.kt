package com.glassagent.android

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.ai.Endpoints
import com.glassagent.android.ai.KeySource
import com.glassagent.android.ai.KeySources
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.MemoryKeySource
import com.glassagent.android.data.AppState
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Ô chat của Mini-Bar trên Android thật: bàn phím, tiêu điểm cửa sổ và lời nhắn tới Agent đang chạy trên app khác. */
@RunWith(AndroidJUnit4::class)
class MiniBarChatPhoneTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context = ins.targetContext.applicationContext
    private val pad = ins.context.packageName
    private val hands: UiAutomation = ins.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val ai = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    private var keys: KeySource? = null
    private var role = ""

    @Before fun open() {
        hands.serviceInfo = hands.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        sh("appops set ${ctx.packageName} SYSTEM_ALERT_WINDOW allow")
        sh("settings put secure enabled_accessibility_services ${ctx.packageName}/${GlassAccessibilityService::class.java.name}")
        sh("settings put secure accessibility_enabled 1")
        sh("settings put secure show_ime_with_hard_keyboard 1") // máy ảo có bàn phím cứng nên mặc định không hiện bàn phím
        wait("bật Trợ năng") { GlassAccessibilityService.instance != null }
        // AI giả: chờ mãi cho tới khi thấy lời nhắn thêm mới báo xong.
        ai.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                asked.add(body)
                val text = if ("ca phe" in body) """{"action":"done","text":"Da doi sang ca phe"}""" else """{"action":"wait"}"""
                return MockResponse().setBody(JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", text)))).toString())
            }
        }
        ai.start()
        keys = KeySources.default
        role = AppState.roleAgent.value
        ins.runOnMainSync {
            AgentRuntime.stop()
            Endpoints.groq = "http://127.0.0.1:${ai.port}"
            KeySources.default = MemoryKeySource(mapOf("groq" to listOf("gsk_A")))
            LlmGateway.limiter.clear()
            AppState.roleAgent.set("openai/gpt-oss-120b")
            AppState.stuckDetect.set(false) // bảng chạm đứng yên suốt bài kiểm
        }
        openPad()
    }

    @After fun close() {
        ins.runOnMainSync {
            AgentRuntime.stop()
            Endpoints.reset()
            KeySources.default = keys
            AppState.roleAgent.set(role)
            AppState.stuckDetect.set(true)
        }
        ai.shutdown()
        SystemClock.sleep(6000) // bấm dừng thì Mini-Bar tự cất sau 5 giây
    }

    @Test fun typingInTheBarReachesTheRunningAgentAndFreesTheKeyboard() {
        ins.runOnMainSync { AgentRuntime.startPrompt(ctx, "Chon tra") }
        wait("Agent đang làm") { asked.size >= 2 }
        openPad()
        assertFalse("ô chat ẩn sẵn", keyboard())
        shot("chat-1-an")

        press("Nhắn thêm cho Lumi")
        wait("bàn phím hiện") { keyboard() }
        SystemClock.sleep(2500)
        val still = asked.size
        shot("chat-2-mo")
        sh("input text doi%ssang%sca%sphe")
        SystemClock.sleep(2500)
        shot("chat-3-dang-go")
        assertEquals("Agent đứng chờ trong lúc gõ", still, asked.size)

        press("Gửi, giữ để nói")
        wait("Agent nhận lời nhắn rồi làm xong") { !AgentRuntime.ui.value.running }
        shot("chat-4-da-gui")
        val last = asked.last()
        assertTrue(last, "Chon tra" in last && "doi sang ca phe" in last)
        wait("bàn phím ẩn") { !keyboard() }
        wait("ứng dụng phía sau nhận lại phím") { hands.rootInActiveWindow?.packageName == pad }

        // Xong việc: Mini-Bar ở lại, giao được việc tiếp ngay trên đó, bấm X mới cất.
        SystemClock.sleep(9000)
        shot("chat-5-xong-van-con")
        val before = asked.size
        press("Nhắn thêm cho Lumi")
        wait("bàn phím hiện") { keyboard() }
        SystemClock.sleep(1500)
        sh("input text them%sca%sphe")
        SystemClock.sleep(1500)
        press("Gửi, giữ để nói")
        wait("việc mới chạy xong") { asked.size > before && !AgentRuntime.ui.value.running }
        assertTrue(asked.last(), "them ca phe" in asked.last())
        SystemClock.sleep(9000)
        press("Cất Mini-Bar")
        wait("Mini-Bar đã cất") { node("Nhắn thêm cho Lumi") == null }
        assertTrue("app phía sau còn nguyên", hands.rootInActiveWindow?.packageName == pad)
    }

    /** Mở ô chat rồi thôi: chạm ra ngoài hay bấm Quay lại đều đóng, và app phía sau vẫn ở nguyên đó. */
    @Test fun leavingTheChatWithoutSendingLetsTheAgentGoOn() {
        ins.runOnMainSync { AgentRuntime.startPrompt(ctx, "Chon tra") }
        wait("Agent đang làm") { asked.size >= 2 }
        openPad()
        for (way in listOf("cham ra ngoai", "quay lai")) {
            press("Nhắn thêm cho Lumi")
            wait("bàn phím hiện") { keyboard() }
            SystemClock.sleep(1500)
            val dm = ctx.resources.displayMetrics
            if (way == "quay lai") sh("input keyevent 4") else sh("input tap ${dm.widthPixels / 2} ${dm.heightPixels * 45 / 100}")
            wait("$way thì đóng ô chat") { node("Gửi, giữ để nói") == null && !keyboard() }
            wait("bảng chạm còn đó") { hands.rootInActiveWindow?.packageName == pad }
            val before = asked.size
            wait("Agent làm tiếp") { asked.size > before }
        }
        assertTrue(AgentRuntime.ui.value.running)
    }

    // ---------------- Tay người dùng ----------------
    private fun keyboard() = hands.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }

    private fun node(name: String): AccessibilityNodeInfo? {
        fun look(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            if (n.contentDescription == name && n.isVisibleToUser) return n
            for (i in 0 until n.childCount) look(n.getChild(i))?.let { return it }
            return null
        }
        return hands.windows.mapNotNull { it.root }.filter { it.packageName == ctx.packageName }.firstNotNullOfOrNull { look(it) }
    }

    private fun press(name: String) {
        wait("thấy nút $name") { node(name) != null }
        val r = Rect().also { node(name)!!.getBoundsInScreen(it) }
        sh("input tap ${r.centerX()} ${r.centerY()}")
    }

    private fun openPad() {
        ctx.startActivity(Intent().setClassName(pad, TouchPad::class.java.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        wait("mở bảng chạm") { hands.rootInActiveWindow?.packageName == pad }
        SystemClock.sleep(500)
    }

    private fun wait(what: String, ok: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 20_000
        while (!ok()) {
            if (SystemClock.uptimeMillis() > end) {
                shot("chat-cho-mai")
                throw AssertionError("Chờ mãi không thấy: $what. ${AgentRuntime.ui.value}. Nhật ký: " + AppState.logs.takeLast(8).joinToString(" | ") { it.msg })
            }
            SystemClock.sleep(100)
        }
    }

    private fun sh(cmd: String): String = ParcelFileDescriptor.AutoCloseInputStream(hands.executeShellCommand(cmd)).bufferedReader().use { it.readText() }

    private fun shot(name: String) {
        val b = hands.takeScreenshot() ?: return
        val small = Bitmap.createScaledBitmap(b.copy(Bitmap.Config.ARGB_8888, false), 540, 540 * b.height / b.width, true)
        File(ctx.getExternalFilesDir(null), "$name.jpg").outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 70, it) }
    }
}
