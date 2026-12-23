package com.glassagent.android.agent.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** Đọc và ghi ảnh cho các tác vụ tại máy. */
internal object Photos {
    /** Ảnh đã xoay đúng chiều, cạnh dài không quá [edge] (0: giữ nguyên cỡ). Tệp nặng hơn [max] byte thì báo lỗi. */
    fun load(ctx: Context, uri: Uri, edge: Int, max: Int = Int.MAX_VALUE): Bitmap {
        val raw = ctx.contentResolver.openInputStream(uri)?.use { read(it, max) } ?: throw IOException()
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(raw))) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val (w, h) = fit(info.size.width, info.size.height, edge)
                d.setTargetSize(w, h)
            }
        }
        val box = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, box)
        val (w, _) = fit(box.outWidth, box.outHeight, edge)
        box.inJustDecodeBounds = false
        box.inSampleSize = Integer.highestOneBit((box.outWidth / w.coerceAtLeast(1)).coerceAtLeast(1))
        val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, box) ?: throw IOException()
        val turn = when (ExifInterface(raw.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        val (tw, _) = fit(bmp.width, bmp.height, edge)
        val k = tw.toFloat() / bmp.width
        return if (k == 1f && turn == 0f) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postScale(k, k); postRotate(turn) }, true)
    }

    private fun read(from: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val part = ByteArray(64 * 1024)
        while (true) {
            val n = from.read(part)
            if (n < 0) return out.toByteArray()
            if (out.size() > max - n) throw IOException()
            out.write(part, 0, n)
        }
    }

    /** Cỡ tệp, 0 nếu hệ thống không nói. */
    fun bytes(ctx: Context, uri: Uri): Long = runCatching { ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull()?.coerceAtLeast(0) ?: 0

    fun fit(w: Int, h: Int, edge: Int): Pair<Int, Int> {
        val long = maxOf(w, h)
        if (edge <= 0 || long <= edge) return w to h
        val k = edge.toDouble() / long
        return (w * k).roundToInt().coerceAtLeast(1) to (h * k).roundToInt().coerceAtLeast(1)
    }

    /** JPEG không có nền trong suốt nên lót nền trắng. */
    fun writeJpeg(bmp: Bitmap, out: OutputStream, quality: Int = 88) {
        val flat = if (!bmp.hasAlpha()) bmp else Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888).also {
            Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(bmp, 0f, 0f, null) }
        }
        flat.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (flat !== bmp) flat.recycle()
    }

    @Suppress("DEPRECATION")
    fun write(bmp: Bitmap, kind: String, out: OutputStream, quality: Int = 88) = when (kind) {
        "png" -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out).let { }
        "webp" -> bmp.compress(if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP, 88, out).let { }
        else -> writeJpeg(bmp, out, quality)
    }
}
