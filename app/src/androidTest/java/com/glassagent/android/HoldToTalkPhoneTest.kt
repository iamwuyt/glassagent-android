package com.glassagent.android

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.ai.KeySource
import com.glassagent.android.ai.KeySources
import com.glassagent.android.ai.MemoryKeySource
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Mode
import com.glassagent.android.overlay.MiniBarService
import com.glassagent.android.ui.lumi.Welcome
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Nhấn giữ nút gửi để nói, bằng ngón tay thật trên Android thật và một dịch vụ nhận diện giả ([FakeEar]). */
@RunWith(AndroidJUnit4::class)
class HoldToTalkPhoneTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context = ins.targetContext.applicationContext
    private val pad = ins.context.packageName
    private val hands: UiAutomation = ins.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private var keys: KeySource? = null

    @Before fun open() {
        hands.serviceInfo = hands.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        sh("appops set ${ctx.packageName} SYSTEM_ALERT_WINDOW allow")
        sh("settings put secure enabled_accessibility_services ${ctx.packageName}/${GlassAccessibilityService::class.java.name}")
        sh("settings put secure accessibility_enabled 1")
        sh("settings put secure voice_recognition_service $pad/com.glassagent.android.FakeEar")
        ear("talk")
        wait("bật Trợ năng") { GlassAccessibilityService.instance != null }
        keys = KeySources.default
        KeySources.default = MemoryKeySource(emptyMap()) // chỉ cần thấy câu nói được gửi đi
        ins.runOnMainSync {
            AgentRuntime.stop()
            AppState.switchMode(Mode.CHAT)
            AppState.newSession()
            AppState.composerDraft = ""
        }
    }

    @After fun close() {
        println(sh("logcat -d -s FakeEar SpeechRecognizer RecognitionService"))
        ins.runOnMainSync {
            MiniBarService.unpin(ctx)
            AppState.composerDraft = ""
        }
        KeySources.default = keys
    }

    @Test fun holdingWorksEveryTimeNotJustTheFirst() {
        openGlass()
        val got = ArrayList<Int>()
        repeat(4) { i ->
            hold(HOLD, 900)
            val end = SystemClock.uptimeMillis() + 5000
            while (said().size <= i && SystemClock.uptimeMillis() < end) SystemClock.sleep(50)
            got += said().size
            SystemClock.sleep(300)
        }
        shot("giu-noi-4-lan")
        assertEquals("số câu đã gửi sau mỗi lần giữ. ${journal()}", listOf(1, 2, 3, 4), got)
    }

    /** Ngừng một nhịp khi vẫn giữ nút: chưa được gửi, và phần nói sau không được mất. */
    @Test fun aPauseWhileHoldingDoesNotCutTheSentence() {
        ear("pause")
        openGlass()
        val before = said().size
        hold(HOLD, 3200) { assertEquals("còn giữ thì chưa gửi", before, said().size) }
        wait("gửi khi thả tay") { said().size == before + 1 }
        assertTrue(said().last(), said().last().split(" ").size >= 2)
    }

    /** Máy không nghe được thì phải nói lý do ngay trên thanh nhập. */
    @Test fun failureIsShownNotSwallowed() {
        ear("deaf")
        openGlass()
        hold(HOLD, 2500)
        SystemClock.sleep(1500)
        shot("giu-noi-loi")
        assertTrue("có lời báo lỗi. ${journal()}", text("tiếng Việt"))
    }

    /** Nút gửi của ô chat trên Mini-Bar, khi đang ở một ứng dụng khác. */
    @Test fun miniBarArrowAlsoListens() {
        ins.runOnMainSync { MiniBarService.pin(ctx, false) }
        ctx.startActivity(Intent().setClassName(pad, TouchPad::class.java.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        wait("mở bảng chạm") { hands.rootInActiveWindow?.packageName == pad }
        SystemClock.sleep(1000)
        val before = said().size
        press("Nhắn thêm cho Lumi")
        SystemClock.sleep(2000)
        hold(HOLD, 1200) { shot("mini-bar-dang-nghe") }
        wait("lời nói thành việc cho Agent") { said().size == before + 1 }
        assertTrue(said().last() in listOf("mot", "hai", "ba", "bon", "nam", "sau"))
        ins.runOnMainSync { AgentRuntime.stop() }
    }

    // ---------------- Tay người dùng ----------------
    private fun ear(mode: String) = sh("settings put global glass_ear $mode")
    private fun said() = AppState.currentMessages().filter { it.role == "user" }.map { it.text }
    private fun journal() = "Nhật ký: " + AppState.logs.takeLast(8).joinToString(" | ") { it.msg } + " Tai giả: " + sh("logcat -d -s FakeEar").lines().takeLast(14).joinToString(" | ")

    private fun hold(name: String, ms: Long, during: () -> Unit = {}) {
        wait("thấy nút $name") { node { it.contentDescription == name } != null }
        val r = Rect().also { node { n -> n.contentDescription == name }!!.getBoundsInScreen(it) }
        val at = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, at, r)
        SystemClock.sleep(ms)
        try {
            during()
        } finally {
            touch(MotionEvent.ACTION_UP, at, r)
        }
    }

    private fun touch(action: Int, down: Long, r: Rect) {
        val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, r.exactCenterX(), r.exactCenterY(), 0)
        e.source = InputDevice.SOURCE_TOUCHSCREEN
        assertTrue("đặt được ngón tay", hands.injectInputEvent(e, true))
        e.recycle()
    }

    private fun press(name: String) {
        wait("thấy nút $name") { node { it.contentDescription == name } != null }
        val r = Rect().also { node { n -> n.contentDescription == name }!!.getBoundsInScreen(it) }
        sh("input tap ${r.centerX()} ${r.centerY()}")
    }

    private fun text(part: String) = node { it.text?.contains(part) == true } != null

    private fun node(ok: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun look(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            if (n.isVisibleToUser && ok(n)) return n
            for (i in 0 until n.childCount) look(n.getChild(i))?.let { return it }
            return null
        }
        return hands.windows.mapNotNull { it.root }.filter { it.packageName == ctx.packageName }.firstNotNullOfOrNull { look(it) }
    }

    private fun openGlass() {
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        wait("mở GlassAgent") { MainActivityWatch.now() != null && hands.rootInActiveWindow?.packageName == ctx.packageName }
        SystemClock.sleep(1500)
        ins.runOnMainSync {
            Welcome.stepAside()
            Welcome.closeTour()
        }
        SystemClock.sleep(1500)
    }

    private fun wait(what: String, ok: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 15_000
        while (!ok()) {
            if (SystemClock.uptimeMillis() > end) {
                shot("giu-noi-cho-mai")
                throw AssertionError("Chờ mãi không thấy: $what. ${journal()}")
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

    private companion object {
        const val HOLD = "Gửi, giữ để nói"
    }
}
