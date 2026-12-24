package com.glassagent.android

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.agent.RunLog
import com.glassagent.android.agent.local.LocalActionRouter
import com.glassagent.android.agent.skills.SkillPhrase
import com.glassagent.android.ai.Endpoints
import com.glassagent.android.ai.KeySources
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.MemoryKeySource
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Skill
import com.glassagent.android.mcp.McpHub
import com.glassagent.android.overlay.AppForeground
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Một ứng dụng bán hàng giả: ô tìm kiếm, kết quả, trang món hàng. Chạm nút nào thì sang màn hình đó. */
class FakeShop : GlassAccessibilityService() {
    companion object {
        @Volatile var screen = "đầu"
        @Volatile var typed = ""
        @Volatile var search = "Tìm kiếm"
        @Volatile var addLabel = "Thêm vào giỏ"
        /** GlassAgent còn che phía trên, như lúc vừa giao việc trong khung chat. */
        @Volatile var covered = false
        /** Máy lặng lẽ chặn việc mở ứng dụng. */
        @Volatile var blocked = false
        val log = CopyOnWriteArrayList<String>()
    }

    private fun node(text: String, id: String, y: Int, editable: Boolean = false, act: (Int, Bundle?) -> Unit = { _, _ -> }): AccessibilityNodeInfo {
        val n = AccessibilityNodeInfo.obtain()
        n.text = text
        n.viewIdResourceName = "shop:id/$id"
        n.setBoundsInScreen(Rect(0, y, 200, y + 40))
        n.isVisibleToUser = true
        n.isClickable = true
        n.isEditable = editable
        shadowOf(n).setOnPerformActionListener { what, args -> act(what, args); true }
        return n
    }

    /** Màn hình trò chuyện của GlassAgent: chạm hay gõ vào đây đều bị ghi lại là sai. */
    private fun chat(): AccessibilityNodeInfo {
        val root = AccessibilityNodeInfo.obtain()
        root.packageName = packageName
        root.isVisibleToUser = true
        root.setBoundsInScreen(Rect(0, 0, 400, 800))
        (listOf(node("Hỏi Lumi", "ô chat", 700, editable = true) { _, _ -> log.add("SAI: đụng ô chat") }) + List(8) { n -> node("Tin $n", "msg$n", n * 45) { _, _ -> log.add("SAI: chạm tin") } })
            .forEach { shadowOf(root).addChild(it) }
        ReflectionHelpers.callInstanceMethod<Any>(root, "setSealed", ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, true))
        return root
    }

    override fun getRootInActiveWindow(): AccessibilityNodeInfo {
        if (covered && !blocked && shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity?.component?.packageName == "com.shop") covered = false
        if (covered) return chat()
        val root = AccessibilityNodeInfo.obtain()
        root.packageName = "com.shop"
        root.isVisibleToUser = true
        root.setBoundsInScreen(Rect(0, 0, 400, 800))
        fun click(name: String, to: String) = { a: Int, _: Bundle? -> if (a == AccessibilityNodeInfo.ACTION_CLICK) { log.add(name); screen = to } }
        val nodes = when (screen) {
            "đầu" -> listOf(node("Trang chủ", "home", 700), node(search, if (search == "Tìm kiếm") "search" else "find", 20, act = click("tìm", "gõ")))
            "gõ" -> listOf(
                node(typed.ifEmpty { "Tìm sản phẩm" }, "box", 20, editable = true) { a, b ->
                    if (a == AccessibilityNodeInfo.ACTION_SET_TEXT) { typed = b!!.getCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE).toString(); log.add("gõ $typed") }
                },
                node("Tìm", "go", 60, act = click("kết quả", "kết quả")),
            )
            "kết quả" -> listOf(node("$typed loại tốt", "item", 100, act = click("món $typed", "món")), node("Lọc", "filter", 60))
            else -> listOf(node(addLabel, "add", 500, act = click("bấm $addLabel", "xong")))
        }
        (nodes + List(8) { node("Gợi ý ${it + 1}", "hint$it", 200 + it * 45) }).forEach { shadowOf(root).addChild(it) }
        ReflectionHelpers.callInstanceMethod<Any>(root, "setSealed", ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, true))
        return root
    }
}

/** AI làm một việc lần đầu, Lumi đề nghị lưu, lần sau chạy lại không gọi AI; giao diện đổi thì chỉ hỏi AI đúng nút đó. */
class LearnedRunTest : LocalDevice() {
    private lateinit var ai: MockWebServer
    private val asked = CopyOnWriteArrayList<String>()
    private val answers = ArrayDeque<String>()
    private var weak = ""
    private val sid = "phiên-kỹ-năng"

    @Before fun open() {
        SkillPhrase.rules = LocalActionRouter(File("../local-actions/rules.json").readText())
        ai = MockWebServer()
        ai.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                asked.add(body)
                val text = if (JSONObject(body).getString("model") == weak) """{"action":"tap","index":3}""" else synchronized(answers) { answers.removeFirst() }
                return MockResponse().setBody(JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", text)))).toString())
            }
        }
        ai.start()
        Endpoints.groq = ai.url("").toString().trimEnd('/')
        KeySources.default = MemoryKeySource(mapOf("groq" to listOf("gsk_A")))
        LlmGateway.limiter.clear()
        LlmGateway.quota.clear()
        AppState.roleAgent.set("openai/gpt-oss-120b")
        AppState.tapRandom.set(false)
        AppState.tapFixed.set(0.2f)
        AppState.wifiLost.set(false)
        AppState.skills.clear()
        AppState.skillOffers.clear()
        FakeShop.screen = "đầu"
        FakeShop.typed = ""
        FakeShop.search = "Tìm kiếm"
        FakeShop.addLabel = "Thêm vào giỏ"
        FakeShop.covered = false
        FakeShop.blocked = false
        FakeShop.log.clear()
        Settings.Secure.putString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, ctx.packageName + "/GlassAccessibilityService")
        val phone = Robolectric.buildService(FakeShop::class.java).get()
        shadowOf(phone).setTakeScreenshotErrorCode(1)
        GlassAccessibilityService.instance = phone
        // Ứng dụng "Shopee" có thật trong máy giả lập, mở được từ tên.
        val pm = shadowOf(ctx.packageManager)
        val name = ComponentName("com.shop", "com.shop.Main")
        pm.addActivityIfNotPresent(name)
        pm.getInternalMutablePackageInfo("com.shop").applicationInfo!!.nonLocalizedLabel = "Shopee"
        pm.addIntentFilterForActivity(name, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    @After fun close() {
        AgentRuntime.stop()
        AppForeground.inApp.value = false
        AppForeground.leave = null
        GlassAccessibilityService.instance = null
        ai.shutdown()
        Endpoints.reset()
        KeySources.default = null
        SkillPhrase.rules = null
        AppState.skills.clear()
    }

    private fun say(vararg lines: String) = synchronized(answers) { answers.clear(); answers.addAll(lines) }

    private fun ask(text: String) {
        AgentRuntime.startAsk(ctx, text, sid)
        // Lời kết được ghi vào cuộc trò chuyện ngay sau khi lượt chạy đổi sang "đã xong".
        until("chạy xong: $text") { !AgentRuntime.ui.value.running && !lastWords().startsWith("Bắt đầu") }
        idle()
    }

    private fun lastWords() = AppState.session(sid)?.messages?.lastOrNull()?.text.orEmpty()

    private val byHand = arrayOf(
        """{"action":"open_app","text":"Shopee"}""", """{"action":"tap","index":1}""", """{"action":"input","index":0,"text":"tai nghe"}""",
        """{"action":"tap","index":1}""", """{"action":"tap","index":0}""", """{"action":"tap","index":0}""", """{"action":"done","text":"Đã thêm"}""",
    )

    private fun learn(): Skill {
        say(*byHand)
        ask("Tìm tai nghe trên Shopee rồi thêm vào giỏ")
        until("đề nghị lưu") { AppState.skillOffers[sid] != null }
        val offer = AppState.skillOffers.getValue(sid)
        AppState.keepSkill(offer)
        idle()
        FakeShop.screen = "đầu"
        FakeShop.typed = ""
        FakeShop.log.clear()
        asked.clear()
        return offer
    }

    @Test fun learnsThenRunsWithoutAi() {
        val s = learn()
        assertEquals("Tìm {{từ khóa}} trên Shopee rồi thêm vào giỏ", s.phrase)
        assertEquals(6, s.steps.size)
        assertTrue(s.tokens > 500)
        ask("tìm loa kéo trên shopee rồi thêm vào giỏ")
        assertEquals(listOf("tìm", "gõ loa kéo", "kết quả", "món loa kéo", "bấm Thêm vào giỏ"), FakeShop.log.toList())
        assertEquals(0, asked.size)
        assertTrue(lastWords(), "0 token" in lastWords())
        until("ghi số lần chạy") { AppState.findSkill(s.id)!!.runs == 1 } // ghi sau khi lượt chạy đã báo xong
        val kept = AppState.findSkill(s.id)!!
        assertEquals(s.tokens, kept.saved)
        assertNull("Kĩ Năng chạy lại thì không đề nghị lưu nữa", AppState.skillOffers[sid]?.takeIf { it.id != s.id })
    }

    @Test fun findsAMovedButtonOnceAndRemembersIt() {
        val s = learn()
        FakeShop.search = "Bạn muốn mua gì"
        say("""{"found":true,"index":1,"reason":"ô tìm kiếm"}""")
        ask("tìm loa kéo trên shopee rồi thêm vào giỏ")
        assertEquals(1, asked.size)
        assertEquals("bấm Thêm vào giỏ", FakeShop.log.last())
        until("nhớ nút mới") { AppState.findSkill(s.id)!!.steps[1].targetText == "Bạn muốn mua gì" }
        FakeShop.screen = "đầu"
        FakeShop.typed = ""
        ask("tìm quạt trên shopee rồi thêm vào giỏ")
        assertEquals("lần sau không hỏi nữa", 1, asked.size)
        assertTrue("gõ quạt" in FakeShop.log)
    }

    @Test fun letsAiFinishWhenTheButtonIsGone() {
        val s = learn()
        FakeShop.search = "Bạn muốn mua gì"
        say("""{"found":false,"index":-1}""", """{"action":"done","text":"Shopee đang bảo trì"}""")
        ask("tìm loa kéo trên shopee rồi thêm vào giỏ")
        assertEquals(2, asked.size)
        assertTrue("Còn lại" in asked[1])
        assertTrue("loa kéo" in asked[1])
        assertTrue(lastWords(), "Shopee đang bảo trì" in lastWords())
        assertEquals("giữ nguyên bước cũ", s.steps.map { it.targetText }, AppState.findSkill(s.id)!!.steps.map { it.targetText })
    }

    @Test fun modelThatKeepsFailingIsReplacedUntilTheTaskIsDone() {
        say(*byHand)
        // Model đầu bảng cứ bấm một nút không có tác dụng; model khác thì làm được.
        weak = "openai/gpt-oss-120b"
        AppState.roleAgent.set("groq-auto")
        ask("Tìm tai nghe trên Shopee rồi thêm vào giỏ")
        assertTrue(lastWords(), "Đã thêm" in lastWords())
        assertEquals("bấm Thêm vào giỏ", FakeShop.log.last())
        val run = RunLog.load(ctx, RunLog.latestOf(ctx, sid))!!
        assertTrue(RunLog.models(run), "gpt-oss-120b" in RunLog.models(run) && "qwen" in RunLog.models(run))
    }

    @Test fun agentUsesMcpToolsButDoesNotLearnThem() {
        McpHub.onPcList(JSONObject("""{"servers":[{"name":"Notion","state":"on","tools":[{"name":"search","description":"Tìm","args":["query"],"tier":"green"}]}]}"""))
        until("có công cụ") { McpHub.tools().isNotEmpty() }
        say("""{"action":"mcp","server":"Notion","tool":"search","arguments":{"query":"tai nghe"}}""", *byHand)
        ask("Tìm tai nghe trên Shopee rồi thêm vào giỏ")
        McpHub.onPcGone()
        assertTrue("Notion | search(query)" in asked[0])
        assertTrue("Kết quả công cụ search: Chưa làm được: Chưa kết nối với máy tính." in asked[1])
        assertNull(AppState.skillOffers[sid])
    }

    @Test fun payingButtonNeverPressed() {
        learn()
        FakeShop.addLabel = "Thanh toán"
        ask("tìm loa kéo trên shopee rồi thêm vào giỏ")
        assertFalse(FakeShop.log.any { "Thanh toán" in it })
        assertTrue(lastWords(), "Tầng Đỏ" in lastWords())
        assertEquals(0, asked.size)
    }

    /** Giao việc ngay trong khung chat, như người dùng vẫn làm. */
    private fun fromChat(): () -> Int {
        var left = 0
        while (shadowOf(ctx).nextStartedActivity != null) Unit
        FakeShop.covered = true
        AppForeground.inApp.value = true
        AppForeground.leave = { left++; FakeShop.covered = false }
        return { left }
    }

    @Test fun agentOpensTheAppInsteadOfTypingIntoItsOwnChat() {
        val left = fromChat()
        say(*byHand)
        ask("Tìm tai nghe trên Shopee rồi thêm vào giỏ")
        assertTrue("Màn hình đang là GlassAgent" in asked[0])
        assertFalse("không cho AI thấy khung chat", "Hỏi Lumi" in asked[0])
        assertTrue("Trang chủ" in asked[1])
        assertEquals(listOf("tìm", "gõ tai nghe", "kết quả", "món tai nghe", "bấm Thêm vào giỏ"), FakeShop.log.toList())
        assertEquals("mở thẳng ứng dụng, không cần về màn hình trước", 0, left())
    }

    @Test fun agentLeavesWhenTheAiStillWantsToTypeIntoTheChat() {
        val left = fromChat()
        say("""{"action":"input","index":0,"text":"Tìm tai nghe"}""", """{"action":"done","text":"Đã xem"}""")
        ask("Xem giúp mình trang Shopee đang mở")
        assertEquals(emptyList<String>(), FakeShop.log.toList())
        assertEquals(1, left())
        assertTrue("nay đã rời GlassAgent" in asked[1])
        assertTrue("Trang chủ" in asked[1])
    }

    @Test fun agentSaysSoWhenThePhoneBlocksOpeningTheApp() {
        val left = fromChat()
        FakeShop.blocked = true
        say("""{"action":"open_app","text":"Shopee"}""", """{"action":"done","text":"Đã xem"}""")
        ask("Mở Shopee xem có gì mới")
        assertEquals(1, left())
        assertTrue("máy không hiện ứng dụng này" in asked[1])
    }
}
