package com.glassagent.android.agent.local

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.app.NotificationManagerCompat
import com.glassagent.android.MainActivity
import com.glassagent.android.bridge.ClipboardSyncManager
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.bridge.PcFiles
import com.glassagent.android.bridge.Peer
import com.glassagent.android.bridge.RemoteCommand
import com.glassagent.android.data.AppState
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.ui.components.Perms
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/*
 * Nhóm 8: việc làm trên nhiều máy qua cầu nối LAN. Máy khác nhận một câu lệnh ngắn kèm cờ `local`
 * và tự chạy bằng bộ lệnh tại chỗ của nó, không bao giờ chuyển cho AI.
 */

private val LOOKS = mapOf("light" to "chuyển giao diện sáng", "liquid" to "chuyển giao diện kính lỏng", "dark" to "chuyển giao diện tối")
private const val WAIT_MS = 20_000L
private const val MAX_CLIP = 100_000

internal fun needPc() {
    if (!PcBridge.connected) throw LocalError("Chưa kết nối với máy tính. Mở Cài đặt, mục Kết nối PC để quét mã QR nhé.")
}

/** Nhờ máy tính chạy một lệnh tại chỗ của nó và chờ kết quả. */
internal suspend fun askPc(phrase: String): String = pcReply(phrase).message

/** [allowed]: người dùng vừa cho phép ngay trên điện thoại này, nên trả lời giúp câu hỏi Tầng Cam của máy tính cho đúng lệnh này. */
internal suspend fun pcReply(phrase: String, allowed: Boolean = false): RemoteCommand {
    needPc()
    if (PcBridge.peers.none { it.id == Peer.PC && it.can("local") }) throw LocalError("Máy tính đang dùng bản cũ, hãy cập nhật GlassAgent trên máy tính.")
    val end = CompletableDeferred<RemoteCommand>()
    if (!PcBridge.command(Peer.PC, phrase, local = true, allowed = allowed) { end.complete(it) }) throw LocalError("Không gửi được, máy tính vừa mất kết nối.")
    val r = withTimeoutOrNull(WAIT_MS) { end.await() } ?: throw LocalError("Máy tính chưa trả lời. Bạn xem trên máy tính có câu hỏi nào đang chờ không nhé.")
    if (r.state != "done") throw LocalError("Máy tính chưa làm được. ${r.message}".trim())
    return r
}

internal fun also(n: Int) = if (n > 0) " Đã nhờ $n máy khác làm cùng." else " Chưa có máy nào đang nối nên chỉ đổi trên máy này."

private fun sendClipboard(m: LocalMatch, ctx: Context): LocalReply {
    val copied = Clips.read(ctx)
    needPc()
    if (copied.length > MAX_CLIP) throw LocalError("Đoạn vừa copy dài quá nên không gửi qua clipboard được.")
    if (m.op == "pc") {
        if (!ClipboardSyncManager.pushToPc(copied)) throw LocalError("Không gửi được, máy tính vừa mất kết nối.")
        return LocalReply("Đã gửi đoạn vừa copy sang máy tính.")
    }
    val phones = PcBridge.peers.filter { it.id != Peer.PC && it.can("clipboard") }
    if (phones.isEmpty()) throw LocalError("Chưa có điện thoại nào khác đang nối.")
    val p = JSONObject().put("text", copied).put("timestamp", System.currentTimeMillis()).put("source", "android")
    if (!PcBridge.send("clipboard_sync", p, Peer.ALL)) throw LocalError("Không gửi được, vừa mất kết nối.")
    return LocalReply("Đã gửi đoạn vừa copy sang ${phones.joinToString(", ") { it.name }}.")
}

private suspend fun openOnPc(ctx: Context): LocalReply {
    val url = LocalText.links(Clips.read(ctx)).firstOrNull() ?: throw LocalError("Đoạn vừa copy không có link nào. Bạn bấm Chia sẻ, Sao chép liên kết trong trình duyệt rồi ra lệnh lại nhé.")
    askPc("mở $url")
    return LocalReply("Đã mở $url trên máy tính.")
}

/** Quyền xem ảnh trong máy. Chưa có thì hỏi quyền. */
internal fun needPhotos(ctx: Context) {
    val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
    if (ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) return
    Perms.ask?.invoke(perm) {}
    throw LocalError("Bạn cho phép GlassAgent xem ảnh rồi nói lại nhé.")
}

/** Ảnh mới nhất: ảnh chụp màn hình khi [screen], còn lại chỉ lấy ảnh do máy ảnh chụp. */
internal fun lastPhoto(ctx: Context, screen: Boolean = false): Uri? {
    val table = if (Build.VERSION.SDK_INT >= 29) MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    @Suppress("DEPRECATION") val path = if (Build.VERSION.SDK_INT >= 29) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA
    val (which, words) = if (screen) "$path LIKE ?" to arrayOf("%creenshot%") else "$path LIKE ? AND $path NOT LIKE ?" to arrayOf("%DCIM/%", "%creenshot%")
    return ctx.contentResolver.query(table, arrayOf(MediaStore.MediaColumns._ID), which, words, "${MediaStore.MediaColumns.DATE_ADDED} DESC")
        ?.use { c -> if (c.moveToFirst()) ContentUris.withAppendedId(table, c.getLong(0)) else null }
}

private fun sendPhoto(ctx: Context): LocalReply {
    needPc()
    needPhotos(ctx)
    val photo = lastPhoto(ctx) ?: throw LocalError("Không thấy ảnh nào do máy ảnh chụp.")
    PcFiles.send(ctx, listOf(photo))
    return LocalReply("Đang gửi ảnh chụp gần nhất sang máy tính.")
}

/** Dùng micro hoặc máy ảnh của điện thoại cho máy tính. Android chỉ cho bật khi GlassAgent đang mở trên màn hình. */
private fun sense(m: LocalMatch, ctx: Context, mic: Boolean): LocalReply {
    val name = if (mic) "micro" else "webcam"
    val live = if (mic) AppState.micToPc else AppState.camToPc
    fun set(on: Boolean) = if (mic) AppState.micToPc = on else AppState.camToPc = on
    if (m.op == "off") {
        set(false)
        return LocalReply(if (live) "Đã tắt $name cho máy tính." else "Điện thoại đang không làm $name cho máy tính.")
    }
    needPc()
    if (live) return LocalReply("Điện thoại đang làm $name cho máy tính rồi.")
    val back: suspend () -> Unit = { set(false) }
    Undo.push(m.name, back)
    if (AppForeground.inApp.value) {
        Perms.ask?.invoke(if (mic) Manifest.permission.RECORD_AUDIO else Manifest.permission.CAMERA) {
            AppState.micCam.set(true)
            set(true)
        }
        return LocalReply("Điện thoại đang làm $name cho máy tính. Giữ GlassAgent mở trên màn hình nhé.")
    }
    if (mic) AppState.micAsked = true else AppState.camAsked = true
    if (!open(ctx, Intent(ctx, MainActivity::class.java))) throw LocalError("Bạn mở GlassAgent trên điện thoại rồi ra lệnh lại nhé.")
    return LocalReply("Đã mở GlassAgent để làm $name cho máy tính.", opened = true)
}

/** Độ trễ tới máy tính, chuỗi rỗng nếu chưa nối. Điện thoại khác nối qua máy tính nên không đo riêng được. */
internal fun latency(): String {
    if (!PcBridge.connected) return ""
    val pc = "${PcBridge.pcName.ifBlank { "Máy tính" }}: " + if (PcBridge.latencyMs > 0) "${PcBridge.latencyMs} ms" else "chưa trả lời"
    val others = PcBridge.peers.filter { it.id != Peer.PC }.map { "${it.name}: đang nối qua máy tính" }
    return (listOf(pc) + others).joinToString("\n")
}

private fun ringHere(ctx: Context): LocalReply {
    if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) throw LocalError("Điện thoại này chưa cho GlassAgent gửi thông báo nên không đổ chuông được.")
    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    // Người tìm máy thường đã để máy nhỏ tiếng, nên mở chuông báo thức to nhất.
    runCatching { am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0) }
    LocalTimers.ringNow(ctx, "Máy đang ở đây")
    return LocalReply("Đang đổ chuông. Vuốt thông báo đi khi đã tìm thấy.")
}

private suspend fun find(m: LocalMatch, ctx: Context): LocalReply {
    if (m.op == "here") return ringHere(ctx)
    needPc()
    if (m.args["to"] == "pc") {
        askPc("đổ chuông máy này")
        return LocalReply("Máy tính đang đổ chuông. Bấm Tắt chuông trên máy tính khi đã tìm thấy.")
    }
    val phones = PcBridge.peers.filter { it.id != Peer.PC }
    if (phones.isEmpty()) throw LocalError("Chưa có điện thoại nào khác đang nối.")
    val n = PcBridge.tell("đổ chuông máy này", phones)
    if (n == 0) throw LocalError("Điện thoại đang nối dùng bản cũ, hãy cập nhật app GlassAgent trên điện thoại đó.")
    return LocalReply("Đang đổ chuông trên $n điện thoại. Vuốt thông báo trên máy đó đi khi đã tìm thấy.")
}

private suspend fun lookEverywhere(m: LocalMatch, ctx: Context): LocalReply {
    val before = AppState.glassMode.value
    val done = LocalActionRegistry.handlers.getValue("08")(m, ctx)
    val n = PcBridge.tell(LOOKS.getValue(m.op))
    if (n > 0) Undo.push("Đổi giao diện trên mọi máy") {
        AppState.glassMode.set(before)
        LOOKS[before]?.let { PcBridge.tell(it) }
    }
    return LocalReply(done.text + also(n))
}

/** Nhóm 8 (71 đến 80). */
internal val lanActions: Map<String, LocalHandler> = mapOf(
    "71" to { m, ctx -> sendClipboard(m, ctx) },
    "72" to { _, ctx -> openOnPc(ctx) },
    "73" to { _, ctx -> sendPhoto(ctx) },
    "74" to { m, ctx -> sense(m, ctx, mic = true) },
    "75" to { m, ctx -> sense(m, ctx, mic = false) },
    "76" to { _, _ ->
        needPc()
        LocalReply("Độ trễ trong mạng nhà:\n" + latency())
    },
    "77" to { m, ctx -> find(m, ctx) },
    "78" to { m, ctx ->
        val done = LocalActionRegistry.handlers.getValue("04")(m, ctx)
        LocalReply(done.text + also(PcBridge.tell(if (m.op == "on") "bật không làm phiền" else "tắt không làm phiền")))
    },
    "80" to { m, ctx -> lookEverywhere(m, ctx) },
)

internal val lanPlans: Map<String, LocalPlanner> = mapOf(
    "79" to { _, _ ->
        needPc()
        Plan("Khóa màn hình ${PcBridge.pcName.ifBlank { "máy tính" }} ngay bây giờ. Mở lại phải nhập mật khẩu hoặc mã PIN của máy tính.") {
            askPc("khóa màn hình")
            LocalReply("Đã khóa máy tính.")
        }
    },
)
