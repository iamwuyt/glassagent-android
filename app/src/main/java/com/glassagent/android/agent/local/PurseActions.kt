package com.glassagent.android.agent.local

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.glassagent.android.MainActivity
import com.glassagent.android.R
import com.glassagent.android.agent.local.LocalMath.fold
import com.glassagent.android.agent.local.LocalMath.pretty
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime

private const val LIST_CHANNEL = "glass_list"
private const val LIST_NOTE = 49_980
private const val MAX_TRIP = 200
private val MORNING = LocalTime.of(9, 0)

private val BILLS = mapOf(
    "điện" to "tiền điện", "nước" to "tiền nước", "internet" to "tiền Internet", "mạng" to "tiền Internet", "nhà" to "tiền nhà", "điện nước" to "tiền điện nước",
    "học phí" to "học phí", "thẻ tín dụng" to "thẻ tín dụng",
)
private val CURRENCY = mapOf(
    "USD" to "đô la Mỹ", "EUR" to "euro", "JPY" to "yên Nhật", "CNY" to "nhân dân tệ", "KRW" to "won Hàn", "GBP" to "bảng Anh", "THB" to "baht Thái", "SGD" to "đô Singapore",
)

private fun dong(amount: Long) = vnd(amount.toDouble())
private fun total(rows: List<Money>, day: String) = rows.filter { it.day.startsWith(day) }.sumOf { it.vnd }
private fun month() = DayBook.today().take(7)
private fun groupOf(what: String) = LocalSums.groupOf(what, LocalActionRegistry.router.spend)
private fun date(d: LocalDate) = "%02d/%02d/%d".format(d.dayOfMonth, d.monthValue, d.year)
private fun google(ctx: Context, words: String) = open(ctx, web("https://www.google.com/search?q=" + Uri.encode(words)))

private fun income(m: LocalMatch, ctx: Context): LocalReply {
    if (m.op == "view") {
        val earned = total(DayBook.money(ctx, "earned"), month())
        val spent = total(DayBook.money(ctx, "spent"), month())
        return LocalReply("Tháng này bạn thu ${dong(earned)}, chi ${dong(spent)}, " + if (earned >= spent) "còn dư ${dong(earned - spent)}." else "chi nhiều hơn thu ${dong(spent - earned)}.")
    }
    val what = Money.label(m.args["text"], "Thu nhập")
    val amount = m.args.getValue("vnd").toLong()
    return DayBook.change(ctx, "Ghi khoản thu", "earned") { old ->
        val rows = DayBook.money(old) + Money.now(what, amount)
        DayBook.money(rows) to LocalReply("Đã ghi khoản thu $what: ${dong(amount)}. Tháng này đã thu ${dong(total(rows, month()))}.")
    }
}

private fun byGroup(ctx: Context): LocalReply {
    val rows = DayBook.money(ctx, "spent").filter { it.day.startsWith(month()) }
    if (rows.isEmpty()) return LocalReply("Tháng này chưa ghi khoản chi nào.")
    val whole = rows.sumOf { it.vnd }
    val groups = rows.groupBy { groupOf(it.what) }.mapValues { (_, g) -> g.sumOf { it.vnd } }.entries.sortedByDescending { it.value }
    return LocalReply("Tháng này đã chi ${dong(whole)}:\n" + DayBook.listed(groups.map { (name, sum) -> "$name: ${dong(sum)} (${LocalSums.percent(sum.toDouble(), whole.toDouble())}%)" }))
}

private fun interest(m: LocalMatch): LocalReply {
    val rate = m.args.getValue("x").toDouble()
    val months = m.args.getValue("y").toDouble()
    if (rate !in 0.0..200.0 || months !in 1.0..600.0) throw LocalError("Lãi suất từ 0 đến 200% một năm, thời hạn từ 1 đến 600 tháng nhé.")
    val amount = m.args.getValue("vnd").toLong()
    return LocalReply(if (m.op == "save") LocalSums.saving(amount, rate, months) else LocalSums.loan(amount, rate, months))
}

private fun monthlyBill(m: LocalMatch, ctx: Context): LocalReply {
    val what = BILLS.entries.first { fold(it.key) == fold(m.args.getValue("text")) }.value
    val label = "Đóng $what"
    val removed = LocalTimers.cancel(ctx) { it.label == label }
    if (m.op == "off") return LocalReply(if (removed > 0) "Đã bỏ lời nhắc đóng $what hằng tháng." else "Hiện không có lời nhắc đóng $what nào.")
    val day = m.args.getValue("x").toDouble()
    if (day % 1 != 0.0 || day !in 1.0..31.0) throw LocalError("Ngày trong tháng từ 1 đến 31 nhé.")
    val at = LocalClock.monthly(day.toInt(), MORNING, now())
    LocalTimers.add(ctx, "reminder", label, millis(at), month = day.toInt())
    val late = if (day > 28) " Tháng thiếu ngày thì mình nhắc vào ngày cuối tháng." else ""
    return LocalReply("9 giờ sáng ngày ${day.toInt()} hằng tháng mình nhắc bạn đóng $what, lần tới là ${LocalClock.spokenTime(at, now())}.$late" + caveat(ctx))
}

private fun exchange(m: LocalMatch, ctx: Context): LocalReply {
    val rates = JSONObject((DayBook.kept(ctx, "rates") ?: "{}").toString())
    if (m.op == "view") {
        if (rates.length() > 0) {
            return LocalReply("Tỷ giá bạn đã lưu:\n" + DayBook.listed(rates.keys().asSequence().sorted().map { code -> rates.getJSONArray(code).let { "1 $code = ${pretty(it.getDouble(0))}đ (lưu ngày ${it.getString(1)})" } }.toList()))
        }
        val opened = google(ctx, "tỷ giá ngoại tệ hôm nay")
        return LocalReply("Bạn chưa lưu tỷ giá nào nên mình mở trang tra cứu. Lưu một lần, ví dụ: \"lưu tỷ giá USD là 26.300\", lần sau mình đổi ngay không cần mạng.", opened)
    }
    val code = m.args.getValue("cur")
    val amount = m.args.getValue("x").toDouble()
    if (m.op == "save") {
        if (amount <= 0 || amount >= 1e6) throw LocalError("Tỷ giá là số tiền Việt cho một đơn vị ngoại tệ, ví dụ: \"lưu tỷ giá USD là 26.300\".")
        rates.put(code, JSONArray(listOf(amount, date(LocalDate.now()))))
        return DayBook.keep(ctx, "Lưu tỷ giá", "rates", rates, LocalReply("Đã lưu 1 $code = ${pretty(amount)}đ."))
    }
    val saved = rates.optJSONArray(code)
    if (saved == null) {
        val opened = google(ctx, "${LocalMath.plain(amount)} $code to VND")
        return LocalReply("Bạn chưa lưu tỷ giá ${CURRENCY[code]} nên mình mở trang tra cứu. Muốn mình đổi ngay thì gõ một lần: \"lưu tỷ giá $code là\" rồi tới con số.", opened)
    }
    return LocalReply("${pretty(amount)} $code = ${vnd(amount * saved.getDouble(0))}, theo tỷ giá ${pretty(saved.getDouble(0))}đ bạn lưu ngày ${saved.getString(1)}.")
}

private fun weeklyBudget(m: LocalMatch, ctx: Context): LocalReply {
    val today = LocalDate.now()
    val monday = today.minusDays(today.dayOfWeek.value - 1L).toString()
    val spent = DayBook.money(ctx, "spent").filter { it.day in monday..today.toString() }.sumOf { it.vnd }
    if (m.op == "save") {
        val limit = m.args.getValue("vnd").toLong()
        return DayBook.keep(ctx, "Đặt ngân sách tuần", "budget", limit, LocalReply("Đã đặt ngân sách mỗi tuần ${dong(limit)}. Tuần này đã chi ${dong(spent)}."))
    }
    val limit = (DayBook.kept(ctx, "budget") as? Number)?.toLong()?.takeIf { it > 0 } ?: throw LocalError("Bạn chưa đặt ngân sách tuần. Bạn gõ một lần, ví dụ: \"đặt ngân sách tuần 2 triệu\".")
    if (spent > limit) return LocalReply("Tuần này đã chi ${dong(spent)}, vượt ngân sách ${dong(spent - limit)}.")
    val left = 8 - today.dayOfWeek.value
    return LocalReply(
        "Tuần này đã chi ${dong(spent)}, bằng ${LocalSums.percent(spent.toDouble(), limit.toDouble())}% ngân sách ${dong(limit)}. " +
            "Còn ${dong(limit - spent)} cho $left ngày, mỗi ngày khoảng ${vnd((limit - spent).toDouble() / left)}.",
    )
}

/** Một dòng CSV, ô nào có dấu phẩy, ngoặc kép hoặc xuống dòng thì bọc lại. */
internal fun csvRow(cells: List<String>) = cells.joinToString(",", postfix = "\r\n") { c -> if (c.any { it in ",\"\r\n" }) "\"${c.replace("\"", "\"\"")}\"" else c }

private fun export(ctx: Context): LocalReply {
    val rows = (DayBook.money(ctx, "spent").map { "Chi" to it } + DayBook.money(ctx, "earned").map { "Thu" to it }).filter { it.second.day.startsWith(month()) }.sortedBy { it.second.day + it.second.time }
    if (rows.isEmpty()) return LocalReply("Tháng này chưa ghi khoản thu chi nào.")
    val name = "Thu chi ${month()}.csv"
    // Ký tự BOM ở đầu để Excel và Google Sheets đọc đúng dấu tiếng Việt.
    val body = "\uFEFF" + csvRow(listOf("Ngày", "Giờ", "Loại", "Nội dung", "Nhóm", "Số tiền")) +
        rows.joinToString("") { (kind, r) -> csvRow(listOf(r.day, r.time, kind, r.what, if (kind == "Chi") groupOf(r.what) else "", r.vnd.toString())) }
    val saved = Storage.save(ctx, name, "text/csv") { it.write(body.toByteArray()) }
    Undo.push("Xuất thu chi") { saved.delete() }
    return LocalReply("Đã xuất ${rows.size} khoản thu chi tháng này ra ${Storage.shown("", name)}")
}

private fun dropLast(m: LocalMatch, ctx: Context): LocalReply {
    val books = when (m.op) {
        "out" -> listOf("spent")
        "in" -> listOf("earned")
        else -> listOf("spent", "earned")
    }
    val key = books.filter { DayBook.money(ctx, it).isNotEmpty() }.maxByOrNull { k -> DayBook.money(ctx, k).last().let { it.day + it.time } } ?: return LocalReply("Sổ chưa có khoản nào như vậy.")
    return DayBook.change(ctx, "Xóa khoản vừa ghi", key) { old ->
        val rows = DayBook.money(old)
        DayBook.money(rows.dropLast(1)) to LocalReply("Đã xóa khoản ${if (key == "spent") "chi" else "thu"} gần nhất: ${rows.last().what}, ${dong(rows.last().vnd)}.")
    }
}

// ---------- danh sách và mua sắm ----------
/** Ghim danh sách cần mua thành thông báo xem được ngay trên màn hình khóa. */
private fun pinShopping(ctx: Context): LocalReply {
    val items = DayBook.texts(DayBook.read(ctx).opt("buy"))
    if (items.isEmpty()) return LocalReply("Danh sách cần mua đang trống. Nói \"thêm sữa vào danh sách mua\" để ghi nhé.")
    if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) {
        caveat(ctx) // hỏi quyền gửi thông báo
        throw LocalError("Bạn cho phép GlassAgent gửi thông báo rồi nói lại nhé.")
    }
    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    nm.createNotificationChannel(NotificationChannel(LIST_CHANNEL, "Danh sách ghim ở màn hình khóa", NotificationManager.IMPORTANCE_DEFAULT).apply {
        setSound(null, null)
        lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
    })
    val home = PendingIntent.getActivity(ctx, 10, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    nm.notify(
        LIST_NOTE,
        NotificationCompat.Builder(ctx, LIST_CHANNEL).setSmallIcon(R.drawable.ic_assist).setContentTitle("Cần mua ${items.size} món").setContentText(items.joinToString(", "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(items.joinToString("\n") { "- $it" })).setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(home).setOngoing(true).setOnlyAlertOnce(true).addAction(0, "Mua xong", LocalTimerReceiver.dismiss(ctx, LIST_NOTE)).build(),
    )
    Undo.push("Ghim danh sách mua") { nm.cancel(LIST_NOTE) }
    return LocalReply("Đã ghim ${items.size} món lên màn hình khóa. Mua xong bạn bấm \"Mua xong\" trên thông báo để gỡ.")
}

private class Packed(val text: String, val done: Boolean)

private fun packing(m: LocalMatch, ctx: Context) = DayBook.change(ctx, "Danh sách đồ công tác", "trip") { old ->
    var items = DayBook.rows(old).map { Packed(it.getString("text"), it.optBoolean("done")) }.ifEmpty { LocalActionRegistry.router.trip.map { Packed(it, false) } }
    val text = m.args["text"].orEmpty()
    val said = when (m.op) {
        "add" -> if (items.any { fold(it.text) == fold(text) }) "$text đã có trong danh sách rồi." else {
            if (items.size >= MAX_TRIP) throw LocalError("Danh sách đã có $MAX_TRIP món, bạn xóa bớt nhé.")
            items = items + Packed(text, false)
            "Đã thêm $text. Danh sách đồ có ${items.size} món."
        }
        "done" -> {
            val at = DayBook.find(items.map { it.text }, text)
            if (at < 0) throw LocalError("Danh sách đồ không có $text.")
            items = items.mapIndexed { i, one -> if (i == at) Packed(one.text, true) else one }
            val left = items.filter { !it.done }
            "Đã xếp ${items[at].text}. " + if (left.isEmpty()) "Đủ đồ rồi, chúc bạn đi vui." else "Còn thiếu: ${left.joinToString(", ") { it.text }}."
        }
        "reset" -> {
            items = items.map { Packed(it.text, false) }
            "Đã bỏ tích cả ${items.size} món để dùng cho chuyến sau."
        }
        else -> "Đồ đi công tác:\n" + DayBook.listed(items.map { it.text + if (it.done) " (đã xếp)" else "" }) + "\nNói \"đã xếp điện thoại vào vali\" để tích."
    }
    (if (m.op == "view") old else JSONArray(items.map { JSONObject().put("text", it.text).put("done", it.done) })) to LocalReply(said)
}

private fun cheaper(m: LocalMatch): LocalReply {
    fun n(key: String) = m.args.getValue(key).toDouble()
    return LocalReply(
        LocalSums.perUnit(m.args.getValue("vnd").toLong(), n("x"), m.args.getValue("q"), m.args.getValue("vndb").toLong(), n("y"), m.args.getValue("more"))
            ?: throw LocalError("Một gói tính theo cân, một gói tính theo lít nên không so được."),
    )
}

/** (hãng, mã) của mã vận đơn trong đoạn vừa copy. Hãng rỗng khi mã có dạng chung. */
internal fun parcel(copied: String, carriers: List<Pair<String, Regex>>): Pair<String, String>? {
    val words = Regex("[A-Za-z0-9][A-Za-z0-9.]*[A-Za-z0-9]").findAll(copied).map { it.value.uppercase() }.toList()
    return carriers.firstNotNullOfOrNull { (name, rule) -> words.firstOrNull(rule::matches)?.let { name to it } }
}

private fun track(ctx: Context): LocalReply {
    val (name, code) = parcel(Clips.read(ctx), LocalActionRegistry.router.carriers) ?: throw LocalError("Đoạn vừa copy không có mã vận đơn nào.")
    if (!google(ctx, listOf("tra cứu vận đơn", name, code).filter { it.isNotEmpty() }.joinToString(" "))) throw LocalError("Không mở được trình duyệt.")
    return LocalReply("Đã mở trang tra cứu mã $code" + if (name.isEmpty()) "." else ", có vẻ là của $name.", opened = true)
}

private suspend fun warranty(m: LocalMatch, ctx: Context): LocalReply = PickActivity.use(ctx, Pick.IMAGES) { uris ->
    val label = Storage.cleanName(m.args["text"].orEmpty()).ifEmpty { "Hóa đơn" }
    val cr = ctx.contentResolver
    val saved = uris.mapIndexed { i, uri ->
        val kind = cr.getType(uri) ?: "image/jpeg"
        val end = if ("png" in kind) "png" else if ("webp" in kind) "webp" else if ("hei" in kind) "heic" else "jpg"
        Storage.save(ctx, "${LocalDate.now()} $label${if (uris.size > 1) " ${i + 1}" else ""}.$end", kind, "Bảo hành") { out -> cr.openInputStream(uri)?.use { it.copyTo(out) } }
    }
    Undo.push("Lưu hóa đơn bảo hành") { saved.forEach { it.delete() } }
    LocalReply("Đã cất ${uris.size} ảnh hóa đơn $label vào ${Storage.SHOWN}/Bảo hành. Nói \"nhắc hạn bảo hành sau 30 ngày\" nếu bạn cần mình nhắc.")
}

private fun returnDate(m: LocalMatch, ctx: Context): LocalReply {
    val days = m.args.getValue("x").toDouble()
    if (days % 1 != 0.0 || days !in 1.0..3650.0) throw LocalError("Bạn chọn từ 1 đến 3650 ngày nhé.")
    val at = LocalDate.now().plusDays(days.toLong()).atTime(MORNING)
    LocalTimers.add(ctx, "reminder", "Kiểm tra ${m.args["text"]}", millis(at))
    return LocalReply("${LocalClock.spokenTime(at, now())} mình nhắc bạn kiểm tra ${m.args["text"]}." + caveat(ctx))
}

private fun copyShopping(ctx: Context): LocalReply {
    val items = DayBook.texts(DayBook.read(ctx).opt("buy"))
    if (items.isEmpty()) return LocalReply("Danh sách cần mua đang trống.")
    Clips.write(ctx, "Cần mua:\n" + items.joinToString("\n") { "- $it" }, "Chép danh sách mua")
    return LocalReply("Đã chép ${items.size} món cần mua, sẵn sàng để dán.")
}

/** Nhóm 34 và 35: thu chi, ngân sách, tỷ giá đã lưu và mua sắm. */
internal val purseActions: Map<String, LocalHandler> = mapOf(
    "331" to { m, ctx -> income(m, ctx) },
    "333" to { _, ctx -> byGroup(ctx) },
    "334" to { m, _ -> interest(m) },
    "335" to { m, ctx -> monthlyBill(m, ctx) },
    "336" to { m, ctx -> exchange(m, ctx) },
    "337" to { m, ctx -> weeklyBudget(m, ctx) },
    "338" to { _, ctx -> export(ctx) },
    "340" to { m, ctx -> dropLast(m, ctx) },
    "341" to { _, ctx -> pinShopping(ctx) },
    "343" to { m, ctx -> packing(m, ctx) },
    "344" to { m, _ -> cheaper(m) },
    "346" to { _, ctx -> track(ctx) },
    "347" to { m, ctx -> warranty(m, ctx) },
    "348" to { m, ctx -> returnDate(m, ctx) },
    "350" to { _, ctx -> copyShopping(ctx) },
)
