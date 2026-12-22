package com.glassagent.android.bridge

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.glassagent.android.ai.Http
import com.glassagent.android.data.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import org.json.JSONObject
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

enum class FileState { WAITING, RUNNING, DONE, ERROR, CANCELED }

data class FileItem(
    val id: String,
    /** true = điện thoại này gửi đi, false = nhận về. */
    val outgoing: Boolean,
    val name: String,
    val mime: String,
    val size: Long,
    val done: Long = 0,
    val state: FileState = FileState.WAITING,
    val error: String = "",
    /** Tệp nguồn khi gửi, tệp đã lưu trong Thư viện khi nhận. */
    val uri: Uri? = null,
    /** Máy ở đầu kia: nhận tệp khi gửi, gửi tệp khi nhận. [peerId] theo peer_list, có thể là "all". */
    val peerId: String = Peer.PC,
    val peerName: String = "PC",
    /** Gửi cho điện thoại khác: kết quả của từng máy nhận do PC báo về (tên máy -> trạng thái). */
    val relay: Map<String, String> = emptyMap(),
) {
    val active: Boolean get() = state == FileState.WAITING || state == FileState.RUNNING
}

/** Thứ tự hiển thị: đang chạy, lỗi, đang chờ (tệp sắp tới lượt trước), rồi tới tệp đã xong mới nhất. */
fun displayOrder(items: List<FileItem>): List<FileItem> {
    val by = items.groupBy { it.state }
    fun of(s: FileState) = by[s].orEmpty()
    return of(FileState.RUNNING) + of(FileState.ERROR) + of(FileState.WAITING).asReversed() +
        items.filter { it.state == FileState.DONE || it.state == FileState.CANCELED }
}

/** Hàng đợi chuyển ảnh/video hai chiều với PC và trạng thái để giao diện hiển thị. */
object PcFiles {
    val items = mutableStateListOf<FileItem>()

    /** Số tệp chưa xong; [FileTransferService] giữ app sống tới khi về 0. */
    val pending = AtomicInteger(0)

    /** Số tệp đã nhận kể từ lần báo gần nhất, để [FileTransferService] gộp thành một thông báo. */
    val received = AtomicInteger(0)

    /** Số tệp tối đa mỗi lần chọn (Quýt, 22/12). */
    const val MAX_SEND = 500

    private const val MAX_ITEMS = 60
    /** Lời nhắc cho lần chọn gần nhất, ví dụ chọn quá số tệp cho phép. */
    var notice by mutableStateOf("")
        private set

    private val cancelCount = AtomicInteger(0)
    private const val PROGRESS_EVERY_MS = 300L
    private val ID = Regex("^[A-Za-z0-9_-]{6,40}$")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Mỗi chiều chạy lần lượt từng tệp; hai chiều chạy song song.
    private val sendLock = Mutex()
    private val receiveLock = Mutex()
    private val calls = ConcurrentHashMap<String, Call>()
    private val canceled: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val seen: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val http = FileTransferHttp(
        Http.client.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build(),
    )

    // ---------------- Điện thoại -> PC ----------------
    /** Gửi ảnh, video cho [to]: PC, một điện thoại khác (PC chuyển tiếp) hoặc "all". */
    fun send(ctx: Context, picked: List<Uri>, to: String = Peer.PC, toName: String = "PC") {
        val app = ctx.applicationContext
        val uris = picked.take(MAX_SEND)
        AppState.onMain {
            notice = if (picked.size > MAX_SEND) "Đã chọn ${picked.size} tệp, chỉ gửi $MAX_SEND tệp đầu. Gửi phần còn lại ở lần sau." else ""
        }
        if (uris.isEmpty()) return
        pending.addAndGet(uris.size)
        FileTransferService.start(app)
        val batch = cancelCount.get()
        scope.launch {
            for ((i, uri) in uris.withIndex()) {
                val item = describe(app, uri).copy(peerId = to, peerName = toName)
                // Bấm "Hủy tất cả" khi còn đang đọc danh sách: bỏ luôn các tệp chưa kịp vào hàng.
                if (cancelCount.get() != batch) {
                    pending.addAndGet(i - uris.size)
                    break
                }
                add(item)
                launch { counted { sendLock.withLock { upload(app, item) } } }
            }
        }
    }

    fun resend(ctx: Context, item: FileItem) {
        val uri = item.uri ?: return
        AppState.onMain { items.removeAll { it.id == item.id } }
        send(ctx, listOf(uri), item.peerId, item.peerName)
    }

    private fun describe(ctx: Context, uri: Uri): FileItem {
        val cr = ctx.contentResolver
        val mime = runCatching { cr.getType(uri) }.getOrNull().orEmpty().ifEmpty { "image/jpeg" }
        val name = runCatching {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull().orEmpty()
        // Lấy dung lượng từ chính tệp sẽ đọc; cột SIZE có thể khác khi hệ thống chuyển mã ảnh/video.
        val size = runCatching { cr.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: -1L
        return FileItem(UUID.randomUUID().toString(), true, FileTransferHttp.cleanName(name, mime), mime, size, uri = uri)
    }

    private fun upload(ctx: Context, item: FileItem) {
        val ep = PcBridge.endpoint
        if (item.id in canceled) return
        if (ep == null || !PcBridge.connected) return finish(item.id, FileState.ERROR, "Chưa kết nối PC")
        update(item.id) { it.copy(state = FileState.RUNNING) }
        try {
            val uri = requireNotNull(item.uri)
            val saved = http.upload(
                ep, item.id, item.name, item.mime, item.size,
                open = { ctx.contentResolver.openInputStream(uri) ?: throw FileNotFoundException(item.name) },
                to = item.peerId,
                onCall = { track(item.id, it) },
                onProgress = progress(item.id),
            )
            finish(item.id, FileState.DONE)
            AppState.log("PC", if (item.peerId == Peer.PC) "Đã gửi $saved lên PC" else "Đã chuyển $saved qua PC tới ${item.peerName}")
        } catch (e: Exception) {
            fail(ep, item.id, e)
        }
    }

    // ---------------- PC -> điện thoại ----------------
    /** Gói file_push: PC mời nhận một ảnh/video, của PC hoặc của điện thoại [fromName]. */
    fun onPush(ctx: Context, p: JSONObject, fromName: String) {
        val ep = PcBridge.endpoint ?: return
        val id = p.optString("id", "")
        val mime = p.optString("mime", "")
        val size = p.optLong("size", 0)
        if (!ID.matches(id) || size <= 0 || !(mime.startsWith("image/") || mime.startsWith("video/"))) {
            AppState.log("PC", "Bỏ qua tệp không hợp lệ từ PC")
            return
        }
        if (!seen.add(id)) return
        if (!AppState.syncFiles.value) {
            AppState.log("PC", "$fromName muốn gửi ảnh, video nhưng đang tắt Chuyển video và tệp qua Wi-Fi")
            scope.launch { report(ep, id, "error", "Điện thoại đang tắt \"Chuyển video và tệp qua Wi-Fi\" (tab Kết nối PC).") }
            return
        }
        val item = FileItem(id, false, FileTransferHttp.cleanName(p.optString("name", ""), mime), mime, size, peerName = fromName)
        pending.incrementAndGet()
        FileTransferService.start(ctx.applicationContext)
        add(item)
        scope.launch {
            report(ep, id, "waiting")
            counted { receiveLock.withLock { download(ctx.applicationContext, ep, item) } }
        }
    }

    private fun download(ctx: Context, ep: PcEndpoint, item: FileItem) {
        if (item.id in canceled) return
        update(item.id) { it.copy(state = FileState.RUNNING) }
        var sink: MediaSink? = null
        try {
            sink = MediaSaver.open(ctx, item.name, item.mime)
            http.download(
                ep, item.id, item.size, sink.out,
                onCall = { track(item.id, it) },
                isCanceled = { item.id in canceled },
                onProgress = progress(item.id),
            )
            val uri = sink.commit()
            finish(item.id, FileState.DONE, uri = uri)
            received.incrementAndGet()
            AppState.log("PC", "Đã nhận ${item.name} từ ${item.peerName}")
            report(ep, item.id, "done")
        } catch (e: Exception) {
            sink?.abort()
            fail(ep, item.id, e)
        }
    }

    /** Gói file_cancel: bên gửi bấm hủy. */
    fun onCancel(p: JSONObject) = stop(p.optString("id", ""), "Bên gửi đã hủy")

    /** Gói file_status: một điện thoại khác đã nhận xong (hoặc lỗi) tệp máy này gửi. */
    fun onRelayStatus(p: JSONObject) {
        val id = p.optString("id", "")
        val text = when (p.optString("state", "")) {
            "done" -> "đã nhận"
            "canceled" -> "đã hủy"
            "error" -> "lỗi" + p.optString("message", "").let { if (it.isBlank()) "" else ": $it" }
            else -> return
        }
        val name = p.optString("toName", "").ifBlank { "Điện thoại" }
        AppState.onMain {
            val i = items.indexOfFirst { it.id == id && it.outgoing }
            if (i >= 0) items[i] = items[i].copy(relay = items[i].relay + (name to text))
        }
        AppState.log("PC", "$name $text tệp")
    }

    // ---------------- Chung ----------------
    fun cancel(item: FileItem) {
        stop(item.id, "")
        if (item.outgoing && item.state == FileState.WAITING) return // PC chưa biết tệp này
        val ep = PcBridge.endpoint ?: return
        scope.launch { report(ep, item.id, "canceled") }
    }

    fun cancelAll() {
        cancelCount.incrementAndGet()
        items.filter { it.active }.forEach { cancel(it) }
    }

    private fun stop(id: String, why: String) {
        if (id.isEmpty()) return
        canceled.add(id)
        finish(id, FileState.CANCELED, why)
        calls.remove(id)?.cancel()
    }

    fun clearFinished() = AppState.onMain { items.removeAll { !it.active } }

    fun view(ctx: Context, item: FileItem) {
        val uri = item.uri ?: return
        try {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, item.mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Exception) {
            AppState.log("Hệ thống", "Không có app nào mở được ${item.name}")
        }
    }

    private suspend fun counted(block: suspend () -> Unit) {
        try {
            block()
        } finally {
            pending.decrementAndGet()
        }
    }

    /** Bấm hủy đúng lúc kết nối vừa tạo thì vẫn phải hủy được. */
    private fun track(id: String, call: Call) {
        calls[id] = call
        if (id in canceled) call.cancel()
    }

    private fun fail(ep: PcEndpoint, id: String, e: Exception) {
        if (id in canceled) return
        val msg = when (e) {
            is PcRefusedException, is SaveFailedException -> e.message.orEmpty()
            is FileNotFoundException, is SecurityException -> "Không đọc được tệp trên điện thoại"
            is IOException -> "Mất kết nối với PC"
            else -> e.message?.take(120) ?: "Lỗi không rõ"
        }
        finish(id, FileState.ERROR, msg)
        AppState.log("PC", "Chuyển tệp lỗi: $msg")
        report(ep, id, "error", msg)
    }

    private fun report(ep: PcEndpoint, id: String, state: String, message: String = "") {
        try {
            http.report(ep, id, state, message)
        } catch (_: Exception) {
            // PC đã mất kết nối thì tự đánh dấu lỗi phía PC.
        }
    }

    private fun progress(id: String): (Long) -> Unit {
        var last = 0L
        return { done ->
            val now = SystemClock.elapsedRealtime()
            if (now - last >= PROGRESS_EVERY_MS) {
                last = now
                update(id) { it.copy(done = done) }
            }
        }
    }

    private fun finish(id: String, state: FileState, error: String = "", uri: Uri? = null) {
        calls.remove(id)
        update(id) {
            it.copy(state = state, error = error, done = if (state == FileState.DONE) it.size else it.done, uri = uri ?: it.uri)
        }
    }

    private fun add(item: FileItem) = AppState.onMain {
        items.add(0, item)
        while (items.size > MAX_ITEMS) {
            val i = items.indexOfLast { !it.active }
            if (i < 0) break
            items.removeAt(i)
        }
    }

    /** Tệp đã xong/đã hủy giữ nguyên kết quả, dù còn cập nhật tiến độ đến muộn. */
    private fun update(id: String, change: (FileItem) -> FileItem) = AppState.onMain {
        val i = items.indexOfFirst { it.id == id }
        if (i >= 0 && items[i].active) items[i] = change(items[i])
    }
}
