package com.glassagent.android

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.glassagent.android.agent.RunLog
import com.glassagent.android.agent.local.LocalActionExecutor
import com.glassagent.android.agent.local.LocalActionRegistry
import com.glassagent.android.agent.local.LocalTimers
import com.glassagent.android.agent.local.PickActivity
import com.glassagent.android.agent.local.siteUrl
import com.glassagent.android.data.AppState
import com.glassagent.android.data.GlassMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowEnvironment

/** Chạy thật các tác vụ tại máy trên Android giả lập: đúng cài đặt máy, đúng màn hình được mở, đúng nhật ký. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalActionExecutorTest {
    private val ctx: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        LocalTimers.cancel(ctx) { true }
        AppState.riskOrange.set(false) // phần hỏi trước khi làm có ở LocalHundredTest
        ShadowEnvironment.addExternalDir("bo-nho")
        PickActivity.source = { _, _ -> emptyList() }
        // Mọi ứng dụng đều có mặt trên máy.
        shadowOf(ctx).checkActivities(false)
    }

    private fun run(said: String): LocalActionExecutor.Outcome? {
        val m = LocalActionRegistry.router.match(said)
        assertNotNull(said, m)
        return runBlocking { LocalActionExecutor.run(ctx, m!!, said, "s1") }
    }

    private fun ok(said: String): String = run(said)!!.let {
        assertTrue("$said: ${it.text}", it.ok)
        it.text
    }

    private fun lastRun() = RunLog.load(ctx, RunLog.list(ctx).maxBy { it.startedAt }.id)!!

    private fun opened(): Intent = shadowOf(ctx).nextStartedActivity ?: error("chưa mở màn hình nào")

    @Test
    fun volumeAndLookReallyChange() {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        ok("âm lượng 40%")
        assertEquals(Math.round(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * 0.4f), am.getStreamVolume(AudioManager.STREAM_MUSIC))
        ok("tăng âm lượng lên 100%")
        assertEquals(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), am.getStreamVolume(AudioManager.STREAM_MUSIC))
        ok("bật giao diện tối")
        assertEquals(GlassMode.fromKey("dark"), GlassMode.fromKey(AppState.glassMode.value))
    }

    @Test
    fun timersReachAlarmManagerAndCancel() {
        val alarms = shadowOf(ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
        ok("tập trung 25 phút")
        ok("nhắc mình uống nước mỗi 45 phút")
        assertEquals(listOf("focus", "reminder"), LocalTimers.all(ctx).map { it.kind })
        assertEquals(2, alarms.scheduledAlarms.size)
        val left = LocalTimers.all(ctx)[0].at - System.currentTimeMillis()
        assertTrue("còn $left", left in 1_490_000..1_500_000)
        ok("tắt hẹn giờ")
        assertEquals(listOf("reminder"), LocalTimers.all(ctx).map { it.kind })
        ok("tắt nhắc uống nước")
        assertEquals(0, alarms.scheduledAlarms.size)
    }

    @Test
    fun stopwatchClockAndMath() {
        assertTrue(!run("dừng bấm giờ")!!.ok)
        ok("bấm giờ")
        assertTrue(ok("dừng bấm giờ").startsWith("Đã dừng bấm giờ"))
        assertTrue(ok("mấy giờ rồi").startsWith("Bây giờ là"))
        assertTrue(ok("còn bao nhiêu ngày nữa đến tết").contains("Tết"))
        assertEquals("200 + 10% = 220", ok("200 + 10%"))
    }

    @Test
    fun addressIsRememberedOnce() {
        assertTrue(ok("chỉ đường về nhà").contains("chưa biết địa chỉ nhà"))
        ok("địa chỉ nhà là 12 Lý Thường Kiệt, Hà Nội")
        ok("chỉ đường về nhà")
        assertTrue(opened().dataString!!.startsWith("google.navigation:q=12%20L"))
    }

    @Test
    fun callOnlyFillsTheNumber() {
        assertTrue(ok("gọi 0912345678").contains("bạn bấm nút gọi"))
        val i = opened()
        assertEquals(Intent.ACTION_DIAL, i.action)
        assertEquals("tel:0912345678", i.dataString)
        assertEquals(RunLog.Tier.ORANGE, lastRun().entries.single().tier)
    }

    @Test
    fun logHasGreenTierAndZeroTokenLabel() {
        val out = run("mấy giờ rồi")!!
        assertEquals(listOf("Cục bộ · 0 token"), out.msg.sources)
        val e = lastRun().entries.single()
        assertEquals(RunLog.Tier.GREEN, e.tier)
        assertTrue(e.action.endsWith("Cục bộ · 0 token"))
    }

    @Test
    fun unknownAppGoesToAi() = assertNull(run("mở ứng dụng Quả Dưa Hấu"))

    /** Không tác vụ nào được làm app sập, kể cả khi máy thiếu quyền hoặc thiếu ứng dụng. */
    @Test
    fun everyPhraseRunsToTheEnd() {
        val data = org.json.JSONObject(java.io.File("../lumi-doi-chieu/local_phrases.json").readText()).getJSONArray("say")
        var n = 0
        siteUrl = { "http://127.0.0.1:9/" } // không ra mạng thật
        for (i in 0 until data.length()) {
            val c = data.getJSONObject(i)
            val on = c.optJSONArray("on")
            if (on != null && (0 until on.length()).none { on.getString(it) == "android" }) continue
            val m = LocalActionRegistry.router.match(c.getString("say"))!!
            // Vài việc đổi giao diện nên phải để luồng chính chạy trong lúc chờ.
            val job = CoroutineScope(Dispatchers.IO).async { LocalActionExecutor.run(ctx, m, c.getString("say"), "s1") }
            val end = System.currentTimeMillis() + 20_000
            while (!job.isCompleted) {
                assertTrue("${c.getString("say")}: không xong", System.currentTimeMillis() < end)
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(2)
            }
            val out = job.getCompleted() ?: continue
            assertTrue(c.getString("say"), out.text.isNotBlank())
            assertTrue("${c.getString("say")}: lỗi lạ", out.text != "Máy không cho làm việc này lúc này.")
            n++
        }
        assertTrue("$n", n >= 40)
    }
}
