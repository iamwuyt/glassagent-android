package com.glassagent.android.agent.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import com.glassagent.android.bridge.MediaSaver
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.bridge.PcFiles
import com.glassagent.android.bridge.Peer
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val SCAN_EDGE = 2600
private const val PAIR_HIGH = 1600
private const val LIGHT_QUALITY = 74
private const val RED = 0xFFFF3B30.toInt()

/** Vẽ và đo ảnh, không cần màn hình nên kiểm thử được. Cùng công thức với pictures.py và capture.py trên PC. */
internal object Draws {
    private fun copy(bmp: Bitmap) = bmp.copy(Bitmap.Config.ARGB_8888, true)

    private fun bold(size: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textSize = size
        color = Color.WHITE
    }

    /** Hai ảnh cùng chiều cao đặt cạnh nhau, có nhãn Trước và Sau. */
    fun pair(two: List<Bitmap>): Bitmap {
        val high = minOf(PAIR_HIGH, two.minOf { it.height })
        val wide = two.map { (it.width * high / it.height).coerceAtLeast(1) }
        val gap = maxOf(6, high / 100)
        val size = maxOf(16f, high / 22f)
        return Bitmap.createBitmap(wide.sum() + gap, high, Bitmap.Config.ARGB_8888).also { sheet ->
            val c = Canvas(sheet).apply { drawColor(Color.WHITE) }
            val pen = bold(size)
            var left = 0f
            two.forEachIndexed { i, bmp ->
                c.drawBitmap(bmp, null, RectF(left, 0f, left + wide[i], high.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
                val word = if (i == 0) "Trước" else "Sau"
                c.drawRoundRect(RectF(left + size / 2, size / 2, left + size * 1.5f + pen.measureText(word), size * 2.2f), size / 2, size / 2, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF141820.toInt() })
                c.drawText(word, left + size, size * 1.35f - (pen.ascent() + pen.descent()) / 2, pen)
                left += wide[i] + gap
            }
        }
    }

    /** Giấy trắng, chữ đậm: trừ nền sáng tối quanh từng chỗ rồi tăng tương phản. */
    fun scanned(bmp: Bitmap): Bitmap {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }
        for (i in px.indices) px[i] = (Color.red(px[i]) * 299 + Color.green(px[i]) * 587 + Color.blue(px[i]) * 114) / 1000
        // Màu giấy: chỗ sáng nhất trong từng ô, rồi nội suy giữa các ô cho mượt.
        val cell = maxOf(8, maxOf(w, h) / 48)
        val nx = (w + cell - 1) / cell
        val ny = (h + cell - 1) / cell
        val top = IntArray(nx * ny)
        for (y in 0 until h) for (x in 0 until w) {
            val at = y / cell * nx + x / cell
            if (px[y * w + x] > top[at]) top[at] = px[y * w + x]
        }
        fun paper(cx: Int, cy: Int) = top[cy.coerceIn(0, ny - 1) * nx + cx.coerceIn(0, nx - 1)]
        for (y in 0 until h) {
            val fy = (y + 0.5f) / cell - 0.5f
            val y0 = kotlin.math.floor(fy).toInt()
            val v = fy - y0
            for (x in 0 until w) {
                val fx = (x + 0.5f) / cell - 0.5f
                val x0 = kotlin.math.floor(fx).toInt()
                val u = fx - x0
                val light = (paper(x0, y0) * (1 - u) + paper(x0 + 1, y0) * u) * (1 - v) + (paper(x0, y0 + 1) * (1 - u) + paper(x0 + 1, y0 + 1) * u) * v
                val flat = 255 - (light - px[y * w + x]).coerceAtLeast(0f)
                val tone = ((flat - 90) * 255 / 125).toInt().coerceIn(0, 255)
                px[y * w + x] = Color.rgb(tone, tone, tone)
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }
    }

    /** Các màu chiếm nhiều diện tích nhất, bỏ những màu gần như trùng nhau. */
    fun palette(bmp: Bitmap, count: Int = 5): List<Int> {
        val (w, h) = Photos.fit(bmp.width, bmp.height, 200)
        val small = Bitmap.createScaledBitmap(bmp, w, h, true)
        val bins = HashMap<Int, LongArray>()
        for (y in 0 until h) for (x in 0 until w) {
            val c = small.getPixel(x, y)
            val sum = bins.getOrPut((Color.red(c) shr 5 shl 6) or (Color.green(c) shr 5 shl 3) or (Color.blue(c) shr 5)) { LongArray(4) }
            sum[0] += Color.red(c).toLong()
            sum[1] += Color.green(c).toLong()
            sum[2] += Color.blue(c).toLong()
            sum[3]++
        }
        val out = ArrayList<Int>()
        for (s in bins.values.sortedByDescending { it[3] }) {
            val c = Color.rgb((s[0] / s[3]).toInt(), (s[1] / s[3]).toInt(), (s[2] / s[3]).toInt())
            if (out.all { abs(Color.red(it) - Color.red(c)) + abs(Color.green(it) - Color.green(c)) + abs(Color.blue(it) - Color.blue(c)) > 48 }) out += c
            if (out.size == count) break
        }
        return out
    }

    /** Chữ trắng viền tối ở góc dưới bên phải. */
    fun stamp(bmp: Bitmap, words: String): Bitmap = copy(bmp).also {
        var size = maxOf(12f, minOf(it.width, it.height) / 22f)
        val pen = bold(size).apply { textAlign = Paint.Align.RIGHT }
        if (pen.measureText(words) > it.width * 0.9f) {
            size = maxOf(8f, size * it.width * 0.9f / pen.measureText(words))
            pen.textSize = size
        }
        val c = Canvas(it)
        val x = it.width - size * 0.8f
        val y = it.height - size * 0.8f
        c.drawText(words, x, y, Paint(pen).apply { style = Paint.Style.STROKE; strokeWidth = maxOf(2f, size / 7); color = 0x78000000 })
        c.drawText(words, x, y, pen)
    }

    /** Khoanh tròn một vùng, hoặc vẽ mũi tên từ phía giữa ảnh chỉ vào vùng đó. */
    fun mark(bmp: Bitmap, spot: String, how: String): Bitmap = copy(bmp).also {
        val c = Canvas(it)
        val line = maxOf(3f, minOf(it.width, it.height) / 130f)
        val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = RED; style = Paint.Style.STROKE; strokeWidth = line }
        val (l, t, r, b) = SPOTS.getValue(spot)
        val x = (l + r) / 2 * it.width
        val y = (t + b) / 2 * it.height
        if (how == "circle") {
            val rx = (r - l) * it.width * 0.42f
            val ry = (b - t) * it.height * 0.42f
            c.drawOval(RectF(x - rx, y - ry, x + rx, y + ry), pen)
            return@also
        }
        val far = hypot(it.width / 2f - x, it.height / 2f - y)
        val dx = if (far > line) (it.width / 2f - x) / far else 0.7071f
        val dy = if (far > line) (it.height / 2f - y) / far else 0.7071f
        val head = line * 5
        val long = minOf(it.width, it.height) * 0.3f
        c.drawLine(x + dx * long, y + dy * long, x + dx * head * 0.8f, y + dy * head * 0.8f, pen)
        c.drawPath(Path().apply {
            moveTo(x, y)
            lineTo(x + dx * head + dy * head * 0.55f, y + dy * head - dx * head * 0.55f)
            lineTo(x + dx * head - dy * head * 0.55f, y + dy * head + dx * head * 0.55f)
            close()
        }, Paint(pen).apply { style = Paint.Style.FILL })
    }
}

/** Ghi một ảnh mới vào thư viện, trả về nơi lưu. */
internal fun keepPicture(ctx: Context, label: String, bmp: Bitmap, name: String): String {
    val png = name.endsWith(".png")
    val sink = MediaSaver.open(ctx, name, if (png) "image/png" else "image/jpeg")
    try {
        Photos.write(bmp, if (png) "png" else "jpg", sink.out, 92)
        sink.commit()?.let { made -> Undo.push(label) { ctx.contentResolver.delete(made, null, null) } }
    } catch (e: Throwable) {
        sink.abort()
        throw e
    }
    return "Ảnh/GlassAgent/$name"
}

private fun rgb(c: Int) = listOf(Color.red(c), Color.green(c), Color.blue(c))

private fun stem(ctx: Context, uri: Uri) = Storage.nameOf(ctx, uri).substringBeforeLast('.').take(80)

private suspend fun lighter(ctx: Context): LocalReply {
    var old = 0L
    var new = 0L
    val (n, missed) = convert(ctx, "Nén ảnh", 0, "jpg", " nén", LIGHT_QUALITY, wrote = { a, b -> old += a; new += b })
    if (old > 0 && new >= old * 0.95) {
        val steps = Undo.snapshot()
        steps.last().back?.invoke()
        Undo.restore(steps.dropLast(1))
        return LocalReply("Các ảnh này đã nhẹ sẵn, nén thêm chỉ làm giảm chất lượng nên mình không giữ bản nén.")
    }
    return LocalReply("Đã nén $n ảnh" + (if (old > 0) " từ ${LocalFiles.size(old)} còn ${LocalFiles.size(new)}" else "") + ", cỡ ảnh không đổi, để ở Ảnh/GlassAgent. Ảnh gốc giữ nguyên.${unread(missed)}")
}

private suspend fun beforeAfter(ctx: Context): LocalReply = PickActivity.use(ctx, Pick.IMAGES) { uris ->
    if (uris.size != 2) throw LocalError("Bạn chọn đúng 2 ảnh nhé, vừa rồi là ${uris.size}.")
    val sheet = Draws.pair(uris.map { Photos.load(ctx, it, PAIR_HIGH * 2) })
    LocalReply("Đã ghép hai ảnh theo thứ tự bạn chọn, ảnh đầu là Trước: ${keepPicture(ctx, "Ghép ảnh trước và sau", sheet, "Trước và sau ${Storage.stamp()}.jpg")}")
}

private suspend fun measure(ctx: Context): LocalReply = PickActivity.use(ctx, Pick.IMAGES) { uris ->
    LocalReply(uris.take(20).joinToString("\n") { uri ->
        val bmp = Photos.load(ctx, uri, 0)
        val size = Photos.bytes(ctx, uri)
        "\"${Storage.nameOf(ctx, uri)}\": ${bmp.width} x ${bmp.height} điểm ảnh" + (if (size > 0) ", ${LocalFiles.size(size)}." else ".")
    })
}

private suspend fun palette(ctx: Context): LocalReply = PickActivity.use(ctx, Pick.IMAGES) { uris ->
    val found = Draws.palette(Photos.load(ctx, uris[0], 800))
    val codes = found.joinToString(", ") { "#%06X".format(it and 0xFFFFFF) }
    Clips.write(ctx, codes, "Lấy bảng màu")
    LocalReply("${found.size} màu chính của \"${Storage.nameOf(ctx, uris[0])}\": $codes. Đã chép vào clipboard.", image = swatch(ctx, found.map(::rgb)))
}

private fun solid(m: LocalMatch, ctx: Context): LocalReply {
    val code = m.args.getValue("hex").uppercase()
    val screen = ctx.resources.displayMetrics
    val bmp = Bitmap.createBitmap(screen.widthPixels, screen.heightPixels, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.parseColor("#$code")) }
    val where = keepPicture(ctx, "Tạo ảnh một màu", bmp, "Nền $code.png")
    return LocalReply("Đã tạo ảnh nền #$code vừa màn hình này (${bmp.width}x${bmp.height}): $where", image = swatch(ctx, listOf(rgb(Color.parseColor("#$code")))))
}

/** Lúc ảnh được chụp; trình chọn không cho biết thì null. */
private fun takenAt(ctx: Context, uri: Uri): LocalDateTime? {
    fun ask(column: String) = runCatching { ctx.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else 0L } }.getOrNull() ?: 0L
    val ms = listOf("date_taken_ms", "datetaken", "last_modified").firstNotNullOfOrNull { column -> ask(column).takeIf { it > 0 } } ?: return null
    return Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDateTime()
}

private suspend fun dated(ctx: Context): LocalReply = PickActivity.use(ctx, Pick.IMAGES) { uris ->
    val at = takenAt(ctx, uris[0])
    val words = (at ?: now()).format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss"))
    val where = keepPicture(ctx, "Đóng dấu ngày giờ", Draws.stamp(Photos.load(ctx, uris[0], 0), words), "${stem(ctx, uris[0])} có giờ.jpg")
    LocalReply("Đã đóng dấu $words (${if (at != null) "giờ chụp" else "giờ hiện tại, vì ảnh không ghi giờ chụp"}) lên góc dưới bên phải, lưu thành $where")
}

private suspend fun pointOut(m: LocalMatch, ctx: Context): LocalReply = PickActivity.use(ctx, Pick.IMAGES) { uris ->
    val spot = m.args.getValue("spot")
    val where = keepPicture(ctx, "Vẽ lên ảnh chụp", Draws.mark(Photos.load(ctx, uris[0], 0), spot, m.op), "${stem(ctx, uris[0])} đánh dấu.jpg")
    LocalReply("Đã ${if (m.op == "circle") "khoanh tròn" else "vẽ mũi tên vào"} ${SPOT_NAMES[spot]} của ảnh, lưu thành $where")
}

/** Đọc chữ trong ảnh bằng bộ nhận dạng chạy trên máy của Google. Thay được khi kiểm thử. */
internal var readWords: suspend (Bitmap) -> List<String> = { bmp ->
    val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try {
        suspendCancellableCoroutine { cont ->
            reader.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { found -> cont.resume(found.textBlocks.flatMap { b -> b.lines.map { it.text } }) }
                .addOnFailureListener { cont.resumeWithException(LocalError("Bộ đọc chữ chưa sẵn sàng. Máy cần Dịch vụ Google Play và tải bộ đọc một lần khi có mạng, bạn thử lại sau một phút nhé.")) }
        }
    } finally {
        reader.close()
    }
}

private suspend fun readText(ctx: Context): LocalReply = PickActivity.use(ctx, Pick.IMAGES) { uris -> Photos.load(ctx, uris[0], 3000) }.let { bmp ->
    val lines = readWords(bmp).map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.isEmpty()) return LocalReply("Không thấy chữ nào trong ảnh.")
    Clips.write(ctx, lines.joinToString("\n"), "Lấy chữ trong ảnh")
    LocalReply("Đã chép ${lines.size} dòng chữ từ ảnh:\n" + lines.take(12).joinToString("\n") + if (lines.size > 12) "\n…" else "")
}

private fun sendShot(ctx: Context): LocalReply {
    needPc()
    needPhotos(ctx)
    val shot = lastPhoto(ctx, screen = true) ?: throw LocalError("Chưa có ảnh chụp màn hình nào trong máy.")
    PcFiles.send(ctx, listOf(shot))
    return LocalReply("Đang gửi ảnh chụp màn hình gần nhất sang máy tính.")
}

/** Gửi các tệp vừa chọn tới máy tính, và nhờ máy tính chuyển tới các điện thoại khác đang nối. */
private suspend fun sendEverywhere(ctx: Context): LocalReply {
    needPc()
    return PickActivity.use(ctx, Pick.FILES, keep = true) { uris ->
        val others = PcBridge.peers.filter { it.id != Peer.PC && it.can("files") }
        PcFiles.send(ctx, uris)
        others.forEach { PcFiles.send(ctx, uris, it.id, it.name) }
        LocalReply("Đang gửi ${uris.size} tệp sang " + (listOf(PcBridge.pcName.ifBlank { "máy tính" }) + others.map { it.name }).joinToString(", ") + ".")
    }
}

/** Nhóm 32 và 46: ảnh, ảnh chụp màn hình. Luôn làm ra ảnh mới, ảnh gốc giữ nguyên. */
internal val pictureActions: Map<String, LocalHandler> = mapOf(
    "312" to { _, ctx -> lighter(ctx) },
    "315" to { _, ctx -> beforeAfter(ctx) },
    "316" to { _, ctx ->
        val (n, missed) = convert(ctx, "Làm giống bản scan", SCAN_EDGE, "jpg", " scan", change = Draws::scanned)
        LocalReply("Đã làm $n ảnh giống bản scan, để ở Ảnh/GlassAgent. Ảnh gốc giữ nguyên.${unread(missed)}")
    },
    "317" to { _, ctx -> measure(ctx) },
    "319" to { _, ctx -> palette(ctx) },
    "320" to { m, ctx -> solid(m, ctx) },
    "456" to { _, ctx -> dated(ctx) },
    "457" to { m, ctx -> pointOut(m, ctx) },
    "458" to { _, ctx -> readText(ctx) },
    "459" to { _, ctx -> sendShot(ctx) },
    "463" to { _, ctx -> sendEverywhere(ctx) },
)
