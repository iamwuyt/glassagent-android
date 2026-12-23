package com.glassagent.android.agent.local

import android.content.Context
import com.glassagent.android.agent.local.LocalMath.fold
import com.glassagent.android.agent.local.LocalMath.pretty
import com.glassagent.android.sound.Beat
import com.glassagent.android.ui.lumi.CalmView
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.random.Random

private const val MOVE_SEC = 15
private const val MAX_NIGHTS = 60
private const val MAX_HABITS = 30
private const val MAX_DAYS = 400
private const val MAX_PLACES = 50
private const val DAY = 86_400
private const val FUN_OVER = "Hết giờ giải trí, cho mắt nghỉ thôi"
private val PACE = 30..250

private fun number(m: LocalMatch, key: String) = m.args.getValue(key).toDouble()
private fun short(d: LocalDate) = "${d.dayOfMonth}/${d.monthValue}"
private fun full(d: LocalDate) = "${short(d)}/${d.year}"
private fun upper(text: String) = text.replaceFirstChar { it.uppercase() }

private fun arrival(m: LocalMatch): LocalReply {
    val km = number(m, "x")
    val speed = number(m, "y")
    if (km <= 0 || speed <= 0) throw LocalError("Quãng đường và tốc độ phải lớn hơn 0.")
    val minutes = LocalSums.travel(km, speed)
    if (minutes > 7 * 1440) throw LocalError("Quãng đường này đi mất hơn một tuần, bạn xem lại hai con số giúp mình nhé.")
    return LocalReply(
        "${pretty(km)} km với tốc độ ${pretty(speed)} km/h hết khoảng ${LocalClock.spokenLength(minutes.toInt() * 60)}. " +
            "Đi bây giờ thì tới lúc ${LocalClock.spokenTime(now().plusMinutes(minutes), now())}.",
    )
}

private fun setOff(m: LocalMatch, ctx: Context): LocalReply {
    val now = now()
    val early = m.args.getValue("sec").toInt()
    val due = LocalClock.at(m.args, now, guess = true)
    val at = due.minusSeconds(early.toLong())
    if (at <= now) throw LocalError("Cuộc hẹn lúc ${LocalClock.spokenTime(due, now)}, trước đó ${LocalClock.spokenLength(early)} thì đã tới giờ rồi, bạn đi luôn nhé.")
    val time = "%02d:%02d".format(due.hour, due.minute)
    LocalTimers.add(ctx, "reminder", "Xuất phát cho kịp giờ hẹn $time", millis(at))
    return LocalReply("${LocalClock.spokenTime(at, now)} mình nhắc bạn xuất phát, kịp giờ hẹn $time." + caveat(ctx))
}

// ---------- sức khỏe ----------
private fun stretch(ctx: Context): LocalReply {
    val moves = LocalActionRegistry.router.stretch
    return showCalm(ctx, CalmView.Stretch(moves, MOVE_SEC), "Bắt đầu giãn cổ và vai, ${moves.size} động tác, mỗi động tác $MOVE_SEC giây. Bạn làm chậm, thấy đau thì dừng.")
}

private fun medicine(m: LocalMatch, ctx: Context): LocalReply {
    val label = "Uống ${m.args["text"]}"
    val low = "uống ${m.args["text"]}"
    val removed = LocalTimers.cancel(ctx) { it.label == label }
    if (m.op == "off") return LocalReply(if (removed > 0) "Đã tắt lời nhắc $low." else "Hiện không có lời nhắc $low nào.")
    val at = LocalClock.at(m.args, now())
    LocalTimers.add(ctx, "reminder", label, millis(at), DAY)
    return LocalReply("Mỗi ngày lúc %02d:%02d mình nhắc bạn $low, bắt đầu từ ${LocalClock.spokenTime(at, now())}.".format(at.hour, at.minute) + caveat(ctx))
}

private fun sleepLog(m: LocalMatch, ctx: Context): LocalReply {
    val book = DayBook.kept(ctx, "sleep") as? JSONObject ?: JSONObject()
    val nights = book.keys().asSequence().associateWith { book.getInt(it) }
    if (m.op == "add") {
        val seconds = m.args.getValue("sec").toInt()
        if (seconds !in 600..20 * 3600) throw LocalError("Một đêm ngủ từ 10 phút tới 20 tiếng, bạn xem lại con số giúp mình nhé.")
        val new = (nights + (DayBook.today() to seconds)).toSortedMap().entries.toList().takeLast(MAX_NIGHTS)
        val less = if (seconds < 7 * 3600) " Người lớn nên ngủ từ 7 tiếng." else ""
        return DayBook.keep(ctx, "Ghi giấc ngủ", "sleep", JSONObject().also { o -> new.forEach { (day, n) -> o.put(day, n) } }, LocalReply("Đã ghi đêm qua ngủ ${LocalClock.spokenLength(seconds)}.$less"))
    }
    val week = nights.toSortedMap().entries.toList().takeLast(7).ifEmpty { throw LocalError("Bạn chưa ghi đêm nào. Ví dụ: \"tối qua ngủ 7 tiếng\".") }
    val average = week.sumOf { it.value } / week.size / 60 * 60
    return LocalReply("${week.size} đêm gần nhất, trung bình ${LocalClock.spokenLength(average)}:\n" + week.joinToString("\n") { (day, n) -> "${short(LocalDate.parse(day))}: ${LocalClock.spokenLength(n)}" })
}

private fun body(m: LocalMatch): LocalReply {
    val kilos = number(m, "y")
    if (kilos !in 10.0..400.0) throw LocalError("Cân nặng cần từ 10 đến 400 kg.")
    if (m.op == "water") return LocalReply(LocalSums.waterNeed(kilos))
    // "1m65" hoặc "1m7"
    val tall = number(m, "x") + (m.args["z"]?.let { it.toDouble() / if (it.length == 2) 100 else 10 } ?: 0.0)
    val meters = Math.round((if (tall >= 3) tall / 100 else tall) * 1000) / 1000.0
    if (meters !in 0.5..2.5) throw LocalError("Chiều cao cần từ 50 cm đến 2,5 m.")
    return LocalReply(LocalSums.bmi(meters, kilos))
}

private fun cycles(m: LocalMatch): LocalReply {
    val tail = "Mình tính 15 phút để chìm vào giấc ngủ."
    if (m.op == "now") return LocalReply("Đi ngủ bây giờ thì nên dậy lúc ${LocalSums.cycles(now().hour * 60 + now().minute, false)}. $tail")
    val (h, min) = m.args.getValue("time").split(":").map { it.toInt() }
    return LocalReply("Muốn dậy lúc %02d:%02d, bạn nên đi ngủ lúc ${LocalSums.cycles(h * 60 + min, true)}. $tail".format(h, min))
}

/** Đếm số lần tập trong ngày, qua ngày mới thì đếm lại từ đầu. */
private fun reps(m: LocalMatch, ctx: Context): LocalReply {
    val book = (DayBook.kept(ctx, "reps") as? JSONObject)?.takeIf { it.optString("day") == DayBook.today() }
    val counts = book?.getJSONObject("counts") ?: JSONObject()
    val names = counts.keys().asSequence().toList()
    if (m.op == "view" || m.op == "reset") {
        if (names.isEmpty()) return LocalReply("Hôm nay bạn chưa đếm lần tập nào. Ví dụ: \"thêm 15 cái hít đất\".")
        if (m.op == "reset") return DayBook.keep(ctx, "Xóa bộ đếm tập", "reps", null, LocalReply("Đã đưa bộ đếm tập về 0."))
        return LocalReply("Hôm nay bạn đã tập: " + names.joinToString(", ") { "${counts.getInt(it)} cái $it" } + ".")
    }
    val n = number(m, "n").toInt()
    if (n !in 1..1000) throw LocalError("Mỗi lần đếm từ 1 đến 1000 cái nhé.")
    val name = m.args.getValue("text").lowercase()
    val sum = counts.optInt(name) + n
    val new = JSONObject(counts.toString()).put(name, sum)
    return DayBook.keep(ctx, "Đếm số lần tập", "reps", JSONObject().put("day", DayBook.today()).put("counts", new), LocalReply("Thêm $n cái $name, hôm nay được $sum cái."))
}

private fun metronome(m: LocalMatch): LocalReply {
    if (m.op == "off") return LocalReply(if (Beat.stop()) "Đã tắt máy đếm nhịp." else "Máy đếm nhịp đang tắt.")
    val pace = number(m, "x").toInt()
    if (pace !in PACE) throw LocalError("Máy đếm nhịp chạy từ ${PACE.first} đến ${PACE.last} nhịp một phút.")
    Beat.start(pace)
    Undo.push("Máy đếm nhịp") { Beat.stop() }
    return LocalReply("Đang đếm $pace nhịp một phút. Nói \"tắt máy đếm nhịp\" để dừng.")
}

private fun habit(m: LocalMatch, ctx: Context): LocalReply {
    val book = DayBook.kept(ctx, "habits") as? JSONObject ?: JSONObject()
    val names = book.keys().asSequence().toList()
    val today = DayBook.today()
    fun days(name: String) = DayBook.texts(book.optJSONArray(name))
    if (m.op == "view") {
        if (names.isEmpty()) throw LocalError("Bạn chưa có thói quen nào. Mỗi ngày nói một lần, ví dụ: \"điểm danh thói quen đọc sách\".")
        return LocalReply("Chuỗi ngày của bạn:\n" + DayBook.listed(names.map { "$it: ${LocalSums.streak(days(it), today)} ngày liền" + if (today in days(it)) "" else ", hôm nay chưa điểm danh" }))
    }
    val wanted = m.args.getValue("text").trim().take(60)
    val name = names.firstOrNull { fold(it) == fold(wanted) } ?: wanted
    val copy = JSONObject(book.toString())
    if (m.op == "off") {
        if (name !in names) throw LocalError("Không có thói quen \"$wanted\".")
        copy.remove(name)
        return DayBook.keep(ctx, "Xóa thói quen", "habits", copy, LocalReply("Đã xóa thói quen \"$name\"."))
    }
    if (name !in names && names.size >= MAX_HABITS) throw LocalError("Đã có $MAX_HABITS thói quen, bạn xóa bớt rồi thêm tiếp nhé.")
    if (today in days(name)) return LocalReply("Hôm nay bạn đã điểm danh \"$name\" rồi, chuỗi đang là ${LocalSums.streak(days(name), today)} ngày.")
    val new = (days(name) + today).takeLast(MAX_DAYS)
    val count = LocalSums.streak(new, today)
    return DayBook.keep(ctx, "Điểm danh thói quen", "habits", copy.put(name, JSONArray(new)), LocalReply("Đã điểm danh \"$name\", " + if (count > 1) "$count ngày liền." else "ngày đầu tiên của chuỗi."))
}

// ---------- học hành, nghỉ ngơi ----------
private fun exam(m: LocalMatch, ctx: Context): LocalReply {
    val today = LocalDate.now()
    val book = JSONObject((DayBook.kept(ctx, "exam") ?: "{}").toString())
    if (m.op == "save") {
        val day = LocalClock.targetDay(m.args.getValue("date"), today, LocalActionRegistry.router.tet) ?: throw LocalError("Ngày này không có trong lịch.")
        val name = m.args.getValue("text").lowercase()
        val left = ChronoUnit.DAYS.between(today, day)
        if (left < 0) throw LocalError("Ngày ${full(day)} đã qua rồi.")
        return DayBook.keep(ctx, "Lưu $name", "exam", book.put(name, day.toString()), LocalReply("Đã lưu $name ${full(day)}, " + if (left > 0) "còn $left ngày nữa." else "chính là hôm nay."))
    }
    val ahead = book.keys().asSequence().map { LocalDate.parse(book.getString(it)) to it }.filter { it.first >= today }.sortedBy { it.first }.toList()
    if (ahead.isEmpty()) throw LocalError("Bạn chưa lưu ngày nào sắp tới. Ví dụ: \"ngày thi là 15/6\" hoặc \"hạn nộp bài là 20/1\".")
    val lines = ahead.map { (day, name) -> upper("$name ${short(day)}: ") + ChronoUnit.DAYS.between(today, day).let { if (it > 0) "còn $it ngày" else "hôm nay" } }
    return LocalReply(if (lines.size == 1) "${lines[0]}." else lines.joinToString("\n"))
}

private fun chance(m: LocalMatch): LocalReply {
    if (m.op == "dice") return LocalReply("Xúc xắc ra mặt ${Random.nextInt(1, 7)}.")
    if (m.op == "coin") return LocalReply("Đồng xu ra mặt ${if (Random.nextBoolean()) "sấp" else "ngửa"}.")
    val (low, high) = listOf(m.args["x"]?.toDouble()?.toLong() ?: 1, m.args["y"]?.toDouble()?.toLong() ?: 100).sorted()
    return LocalReply("Số ngẫu nhiên từ ${pretty(low.toDouble())} đến ${pretty(high.toDouble())}: ${pretty(Random.nextLong(low, high + 1).toDouble())}")
}

private fun eatOut(m: LocalMatch, ctx: Context): LocalReply {
    val mine = DayBook.texts(DayBook.kept(ctx, "lunch"))
    if (m.op == "pick") {
        return LocalReply("Hay là ${mine.ifEmpty { LocalActionRegistry.router.lunch }.random()}?" + if (mine.isEmpty()) " Thêm quán quen của bạn bằng câu \"thêm cơm tấm Cô Ba vào quán ăn trưa\"." else "")
    }
    if (m.op == "view") {
        if (mine.isEmpty()) throw LocalError("Danh sách quán ăn trưa đang trống. Ví dụ: \"thêm cơm tấm Cô Ba vào quán ăn trưa\".")
        return LocalReply("Quán ăn trưa của bạn:\n" + DayBook.listed(mine))
    }
    val name = m.args.getValue("text").trim().take(80)
    if (m.op == "off") {
        val at = DayBook.find(mine, name).takeIf { it >= 0 } ?: throw LocalError("Không thấy \"$name\" trong quán ăn trưa.")
        return DayBook.keep(ctx, "Sửa quán ăn trưa", "lunch", JSONArray(mine - mine[at]), LocalReply("Đã bỏ ${mine[at]} khỏi quán ăn trưa."))
    }
    if (mine.any { fold(it) == fold(name) }) return LocalReply("$name đã có trong danh sách rồi.")
    val new = (mine + name).takeLast(MAX_PLACES)
    return DayBook.keep(ctx, "Sửa quán ăn trưa", "lunch", JSONArray(new), LocalReply("Đã thêm $name, giờ có ${new.size} quán."))
}

private fun funLimit(m: LocalMatch, ctx: Context): LocalReply {
    val seconds = m.args.getValue("sec").toInt()
    LocalTimers.cancel(ctx) { it.label == FUN_OVER }
    LocalTimers.add(ctx, "reminder", FUN_OVER, inSeconds(seconds))
    return LocalReply("Bạn thoải mái ${LocalClock.spokenLength(seconds)} nhé, hết giờ mình báo." + caveat(ctx))
}

/** Nhóm 36, 37 và 45: đi lại, sức khỏe, thói quen và vài thứ cho lúc nghỉ. */
internal val habitActions: Map<String, LocalHandler> = mapOf(
    "355" to { m, _ -> arrival(m) },
    "358" to { m, ctx -> setOff(m, ctx) },
    "361" to { _, ctx -> stretch(ctx) },
    "362" to { m, ctx -> medicine(m, ctx) },
    "363" to { m, ctx -> sleepLog(m, ctx) },
    "364" to { m, _ -> body(m) },
    "367" to { m, _ -> cycles(m) },
    "368" to { m, ctx -> reps(m, ctx) },
    "369" to { m, _ -> metronome(m) },
    "370" to { m, ctx -> habit(m, ctx) },
    "377" to { m, ctx -> exam(m, ctx) },
    "444" to { m, _ -> chance(m) },
    "445" to { m, ctx -> eatOut(m, ctx) },
    "447" to { m, ctx -> funLimit(m, ctx) },
)
