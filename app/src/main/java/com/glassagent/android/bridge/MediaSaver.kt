package com.glassagent.android.bridge

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.io.File
import java.io.OutputStream

/** Một tệp đang ghi vào thư viện ảnh; chỉ hiện trong Thư viện sau [commit]. */
interface MediaSink {
    val out: OutputStream
    fun commit(): Uri?
    fun abort()
}

/** Lưu ảnh vào Pictures/GlassAgent, video vào Movies/GlassAgent để hiện ngay trong app Thư viện. */
object MediaSaver {
    private const val FOLDER = "GlassAgent"

    /** Android 8–9 cần quyền ghi bộ nhớ; từ Android 10 lưu ảnh của chính app không cần quyền. */
    fun needsPermission(ctx: Context): Boolean = Build.VERSION.SDK_INT < 29 &&
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED

    fun open(ctx: Context, name: String, mime: String): MediaSink {
        if (needsPermission(ctx)) throw SaveFailedException("Chưa có quyền lưu ảnh. Mở mục Kết nối PC LAN và bấm Cấp quyền lưu ảnh.")
        return if (Build.VERSION.SDK_INT >= 29) openMediaStore(ctx, name, mime) else openFile(ctx, name, mime)
    }

    @androidx.annotation.RequiresApi(29)
    private fun openMediaStore(ctx: Context, name: String, mime: String): MediaSink {
        val video = mime.startsWith("video/")
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val table = if (video) MediaStore.Video.Media.getContentUri(volume) else MediaStore.Images.Media.getContentUri(volume)
        val dir = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        val cr = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/$FOLDER")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = cr.insert(table, values) ?: throw SaveFailedException("Không tạo được tệp trong Thư viện ảnh")
        val stream = try {
            cr.openOutputStream(uri) ?: throw SaveFailedException("Không mở được tệp trong Thư viện ảnh")
        } catch (e: Exception) {
            cr.delete(uri, null, null)
            throw e
        }
        return object : MediaSink {
            override val out = stream
            override fun commit(): Uri {
                stream.close()
                cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                return uri
            }

            override fun abort() {
                runCatching { stream.close() }
                runCatching { cr.delete(uri, null, null) }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun openFile(ctx: Context, name: String, mime: String): MediaSink {
        val type = if (mime.startsWith("video/")) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        val dir = File(Environment.getExternalStoragePublicDirectory(type), FOLDER)
        dir.mkdirs()
        val part = File.createTempFile("nhan", ".part", dir)
        val stream = part.outputStream()
        return object : MediaSink {
            override val out = stream
            override fun commit(): Uri? {
                stream.close()
                val target = uniqueFile(dir, name)
                if (!part.renameTo(target)) throw SaveFailedException("Không lưu được ${target.name}")
                var uri: Uri? = null
                val scanned = java.util.concurrent.CountDownLatch(1)
                MediaScannerConnection.scanFile(ctx, arrayOf(target.path), arrayOf(mime)) { _, u ->
                    uri = u
                    scanned.countDown()
                }
                scanned.await(5, java.util.concurrent.TimeUnit.SECONDS)
                return uri
            }

            override fun abort() {
                runCatching { stream.close() }
                part.delete()
            }
        }
    }

    fun uniqueFile(dir: File, name: String): File {
        val f = File(name)
        val ext = if (f.extension.isEmpty()) "" else "." + f.extension
        return generateSequence(0) { it + 1 }
            .map { i -> File(dir, if (i == 0) name else "${f.nameWithoutExtension} ($i)$ext") }
            .first { !it.exists() }
    }
}
