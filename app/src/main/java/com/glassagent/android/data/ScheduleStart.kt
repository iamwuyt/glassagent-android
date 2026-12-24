package com.glassagent.android.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.glassagent.android.MainActivity
import com.glassagent.android.agent.Notifier
import com.glassagent.android.assist.Assistant

/** Đến giờ chạy mà máy đang tắt màn hình: bật màn hình lên. Máy đang khóa thì báo và chờ người dùng mở khóa rồi mới làm. */
object ScheduleStart {
    const val WAIT_MS = 30 * 60_000L
    private const val SCREEN_MS = 60_000L
    private val main = Handler(Looper.getMainLooper())

    fun go(ctx: Context, name: String, run: () -> Unit) {
        wakeScreen(ctx)
        if (!Assistant.locked(ctx)) return run()
        AppState.log("Lịch", "Máy đang khóa, chờ mở khóa để chạy: $name")
        val note = name.hashCode()
        Notifier.alert(ctx, "Đến giờ: $name", "Mở khóa máy để Lumi làm.", Intent(ctx, MainActivity::class.java), note)
        var waiting = true
        lateinit var unlocked: BroadcastReceiver
        fun end(): Boolean {
            if (!waiting) return false
            waiting = false
            ctx.unregisterReceiver(unlocked)
            Notifier.clear(ctx, note)
            return true
        }
        unlocked = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (end()) run()
            }
        }
        ctx.registerReceiver(unlocked, IntentFilter(Intent.ACTION_USER_PRESENT))
        main.postDelayed({ if (end()) AppState.log("Lịch", "Quá 30 phút chưa mở khóa nên bỏ lượt này: $name") }, WAIT_MS)
    }

    @Suppress("DEPRECATION") // không có cách nào khác để bật màn hình từ nền
    private fun wakeScreen(ctx: Context) {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isInteractive) return
        try {
            pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "GlassAgent:lich").acquire(SCREEN_MS)
        } catch (e: Exception) {
            AppState.log("Lịch", "Không bật được màn hình: ${e.message}")
        }
    }
}
