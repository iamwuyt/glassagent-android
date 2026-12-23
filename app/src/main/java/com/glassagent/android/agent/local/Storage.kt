package com.glassagent.android.agent.local

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import com.glassagent.android.ui.components.Perms
import java.io.File
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Nơi các tác vụ tại máy cất tệp chúng tạo ra: Tài liệu/GlassAgent, giống PC. */
internal object Storage {
    private const val FOLDER = "GlassAgent"
    const val SHOWN = "Tài liệu/$FOLDER"

    fun stamp(): String = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HHmmss"))

    /** Một tệp vừa tạo, xóa đi được khi hoàn tác. */
    class Saved(val size: Long, val uri: Uri, val delete: () -> Unit)

    /** [folder]: thư mục con trong Tài liệu/GlassAgent, rỗng là ngay thư mục đó. */
    fun save(ctx: Context, name: String, mime: String, folder: String = "", write: (OutputStream) -> Unit): Saved =
        if (Build.VERSION.SDK_INT >= 29) saveShared(ctx, name, mime, folder, write) else saveFile(ctx, name, folder, write)

    fun shown(folder: String, name: String) = listOf(SHOWN, folder, name).filter { it.isNotEmpty() }.joinToString("/")

    /** Tên tệp hợp lệ trên cả điện thoại lẫn Windows. */
    fun cleanName(text: String) = text.replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1f]"), " ").trim(' ', '.').take(80)

    /** Một tệp GlassAgent đã tạo. [at]: lần sửa cuối, tính bằng mili giây. */
    class Paper(val uri: Uri, val name: String, val folder: String, val at: Long) {
        val title: String get() = name.substringBeforeLast('.')
    }

    /** Các tệp trong Tài liệu/GlassAgent và thư mục con, mới sửa đứng đầu. Android 10 trở lên chỉ thấy tệp do chính GlassAgent tạo nên không cần xin quyền. */
    fun papers(ctx: Context, vararg endings: String): List<Paper> {
        val found = if (Build.VERSION.SDK_INT >= 29) sharedPapers(ctx) else filePapers()
        return found.filter { p -> endings.any { p.name.endsWith(it, ignoreCase = true) } }.sortedByDescending { it.at }
    }

    @androidx.annotation.RequiresApi(29)
    private fun sharedPapers(ctx: Context): List<Paper> {
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DATE_MODIFIED)
        val root = "${Environment.DIRECTORY_DOCUMENTS}/$FOLDER/"
        val out = ArrayList<Paper>()
        ctx.contentResolver.query(files, columns, "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("$root%"), null)?.use { c ->
            while (c.moveToNext()) {
                val folder = c.getString(2).orEmpty().removePrefix(root).trim('/')
                out += Paper(ContentUris.withAppendedId(files, c.getLong(0)), c.getString(1).orEmpty(), folder, c.getLong(3) * 1000)
            }
        }
        return out
    }

    @Suppress("DEPRECATION")
    private fun filePapers(): List<Paper> {
        val root = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), FOLDER)
        return root.walkTopDown().filter { it.isFile }.map { Paper(Uri.fromFile(it), it.name, it.parentFile!!.relativeTo(root).path, it.lastModified()) }.toList()
    }

    fun read(ctx: Context, paper: Paper): String = ctx.contentResolver.openInputStream(paper.uri)?.use { it.readBytes().decodeToString() } ?: throw LocalError("Không đọc được \"${paper.name}\".")

    /** Ghi đè một tệp chữ. */
    fun write(ctx: Context, paper: Paper, text: String) {
        (ctx.contentResolver.openOutputStream(paper.uri, "wt") ?: throw LocalError("Không ghi được \"${paper.name}\".")).use { it.write(text.toByteArray()) }
        if (paper.uri.scheme == "content") {
            ctx.contentResolver.update(paper.uri, ContentValues().apply { put(MediaStore.MediaColumns.DATE_MODIFIED, System.currentTimeMillis() / 1000) }, null, null)
        }
    }

    @androidx.annotation.RequiresApi(29)
    private fun saveShared(ctx: Context, name: String, mime: String, folder: String, write: (OutputStream) -> Unit): Saved {
        val cr = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, listOf(Environment.DIRECTORY_DOCUMENTS, FOLDER, folder).filter { it.isNotEmpty() }.joinToString("/"))
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = cr.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: throw LocalError("Không tạo được tệp trong $SHOWN.")
        try {
            val out = Counting(cr.openOutputStream(uri) ?: throw LocalError("Không ghi được tệp vào $SHOWN."))
            out.use(write)
            cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return Saved(out.count, uri) { cr.delete(uri, null, null) }
        } catch (e: Throwable) {
            runCatching { cr.delete(uri, null, null) }
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun saveFile(ctx: Context, name: String, folder: String, write: (OutputStream) -> Unit): Saved {
        need(ctx)
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "$FOLDER/$folder")
        dir.mkdirs()
        val file = LocalFiles.freeName(File(dir, name))
        try {
            file.outputStream().use(write)
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
        return Saved(file.length(), Uri.fromFile(file)) { file.delete() }
    }

    private class Counting(private val out: OutputStream) : OutputStream() {
        var count = 0L
        override fun write(b: Int) {
            out.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            count += len
        }

        override fun flush() = out.flush()
        override fun close() = out.close()
    }

    /** Quyền xem và sắp xếp tệp của cả máy. Chưa có thì mở trang cấp quyền. */
    fun need(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 30) {
            if (Environment.isExternalStorageManager()) return
            open(ctx, Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName)), Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            throw NeedsGrant("Bạn bật quyền \"Quản lý tất cả tệp\" cho GlassAgent một lần, rồi nói lại nhé.")
        }
        if (ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) return
        Perms.ask?.invoke(Manifest.permission.WRITE_EXTERNAL_STORAGE) {}
        throw LocalError("Bạn cho phép GlassAgent dùng bộ nhớ rồi nói lại nhé.")
    }

    @Suppress("DEPRECATION")
    fun downloads(): File = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

    fun nameOf(ctx: Context, uri: Uri): String {
        if (uri.scheme == "file") return uri.lastPathSegment.orEmpty()
        return runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull().orEmpty().ifEmpty { "tệp" }
    }
}
