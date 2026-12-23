package com.glassagent.android.agent.local

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.PersistableBundle
import android.view.textclassifier.TextClassifier
import com.glassagent.android.assist.Assistant
import com.glassagent.android.data.AppState
import com.glassagent.android.overlay.AppForeground
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Đoạn chữ vừa copy. Android chỉ cho đọc khi GlassAgent đang ở trước mặt và báo cho người dùng mỗi lần đọc,
 * nên nội dung chỉ được đọc khi có lệnh. Lịch sử là tự chọn, chỉ nằm trong bộ nhớ và mất khi tắt app.
 */
object Clips {
    private const val LABEL = "GlassAgent"
    private const val KEEP = 10
    private const val MAX_CHARS = 200_000
    private const val FRESH_MS = 120_000L
    private const val SECRET = "android.content.extra.IS_SENSITIVE"
    private val items = ArrayDeque<String>()

    fun manager(ctx: Context) = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    fun items(): List<String> = synchronized(items) { items.toList() }

    fun forget() = synchronized(items) { items.clear() }

    fun forget(one: String) {
        synchronized(items) { items.remove(one) }
    }

    /** Xóa trắng clipboard. Android 8 chưa có lệnh xóa nên chép đè một đoạn rỗng. */
    fun wipe(ctx: Context) =
        if (Build.VERSION.SDK_INT >= 28) manager(ctx).clearPrimaryClip() else manager(ctx).setPrimaryClip(ClipData.newPlainText(LABEL, ""))

    internal fun add(copied: String) {
        if (copied.isBlank() || copied.length > MAX_CHARS) return
        synchronized(items) {
            items.remove(copied)
            items.addFirst(copied)
            while (items.size > KEEP) items.removeLast()
        }
    }

    fun read(ctx: Context): String {
        if (!AppForeground.inApp.value && !Assistant.shown) throw LocalError("Android chỉ cho đọc đoạn vừa copy khi GlassAgent đang mở. Bạn mở GlassAgent rồi ra lệnh lại nhé.")
        val copied = manager(ctx).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
        if (copied.isBlank()) throw LocalError("Clipboard chưa có chữ nào. Bạn copy đoạn cần làm rồi ra lệnh lại nhé.")
        return copied
    }

    fun write(ctx: Context, new: String, label: String) {
        val old = manager(ctx).primaryClip
        manager(ctx).setPrimaryClip(ClipData.newPlainText(LABEL, new))
        add(new)
        if (old != null) Undo.push(label) { manager(ctx).setPrimaryClip(old) }
    }

    /** Chép một bí mật: không vào lịch sử, không vào gợi ý, không gửi sang máy khác. */
    fun writeSecret(ctx: Context, secret: String) = manager(ctx).setPrimaryClip(
        ClipData.newPlainText(LABEL, secret).apply { description.extras = PersistableBundle().apply { putBoolean(SECRET, true) } },
    )

    /** Ghi lại đoạn đang copy, chỉ khi người dùng đã bật lịch sử. Bỏ qua mật khẩu và mã xác nhận. */
    fun remember(ctx: Context) {
        if (!AppState.clipHistory.value) return
        val d = manager(ctx).primaryClipDescription ?: return
        if (d.label == LABEL || secret(d)) return
        runCatching { add(read(ctx)) }
    }

    /** Ứng dụng quản lý mật khẩu và chính GlassAgent đánh dấu đoạn này là bí mật. */
    fun secret(d: ClipDescription) = d.extras?.getBoolean(SECRET) == true

    /** Gợi ý cho đoạn vừa copy, chỉ dựa vào phần mô tả nên không đọc nội dung. */
    fun chips(ctx: Context, now: Long = System.currentTimeMillis()): List<Pair<String, String>> {
        val d = runCatching { manager(ctx).primaryClipDescription }.getOrNull() ?: return emptyList()
        if (d.label == LABEL || secret(d) || now - d.timestamp > FRESH_MS || !d.hasMimeType("text/*")) return emptyList()
        val link = Build.VERSION.SDK_INT >= 31 && d.classificationStatus == ClipDescription.CLASSIFICATION_COMPLETE &&
            d.getConfidenceScore(TextClassifier.TYPE_URL) > 0.6f
        return if (link) listOf("Mở link" to "mở link vừa copy", "Tạo mã QR" to "tạo mã qr", "Xóa mã theo dõi" to "xóa mã theo dõi khỏi link")
        else listOf("Bỏ định dạng" to "bỏ định dạng", "Xóa dòng trống" to "xóa dòng trống", "Đếm từ" to "đếm từ")
    }
}

internal fun swap(ctx: Context, label: String, done: String, same: String, change: (String) -> String): LocalReply {
    val old = Clips.read(ctx)
    val new = change(old)
    if (new == old) return LocalReply(same)
    Clips.write(ctx, new, label)
    return LocalReply("$done\n${LocalText.short(new)}")
}

private fun recase(m: LocalMatch, ctx: Context): LocalReply {
    val name = mapOf("upper" to "CHỮ HOA", "lower" to "chữ thường", "title" to "Hoa Chữ Cái Đầu").getValue(m.op)
    return swap(ctx, "Đổi chữ hoa, chữ thường", "Đã đổi sang $name, sẵn sàng để dán:", "Đoạn vừa copy đã là $name rồi.") { LocalText.recase(it, m.op) }
}

private const val MAX_QR = 1200
private const val QR_SIDE = 900

private suspend fun qr(ctx: Context): LocalReply {
    val copied = Clips.read(ctx).trim()
    if (copied.length > MAX_QR) throw LocalError("Đoạn vừa copy dài quá, mã QR chỉ chứa gọn được khoảng $MAX_QR ký tự.")
    val file = withContext(Dispatchers.Default) {
        val bits = QRCodeWriter().encode(copied, BarcodeFormat.QR_CODE, QR_SIDE, QR_SIDE, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.MARGIN to 4))
        val pixels = IntArray(bits.width * bits.height) { if (bits[it % bits.width, it / bits.width]) Color.BLACK else Color.WHITE }
        val dir = File(ctx.filesDir, "images").apply { mkdirs() }
        File(dir, "qr_${System.currentTimeMillis()}.png").also { f ->
            f.outputStream().use { Bitmap.createBitmap(pixels, bits.width, bits.height, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    return LocalReply("Mã QR của: ${LocalText.short(copied)}", image = file.absolutePath)
}

private suspend fun note(ctx: Context): LocalReply {
    val copied = Clips.read(ctx)
    val name = "Ghi chú ${Storage.stamp()}.txt"
    val saved = withContext(Dispatchers.IO) { Storage.save(ctx, name, "text/plain") { it.write(copied.toByteArray()) } }
    Undo.push("Lưu clipboard thành ghi chú") { saved.delete() }
    return LocalReply("Đã lưu vào ${Storage.SHOWN}/$name")
}

/** Lần đầu dùng lịch sử: hỏi bằng cách bật lên và nói rõ nó hoạt động ra sao. */
private fun startHistory(ctx: Context): LocalReply? {
    if (AppState.clipHistory.value) {
        Clips.remember(ctx)
        return null
    }
    AppState.clipHistory.set(true)
    Clips.remember(ctx)
    return LocalReply(
        "Mình bắt đầu nhớ các đoạn bạn copy từ bây giờ. Android chỉ cho xem khi GlassAgent đang mở, nên mỗi lần copy xong bạn mở GlassAgent một chút là đoạn đó được ghi lại. " +
            "Lịch sử chỉ nằm trong bộ nhớ, bỏ qua mật khẩu và tự mất khi tắt app.",
    )
}

private fun merge(ctx: Context): LocalReply {
    startHistory(ctx)?.let { return it }
    val parts = Clips.items().take(3)
    if (parts.size < 2) throw LocalError("Mình cần ít nhất hai đoạn trong lịch sử. Bạn copy thêm, mở lại GlassAgent rồi ra lệnh nhé.")
    Clips.write(ctx, parts.asReversed().joinToString("\n") { it.trim('\r', '\n') }, "Ghép các đoạn vừa copy")
    return LocalReply("Đã ghép ${parts.size} đoạn vừa copy theo đúng thứ tự, sẵn sàng để dán.")
}

private fun history(m: LocalMatch, ctx: Context): LocalReply {
    startHistory(ctx)?.let { return it }
    val found = Clips.items()
    if (found.isEmpty()) return LocalReply("Chưa có đoạn nào. Copy xong bạn mở lại GlassAgent là đoạn đó được ghi vào lịch sử.")
    if (m.op == "pick") {
        val n = m.args.getValue("n").toDouble().toInt()
        if (n !in 1..found.size) throw LocalError("Lịch sử đang có ${found.size} mục.")
        Clips.write(ctx, found[n - 1], "Chép lại từ lịch sử")
        return LocalReply("Đã chép lại, sẵn sàng để dán:\n${LocalText.short(found[n - 1])}")
    }
    return LocalReply("Các đoạn vừa copy:\n" + found.mapIndexed { i, t -> "${i + 1}. ${LocalText.short(t, 90)}" }.joinToString("\n") + "\nGõ \"chép lại mục 2\" để lấy lại đoạn bạn cần.")
}

/** Nhóm 4 (31 đến 40): sửa nhanh đoạn chữ vừa copy. */
internal val clipActions: Map<String, LocalHandler> = mapOf(
    "31" to { _, ctx ->
        // Ghi lại dạng chữ thuần làm mất phông, màu và nền kể cả khi chữ không đổi.
        Clips.write(ctx, LocalText.plain(Clips.read(ctx)), "Bỏ định dạng")
        LocalReply("Đã bỏ định dạng, bạn dán là ra chữ thuần.")
    },
    "32" to { m, ctx -> recase(m, ctx) },
    "33" to { _, ctx -> swap(ctx, "Xóa dòng trống", "Đã xóa dòng trống và khoảng trắng thừa, sẵn sàng để dán:", "Đoạn vừa copy đã gọn rồi.", LocalText::tidy) },
    "34" to { _, ctx ->
        val c = LocalText.count(Clips.read(ctx))
        LocalReply("Đoạn vừa copy có ${c.words} từ, ${c.chars} ký tự (${c.solid} nếu không tính khoảng trắng) và ${c.lines} dòng.")
    },
    "35" to { _, ctx -> swap(ctx, "Đổi & thành và", "Đã đổi & thành và, sẵn sàng để dán:", "Đoạn vừa copy không có dấu & nào.", LocalText::ampersand) },
    "36" to { _, ctx ->
        if (LocalText.links(Clips.read(ctx)).isEmpty()) throw LocalError("Đoạn vừa copy không có link nào.")
        swap(ctx, "Bỏ mã theo dõi khỏi link", "Đã bỏ mã theo dõi, sẵn sàng để dán:", "Link này không có mã theo dõi nào.", LocalText::cleanLinks)
    },
    "37" to { _, ctx -> qr(ctx) },
    "38" to { _, ctx -> note(ctx) },
    "39" to { _, ctx -> merge(ctx) },
    "40" to { m, ctx -> history(m, ctx) },
)
