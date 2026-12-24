package com.glassagent.android

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.GestureRecorder
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.sound.RunEnd
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Skill
import com.glassagent.android.data.SkillStep
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.overlay.MiniBarService
import com.glassagent.android.overlay.OverlayZones
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Một trò chơi giả: chỉ có mặt vẽ, chạm bao nhiêu thì cây giao diện vẫn y nguyên. */
class FakeGame : GlassAccessibilityService() {
    companion object {
        @Volatile var front = ""
        @Volatile var broken: Throwable? = null
    }

    override fun getRootInActiveWindow(): AccessibilityNodeInfo {
        broken?.let { throw it }
        val root = AccessibilityNodeInfo.obtain()
        root.packageName = front
        root.isVisibleToUser = true
        root.setBoundsInScreen(Rect(0, 0, 400, 800))
        ReflectionHelpers.callInstanceMethod<Any>(root, "setSealed", ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, true))
        return root
    }
}

/** Chấm thao tác, Auto Click, và chuyện app không được kẹt khi một lượt chạy hỏng. */
class AutoClickTest : LocalDevice() {
    private val sid = "phiên-auto-click"
    private lateinit var phone: FakeGame

    /** Nơi từng cú chạm rơi vào: tên gói đang ở trên cùng lúc đó. */
    private val taps = CopyOnWriteArrayList<String>()
    private var seen = 0

    @Before fun open() {
        FakeGame.front = ctx.packageName
        FakeGame.broken = null
        AppState.tapRandom.set(false)
        AppState.tapFixed.set(0.15f)
        AppState.wifiLost.set(true)
        AppState.imageAnchor.set(false)
        AppState.runMode.set("hybrid")
        AppState.skills.clear()
        AgentRuntime.halted.value = null
        grant(true)
        phone = Robolectric.buildService(FakeGame::class.java).get()
        GlassAccessibilityService.instance = phone
        val pm = shadowOf(ctx.packageManager)
        val name = ComponentName("com.game", "com.game.Main")
        pm.addActivityIfNotPresent(name)
        pm.addIntentFilterForActivity(name, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        while (shadowOf(ctx).nextStartedActivity != null) Unit
    }

    @After fun close() {
        FakeGame.broken = null
        AgentRuntime.stop()
        AgentRuntime.halted.value = null
        GlassAccessibilityService.instance = null
        AppForeground.leave = null
        AppState.imageAnchor.set(true)
        AppState.skills.clear()
    }

    private fun grant(on: Boolean) {
        ShadowSettings.setCanDrawOverlays(on)
        Settings.Secure.putString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, if (on) ctx.packageName + "/GlassAccessibilityService" else "")
    }

    private fun mobileData() {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
    }

    /** Đóng vai Android: mở app được yêu cầu, và báo từng cử chỉ đã xong. */
    private fun phoneLives() {
        shadowOf(ctx).nextStartedActivity?.component?.packageName?.let { FakeGame.front = it }
        val all = shadowOf(phone as AccessibilityService).gesturesDispatched
        while (seen < all.size) {
            taps += FakeGame.front
            val g = all[seen++]
            g.callback()?.onCompleted(g.description())
        }
    }

    private fun recorded(vararg steps: SkillStep) = Skill(
        AppState.RECORDED + "1", "Kĩ Năng ghi", "", mode = "hybrid", humanize = true, steps = steps.toList(), memories = emptyList(), appPackage = "com.game",
    )

    private fun words() = AppState.session(sid)?.messages.orEmpty().joinToString("\n") { it.text }

    @Test fun autoClickOpensTheGameAndKeepsTappingOnMobileData() {
        mobileData()
        AppState.upsertSkill(recorded(SkillStep(1, "tap", xRatio = 0.5, yRatio = 0.5)))
        idle()
        AgentRuntime.startCurrentScript(ctx, sid)
        until("8 lần chạm, đang có ${taps.size}: ${words()}") { phoneLives(); taps.size >= 8 || !AgentRuntime.ui.value.running }
        assertTrue(words(), taps.size >= 8)
        assertEquals("mọi cú chạm rơi vào trò chơi, không rơi vào GlassAgent", setOf("com.game"), taps.toSet())
        AgentRuntime.stop()
        assertFalse(AgentRuntime.ui.value.running)
    }

    /** Ứng dụng đã ghi bị gỡ và GlassAgent vẫn ở trước: thà dừng còn hơn bấm bừa vào chính mình. */
    @Test fun autoClickNeverTapsGlassAgentItself() {
        AppState.upsertSkill(recorded(SkillStep(1, "tap", xRatio = 0.5, yRatio = 0.5)).copy(appPackage = "com.da.go"))
        idle()
        AgentRuntime.startCurrentScript(ctx, sid)
        until("dừng lại") { phoneLives(); !AgentRuntime.ui.value.running }
        until("báo lý do") { "Không mở được ứng dụng đã ghi" in words() }
        assertTrue(taps.isEmpty())
    }

    @Test fun missingRightsShowACardInsteadOfNothing() {
        grant(false)
        AgentRuntime.startRecording(ctx)
        assertFalse(AgentRuntime.ui.value.recording)
        assertEquals("Chấm thao tác", AgentRuntime.halted.value?.label)
        AgentRuntime.halted.value = null
        AppState.upsertSkill(recorded(SkillStep(1, "tap", xRatio = 0.5, yRatio = 0.5)))
        idle()
        AgentRuntime.startCurrentScript(ctx, sid)
        assertEquals("Auto Click", AgentRuntime.halted.value?.label)
        assertNotNull(AgentRuntime.halted.value?.retry)
    }

    @Test fun aCrashedRunNeverStaysRunning() {
        AppState.upsertSkill(recorded(SkillStep(1, "tap", xRatio = 0.5, yRatio = 0.5)))
        idle()
        AgentRuntime.startCurrentScript(ctx, sid)
        FakeGame.broken = OutOfMemoryError("hết bộ nhớ")
        until("dừng gọn") { idle(); !AgentRuntime.ui.value.running }
        assertEquals(RunEnd.FAILED, AgentRuntime.ui.value.end)
        until("báo lỗi trong trò chuyện") { "hết bộ nhớ" in words() }
    }

    @Test fun replayedTapPassesThroughAnInvisibleLayer() {
        val wm = ctx.getSystemService(WindowManager::class.java)
        val rec = GestureRecorder(ctx, wm) { _, _ -> }
        FakeGame.front = "com.game"
        rec.start()
        val layer = layers().single()
        touch(layer, 120f, 300f)
        until("phát lại cú chạm") { later(); shadowOf(phone as AccessibilityService).gesturesDispatched.size > seen }
        val during = layer.layoutParams as WindowManager.LayoutParams
        assertEquals("Android 12 chặn chạm đi qua lớp phủ còn nhìn thấy được", 0f, during.alpha, 0f)
        assertTrue(during.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
        touch(layer, 120f, 300f) // cú phát lại rơi trúng chính lớp phủ thì không được ghi thành một chấm nữa
        phoneLives()
        until("nhận chạm trở lại") { later(); phoneLives(); (layer.layoutParams as WindowManager.LayoutParams).flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE == 0 }
        assertEquals(1f, (layer.layoutParams as WindowManager.LayoutParams).alpha, 0f)
        assertEquals(1, rec.stop().size)
        assertEquals("com.game", rec.appPackage)
        assertTrue(layers().isEmpty())
    }

    @Test fun stoppingFromAnywhereRemovesTheRecordingLayer() {
        var left = false
        AppForeground.leave = { left = true }
        AgentRuntime.startRecording(ctx)
        assertTrue("GlassAgent lùi xuống để người dùng chấm trên app khác", left)
        val bar = Robolectric.buildService(MiniBarService::class.java).create().startCommand(0, 1)
        until("có lớp ghi") { layers().size == 1 }
        AgentRuntime.stop()
        until("gỡ lớp ghi") { layers().isEmpty() }
        assertFalse(AgentRuntime.ui.value.recording)
        bar.destroy()
    }

    @Test fun miniBarComesBackWhenTheRunIsCancelledWhileItHides() {
        val calls = CopyOnWriteArrayList<Boolean>()
        val before = OverlayZones.hider
        OverlayZones.hider = { calls += it }
        val job = CoroutineScope(Dispatchers.Default).launch { OverlayZones.withHidden { } }
        until("đang ẩn") { calls.isNotEmpty() }
        job.cancel()
        until("hiện lại") { calls.size == 2 }
        assertEquals(listOf(true, false), calls.toList())
        OverlayZones.hider = before
    }

    @Test fun autoClickKeepsTheLastRecording() {
        assertNull(AppState.currentScript)
        AppState.skills += recorded()
        AppState.skills += recorded().copy(id = AppState.RECORDED + "2", name = "mới nhất")
        AppState.skills += recorded().copy(id = "sk_ai_9")
        assertEquals("mới nhất", AppState.currentScript?.name)
    }

    /** Đồng hồ của Robolectric chỉ chạy khi được bảo. */
    private fun later() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))

    private fun layers(): List<View> {
        val wm = ctx.getSystemService(WindowManager::class.java)
        return (shadowOf(wm) as ShadowWindowManagerImpl).views.filter { it.javaClass.simpleName == "RecView" }
    }

    private fun touch(v: View, x: Float, y: Float) {
        for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) v.dispatchTouchEvent(MotionEvent.obtain(0, 0, a, x, y, 0))
    }
}
