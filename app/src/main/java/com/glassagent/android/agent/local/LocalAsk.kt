package com.glassagent.android.agent.local

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import com.glassagent.android.MainActivity
import com.glassagent.android.R
import com.glassagent.android.assist.Assistant
import com.glassagent.android.data.AppState
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.sound.Sounds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Một việc Tầng Cam đang chờ người dùng cho phép: hiện thẻ trong app và trợ lý, app đang đóng thì hiện thông báo có hai nút. */
object LocalAsk {
    private const val CHANNEL = "glass_ask"
    private const val NOTE = 49_990
    private const val WAIT_MS = 60_000L

    /** Câu đang hỏi, null khi không hỏi gì. */
    var text by mutableStateOf<String?>(null)
        private set
    private var answer: CompletableDeferred<Boolean>? = null

    /** Không trả lời trong một phút thì coi như không cho phép. */
    suspend fun allowed(ctx: Context, what: String): Boolean {
        answer?.complete(false)
        val mine = CompletableDeferred<Boolean>()
        answer = mine
        text = what
        Sounds.sfx("ask")
        if (!AppForeground.inApp.value && !Assistant.shown) notify(ctx, what)
        try {
            return withTimeoutOrNull(WAIT_MS) { mine.await() } ?: false
        } finally {
            if (answer === mine) {
                answer = null
                text = null
                manager(ctx).cancel(NOTE)
            }
        }
    }

    fun reply(yes: Boolean) {
        answer?.complete(yes)
    }

    private fun manager(ctx: Context) = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun notify(ctx: Context, what: String) {
        fun button(yes: Boolean) = PendingIntent.getBroadcast(
            ctx, if (yes) 1 else 2, Intent(ctx, LocalAskReceiver::class.java).putExtra("yes", yes), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val home = PendingIntent.getActivity(ctx, 9, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        try {
            manager(ctx).createNotificationChannel(NotificationChannel(CHANNEL, "Xin phép trước khi làm", NotificationManager.IMPORTANCE_HIGH))
            manager(ctx).notify(
                NOTE,
                NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_assist).setContentTitle("Lumi cần bạn cho phép").setContentText(what)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(what)).setPriority(NotificationCompat.PRIORITY_HIGH).setTimeoutAfter(WAIT_MS)
                    .setContentIntent(home).addAction(0, "Cho phép", button(true)).addAction(0, "Không", button(false)).build(),
            )
        } catch (e: Exception) {
            AppState.log("Hệ thống", "Không hiện được thông báo xin phép: ${e.message}")
        }
    }
}

class LocalAskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = LocalAsk.reply(intent.getBooleanExtra("yes", false))
}
