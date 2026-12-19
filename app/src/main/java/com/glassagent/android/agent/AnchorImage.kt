package com.glassagent.android.agent

import android.graphics.Bitmap
import android.util.Base64

/** Chuyển ảnh chụp màn hình thành ảnh xám nhỏ để làm và tìm ảnh neo. */
object AnchorImage {
    private fun luma(c: Int): Int {
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    fun gray(bmp: Bitmap): Gray {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return Gray(bmp.width, bmp.height, IntArray(px.size) { luma(px[it]) })
    }

    /** Cắt hình vuông cạnh [TemplateMatcher.ANCHOR_FRACTION] × chiều rộng quanh (x, y) rồi thu về 24×24. */
    fun capture(screen: Bitmap, x: Float, y: Float): String? {
        val side = (screen.width * TemplateMatcher.ANCHOR_FRACTION).toInt().coerceAtLeast(8)
        val left = (x - side / 2).toInt().coerceIn(0, screen.width - side)
        val top = (y - side / 2).toInt().coerceIn(0, screen.height - side)
        val crop = Bitmap.createBitmap(screen, left, top, side, side)
        val small = Bitmap.createScaledBitmap(crop, TemplateMatcher.ANCHOR_SIZE, TemplateMatcher.ANCHOR_SIZE, true)
        val g = gray(small)
        if (g.stddev() < 8.0) return null // vùng phẳng một màu, không làm neo được
        return Base64.encodeToString(g.toBytes(), Base64.NO_WRAP)
    }

    /** Tìm ảnh neo trên màn hình; trả tọa độ pixel thật hoặc null. */
    fun locate(screen: Bitmap, anchorB64: String, hintXr: Double, hintYr: Double): Pair<Float, Float>? {
        val bytes = try {
            Base64.decode(anchorB64, Base64.NO_WRAP)
        } catch (e: Exception) {
            return null
        }
        val n = TemplateMatcher.ANCHOR_SIZE
        if (bytes.size != n * n) return null
        val tpl = Gray.fromBytes(n, n, bytes)
        // Thu nhỏ màn hình để cạnh ảnh neo lúc ghi đúng bằng 24 điểm ảnh.
        val scale = n / (screen.width * TemplateMatcher.ANCHOR_FRACTION)
        val sw = (screen.width * scale).toInt().coerceAtLeast(n)
        val sh = (screen.height * scale).toInt().coerceAtLeast(n)
        val small = Bitmap.createScaledBitmap(screen, sw, sh, true)
        val g = gray(small)
        val hx = (hintXr * sw).toInt()
        val hy = (hintYr * sh).toInt()
        var m = TemplateMatcher.find(g, tpl, hx, hy, radius = (sw * 0.3).toInt())
        if (!TemplateMatcher.accept(m)) m = TemplateMatcher.find(g, tpl, step = 3)
        if (!TemplateMatcher.accept(m)) return null
        val mm = m ?: return null
        return (mm.cx / scale).toFloat() to (mm.cy / scale).toFloat()
    }
}
