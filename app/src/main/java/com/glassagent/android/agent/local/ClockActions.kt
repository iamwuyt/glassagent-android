package com.glassagent.android.agent.local

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import androidx.core.app.NotificationManagerCompat
import com.glassagent.android.agent.local.LocalClock.spokenLength
import com.glassagent.android.agent.local.LocalClock.spokenTime
import com.glassagent.android.agent.local.LocalClock.weekday
import com.glassagent.android.ui.components.Perms
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

private const val WATER = "Uống nước"
private const val STRETCH = "Đứng dậy giãn cơ"

internal fun millis(t: LocalDateTime) = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

internal fun inSeconds(sec: Int) = System.currentTimeMillis() + sec * 1000L

private fun sec(m: LocalMatch) = m.args.getValue("sec").toInt()

/** Câu nối thêm khi điện thoại chưa cho báo chuông, để người dùng không chờ một tiếng chuông không bao giờ tới. */
internal fun caveat(ctx: Context): String {
    if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) {
        if (Build.VERSION.SDK_INT >= 33) Perms.ask?.invoke(Manifest.permission.POST_NOTIFICATIONS) {}
        return " Bạn cho phép GlassAgent gửi thông báo thì chuông mới kêu nhé."
    }
    return if (LocalTimers.exact(ctx)) "" else " Chuông có thể lệch vài phút, bật quyền Báo thức chính xác trong Cài đặt, mục Quyền để đúng giờ."
}

private fun countdown(m: LocalMatch, ctx: Context): LocalReply {
    val focus = m.args["what"] == "focus"
    LocalTimers.add(ctx, if (focus) "focus" else "timer", if (focus) "Phiên tập trung" else "Hẹn giờ", inSeconds(sec(m)))
    val length = spokenLength(sec(m))
    return LocalReply((if (focus) "Bắt đầu tập trung $length. Hết giờ mình báo." else "Đã hẹn $length.") + caveat(ctx))
}

private fun habit(m: LocalMatch, ctx: Context, label: String): LocalReply {
    val low = label.lowercase()
    val removed = LocalTimers.cancel(ctx) { it.kind == "reminder" && it.label == label }
    if (m.op == "off") return LocalReply(if (removed > 0) "Đã tắt lời nhắc $low." else "Hiện không có lời nhắc $low nào.")
    val every = m.op == "repeat"
    LocalTimers.add(ctx, "reminder", label, inSeconds(sec(m)), if (every) sec(m) else 0)
    val length = spokenLength(sec(m))
    return LocalReply((if (every) "Cứ $length mình nhắc bạn $low một lần." else "$length nữa mình nhắc bạn $low.") + caveat(ctx))
}

private fun alarm(m: LocalMatch, ctx: Context): LocalReply {
    val now = now()
    val at = m.args["sec"]?.let { now.plusSeconds(it.toLong()) } ?: LocalClock.at(m.args, now)
    // Ứng dụng Đồng hồ chỉ nhận giờ và phút, nên báo thức xa hơn một ngày do GlassAgent giữ.
    val clockApp = ChronoUnit.MINUTES.between(now, at) in 1 until 24 * 60 && open(
        ctx,
        Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, at.hour).putExtra(AlarmClock.EXTRA_MINUTES, at.minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).putExtra(AlarmClock.EXTRA_MESSAGE, "Lumi"),
    )
    if (clockApp) return LocalReply("Đã đặt báo thức ${spokenTime(at, now)} trong ứng dụng Đồng hồ.")
    LocalTimers.add(ctx, "alarm", "Báo thức", millis(at))
    return LocalReply("Đã đặt báo thức ${spokenTime(at, now)}." + caveat(ctx))
}

private fun stopwatch(m: LocalMatch, ctx: Context): LocalReply {
    if (m.op == "start") {
        LocalTimers.startStopwatch(ctx)
        return LocalReply("Đã bấm giờ.")
    }
    val seconds = LocalTimers.stopStopwatch(ctx) ?: throw LocalError("Đồng hồ bấm giờ chưa chạy.")
    return LocalReply("Đã dừng bấm giờ: ${spokenLength(seconds)}.")
}

private fun cancel(m: LocalMatch, ctx: Context): LocalReply {
    when (m.args["what"]) {
        "ring" -> return LocalReply(if (LocalTimers.silence(ctx)) "Đã tắt chuông." else "Không có chuông nào của GlassAgent đang kêu.")
        "timer" -> {
            val n = LocalTimers.cancel(ctx) { it.counting }
            return LocalReply(if (n > 0) "Đã tắt $n bộ đếm giờ." else "Không có bộ đếm giờ nào đang chạy.")
        }
    }
    val time = m.args["time"]
    val (h, min) = (time ?: "0:0").split(":").map { it.toInt() }
    // "Hủy báo thức 6 giờ" chưa nói sáng hay chiều thì khớp cả 6:00 lẫn 18:00.
    val hours = if ("vague" in m.args) setOf(h, h + 12) else setOf(h)
    LocalTimers.cancel(ctx) { t ->
        val at = java.time.Instant.ofEpochMilli(t.at).atZone(ZoneId.systemDefault())
        t.kind == "alarm" && (time == null || at.hour in hours && at.minute == min)
    }
    val i = Intent(AlarmClock.ACTION_DISMISS_ALARM)
    if (time == null) i.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_ALL)
    else {
        i.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_TIME).putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, min)
        if ("vague" !in m.args) i.putExtra(AlarmClock.EXTRA_IS_PM, h >= 12)
    }
    if (open(ctx, i)) return LocalReply("Đã nhờ ứng dụng Đồng hồ tắt báo thức${if (time == null) "" else " $time"}. Có nhiều báo thức thì bạn chọn trên màn hình vừa mở.", opened = true)
    if (open(ctx, Intent(AlarmClock.ACTION_SHOW_ALARMS))) return LocalReply("Đã mở danh sách báo thức để bạn tắt.", opened = true)
    throw LocalError("Không tìm thấy ứng dụng Đồng hồ trên máy.")
}

private fun remind(m: LocalMatch, ctx: Context): LocalReply {
    val now = now()
    val at = m.args["sec"]?.let { now.plusSeconds(it.toLong()) } ?: LocalClock.at(m.args, now, guess = true)
    val text = m.args.getValue("text")
    LocalTimers.add(ctx, "reminder", text, millis(at))
    return LocalReply("${spokenTime(at, now)} mình nhắc bạn: $text." + caveat(ctx))
}

private fun tellTime(m: LocalMatch): LocalReply {
    fun say(t: LocalDateTime) = "%02d:%02d, %s %d/%d".format(t.hour, t.minute, weekday(t.toLocalDate()).lowercase(), t.dayOfMonth, t.monthValue)
    val now = now()
    return LocalReply(
        when (m.op) {
            "date" -> "Hôm nay là ${weekday(now.toLocalDate())}, ngày ${now.dayOfMonth}/${now.monthValue}/${now.year}."
            "zone" -> "Ở ${m.args["place"]} đang là ${say(ZonedDateTime.now(ZoneId.of(m.args.getValue("zone"))).toLocalDateTime())}."
            else -> "Bây giờ là ${say(now)}."
        },
    )
}

private fun daysUntil(m: LocalMatch): LocalReply {
    val today = now().toLocalDate()
    val day = LocalClock.targetDay(m.args.getValue("date"), today, LocalActionRegistry.router.tet) ?: throw LocalError("Ngày này không có trong lịch.")
    val date = "${day.dayOfMonth}/${day.monthValue}/${day.year}"
    val name = if (m.args["date"] == "tet") "Tết Nguyên đán ($date)" else "ngày $date"
    val days = ChronoUnit.DAYS.between(today, day)
    return LocalReply(if (days < 0) "Đã qua $name được ${-days} ngày." else if (days == 0L) "Hôm nay chính là $name." else "Còn $days ngày nữa đến $name.")
}

private fun calendar(ctx: Context): LocalReply {
    val today = CalendarContract.CONTENT_URI.buildUpon().appendPath("time").let { ContentUris.appendId(it, System.currentTimeMillis()).build() }
    if (!open(ctx, Intent(Intent.ACTION_VIEW, today), Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR))) {
        throw LocalError("Không tìm thấy ứng dụng Lịch trên máy.")
    }
    return LocalReply("Đã mở lịch hôm nay.", opened = true)
}

/** Nhóm 5 (41 đến 50) và nhắc việc nhanh. */
internal val clockActions: Map<String, LocalHandler> = mapOf(
    "41" to { m, ctx -> countdown(m, ctx) },
    "42" to { m, ctx ->
        LocalTimers.add(ctx, "rest", "Nghỉ mắt", inSeconds(sec(m)))
        LocalReply("Nghỉ mắt ${spokenLength(sec(m))} nhé. Nhìn ra xa khoảng 6 mét cho mắt thư giãn." + caveat(ctx))
    },
    "43" to { m, ctx -> habit(m, ctx, WATER) },
    "44" to { m, ctx -> alarm(m, ctx) },
    "45" to { m, ctx -> stopwatch(m, ctx) },
    "46" to { m, ctx -> cancel(m, ctx) },
    "47" to { m, _ -> tellTime(m) },
    "48" to { m, _ -> daysUntil(m) },
    "49" to { _, ctx -> calendar(ctx) },
    "50" to { m, ctx -> habit(m, ctx, STRETCH) },
    "283" to { m, ctx -> remind(m, ctx) },
)
