package com.glassagent.android.agent.local

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

private const val SCAN_MS = 15_000L

private class Place(val name: String, val path: String)

private val PLACES = mapOf(
    "downloads" to Place("Tải xuống", "Download"), "documents" to Place("Tài liệu", "Documents"),
    "pictures" to Place("Ảnh", "Pictures"), "glassagent" to Place("GlassAgent", "Documents/GlassAgent"),
)

internal fun folderPage(path: String) = Intent(Intent.ACTION_VIEW)
    .setDataAndType(DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$path"), DocumentsContract.Document.MIME_TYPE_DIR)
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

private fun openFolder(m: LocalMatch, ctx: Context): LocalReply {
    val what = m.args.getValue("what")
    val place = PLACES[what] ?: throw LocalError("Điện thoại không có thư mục Màn hình nền như máy tính.")
    val pages = listOfNotNull(folderPage(place.path), Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).takeIf { what == "downloads" })
    if (!open(ctx, *pages.toTypedArray())) throw LocalError("Không tìm thấy ứng dụng Tệp trên máy.")
    return LocalReply("Đã mở thư mục ${place.name}.", opened = true)
}

private suspend fun tidyDownloads(ctx: Context): Plan {
    Storage.need(ctx)
    val folder = Storage.downloads()
    val groups = withContext(Dispatchers.IO) { LocalFiles.groups(folder) }
    if (groups.isEmpty()) return Plan("") { LocalReply("Thư mục Tải xuống đã gọn, không có tệp nào cần xếp lại.") }
    val detail = groups.entries.sortedByDescending { it.value.size }.joinToString(", ") { (kind, files) -> "${files.size} vào $kind" }
    return Plan("Chuyển ${groups.values.sumOf { it.size }} tệp ở thư mục Tải xuống vào các thư mục con: $detail. Không xóa tệp nào.") {
        val t = withContext(Dispatchers.IO) { LocalFiles.tidy(folder, groups) }
        Undo.push("Gom gọn thư mục Tải xuống") {
            val lost = withContext(Dispatchers.IO) { LocalFiles.back(t) }
            if (lost > 0) throw LocalError("Đã trả lại ${t.done.size - lost} tệp, còn $lost tệp không trả được vì đã bị đổi tên hoặc xóa.")
        }
        LocalReply("Đã xếp ${t.done.size} tệp trong Tải xuống vào ${groups.size} thư mục theo loại." + if (t.missed > 0) " Có ${t.missed} tệp không chuyển được nên mình để nguyên." else "")
    }
}

private suspend fun compress(ctx: Context): LocalReply = PickActivity.use(ctx, Pick.FILES) { uris ->
    val items = uris.map { uri -> Storage.nameOf(ctx, uri) to { ctx.contentResolver.openInputStream(uri) ?: throw FileNotFoundException() } }
    val name = (if (items.size == 1) items[0].first.substringBeforeLast('.') else "Tệp nén ${Storage.stamp()}") + ".zip"
    val saved = Storage.save(ctx, name, "application/zip") { LocalFiles.zip(items, it) }
    Undo.push("Nén thành zip") { saved.delete() }
    LocalReply("Đã nén ${items.size} tệp thành ${Storage.SHOWN}/$name (${LocalFiles.size(saved.size)}).")
}

private suspend fun extract(ctx: Context): LocalReply {
    Storage.need(ctx)
    val (source, target) = withContext(Dispatchers.IO) {
        val zip = Storage.downloads().listFiles().orEmpty().filter { it.isFile && it.extension.equals("zip", true) }.maxByOrNull { it.lastModified() }
            ?: throw LocalError("Không thấy tệp .zip nào trong thư mục Tải xuống.")
        zip to LocalFiles.unzip(zip)
    }
    Undo.push("Giải nén tệp vừa tải") { withContext(Dispatchers.IO) { target.deleteRecursively() } }
    val opened = open(ctx, folderPage("Download/${target.name}"))
    return LocalReply("Đã giải nén \"${source.name}\" vào Tải xuống/${target.name}", opened = opened)
}

private suspend fun biggest(ctx: Context): LocalReply = withContext(Dispatchers.IO) {
    Storage.need(ctx)
    @Suppress("DEPRECATION") val root: File = Environment.getExternalStorageDirectory()
    val (top, whole) = LocalFiles.biggest(root, System.currentTimeMillis() + SCAN_MS)
    if (top.isEmpty()) return@withContext LocalReply("Chưa thấy tệp nào trong bộ nhớ máy.")
    val big = top.filter { it.length() >= LocalFiles.BIG }
    val lines = big.ifEmpty { top.take(3) }.mapIndexed { i, f -> "${i + 1}. ${LocalFiles.size(f.length())}: ${f.path.removePrefix(root.path + "/")}" }
    LocalReply(
        (if (big.isEmpty()) "Không có tệp nào trên 500 MB. Nặng nhất là:" else "Các tệp nặng nhất trên 500 MB:") + "\n" + lines.joinToString("\n") +
            if (whole) "" else "\nMình dừng sau ${SCAN_MS / 1000} giây nên có thể còn sót.",
    )
}

/** Nhóm 3 (21 đến 30, phần làm được trên điện thoại): tệp và thư mục. */
internal val fileActions: Map<String, LocalHandler> = mapOf(
    "21" to { m, ctx -> openFolder(m, ctx) },
    "24" to { _, ctx -> compress(ctx) },
    "25" to { _, ctx -> extract(ctx) },
    "26" to { _, ctx -> biggest(ctx) },
)

internal val filePlans: Map<String, LocalPlanner> = mapOf("22" to { _, ctx -> tidyDownloads(ctx) })
