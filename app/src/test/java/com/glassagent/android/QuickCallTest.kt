package com.glassagent.android

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import com.glassagent.android.agent.RiskConfig
import com.glassagent.android.agent.RiskGuard
import com.glassagent.android.agent.RiskTier
import com.glassagent.android.assist.Assistant
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.data.ScheduleStart
import com.glassagent.android.data.setAside
import com.glassagent.android.data.writeSafely
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.Duration

/** Ô cài đặt nhanh, lịch chạy lúc máy khóa, lưu tệp an toàn, và các nút tiền nong. */
class QuickCallTest : LocalDevice() {
    @After fun back() {
        Assistant.onClose()
        shadowOf(ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).setKeyguardLocked(false)
    }

    private fun toPc() = got.filter { it.getString("type") == "remote_voice_cmd" }.map { it.getJSONObject("payload").getString("transcript") }

    @Test fun pcTileSendsWordsToThePc() {
        connect()
        Assistant.askForPc()
        Assistant.onOpen()
        Assistant.listening()
        assertTrue(Assistant.toPc)
        Assistant.handle(ctx, "tăng âm lượng") {}
        until("PC nhận lệnh") { toPc() == listOf("tăng âm lượng") }
        assertEquals(1, PcBridge.running().size)
        PcBridge.stopCommands()
        until("PC nhận lệnh dừng") { got.any { it.getString("type") == "cmd_control" && it.getJSONObject("payload").getString("action") == "stop" } }
        until("lệnh kết thúc") { PcBridge.running().isEmpty() }
        // Mở lại bằng cách thường thì lệnh ở lại máy này.
        Assistant.onClose()
        Assistant.onOpen()
        assertFalse(Assistant.toPc)
    }

    @Test fun scheduleWaitsForUnlock() {
        var ran = 0
        ScheduleStart.go(ctx, "Điểm danh") { ran++ }
        assertEquals("máy đang mở thì chạy luôn", 1, ran)
        shadowOf(ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).setKeyguardLocked(true)
        val notes = shadowOf(ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
        ScheduleStart.go(ctx, "Điểm danh") { ran++ }
        assertEquals(1, ran)
        assertEquals("Đến giờ: Điểm danh", shadowOf(notes.allNotifications.last()).contentTitle)
        ctx.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        idle()
        assertEquals(2, ran)
        assertEquals(0, notes.size())
        ScheduleStart.go(ctx, "Điểm danh") { ran++ }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ScheduleStart.WAIT_MS + 1000))
        ctx.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        idle()
        assertEquals("quá 30 phút thì bỏ", 2, ran)
    }

    @Test fun moneyButtons() {
        fun tier(s: String) = RiskGuard.classify(s, null, RiskConfig())
        listOf("Mua", "Mua hàng", "Buy now", "Mua ngay", "Đặt mua", "Xác nhận đơn hàng", "Checkout").forEach { assertTrue(it, tier(it) != RiskTier.GREEN) }
        listOf("Chuyển khoản", "Rút tiền", "Nạp tiền").forEach { assertEquals(it, RiskTier.RED, tier(it)) }
        listOf("Đơn mua", "Cách mua vé xem phim", "Mùa hè").forEach { assertEquals(it, RiskTier.GREEN, tier(it)) }
        assertTrue(RiskGuard.cardNumber("số 4111 1111 1111 1111 nhé"))
        assertFalse(RiskGuard.cardNumber("4111 1111 1111 1112"))
        assertFalse(RiskGuard.cardNumber("0000 0000 0000 0000"))
        assertFalse(RiskGuard.cardNumber("0912 345 678"))
    }

    @Test fun savesWithoutLosingTheOldCopy() {
        val f = File(ctx.filesDir, "thu.json")
        f.writeSafely("một")
        f.writeSafely("hai")
        assertEquals("hai", f.readText())
        assertFalse(File(ctx.filesDir, "thu.json.tmp").exists())
        f.setAside()
        assertFalse(f.exists())
        assertEquals("hai", File(ctx.filesDir, "thu.json.hong").readText())
    }
}
