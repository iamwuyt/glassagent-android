package com.glassagent.android.agent.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import com.glassagent.android.bridge.MediaSaver
import kotlin.math.roundToInt

private const val GRID_EDGE = 1200
private const val GRID_GAP = 16

/** Vùng che theo phần của ảnh: trái, trên, phải, dưới. Cùng bảng với images.py và iPhone. */
internal val SPOTS = mapOf(
    "tl" to listOf(0f, 0f, .5f, .34f), "tr" to listOf(.5f, 0f, 1f, .34f), "bl" to listOf(0f, .66f, .5f, 1f), "br" to listOf(.5f, .66f, 1f, 1f),
    "top" to listOf(0f, 0f, 1f, .5f), "bottom" to listOf(0f, .5f, 1f, 1f), "left" to listOf(0f, 0f, .5f, 1f), "right" to listOf(.5f, 0f, 1f, 1f), "mid" to listOf(.2f, .25f, .8f, .75f),
)
internal val SPOT_NAMES = mapOf(
    "tl" to "góc trên bên trái", "tr" to "góc trên bên phải", "bl" to "góc dưới bên trái", "br" to "góc dưới bên phải",
    "top" to "nửa trên", "bottom" to "nửa dưới", "left" to "nửa trái", "right" to "nửa phải", "mid" to "phần giữa",
)

private val TURNS = mapOf("90" to "xoay 90° sang phải", "270" to "xoay 90° sang trái", "180" to "xoay 180°", "flip" to "lật gương", "upside" to "lật dọc")

internal object Edits {
    fun turn(bmp: Bitmap, how: String): Bitmap = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply {
        when (how) {
            "flip" -> postScale(-1f, 1f)
            "upside" -> postScale(1f, -1f)
            else -> postRotate(how.toFloat())
        }
    }, true)

    /** Phần giữa lớn nhất có tỷ lệ [wide]:[high]. */
    fun middle(bmp: Bitmap, wide: Int, high: Int): Bitmap {
        val w = minOf(bmp.width, (bmp.height.toLong() * wide / high).toInt()).coerceAtLeast(1)
        val h = minOf(bmp.height, (bmp.width.toLong() * high / wide).toInt()).coerceAtLeast(1)
        return Bitmap.createBitmap(bmp, (bmp.width - w) / 2, (bmp.height - h) / 2, w, h)
    }

    private fun blank(like: Bitmap) = Bitmap.createBitmap(like.width, like.height, Bitmap.Config.ARGB_8888).apply { setHasAlpha(like.hasAlpha()) }

    fun gray(bmp: Bitmap): Bitmap = blank(bmp).also {
        Canvas(it).drawBitmap(bmp, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) })
    }

    /** Thu vùng cần che về vài ô màu rồi phóng lại, nên không dựng lại được chữ bên dưới. */
    fun hide(bmp: Bitmap, spot: String): Bitmap {
        val (l, t, r, b) = SPOTS.getValue(spot)
        val box = Rect((bmp.width * l).toInt(), (bmp.height * t).toInt(), (bmp.width * r).roundToInt().coerceAtLeast(1), (bmp.height * b).roundToInt().coerceAtLeast(1))
        val cell = maxOf(24, maxOf(bmp.width, bmp.height) / 24)
        val nx = (box.width() / cell).coerceAtLeast(1)
        val ny = (box.height() / cell).coerceAtLeast(1)
        // Màu trung bình thật của từng ô, vì createScaledBitmap thu nhỏ nhiều lần sẽ bỏ sót điểm ảnh.
        val sums = Array(nx * ny) { LongArray(4) }
        val row = IntArray(box.width())
        for (y in 0 until box.height()) {
            bmp.getPixels(row, 0, box.width(), box.left, box.top + y, box.width(), 1)
            val line = (y * ny / box.height()) * nx
            for (x in row.indices) {
                val s = sums[line + x * nx / box.width()]
                s[0] += Color.red(row[x]).toLong()
                s[1] += Color.green(row[x]).toLong()
                s[2] += Color.blue(row[x]).toLong()
                s[3]++
            }
        }
        val small = Bitmap.createBitmap(IntArray(nx * ny) { i -> sums[i].let { Color.rgb((it[0] / it[3]).toInt(), (it[1] / it[3]).toInt(), (it[2] / it[3]).toInt()) } }, nx, ny, Bitmap.Config.ARGB_8888)
        return blank(bmp).also {
            Canvas(it).apply {
                drawBitmap(bmp, 0f, 0f, null)
                drawBitmap(small, null, box, Paint(Paint.FILTER_BITMAP_FLAG))
            }
        }
    }

    fun grid(four: List<Bitmap>): Bitmap {
        val shape = four[0].width.toDouble() / four[0].height
        val w = if (shape >= 1) GRID_EDGE else (GRID_EDGE * shape).roundToInt().coerceAtLeast(1)
        val h = if (shape >= 1) (GRID_EDGE / shape).roundToInt().coerceAtLeast(1) else GRID_EDGE
        return Bitmap.createBitmap(w * 2 + GRID_GAP * 3, h * 2 + GRID_GAP * 3, Bitmap.Config.ARGB_8888).also { sheet ->
            val c = Canvas(sheet).apply { drawColor(Color.WHITE) }
            four.forEachIndexed { i, bmp ->
                val x = GRID_GAP + i % 2 * (w + GRID_GAP)
                val y = GRID_GAP + i / 2 * (h + GRID_GAP)
                c.drawBitmap(middle(bmp, w, h), null, Rect(x, y, x + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
            }
        }
    }
}

private suspend fun many(ctx: Context, label: String, tail: String, done: (Int) -> String, change: (Bitmap) -> Bitmap): LocalReply {
    val (n, missed) = convert(ctx, label, 0, "", tail, change = change)
    return LocalReply("${done(n)}, để ở Ảnh/GlassAgent. Ảnh gốc giữ nguyên.${unread(missed)}")
}

private suspend fun blur(m: LocalMatch, ctx: Context): LocalReply {
    val spot = m.args["spot"] ?: throw LocalError("Bạn nói rõ chỗ cần che, ví dụ: \"làm mờ góc trên bên phải ảnh\" hoặc \"làm mờ phần dưới ảnh\".")
    val said = many(ctx, "Làm mờ ảnh", " đã che", { "Đã che ${SPOT_NAMES[spot]} của $it ảnh" }) { Edits.hide(it, spot) }
    return LocalReply("${said.text} Bạn xem lại đã che hết chưa rồi hãy gửi nhé.")
}

private suspend fun four(ctx: Context): LocalReply = PickActivity.use(ctx, Pick.IMAGES) { uris ->
    if (uris.size != 4) throw LocalError("Bạn chọn đúng 4 ảnh để ghép lưới 2x2 nhé, vừa rồi là ${uris.size}.")
    val sheet = Edits.grid(uris.map { Photos.load(ctx, it, GRID_EDGE * 2) })
    val name = "Ảnh lưới ${Storage.stamp()}.jpg"
    val sink = MediaSaver.open(ctx, name, "image/jpeg")
    try {
        Photos.writeJpeg(sheet, sink.out, 92)
        sink.commit()?.let { made -> Undo.push("Ghép ảnh lưới") { ctx.contentResolver.delete(made, null, null) } }
    } catch (e: Throwable) {
        sink.abort()
        throw e
    }
    LocalReply("Đã ghép 4 ảnh thành lưới 2x2: Ảnh/GlassAgent/$name")
}

/** Nhóm 13: sửa ảnh. Luôn làm ra ảnh mới, ảnh gốc giữ nguyên. */
internal val photoActions: Map<String, LocalHandler> = mapOf(
    // Ghi lại điểm ảnh thôi nên vị trí, tên máy và mọi thông tin ẩn không đi theo.
    "121" to { _, ctx -> many(ctx, "Xóa thông tin ẩn", " sạch", { "Đã xóa vị trí, tên máy và mọi thông tin ẩn trong $it ảnh" }) { it } },
    "122" to { m, ctx -> many(ctx, "Xoay hoặc lật ảnh", " ${TURNS[m.op]}", { "Đã ${TURNS[m.op]} $it ảnh" }) { Edits.turn(it, m.op) } },
    "124" to { m, ctx ->
        val (w, h) = m.op.split(":").map { it.toInt() }
        many(ctx, "Cắt ảnh", " ${w}x$h", { "Đã cắt $it ảnh theo tỷ lệ ${m.op}, lấy phần giữa" }) { Edits.middle(it, w, h) }
    },
    "126" to { _, ctx -> many(ctx, "Đổi ảnh đen trắng", " đen trắng", { "Đã đổi $it ảnh sang đen trắng" }, Edits::gray) },
    "127" to { m, ctx -> blur(m, ctx) },
    "129" to { _, ctx -> four(ctx) },
)
