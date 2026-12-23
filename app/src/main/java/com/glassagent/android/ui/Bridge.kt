package com.glassagent.android.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream

/** Cầu nối giữa Compose và các launcher do MainActivity đăng ký. */
object Pickers {
    var pickImage: ((Uri?) -> Unit) -> Unit = { it(null) }
    /** Lưới ảnh của Android: dễ chọn nhưng hệ thống chỉ cho khoảng 100 tệp mỗi lần. */
    var pickMedia: ((List<Uri>) -> Unit) -> Unit = { it(emptyList()) }

    /** Trình chọn tệp: không giới hạn số lượng, có "Chọn tất cả" trong từng album. */
    var pickManyMedia: ((List<Uri>) -> Unit) -> Unit = { it(emptyList()) }
    /** Một tệp bất kỳ để đính kèm vào câu hỏi. */
    var pickFile: ((Uri?) -> Unit) -> Unit = { it(null) }
    var importText: ((String?) -> Unit) -> Unit = { it(null) }
    var exportText: (String, String, String) -> Unit = { _, _, _ -> }
    var scanQr: ((String?) -> Unit) -> Unit = { it(null) }
    var requestOverlay: () -> Unit = {}
    var openAccessibility: () -> Unit = {}
    var requestNotifications: () -> Unit = {}
    var requestAllFiles: () -> Unit = {}
    var requestExactAlarm: () -> Unit = {}
}

object ImageUtil {
    /** Đọc ảnh từ Uri, thu nhỏ cạnh dài tối đa 1280 và trả về JPEG base64. */
    fun uriToBase64(ctx: Context, uri: Uri, maxSide: Int = 1280): String? = try {
        val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return null
        val scale = maxSide.toFloat() / maxOf(bmp.width, bmp.height)
        val out = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val bos = ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.JPEG, 82, bos)
        Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
    } catch (e: Exception) {
        null
    }
}
