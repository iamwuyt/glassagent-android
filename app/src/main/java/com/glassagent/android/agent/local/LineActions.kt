package com.glassagent.android.agent.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.text.Html
import java.io.File

private const val READY = "sẵn sàng để dán:"

private fun pull(ctx: Context, label: String, what: String, find: (String) -> String): LocalReply {
    val found = find(Clips.read(ctx))
    if (found.isEmpty()) throw LocalError("Đoạn vừa copy không có $what nào.")
    Clips.write(ctx, found, label)
    return LocalReply("Đã lọc ra ${found.lines().size} $what, $READY\n${LocalText.short(found)}")
}

private fun around(m: LocalMatch, ctx: Context): LocalReply {
    val words = m.args.getValue("text")
    val end = m.op == "end"
    return swap(ctx, "Thêm chữ vào dòng", "Đã thêm \"$words\" vào ${if (end) "cuối" else "đầu"} mỗi dòng, $READY", "Đoạn vừa copy không có dòng nào.") { LocalText.aroundLines(it, words, end) }
}

/** Ảnh gồm các dải màu cạnh nhau, để người dùng thấy màu vừa tính. */
internal fun swatch(ctx: Context, colors: List<List<Int>>, wide: Int = 640, high: Int = 240): String {
    val sheet = Bitmap.createBitmap(wide, high, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(sheet)
    colors.forEachIndexed { i, (r, g, b) ->
        canvas.drawRect(wide * i / colors.size.toFloat(), 0f, wide * (i + 1) / colors.size.toFloat(), high.toFloat(), Paint().apply { setARGB(255, r, g, b) })
    }
    val file = File(File(ctx.filesDir, "images").apply { mkdirs() }, "mau_${System.currentTimeMillis()}.png")
    file.outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return file.path
}

private fun color(m: LocalMatch, ctx: Context): LocalReply {
    val found = when (m.op) {
        "hex" -> LocalSums.readColor(m.args.getValue("hex"))
        "rgb" -> LocalSums.readColor(listOf("x", "y", "z").joinToString(", ") { m.args.getValue(it) })
        else -> LocalSums.readColor(Clips.read(ctx))
    } ?: throw LocalError("Mình không đọc được mã màu này. Mã đúng có dạng #1A73E8 hoặc rgb(26, 115, 232).")
    return LocalReply(LocalSums.color(found).joinToString("\n"), image = swatch(ctx, listOf(found)))
}

private fun ratio(m: LocalMatch): LocalReply {
    fun whole(key: String) = m.args.getValue(key).toDouble().toInt()
    val x = whole("x").coerceAtLeast(1)
    val y = whole("y").coerceAtLeast(1)
    return LocalReply(if (m.op == "of") LocalSums.frame(x, y) else LocalSums.side(x, y, whole("z"), m.op))
}

private fun profit(m: LocalMatch): LocalReply {
    val cost = m.args.getValue("vnd").toLong()
    return LocalReply(if (m.op == "margin") LocalSums.margin(cost, m.args.getValue("vndb").toLong()) else LocalSums.price(cost, m.args.getValue("n").toDouble()))
}

private fun inWords(m: LocalMatch, ctx: Context): LocalReply {
    val amount = (if (m.op == "clip") LocalMath.money(Clips.read(ctx).trim()) else m.args.getValue("vnd").toLong())?.takeIf { it != 0L }
        ?: throw LocalError("Đoạn vừa copy không phải một số tiền.")
    val said = LocalText.moneyWords(amount)
    Clips.write(ctx, said, "Đọc số tiền")
    return LocalReply("${LocalSums.dong(amount.toDouble())}: $said. Đã chép vào clipboard.")
}

private fun stampText(m: LocalMatch, ctx: Context): LocalReply {
    val now = now()
    val said = "%02d/%02d/%d".format(now.dayOfMonth, now.monthValue, now.year) + if (m.op == "time") " %02d:%02d".format(now.hour, now.minute) else ""
    Clips.write(ctx, said, "Chép ngày giờ")
    return LocalReply("Đã chép $said, sẵn sàng để dán.")
}

private fun greeting(ctx: Context): LocalReply {
    val part = now().hour.let { if (it < 11) "buổi sáng" else if (it < 13) "buổi trưa" else if (it < 18) "buổi chiều" else "buổi tối" }
    Clips.write(ctx, "Chào $part anh/chị,\n\n", "Chép lời chào")
    return LocalReply("Đã chép \"Chào $part anh/chị,\", sẵn sàng để dán vào email.")
}

/** Chữ thật của các mã HTML như &amp;nbsp;, giữ nguyên chỗ xuống dòng. */
private fun decodeHtml(text: String): String = text.split("\n").joinToString("\n") { Html.fromHtml(it, Html.FROM_HTML_MODE_LEGACY).toString() }

/** Nhóm 25 và 26: sửa danh sách vừa copy, đổi màu và các phép tính hằng ngày. */
internal val lineActions: Map<String, LocalHandler> = mapOf(
    "223" to { m, ctx -> stampText(m, ctx) },
    "241" to { _, ctx -> pull(ctx, "Lọc email", "địa chỉ email", LocalText::emails) },
    "242" to { _, ctx -> pull(ctx, "Lọc số điện thoại", "số điện thoại", LocalText::phones) },
    "243" to { _, ctx -> pull(ctx, "Lọc link", "link", LocalText::allLinks) },
    "244" to { m, ctx ->
        if (m.op == "slug") swap(ctx, "Tạo tên không dấu", "Đã đổi thành tên không dấu, $READY", "Đoạn vừa copy đã là tên không dấu rồi.", LocalText::slug)
        else swap(ctx, "Bỏ dấu tiếng Việt", "Đã bỏ dấu, $READY", "Đoạn vừa copy không có dấu nào.", LocalText::noTone)
    },
    "245" to { _, ctx -> swap(ctx, "Gộp dòng", "Đã gộp thành một dòng, $READY", "Đoạn vừa copy chỉ có một dòng.", LocalText::oneLine) },
    "246" to { _, ctx -> swap(ctx, "Đánh số dòng", "Đã đánh số từng dòng, $READY", "Các dòng đã có số thứ tự rồi.", LocalText::numberLines) },
    "247" to { m, ctx -> around(m, ctx) },
    "250" to { _, ctx -> swap(ctx, "Bỏ thẻ HTML", "Đã bỏ thẻ HTML, $READY", "Đoạn vừa copy không có thẻ HTML nào.") { LocalText.noHtml(it, ::decodeHtml) } },
    "255" to { m, ctx -> color(m, ctx) },
    "256" to { m, _ -> ratio(m) },
    "257" to { m, _ -> profit(m) },
    "258" to { _, ctx -> LocalReply(LocalSums.column(LocalText.numbers(Clips.read(ctx)).ifEmpty { throw LocalError("Đoạn vừa copy không có số nào.") })) },
    "259" to { m, ctx -> inWords(m, ctx) },
    "277" to { _, ctx -> greeting(ctx) },
    "424" to { m, ctx ->
        val pair = listOf("hex", "hexb").map { LocalSums.readColor(m.args.getValue(it)) ?: throw LocalError("Mình cần hai mã màu dạng #1A73E8.") }
        LocalReply(LocalSums.contrast(pair[0], pair[1]), image = swatch(ctx, pair))
    },
)
