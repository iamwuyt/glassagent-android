package com.glassagent.android.agent.local

import android.content.Context
import android.content.Intent
import com.glassagent.android.agent.local.LocalMath.fold
import com.glassagent.android.data.AppState
import java.time.Instant
import java.time.ZoneId

private const val NOTES = "Ghi chú"
private const val MAX_PIN = 120
private val TAGS = mapOf("quan-trong" to "Quan trọng", "y-tuong" to "Ý tưởng")
private val UNDONE = Regex("\\s*[-*] \\[ \\] *(\\S.*)")

private fun all(ctx: Context) = Storage.papers(ctx, ".md", ".txt")

private fun need(ctx: Context) = all(ctx).ifEmpty { throw LocalError("Bạn chưa có ghi chú nào. Nói \"thêm vào ghi chú hôm nay\" rồi tới nội dung nhé.") }

private fun todayName() = "${now().toLocalDate()}.md"

private fun head() = now().let { "# Ghi chú %02d/%02d/%d\n\n".format(it.dayOfMonth, it.monthValue, it.year) }

private fun todayNote(ctx: Context) = all(ctx).firstOrNull { it.folder == NOTES && it.name == todayName() }

/** Thêm chữ vào cuối tệp. Hoàn tác chỉ trả lại khi tệp chưa bị sửa thêm. */
private fun append(ctx: Context, label: String, paper: Storage.Paper, more: String) {
    val before = Storage.read(ctx, paper)
    val after = before + more
    Storage.write(ctx, paper, after)
    Undo.push(label) {
        if (Storage.read(ctx, paper) != after) throw LocalError("\"${paper.title}\" đã được sửa thêm nên mình không tự trả lại.")
        Storage.write(ctx, paper, before)
    }
}

private fun createToday(ctx: Context, label: String, body: String) {
    val saved = Storage.save(ctx, todayName(), "text/markdown", NOTES) { it.write((head() + body).toByteArray()) }
    Undo.push(label) { saved.delete() }
}

/** Mở bằng ứng dụng đọc chữ của máy. Máy không có thì hiện luôn nội dung trong khung chat. */
private fun show(ctx: Context, paper: Storage.Paper, said: String): LocalReply {
    val page = Intent(Intent.ACTION_VIEW).setDataAndType(paper.uri, "text/plain").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    if (paper.uri.scheme == "content" && open(ctx, page)) return LocalReply("Đã mở $said", opened = true)
    return LocalReply("${said.replaceFirstChar { it.uppercase() }}\n\n${Storage.read(ctx, paper).trim().take(4000)}")
}

private fun openToday(ctx: Context): LocalReply {
    if (todayNote(ctx) == null) createToday(ctx, "Tạo ghi chú hôm nay", "")
    val paper = todayNote(ctx) ?: throw LocalError("Chưa mở được ghi chú hôm nay.")
    return show(ctx, paper, "ghi chú hôm nay: ${Storage.shown(NOTES, paper.name)}")
}

private fun add(m: LocalMatch, ctx: Context): LocalReply {
    val text = m.args.getValue("text")
    val line = "- %02d:%02d %s\n".format(now().hour, now().minute, text)
    val label = "Thêm vào ghi chú hôm nay"
    todayNote(ctx)?.let { append(ctx, label, it, line) } ?: createToday(ctx, label, line)
    return LocalReply("Đã ghi vào ghi chú hôm nay: $text")
}

private fun search(m: LocalMatch, ctx: Context): LocalReply {
    val text = m.args.getValue("text")
    val want = fold(text)
    val hits = need(ctx).flatMap { p -> Storage.read(ctx, p).lines().filter { want in fold(it) }.map { "${p.title}: ${LocalText.short(it.trimStart('-', '#', ' '), 120)}" } }
    if (hits.isEmpty()) return LocalReply("Không ghi chú nào có \"$text\".")
    return LocalReply("Có ${hits.size} chỗ nhắc tới \"$text\":\n" + DayBook.listed(hits.take(12)) + if (hits.size > 12) "\nvà ${hits.size - 12} chỗ nữa." else "")
}

private fun unfinished(ctx: Context): LocalReply {
    val left = need(ctx).flatMap { p -> Storage.read(ctx, p).lines().mapNotNull { UNDONE.matchEntire(it)?.groupValues?.get(1)?.trim() }.map { "$it (${p.title})" } }
    if (left.isEmpty()) return LocalReply("Không còn việc nào chưa xong trong ghi chú. Mình tìm các dòng bắt đầu bằng \"- [ ]\".")
    return LocalReply("Còn ${left.size} việc chưa xong trong ghi chú:\n" + DayBook.listed(left.take(20)))
}

private fun tag(m: LocalMatch, ctx: Context): LocalReply {
    val paper = need(ctx)[0]
    val mark = "#${m.args.getValue("tag")}"
    val name = TAGS.getValue(m.args.getValue("tag"))
    if (mark in Storage.read(ctx, paper)) return LocalReply("\"${paper.title}\" đã có thẻ $name rồi.")
    append(ctx, "Gắn thẻ ghi chú", paper, "\n$mark\n")
    return LocalReply("Đã gắn thẻ $name cho \"${paper.title}\".")
}

private fun openLast(ctx: Context): LocalReply {
    val paper = need(ctx)[0]
    val at = Instant.ofEpochMilli(paper.at).atZone(ZoneId.systemDefault())
    return show(ctx, paper, "\"${paper.title}\", sửa lần cuối lúc %02d:%02d %02d/%02d.".format(at.hour, at.minute, at.dayOfMonth, at.monthValue))
}

private fun pin(m: LocalMatch): LocalReply {
    val words = if (m.op == "off") "" else m.args.getValue("text").take(MAX_PIN)
    val before = AppState.miniNote.value
    if (words.isEmpty() && before.isEmpty()) return LocalReply("Mini-Bar đang không ghim gì.")
    AppState.miniNote.set(words)
    Undo.push("Ghim ghi chú") { AppState.miniNote.set(before) }
    return LocalReply(if (words.isEmpty()) "Đã bỏ ghim ghi chú trên Mini-Bar." else "Đã ghim lên Mini-Bar: $words")
}

/** Nhóm 33: ghi chú hằng ngày. Mỗi ghi chú là một tệp .md trong Tài liệu/GlassAgent/Ghi chú. */
internal val noteActions: Map<String, LocalHandler> = mapOf(
    "321" to { _, ctx -> openToday(ctx) },
    "322" to { m, ctx -> add(m, ctx) },
    "323" to { m, ctx -> search(m, ctx) },
    "324" to { _, ctx -> unfinished(ctx) },
    "325" to { m, ctx -> tag(m, ctx) },
    "326" to { _, ctx -> openLast(ctx) },
    "330" to { m, _ -> pin(m) },
)
