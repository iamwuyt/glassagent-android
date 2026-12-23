package com.glassagent.android.agent.local

import android.Manifest
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.provider.CalendarContract
import android.view.KeyEvent
import com.glassagent.android.agent.NoticeService
import com.glassagent.android.agent.local.LocalMath.fold
import com.glassagent.android.sound.Tones
import com.glassagent.android.ui.components.Perms
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

private val HOME = ZoneId.of("Asia/Ho_Chi_Minh")
private const val FOCUS = "Giờ tập trung"

/** Một việc trong lịch của máy. */
internal class Meeting(val title: String, val from: LocalDateTime, val to: LocalDateTime, val link: String = "")

private fun clock(at: LocalDateTime) = "%02d:%02d".format(at.hour, at.minute)

/** Các việc có giờ cụ thể trong lịch, từ [from] đến [to]. Bỏ việc cả ngày và việc đã từ chối. */
private fun meetings(ctx: Context, from: LocalDateTime, to: LocalDateTime): List<Meeting> {
    if (ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
        Perms.ask?.invoke(Manifest.permission.READ_CALENDAR) {}
        throw LocalError("Bạn cho phép GlassAgent xem lịch rồi nói lại nhé. Lịch chỉ được đọc trên máy này.")
    }
    val i = CalendarContract.Instances.CONTENT_URI.buildUpon()
    ContentUris.appendId(i, millis(from))
    ContentUris.appendId(i, millis(to))
    val columns = arrayOf(
        CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY,
        CalendarContract.Instances.SELF_ATTENDEE_STATUS, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.DESCRIPTION,
    )
    fun local(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDateTime()
    val out = ArrayList<Meeting>()
    ctx.contentResolver.query(i.build(), columns, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
        while (c.moveToNext()) {
            if (c.getInt(3) != 0 || c.getInt(4) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
            val link = LocalText.links("${c.getString(5).orEmpty()} ${c.getString(6).orEmpty()}").firstOrNull { MEET.containsMatchIn(it) }.orEmpty()
            out += Meeting(c.getString(0).orEmpty().ifBlank { "Việc trong lịch" }, local(c.getLong(1)), local(c.getLong(2)), link)
        }
    }
    return out
}

private val MEET = Regex("^https://(?:[a-z0-9-]+\\.)*(?:meet\\.google\\.com|zoom\\.us|teams\\.microsoft\\.com|teams\\.live\\.com|webex\\.com)/", RegexOption.IGNORE_CASE)

private fun join(m: LocalMatch, ctx: Context): LocalReply {
    if (m.op == "save" || m.op == "clip") {
        val link = if (m.op == "save") m.args.getValue("text") else LocalText.links(Clips.read(ctx)).firstOrNull().orEmpty()
        if (!link.startsWith("https://", ignoreCase = true)) throw LocalError("Link họp cần bắt đầu bằng https://.")
        return DayBook.keep(ctx, "Lưu link họp", "meet", link, LocalReply("Đã lưu link họp $link. Nói \"vào cuộc họp tiếp theo\" để mở."))
    }
    val now = now()
    val next = runCatching { meetings(ctx, now, now.toLocalDate().atTime(LocalTime.MAX)) }.getOrDefault(emptyList()).firstOrNull { it.link.isNotEmpty() && it.to > now }
    if (next != null && open(ctx, web(next.link))) return LocalReply("Đã mở phòng họp \"${next.title}\" lúc ${clock(next.from)}.", opened = true)
    val saved = DayBook.kept(ctx, "meet") as? String
    if (!saved.isNullOrEmpty() && open(ctx, web(saved))) return LocalReply("Đã mở phòng họp $saved", opened = true)
    // Vừa hỏi quyền xem lịch thì chờ người dùng trả lời.
    meetings(ctx, now, now.plusMinutes(1))
    throw LocalError("Hôm nay lịch không còn cuộc họp nào có link. Phòng họp cố định thì lưu một lần: \"lưu link họp là https://...\".")
}

private fun untilMeeting(ctx: Context): LocalReply {
    val now = now()
    val noted = LocalTimers.all(ctx).filter { it.kind == "reminder" && "hop" in fold(it.label).split(" ") && it.at > System.currentTimeMillis() }
        .map { Meeting(it.label, Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).toLocalDateTime(), LocalDateTime.MAX) }
    val planned = if (noted.isEmpty()) meetings(ctx, now, now.plusDays(7)) else runCatching { meetings(ctx, now, now.plusDays(7)) }.getOrDefault(emptyList())
    val next = (noted + planned).filter { it.from > now }.minByOrNull { it.from } ?: return LocalReply("Bảy ngày tới lịch của bạn không có cuộc hẹn nào.")
    val left = ChronoUnit.SECONDS.between(now, next.from).coerceAtLeast(60).toInt()
    return LocalReply("Còn ${LocalClock.spokenLength(left / 60 * 60)} nữa tới \"${next.title}\", lúc ${LocalClock.spokenTime(next.from, now)}.")
}

/** Các khoảng trống từ [minutes] phút trở lên giữa [from] và [to]. */
internal fun gaps(busy: List<Meeting>, from: LocalDateTime, to: LocalDateTime, minutes: Long = 30): List<Pair<LocalDateTime, LocalDateTime>> {
    val out = ArrayList<Pair<LocalDateTime, LocalDateTime>>()
    var at = from
    for (m in busy.sortedBy { it.from }) {
        if (m.from > at) out += at to minOf(m.from, to)
        at = maxOf(at, m.to)
        if (at >= to) break
    }
    if (at < to) out += at to to
    return out.filter { (a, b) -> ChronoUnit.MINUTES.between(a, b) >= minutes }
}

private fun freeTime(ctx: Context): LocalReply {
    val now = now().withSecond(0).withNano(0)
    val day = now.toLocalDate()
    val from = maxOf(now, day.atTime(8, 0))
    // Sau 17 giờ thì tính buổi tối, trước đó tính giờ làm việc.
    val to = day.atTime(if (now.hour < 17) 18 else 22, 0)
    if (from >= to) return LocalReply("Muộn rồi, hôm nay bạn nghỉ ngơi nhé.")
    val busy = meetings(ctx, from, to)
    val free = gaps(busy, from, to)
    if (busy.isEmpty()) return LocalReply("Từ ${clock(from)} đến ${clock(to)} lịch của bạn trống hoàn toàn.")
    if (free.isEmpty()) return LocalReply("Từ giờ đến ${clock(to)} không còn khoảng trống nào từ 30 phút trở lên.")
    return LocalReply("Hôm nay bạn còn trống:\n" + free.joinToString("\n") { (a, b) -> "${clock(a)} đến ${clock(b)} (${LocalClock.spokenLength(ChronoUnit.SECONDS.between(a, b).toInt())})" })
}

/** Mốc 15 phút gần nhất sắp tới. */
internal fun nextSlot(now: LocalDateTime): LocalDateTime = now.plusMinutes(15L - now.minute % 15).withSecond(0).withNano(0)

private fun focusBlock(m: LocalMatch, ctx: Context): LocalReply {
    val from = nextSlot(now())
    val to = from.plusSeconds(m.args.getValue("sec").toLong())
    val page = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).putExtra(CalendarContract.Events.TITLE, FOCUS)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, millis(from)).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, millis(to))
    if (!open(ctx, page)) throw LocalError("Không tìm thấy ứng dụng Lịch trên máy.")
    return LocalReply("Đã mở lịch điền sẵn giờ tập trung từ ${clock(from)} đến ${clock(to)}, bạn bấm Lưu là xong.", opened = true)
}

private fun theirTime(m: LocalMatch): LocalReply {
    val (h, min) = m.args.getValue("time").split(":").map { it.toInt() }
    val there = ZonedDateTime.now(ZoneId.of(m.args.getValue("zone"))).withHour(h).withMinute(min)
    val here = there.withZoneSameInstant(HOME)
    val day = when (here.toLocalDate().compareTo(there.toLocalDate()).coerceIn(-1, 1)) {
        -1 -> " hôm trước"
        1 -> " hôm sau"
        else -> ""
    }
    return LocalReply("${clock(there.toLocalDateTime())} ở ${m.args["place"]} là ${clock(here.toLocalDateTime())}$day ở Việt Nam.")
}

// ---------- âm thanh ----------
/** Tua đúng số giây cần quyền Truy cập thông báo; chưa có thì bấm phím tua của tai nghe, ứng dụng tự quyết mỗi lần bao nhiêu. */
private fun seek(m: LocalMatch, ctx: Context): LocalReply {
    val sec = m.args.getValue("sec").toInt()
    val ahead = m.op == "fwd"
    val way = if (ahead) "tới" else "lùi"
    if (NoticeService.granted(ctx)) {
        val media = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val player = media.getActiveSessions(ComponentName(ctx, NoticeService::class.java)).firstOrNull { it.playbackState != null } ?: throw LocalError("Không thấy ứng dụng nào đang phát.")
        val old = player.playbackState!!.position
        val end = player.metadata?.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 } ?: Long.MAX_VALUE
        player.transportControls.seekTo((old + if (ahead) sec * 1000L else -sec * 1000L).coerceIn(0, end))
        return LocalReply("Đã tua $way ${LocalClock.spokenLength(sec)}.")
    }
    val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    if (!audio.isMusicActive) throw LocalError("Không thấy ứng dụng nào đang phát.")
    mediaKey(ctx, if (ahead) KeyEvent.KEYCODE_MEDIA_FAST_FORWARD else KeyEvent.KEYCODE_MEDIA_REWIND)
    return LocalReply("Đã bấm phím tua $way, mỗi ứng dụng tự quyết tua bao nhiêu giây. Muốn tua đúng ${LocalClock.spokenLength(sec)}, bạn bật Truy cập thông báo cho GlassAgent trong Cài đặt của máy.")
}

private fun recordings(ctx: Context): LocalReply {
    val found = Storage.papers(ctx, ".m4a").filter { it.name.startsWith("Ghi âm") }
    if (!open(ctx, folderPage("Documents/GlassAgent"))) throw LocalError("Không tìm thấy ứng dụng Tệp trên máy.")
    return LocalReply("Đã mở ${Storage.SHOWN}. " + if (found.isEmpty()) "Chưa có bản ghi âm nào." else "Có ${found.size} bản ghi âm, mới nhất là \"${found[0].name}\".", opened = true)
}

/** Nhóm 29 và 30: cuộc họp, lịch và âm thanh. */
internal val meetingActions: Map<String, LocalHandler> = mapOf(
    "281" to { m, ctx -> join(m, ctx) },
    "282" to { _, ctx -> untilMeeting(ctx) },
    "287" to { _, ctx -> freeTime(ctx) },
    "288" to { m, ctx -> focusBlock(m, ctx) },
    "289" to { m, _ -> theirTime(m) },
    "293" to { m, ctx -> seek(m, ctx) },
    "297" to { _, _ ->
        Tones.ears()
        LocalReply("Mình vừa phát hai tiếng: tiếng trầm ở bên trái, tiếng cao ở bên phải. Nếu nghe ngược thì tai nghe đang đeo ngược.")
    },
    "300" to { _, ctx -> recordings(ctx) },
)
