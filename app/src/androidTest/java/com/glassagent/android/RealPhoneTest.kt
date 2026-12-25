package com.glassagent.android

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.MotionEvent
import android.view.Window
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.ai.Endpoints
import com.glassagent.android.ai.KeySources
import com.glassagent.android.ai.MemoryKeySource
import com.glassagent.android.data.AppState
import com.glassagent.android.overlay.OverlayZones
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Chạy trên Android thật (máy ảo có KVM ở CI): lớp phủ, Trợ năng và cử chỉ chỉ đúng khi có hệ thống thật,
 * Robolectric không chặn chạm qua lớp phủ như Android 12 trở lên.
 */
@RunWith(AndroidJUnit4::class)
class RealPhoneTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context = ins.targetContext.applicationContext
    private val pad = ins.context.packageName
    private val hands: UiAutomation = ins.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val w get() = ctx.resources.displayMetrics.widthPixels
    private val h get() = ctx.resources.displayMetrics.heightPixels

    @Before fun open() {
        // Không có cờ này thì danh sách cửa sổ luôn rỗng.
        hands.serviceInfo = hands.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        sh("appops set ${ctx.packageName} SYSTEM_ALERT_WINDOW allow")
        sh("settings put secure enabled_accessibility_services ${ctx.packageName}/${GlassAccessibilityService::class.java.name}")
        sh("settings put secure accessibility_enabled 1")
        wait("bật Trợ năng") { GlassAccessibilityService.instance != null }
        ins.runOnMainSync {
            AgentRuntime.stop()
            AppState.skills.clear()
            AppState.tapRandom.set(false)
            AppState.tapFixed.set(0.3f)
            AppState.durationSec.set(60)
            AppState.targetLimitOn.set(false) // mặc định dừng sau 15 lượt, bài kiểm chạy lâu hơn thế
        }
        openPad()
    }

    @After fun close() {
        ins.runOnMainSync { AgentRuntime.stop() }
        SystemClock.sleep(6000) // bấm dừng thì Mini-Bar tự cất sau 5 giây
    }

    /** Chấm ba lần: ba chấm được ghi, và cả ba cú chạm vẫn tới được ứng dụng bên dưới. */
    @Test fun recordedTapsReachTheAppBelow() {
        val before = count()
        ins.runOnMainSync { AgentRuntime.startRecording(ctx) }
        openPad()
        SystemClock.sleep(2000)
        shot("dang-ghi")
        repeat(3) {
            finger(w / 2, h * 2 / 3)
            SystemClock.sleep(2500)
        }
        shot("ghi-xong")
        assertEquals("số chấm ghi được", 3, AgentRuntime.ui.value.dotCount)
        assertEquals("số chạm tới ứng dụng bên dưới", before + 3, count())
    }

    /** Dừng khi đang ghi thì màn hình phải bấm được lại ngay. */
    @Test fun screenIsFreeAfterStoppingARecording() {
        ins.runOnMainSync { AgentRuntime.startRecording(ctx) }
        openPad()
        SystemClock.sleep(2000)
        ins.runOnMainSync { AgentRuntime.stop() }
        SystemClock.sleep(1000)
        freeEverywhere()
    }

    /** Ghi trên bảng chạm, về GlassAgent rồi bấm Auto Click: phải mở lại bảng chạm và bấm vào đó, không bấm vào GlassAgent. */
    @Test fun autoClickTapsTheRecordedApp() {
        ins.runOnMainSync { AgentRuntime.startRecording(ctx) }
        openPad()
        SystemClock.sleep(2000)
        finger(w / 2, h * 2 / 3)
        SystemClock.sleep(3000)
        val bar = OverlayZones.miniBar!!
        finger((bar.left + bar.right) / 2, (bar.top + bar.bottom) / 2)
        wait("lưu bản ghi") { !AgentRuntime.ui.value.recording }
        SystemClock.sleep(1000)
        val before = count()
        openGlass()
        ins.runOnMainSync { AgentRuntime.startCurrentScript(ctx, AppState.currentSessionId) }
        SystemClock.sleep(20_000)
        shot("auto-click")
        val said = AppState.currentMessages().joinToString(" | ") { it.text }
        assertTrue("Auto Click phải còn đang chạy: $said", AgentRuntime.ui.value.running)
        val after = count()
        assertTrue("Auto Click mới chạm được ${after - before} lần: $said", after - before >= 8)
        ins.runOnMainSync { AgentRuntime.stop() }
    }

    /** Agent hỏng vì chưa có API key: cả ứng dụng khác lẫn GlassAgent đều phải bấm được bình thường. */
    @Test fun everythingStaysTappableAfterTheAgentFails() {
        openGlass()
        ins.runOnMainSync { AgentRuntime.startPrompt(ctx, "Mở Cài đặt rồi bật chế độ máy bay") }
        wait("Agent báo lỗi") { !AgentRuntime.ui.value.running }
        SystemClock.sleep(1500)
        shot("agent-loi")
        val taps = AtomicInteger()
        val act = MainActivityWatch.now()!!
        ins.runOnMainSync {
            val old = act.window.callback
            act.window.callback = object : Window.Callback by old {
                override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                    if (e.actionMasked == MotionEvent.ACTION_DOWN) taps.incrementAndGet()
                    return true
                }
            }
        }
        var sent = 0
        grid { x, y -> finger(x, y); sent++ }
        assertEquals("chạm tới được GlassAgent", sent, taps.get())
        openPad()
        SystemClock.sleep(1500)
        freeEverywhere()
        assertFalse(AgentRuntime.ui.value.running)
    }

    /** Giao việc trong khung chat, AI lại đòi gõ yêu cầu vào chính khung chat đó: phải rời GlassAgent, mở bảng chạm và chạm vào đó. */
    @Test fun agentLeavesGlassAgentAndWorksInTheOtherApp() {
        val asked = CopyOnWriteArrayList<String>()
        val goal = "Mở Bảng chạm rồi chạm một cái"
        val before = count()
        fakeAi(
            asked, """{"action":"input","index":0,"text":"$goal"}""", """{"action":"open_app","text":"Bảng chạm"}""",
            """{"action":"tap","index":-1,"x":0.5,"y":0.65}""", """{"action":"done","text":"Đã chạm"}""",
        ) {
            openGlass()
            ins.runOnMainSync { AgentRuntime.startPrompt(ctx, goal, AppState.currentSessionId) }
            wait("mở được Bảng chạm", 40_000) { hands.rootInActiveWindow?.packageName == pad }
            shot("agent-sang-app-khac")
            wait("Agent làm xong", 40_000) { !AgentRuntime.ui.value.running }
        }
        ins.runOnMainSync { } // lời kết đã xếp hàng ở luồng giao diện trước khi việc báo dừng, chờ luồng đó ghi vào khung chat
        val said = AppState.currentMessages().joinToString(" | ") { it.text }
        assertTrue(said, "Đã chạm" in said)
        assertTrue(asked[0], "Màn hình đang là GlassAgent" in asked[0])
        assertEquals("số chạm tới Bảng chạm: $said", before + 1, count())
    }

    /** AI trả lời ngay thì phần app tự tốn cho mỗi bước (chờ màn hình, đọc màn hình) phải ngắn. Số đo in ra nhật ký CI. */
    @Test fun eachStepAddsLittleWaitingOfItsOwn() {
        val asked = CopyOnWriteArrayList<String>()
        val at = CopyOnWriteArrayList<Long>()
        fakeAi(
            asked, """{"action":"open_app","text":"Settings"}""", """{"action":"swipe","dir":"up"}""", """{"action":"swipe","dir":"down"}""",
            """{"action":"swipe","dir":"up"}""", """{"action":"swipe","dir":"down"}""", """{"action":"done","text":"Xong"}""", times = at,
        ) {
            ins.runOnMainSync { AgentRuntime.startPrompt(ctx, "Mở Cài đặt rồi cuộn", AppState.currentSessionId) }
            wait("Agent làm xong", 60_000) { !AgentRuntime.ui.value.running }
        }
        val gaps = at.zipWithNext { a, b -> b - a }
        val told = "Mili giây app tự tốn cho mỗi bước (mở ứng dụng, rồi bốn lần cuộn): $gaps"
        ins.sendStatus(0, Bundle().apply { putString("stream", told) })
        assertEquals(told, 5, gaps.size)
        assertTrue(told, gaps.drop(1).average() < 3500)
    }

    /** Máy chủ AI giả ngay trong máy, trả lần lượt các câu [answers]. */
    private fun fakeAi(asked: MutableList<String>, vararg answers: String, times: MutableList<Long> = ArrayList(), run: () -> Unit) {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val left = ArrayDeque(answers.toList())
        val loop = thread {
            while (true) {
                val s = try { server.accept() } catch (_: IOException) { return@thread }
                s.use {
                    val input = it.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) head.append(input.read().takeIf { b -> b >= 0 }?.toChar() ?: return@use)
                    val size = Regex("content-length: (\\d+)", RegexOption.IGNORE_CASE).find(head)?.groupValues?.get(1)?.toInt() ?: 0
                    val body = ByteArray(size)
                    var at = 0
                    while (at < size) at += input.read(body, at, size - at).also { n -> if (n < 0) return@use }
                    times += SystemClock.uptimeMillis()
                    asked += JSONObject(String(body)).getJSONArray("messages").toString()
                    val text = left.removeFirstOrNull() ?: """{"action":"done","text":"Hết câu trả lời giả"}"""
                    val out = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", text)))).toString().toByteArray()
                    it.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(out)
                        flush()
                    }
                }
            }
        }
        val role = AppState.roleAgent.value
        try {
            Endpoints.groq = "http://127.0.0.1:${server.localPort}"
            KeySources.default = MemoryKeySource(mapOf("groq" to listOf("gsk_gia")))
            ins.runOnMainSync { AppState.roleAgent.set("openai/gpt-oss-120b") }
            run()
        } finally {
            Endpoints.reset()
            KeySources.default = null
            ins.runOnMainSync { AppState.roleAgent.set(role) }
            server.close()
            loop.join(2000)
        }
    }

    // ---------------- Tay người dùng ----------------
    private fun freeEverywhere() {
        shot("bam-khap-noi")
        val lost = ArrayList<String>()
        grid { x, y ->
            val before = count()
            finger(x, y)
            SystemClock.sleep(300)
            if (count() != before + 1) lost += "($x, $y) khi Mini-Bar ở ${OverlayZones.miniBar}, cửa sổ của app: ${ourWindows()}"
        }
        assertEquals("những chỗ bấm không tới ứng dụng", emptyList<String>(), lost)
    }

    /** Khung các cửa sổ nổi của GlassAgent theo cách hệ thống nhìn thấy. */
    private fun ourWindows(): String = sh("dumpsys window windows").split("Window #").filter { "package=${ctx.packageName} " in it }.joinToString { w ->
        w.lineSequence().first().trim() + " " + w.lineSequence().firstOrNull { "frame=" in it }?.trim()
    }

    /** Bấm rải khắp màn hình, trừ thanh trạng thái, thanh điều hướng và chính Mini-Bar. */
    private fun grid(tap: (Int, Int) -> Unit) {
        for (r in 2..8) for (c in 1..3) {
            val x = w * c / 4
            val y = h * r / 10
            if (OverlayZones.miniBar?.contains(x.toFloat(), y.toFloat()) != true) tap(x, y)
        }
    }

    private fun finger(x: Int, y: Int) {
        sh("input tap $x $y")
    }

    private fun openPad() {
        ctx.startActivity(Intent().setClassName(pad, TouchPad::class.java.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        wait("mở bảng chạm") { hands.rootInActiveWindow?.packageName == pad }
        SystemClock.sleep(500)
    }

    private fun openGlass() {
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        wait("mở GlassAgent") { MainActivityWatch.now() != null && hands.rootInActiveWindow?.packageName == ctx.packageName }
        SystemClock.sleep(4000)
    }

    private fun count(): Int {
        var n = -1
        wait("đọc số lần chạm") {
            for (win in hands.windows) {
                val t = win.root?.takeIf { it.packageName == pad }?.findAccessibilityNodeInfosByText("Đã chạm: ")?.firstOrNull()?.text ?: continue
                n = t.toString().substringAfter(": ").toInt()
            }
            n >= 0
        }
        return n
    }

    private fun wait(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + ms
        while (!ok()) {
            if (SystemClock.uptimeMillis() > end) {
                shot("cho-mai")
                throw AssertionError("Chờ mãi không thấy: $what. Nhật ký: " + AppState.logs.takeLast(8).joinToString(" | ") { it.msg })
            }
            SystemClock.sleep(100)
        }
    }

    private fun sh(cmd: String): String = ParcelFileDescriptor.AutoCloseInputStream(hands.executeShellCommand(cmd)).bufferedReader().use { it.readText() }

    /** Ảnh để người sửa nhìn lại khi bài kiểm hỏng; CI in ra nhật ký. */
    private fun shot(name: String) {
        val b = hands.takeScreenshot() ?: return
        val small = Bitmap.createScaledBitmap(b.copy(Bitmap.Config.ARGB_8888, false), 360, 360 * b.height / b.width, true)
        File(ctx.getExternalFilesDir(null), "$name.jpg").outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 60, it) }
    }
}
