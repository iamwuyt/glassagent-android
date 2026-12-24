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

/** Người dùng trả lời thẻ hỏi: chạy lệnh đang hỏi, lệnh gần nghĩa thứ nhất hoặc thứ hai, nhờ AI, hoặc thôi. */
enum class Choice { RUN, OTHER_1, OTHER_2, AI, NO }

/** Câu đang hỏi. [others] null: xin phép một việc Tầng Cam; khác null: Lumi hỏi lại vì câu dễ nhầm, kèm tên tối đa hai lệnh gần nghĩa. */
data class Question(val text: String, val others: List<String>? = null)

/** Một việc tại máy đang chờ người dùng trả lời: hiện thẻ trong app và trợ lý, app đang đóng thì hiện thông báo có nút. */
object LocalAsk {
    private const val CHANNEL = "glass_ask"
    private const val NOTE = 49_990
    private const val WAIT_MS = 60_000L

    /** Câu đang hỏi, null khi không hỏi gì. */
    var now by mutableStateOf<Question?>(null)
        private set
    private var answer: CompletableDeferred<Choice>? = null

    suspend fun allowed(ctx: Context, what: String): Boolean = ask(ctx, Question(what)) == Choice.RUN

    /** Không trả lời trong một phút thì coi như không làm. */
    suspend fun ask(ctx: Context, q: Question): Choice {
        answer?.complete(Choice.NO)
        val mine = CompletableDeferred<Choice>()
        answer = mine
        now = q
        Sounds.sfx(if (q.others == null) "ask" else "curious")
        if (Assistant.shown) Assistant.askAloud(q)
        else if (!AppForeground.inApp.value) notify(ctx, q)
        try {
            return withTimeoutOrNull(WAIT_MS) { mine.await() } ?: Choice.NO
        } finally {
            if (answer === mine) {
                answer = null
                now = null
                manager(ctx).cancel(NOTE)
            }
        }
    }

    fun reply(choice: Choice) {
        answer?.complete(choice)
    }

    private fun manager(ctx: Context) = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun notify(ctx: Context, q: Question) {
        fun button(choice: Choice) = PendingIntent.getBroadcast(
            ctx, 1 + choice.ordinal, Intent(ctx, LocalAskReceiver::class.java).putExtra("choice", choice.name), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val home = PendingIntent.getActivity(ctx, 9, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        try {
            manager(ctx).createNotificationChannel(NotificationChannel(CHANNEL, "Xin phép trước khi làm", NotificationManager.IMPORTANCE_HIGH))
            val asks = q.others != null
            manager(ctx).notify(
                NOTE,
                NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_assist).setContentTitle(if (asks) "Lumi hỏi lại cho chắc" else "Lumi cần bạn cho phép").setContentText(q.text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(q.text)).setPriority(NotificationCompat.PRIORITY_HIGH).setTimeoutAfter(WAIT_MS)
                    .setContentIntent(home).addAction(0, if (asks) "Chạy ngay" else "Cho phép", button(Choice.RUN))
                    .apply { if (asks) addAction(0, "Để AI xử lý", button(Choice.AI)) }.addAction(0, if (asks) "Hủy" else "Không", button(Choice.NO)).build(),
            )
        } catch (e: Exception) {
            AppState.log("Hệ thống", "Không hiện được thông báo xin phép: ${e.message}")
        }
    }
}

class LocalAskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = LocalAsk.reply(Choice.entries.firstOrNull { it.name == intent.getStringExtra("choice") } ?: Choice.NO)
}
