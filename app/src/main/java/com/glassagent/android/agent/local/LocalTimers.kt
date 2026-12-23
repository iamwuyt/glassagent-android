package com.glassagent.android.agent.local

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.glassagent.android.MainActivity
import com.glassagent.android.R
import com.glassagent.android.data.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Một lần hẹn: đếm ngược, nghỉ mắt, lời nhắc hoặc báo thức xa hơn một ngày. [every] là số giây lặp lại, 0 là một lần. [month] là ngày
 * lặp lại hằng tháng. Loại "later" làm câu lệnh [then] lúc tới giờ; loại "charge" lặng lẽ xem pin và chỉ báo một lần khi đủ.
 */
data class LocalTimer(val id: Int, val kind: String, val label: String, val at: Long, val every: Int = 0, val from: Long = 0, val then: String = "", val month: Int = 0) {
    val counting: Boolean get() = kind in LocalTimers.COUNTDOWNS
}

/**
 * Các lần hẹn do tác vụ tại máy đặt. Nằm trong AlarmManager nên vẫn kêu khi app đã đóng; được đặt lại sau khi khởi động máy.
 * Đếm ngược hiện thành thông báo có đồng hồ chạy lùi.
 */
object LocalTimers {
    val COUNTDOWNS = setOf("timer", "focus", "rest")
    private const val FILE = "local_timers"
    private const val RING = "glass_ring"
    private const val REMIND = "glass_remind"
    private const val COUNT = "glass_countdown"
    private const val DAY = 86_400
    private const val MAX_LATE = 10 * 60_000L
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Mã thông báo: [BASE] + id khi đang đếm, thêm [RINGING] khi đã tới giờ. */
    private const val BASE = 50_000
    private const val RINGING = 100_000

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    @Synchronized
    fun all(ctx: Context): List<LocalTimer> {
        val a = JSONArray(sp(ctx).getString("items", "[]"))
        return (0 until a.length()).map { i ->
            a.getJSONObject(i).let { LocalTimer(it.getInt("id"), it.getString("kind"), it.getString("label"), it.getLong("at"), it.optInt("every"), it.optLong("from"), it.optString("then"), it.optInt("month")) }
        }
    }

    private fun save(ctx: Context, items: List<LocalTimer>) {
        val a = JSONArray()
        items.forEach { a.put(JSONObject().put("id", it.id).put("kind", it.kind).put("label", it.label).put("at", it.at).put("every", it.every).put("from", it.from).put("then", it.then).put("month", it.month)) }
        sp(ctx).edit().putString("items", a.toString()).apply()
    }

    @Synchronized
    fun add(ctx: Context, kind: String, label: String, at: Long, every: Int = 0, then: String = "", month: Int = 0): LocalTimer {
        val id = sp(ctx).getInt("next", 1)
        sp(ctx).edit().putInt("next", id % 9_000 + 1).apply()
        return LocalTimer(id, kind, label, at, every, System.currentTimeMillis(), then, month).also { put(ctx, it) }
    }

    /** Đặt một lần hẹn, hoặc đặt lại lần hẹn vừa bỏ với đúng mã cũ. */
    @Synchronized
    fun put(ctx: Context, t: LocalTimer) {
        save(ctx, all(ctx).filter { it.id != t.id } + t)
        arm(ctx, t)
        if (t.counting) showCountdown(ctx, t)
    }

    /** Đổ chuông ngay, để tìm máy. */
    fun ringNow(ctx: Context, label: String) = ring(ctx, add(ctx, "find", label, System.currentTimeMillis() + 60_000).id)

    /** Bỏ các lần hẹn khớp điều kiện, trả về số lần đã bỏ. */
    @Synchronized
    fun cancel(ctx: Context, which: (LocalTimer) -> Boolean): Int {
        val (gone, left) = all(ctx).partition(which)
        save(ctx, left)
        gone.forEach {
            alarms(ctx).cancel(ringIntent(ctx, it.id))
            NotificationManagerCompat.from(ctx).cancel(BASE + it.id)
        }
        return gone.size
    }

    /** Tắt mọi chuông đang kêu. */
    fun silence(ctx: Context): Boolean {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ringing = nm.activeNotifications.filter { it.id > RINGING && it.notification.channelId == RING }
        ringing.forEach { nm.cancel(it.id) }
        return ringing.isNotEmpty()
    }

    fun rearm(ctx: Context) = all(ctx).forEach { t ->
        arm(ctx, t)
        if (t.counting && t.at > System.currentTimeMillis()) showCountdown(ctx, t)
    }

    /** Số giây tập trung hôm nay: các phiên đã đủ giờ và phần đã qua của phiên đang chạy. */
    fun focusSeconds(ctx: Context): Int {
        val now = System.currentTimeMillis()
        val done = if (sp(ctx).getString("focusDay", "") == LocalDate.now().toString()) sp(ctx).getInt("focusSec", 0) else 0
        return done + all(ctx).filter { it.kind == "focus" && it.from > 0 }.sumOf { ((minOf(now, it.at) - it.from).coerceAtLeast(0) / 1000).toInt() }
    }

    /** Cộng một phiên tập trung vừa đủ giờ vào sổ hôm nay. */
    private fun addFocus(ctx: Context, t: LocalTimer) {
        val today = LocalDate.now().toString()
        val had = if (sp(ctx).getString("focusDay", "") == today) sp(ctx).getInt("focusSec", 0) else 0
        sp(ctx).edit().putString("focusDay", today).putInt("focusSec", had + ((t.at - t.from) / 1000.0).roundToInt()).apply()
    }

    /** Đồng hồ bấm giờ chỉ cần nhớ lúc bắt đầu. */
    fun startStopwatch(ctx: Context) = sp(ctx).edit().putLong("stopwatch", System.currentTimeMillis()).apply()

    /** Lúc bắt đầu bấm giờ, 0 khi không chạy. */
    fun stopwatch(ctx: Context): Long = sp(ctx).getLong("stopwatch", 0)

    fun setStopwatch(ctx: Context, from: Long) = sp(ctx).edit().putLong("stopwatch", from).apply()

    fun stopStopwatch(ctx: Context): Int? {
        val from = sp(ctx).getLong("stopwatch", 0).takeIf { it > 0 } ?: return null
        sp(ctx).edit().remove("stopwatch").apply()
        return ((System.currentTimeMillis() - from) / 1000).toInt()
    }

    private fun alarms(ctx: Context) = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun exact(ctx: Context) = Build.VERSION.SDK_INT < 31 || alarms(ctx).canScheduleExactAlarms()

    private fun ringIntent(ctx: Context, id: Int) = broadcast(ctx, id, LocalTimerReceiver.RING)

    private fun broadcast(ctx: Context, id: Int, action: String) = PendingIntent.getBroadcast(
        ctx, BASE + id, Intent(ctx, LocalTimerReceiver::class.java).setAction(action).putExtra("id", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun arm(ctx: Context, t: LocalTimer) {
        val pi = ringIntent(ctx, t.id)
        if (exact(ctx)) alarms(ctx).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.at, pi)
        else alarms(ctx).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.at, pi)
        // AlarmManager có thể trễ tới năm giây; câu lệnh hẹn gần thì tự đếm thêm trong app. Ai tới trước thì làm, bên kia thấy việc đã bỏ.
        val wait = t.at - System.currentTimeMillis()
        if (t.kind == "later" && wait in 0..60_000) Handler(Looper.getMainLooper()).postDelayed({ ring(ctx, t.id) }, wait)
    }

    private fun channels(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val alarm = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(RING, "Hết giờ và báo thức", NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), alarm)
                    enableVibration(true)
                },
                NotificationChannel(REMIND, "Lời nhắc", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) },
                NotificationChannel(COUNT, "Đang đếm ngược", NotificationManager.IMPORTANCE_LOW),
            ),
        )
    }

    private fun base(ctx: Context, channel: String): NotificationCompat.Builder {
        channels(ctx)
        val home = PendingIntent.getActivity(ctx, 8, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(ctx, channel).setSmallIcon(R.drawable.ic_assist).setContentIntent(home)
    }

    private fun post(ctx: Context, id: Int, n: Notification) {
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(id, n)
        } catch (e: Exception) {
            AppState.log("Hệ thống", "Không hiện được thông báo hẹn giờ: ${e.message}")
        }
    }

    private fun showCountdown(ctx: Context, t: LocalTimer) = post(
        ctx, BASE + t.id,
        base(ctx, COUNT).setContentTitle(t.label).setOngoing(true).setSilent(true).setWhen(t.at).setShowWhen(true)
            .setUsesChronometer(true).setChronometerCountDown(true).addAction(0, "Bỏ", broadcast(ctx, t.id, LocalTimerReceiver.DROP)).build(),
    )

    /** Tới giờ: báo rồi bỏ khỏi danh sách, hoặc hẹn lần kế nếu là việc lặp lại. */
    @Synchronized
    fun ring(ctx: Context, id: Int) {
        val t = all(ctx).firstOrNull { it.id == id } ?: return
        NotificationManagerCompat.from(ctx).cancel(BASE + id)
        if (t.kind == "focus" && t.from > 0) addFocus(ctx, t)
        if (t.kind == "later") return later(ctx, t)
        if (t.kind == "charge") return charge(ctx, t)
        val loud = t.kind != "reminder"
        val n = base(ctx, if (loud) RING else REMIND)
            .setContentTitle(if (loud) t.label else "Lumi nhắc bạn")
            .setContentText(if (t.kind == "find") "Vuốt đi để tắt chuông." else if (loud) "Đã hết giờ. Vuốt đi để tắt chuông." else t.label)
            .setStyle(if (loud) null else NotificationCompat.BigTextStyle().bigText(t.label))
            .setCategory(if (loud) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true)
            .apply { if (loud) setTimeoutAfter(120_000) }
            .build()
        // Chuông kêu tới khi có người tắt, tối đa hai phút.
        if (loud) n.flags = n.flags or Notification.FLAG_INSISTENT
        post(ctx, RINGING + BASE + id, n)
        AppState.log("Lịch", "${if (loud) "Hết giờ" else "Nhắc"}: ${t.label}")
        again(ctx, t)
    }

    /** Hẹn lần kế của việc lặp lại, hoặc bỏ khỏi danh sách nếu chỉ báo một lần. */
    private fun again(ctx: Context, t: LocalTimer) {
        val rest = all(ctx).filter { it.id != t.id }
        val at = next(t, System.currentTimeMillis())
        if (at == null) {
            alarms(ctx).cancel(ringIntent(ctx, t.id))
            return save(ctx, rest)
        }
        val next = t.copy(at = at)
        save(ctx, rest + next)
        arm(ctx, next)
    }

    /** Máy tắt nguồn lâu thì bỏ qua các lần đã lỡ, không nhắc dồn. Việc hằng ngày, hằng tháng giữ đúng giờ kể cả khi đổi múi giờ. */
    internal fun next(t: LocalTimer, now: Long): Long? {
        val zone = ZoneId.systemDefault()
        fun clock(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime()
        fun ms(at: LocalDateTime) = at.atZone(zone).toInstant().toEpochMilli()
        if (t.month > 0) return ms(LocalClock.monthly(t.month, clock(t.at).toLocalTime(), clock(maxOf(now, t.at))))
        if (t.every <= 0) return null
        if (t.every < DAY) return t.at + t.every * 1000L * ((now - t.at).coerceAtLeast(0) / (t.every * 1000L) + 1)
        return generateSequence(clock(t.at)) { it.plusDays((t.every / DAY).toLong()) }.drop(1).map(::ms).first { it > now }
    }

    private fun note(ctx: Context, id: Int, title: String, text: String) = post(
        ctx, RINGING + BASE + id,
        base(ctx, REMIND).setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER).setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).build(),
    )

    /** Làm câu lệnh đã hẹn rồi báo kết quả. Máy vừa tắt nguồn, lỡ quá lâu thì thôi, vì lúc này làm lại dễ gây bất ngờ. */
    private fun later(ctx: Context, t: LocalTimer) {
        again(ctx, t)
        val late = System.currentTimeMillis() - t.at > MAX_LATE
        if (late) return note(ctx, t.id, t.label, "Đã lỡ giờ hẹn nên mình chưa làm: ${t.then}.")
        AppState.log("Lịch", "Tới giờ: ${t.then}")
        work.launch { note(ctx, t.id, t.label, runLater(t.then, ctx)) }
    }

    private fun charge(ctx: Context, t: LocalTimer) {
        val pin = Battery.read(ctx)
        if (pin.level < Battery.FULL_ENOUGH) return again(ctx, t)
        cancel(ctx) { it.id == t.id }
        note(ctx, t.id, "Lumi nhắc bạn", "Pin đã ${pin.level}%. Rút sạc lúc này giúp pin bền hơn.")
    }
}

class LocalTimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", 0)
        val ctx = context.applicationContext
        if (intent.action == DISMISS) return (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(id)
        if (intent.action == DROP) LocalTimers.cancel(ctx) { it.id == id } else LocalTimers.ring(ctx, id)
    }

    companion object {
        const val RING = "com.glassagent.android.TIMER_RING"
        const val DROP = "com.glassagent.android.TIMER_DROP"
        private const val DISMISS = "com.glassagent.android.NOTE_DISMISS"

        /** Nút gỡ một thông báo đang ghim. */
        fun dismiss(ctx: Context, note: Int): PendingIntent = PendingIntent.getBroadcast(
            ctx, note, Intent(ctx, LocalTimerReceiver::class.java).setAction(DISMISS).putExtra("id", note), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
