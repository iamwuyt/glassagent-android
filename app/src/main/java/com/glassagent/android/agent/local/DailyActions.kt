package com.glassagent.android.agent.local

import android.content.Context
import com.glassagent.android.agent.local.LocalMath.fold
import com.glassagent.android.sound.Sounds
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private const val CUPS = 8
private const val MAX_LIST = 200
private const val MAX_ROWS = 5000

private class Todo(val text: String, val day: String, val done: Boolean)

/** Sổ tay hằng ngày: nước, danh sách mua, việc hôm nay, chi tiêu và ý tưởng. Chỉ nằm trên máy này. */
internal object DayBook {
    private fun file(ctx: Context) = File(ctx.filesDir, "so-tay.json")

    @Synchronized
    fun read(ctx: Context): JSONObject = runCatching { JSONObject(file(ctx).readText()) }.getOrDefault(JSONObject())

    @Synchronized
    private fun save(ctx: Context, content: String) {
        val draft = File(ctx.filesDir, "so-tay.tmp")
        draft.writeText(content)
        if (!draft.renameTo(file(ctx))) file(ctx).writeText(content)
    }

    /** Sửa một mục rồi lưu. Có đường trả lại như trước khi sửa, không đụng tới mục khác. */
    @Synchronized
    fun <T> change(ctx: Context, label: String, key: String, edit: (Any?) -> Pair<Any?, T>): T {
        val book = read(ctx)
        val before = JSONObject().put(key, book.opt(key)).toString()
        val (after, said) = edit(book.opt(key))
        if (JSONObject().put(key, after).toString() == before) return said
        book.put(key, after)
        save(ctx, book.toString())
        Undo.push(label) {
            val now = read(ctx)
            now.put(key, JSONObject(before).opt(key))
            save(ctx, now.toString())
        }
        return said
    }

    fun texts(a: Any?): List<String> = (a as? JSONArray)?.let { (0 until it.length()).map(it::getString) }.orEmpty()
    fun rows(a: Any?): List<JSONObject> = (a as? JSONArray)?.let { (0 until it.length()).map(it::getJSONObject) }.orEmpty()
    fun today() = LocalDate.now().toString()
    fun listed(items: List<String>) = items.mapIndexed { i, t -> "${i + 1}. $t" }.joinToString("\n")

    /** Vị trí của món được nhắc tới: đúng tên trước, rồi tới tên chứa nhau. -1 nếu không có. */
    fun find(names: List<String>, said: String): Int {
        val want = fold(said)
        val all = names.map(::fold)
        return all.indexOf(want).takeIf { it >= 0 } ?: all.indexOfFirst { want in it || it in want }
    }

    /** Sổ thu và sổ chi có cùng dạng dòng. */
    fun money(ctx: Context, key: String): List<Money> = money(read(ctx).opt(key))
    fun money(a: Any?): List<Money> = rows(a).map { Money(it.getString("day"), it.optString("time"), it.getString("what"), it.getLong("vnd")) }
    fun money(rows: List<Money>): JSONArray = JSONArray(rows.takeLast(MAX_ROWS).map { JSONObject().put("day", it.day).put("time", it.time).put("what", it.what).put("vnd", it.vnd) })

    /** Đồ người dùng lưu một lần để dùng lại, ví dụ chữ ký, link, biển số. */
    fun kept(ctx: Context, key: String): Any? = read(ctx).opt("kept_$key")
    fun <T> keep(ctx: Context, label: String, key: String, value: Any?, said: T): T = change(ctx, label, "kept_$key") { value to said }
}

/** Một khoản thu hoặc chi. */
internal class Money(val day: String, val time: String, val what: String, val vnd: Long) {
    companion object {
        /** Ghi chú của khoản tiền, bỏ ký tự làm bảng tính hiểu nhầm là công thức. */
        fun label(said: String?, fallback: String) = said.orEmpty().trimStart('=', '+', '-', '@', ' ').take(200).ifEmpty { fallback }
        fun now(what: String, vnd: Long) = LocalDateTime.now().let { Money(it.toLocalDate().toString(), it.format(DateTimeFormatter.ofPattern("HH:mm")), what, vnd) }
    }
}

internal fun vnd(amount: Double) = "${LocalMath.pretty(Math.round(amount).toDouble())}đ"

private fun water(m: LocalMatch, ctx: Context) = DayBook.change(ctx, "Đếm cốc nước", "water") { old ->
    val o = old as? JSONObject
    val had = if (o?.optString("day") == DayBook.today()) o.optInt("n") else 0
    val n = if (m.op == "view") had else (had + if (m.op == "add") 1 else -1).coerceAtLeast(0)
    val said = if (n == 0) "Hôm nay bạn chưa ghi cốc nước nào."
    else "Hôm nay bạn đã uống $n cốc nước, " + if (n < CUPS) "còn ${CUPS - n} cốc nữa là đủ $CUPS." else "đủ $CUPS cốc rồi."
    (if (m.op == "view") old else JSONObject().put("day", DayBook.today()).put("n", n)) to LocalReply(said)
}

private fun shopping(m: LocalMatch, ctx: Context) = DayBook.change(ctx, "Danh sách cần mua", "buy") { old ->
    val items = DayBook.texts(old).toMutableList()
    val text = m.args["text"].orEmpty()
    val said = when (m.op) {
        "add" -> {
            val new = text.split(Regex(",| và ")).map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf(text) }
            if (items.size + new.size > MAX_LIST) throw LocalError("Danh sách đã có $MAX_LIST món, bạn xóa bớt nhé.")
            val have = items.map(::fold)
            val fresh = new.filter { fold(it) !in have }
            items += fresh
            if (fresh.isEmpty()) "$text đã có trong danh sách rồi." else "Đã thêm ${fresh.joinToString(", ")}. Danh sách cần mua có ${items.size} món."
        }
        "done" -> {
            val at = DayBook.find(items, text)
            if (at < 0) throw LocalError("Danh sách cần mua không có $text.")
            "Đã gạch ${items.removeAt(at)}. " + if (items.isEmpty()) "Bạn đã mua đủ rồi." else "Còn ${items.size} món."
        }
        "clear" -> {
            val n = items.size
            items.clear()
            if (n == 0) "Danh sách cần mua đang trống." else "Đã xóa $n món trong danh sách cần mua."
        }
        else -> if (items.isEmpty()) "Danh sách cần mua đang trống. Nói \"thêm sữa vào danh sách mua\" để ghi nhé." else "Cần mua:\n" + DayBook.listed(items)
    }
    (if (m.op == "view") old else JSONArray(items)) to LocalReply(said)
}

private fun todo(m: LocalMatch, ctx: Context) = DayBook.change(ctx, "Việc hôm nay", "todo") { old ->
    // Việc xong hôm trước thì cất đi.
    var items = DayBook.rows(old).map { Todo(it.getString("text"), it.optString("day"), it.optBoolean("done")) }.filter { !it.done || it.day == DayBook.today() }
    val open = items.filter { !it.done }
    val said = when (m.op) {
        "add" -> {
            if (items.size >= MAX_LIST) throw LocalError("Đã có $MAX_LIST việc, bạn làm bớt nhé.")
            val text = m.args.getValue("text")
            items = items + Todo(text, DayBook.today(), false)
            "Đã ghi việc hôm nay: $text. Còn ${open.size + 1} việc chưa xong."
        }
        "done" -> {
            val first = open.firstOrNull() ?: throw LocalError("Không còn việc nào chưa xong.")
            items = items.map { if (it === first) Todo(it.text, DayBook.today(), true) else it }
            Sounds.sfx("done")
            "Đã xong: ${first.text}. " + if (open.size > 1) "Tiếp theo: ${open[1].text}." else "Hôm nay bạn làm hết việc rồi."
        }
        else -> if (items.isEmpty()) "Hôm nay chưa ghi việc nào. Nói \"việc hôm nay là gọi cho kho\" để ghi nhé."
        else (if (open.isEmpty()) "Đã làm hết việc hôm nay." else "Việc hôm nay:\n" + DayBook.listed(open.map { it.text })) +
            items.filter { it.done }.let { d -> if (d.isEmpty()) "" else "\nĐã xong: ${d.joinToString(", ") { it.text }}." }
    }
    (if (m.op == "view") old else JSONArray(items.map { JSONObject().put("text", it.text).put("day", it.day).put("done", it.done) })) to LocalReply(said)
}

private fun expense(m: LocalMatch, ctx: Context) = DayBook.change(ctx, "Ghi chi tiêu", "spent") { old ->
    val items = DayBook.money(old).toMutableList()
    fun sum(prefix: String) = items.filter { it.day.startsWith(prefix) }.sumOf { it.vnd }.toDouble()
    val month = DayBook.today().take(7)
    if (m.op != "add") {
        val (total, whenever) = if (m.op == "day") sum(DayBook.today()) to "Hôm nay" else sum(month) to "Tháng này"
        return@change old to LocalReply(if (total > 0) "$whenever bạn đã chi ${vnd(total)}." else "$whenever chưa ghi khoản chi nào.")
    }
    val what = Money.label(m.args["text"], "Chi tiêu")
    val amount = m.args.getValue("vnd").toLong()
    items += Money.now(what, amount)
    DayBook.money(items) to
        LocalReply("Đã ghi $what: ${vnd(amount.toDouble())}. Hôm nay đã chi ${vnd(sum(DayBook.today()))}, cả tháng ${vnd(sum(month))}.")
}

private fun draft(m: LocalMatch, ctx: Context) = DayBook.change(ctx, "Ghi vào hộp nháp", "drafts") { old ->
    val lines = DayBook.texts(old)
    if (m.op == "add") {
        val text = m.args.getValue("text")
        val at = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
        return@change JSONArray((lines + "$at: $text").takeLast(MAX_ROWS)) to LocalReply("Đã ghi vào Hộp nháp: $text")
    }
    old to LocalReply(
        if (lines.isEmpty()) "Hộp nháp đang trống. Nói \"ghi nháp\" rồi tới ý của bạn nhé."
        else "${minOf(10, lines.size)} ý mới nhất trong Hộp nháp:\n" + lines.takeLast(10).reversed().joinToString("\n"),
    )
}

internal fun bill(m: LocalMatch): LocalReply {
    val total = m.args.getValue("vnd").toLong()
    val n = m.args.getValue("n").toDouble()
    if (m.op == "split") {
        if (n < 2 || n % 1 != 0.0) throw LocalError("Cần ít nhất hai người để chia.")
        val people = n.toLong()
        val each = total / people
        val up = (total + people - 1) / people
        val round = if (total % people != 0L || each % 1000 != 0L) " Làm tròn thì mỗi người ${vnd(((up + 999) / 1000 * 1000).toDouble())}." else ""
        return LocalReply("${vnd(total.toDouble())} chia $people người, mỗi người ${vnd(total / n)}.$round")
    }
    val part = total * n / 100
    val head = "${vnd(total.toDouble())} ${if (m.op == "less") "giảm" else "thêm"} ${LocalMath.pretty(n)}%"
    return LocalReply(if (m.op == "less") "$head còn ${vnd(total - part)}, bớt được ${vnd(part)}." else "$head là ${vnd(total + part)}, phần thêm ${vnd(part)}.")
}

internal fun workdays(today: LocalDate): String {
    fun works(d: LocalDate) = d.dayOfWeek != DayOfWeek.SATURDAY && d.dayOfWeek != DayOfWeek.SUNDAY
    val count = (today.dayOfMonth..today.lengthOfMonth()).count { works(today.withDayOfMonth(it)) }
    return "Tháng ${today.monthValue} còn $count ngày làm việc${if (works(today)) ", tính cả hôm nay" else ""}. Mình tính từ thứ Hai đến thứ Sáu, chưa trừ ngày lễ."
}

private fun focused(ctx: Context): LocalReply {
    val seconds = LocalTimers.focusSeconds(ctx)
    return LocalReply(
        if (seconds < 60) "Hôm nay bạn chưa có phiên tập trung nào. Nói \"tập trung 25 phút\" để bắt đầu nhé."
        else "Hôm nay bạn đã tập trung ${LocalClock.spokenLength(seconds / 60 * 60)}.",
    )
}

/** Nhóm 17: ghi chép và tính toán hằng ngày. */
internal val dailyActions: Map<String, LocalHandler> = mapOf(
    "161" to { m, ctx -> water(m, ctx) },
    "162" to { m, ctx -> expense(m, ctx) },
    "165" to { m, ctx -> draft(m, ctx) },
    "166" to { _, ctx -> focused(ctx) },
    "167" to { m, ctx -> shopping(m, ctx) },
    "168" to { m, ctx -> todo(m, ctx) },
    "169" to { m, _ -> bill(m) },
    "170" to { _, _ -> LocalReply(workdays(LocalDate.now())) },
)
