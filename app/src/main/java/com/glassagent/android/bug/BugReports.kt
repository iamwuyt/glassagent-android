package com.glassagent.android.bug

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.glassagent.android.agent.RunLog
import com.glassagent.android.agent.local.Photos
import com.glassagent.android.data.AppState
import com.glassagent.android.update.AppUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Báo lỗi và góp ý: mỗi lần gửi là một nhánh riêng trong một kho GitHub riêng tư, để Claude đọc khi người dùng yêu cầu.
 * Báo lỗi được cất trên máy trước rồi mới gửi, nên mất mạng hay tắt app giữa chừng cũng không mất.
 */
object BugReports {
    const val REPO = "glassagent-gop-y"
    const val MAX_IMAGES = 6
    const val MAX_TEXT = 8000
    private const val MAX_IMAGE_BYTES = 20 * 1024 * 1024
    private const val MAX_LOG = 20_000
    private const val EDGE = 2200
    private const val MAX_WAITING = 30
    private const val KEEP_SENT = 20
    private const val RETRY_MS = 180_000L
    private val FULL_NAME = Regex("[\\w.-]+/[\\w.-]+")

    data class Waiting(val id: String, val title: String, val error: String)
    data class Sent(val id: String, val title: String, val url: String)
    data class State(val repo: String = "", val waiting: List<Waiting> = emptyList(), val sent: List<Sent> = emptyList()) {
        val connected get() = repo.isNotEmpty()
    }

    /** Bản đang viết dở. Nằm ngoài màn hình để không mất khi người dùng rời đi chụp ảnh lỗi. */
    data class Draft(val idea: Boolean = false, val text: String = "", val images: List<File> = emptyList(), val withLog: Boolean = false)

    val state = MutableStateFlow(State())
    var draft by mutableStateOf(Draft())

    internal var api = "https://api.github.com"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var retry: Job? = null

    private fun root(ctx: Context) = File(ctx.filesDir, "bao-loi")
    private fun drafts(ctx: Context) = File(ctx.cacheDir, "bao-loi")
    private fun folders(ctx: Context) = File(root(ctx), "cho-gui").listFiles().orEmpty().filter { File(it, FILE).exists() }.sortedBy { it.name }

    private const val FILE = "bao-loi.json"

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch {
            drafts(app).deleteRecursively()
            refresh(app)
            if (state.value.waiting.isNotEmpty()) sendSoon(app)
        }
    }

    // ---------- kho ----------
    private fun account(): Pair<String, String>? = AppState.keys.bugAccount

    /** Kiểm tra mã và kho rồi mới lưu. Báo lỗi đang chờ được gửi luôn. */
    suspend fun connect(ctx: Context, token: String, repo: String) = withContext(Dispatchers.IO) {
        val clean = token.filterNot { it.isWhitespace() }
        if (clean.length < 20 || clean.any { it.code !in 0x21..0x7E }) throw BugError("Mã truy cập GitHub chưa đúng. Mã thường bắt đầu bằng github_pat_.")
        val name = repo.trim().replace(Regex("^https?://github\\.com/|\\.git$|/$"), "").ifEmpty { REPO }
        if (!Regex("[\\w.-]+(?:/[\\w.-]+)?").matches(name)) throw BugError("Tên kho chưa đúng, ví dụ: $REPO.")
        AppState.keys.bugAccount = clean to BugHub(clean, api).check(name).first
        refresh(ctx)
        flush(ctx)
    }

    fun disconnect(ctx: Context) {
        AppState.keys.bugAccount = null
        scope.launch { refresh(ctx) }
    }

    /** Gửi kèm khi đồng bộ key qua kết nối mã hóa, để máy kia khỏi phải nhập lại. */
    fun share(): JSONObject? = account()?.let { JSONObject().put("token", it.first).put("repo", it.second) }

    /** Nhận từ máy khác khi máy này chưa có. Không bao giờ thay kho đang dùng. */
    fun adopt(ctx: Context, given: JSONObject?): Boolean {
        val token = given?.optString("token").orEmpty()
        val repo = given?.optString("repo").orEmpty()
        if (account() != null || token.length !in 20..512 || token.any { it.code !in 0x21..0x7E } || !FULL_NAME.matches(repo)) return false
        AppState.keys.bugAccount = token to repo
        scope.launch {
            refresh(ctx)
            sendSoon(ctx)
        }
        return true
    }

    // ---------- viết ----------
    /** Thu nhỏ ảnh vừa chọn thành JPEG không còn vị trí chụp. Trả về câu nhắc nếu có ảnh không thêm được. */
    suspend fun addImages(ctx: Context, uris: List<Uri>): String? = withContext(Dispatchers.IO) {
        var bad = 0
        val room = MAX_IMAGES - draft.images.size
        val made = uris.take(room).mapNotNull { uri ->
            val out = File(drafts(ctx).apply { mkdirs() }, "${System.nanoTime()}.jpg")
            try {
                val bmp = Photos.load(ctx, uri, EDGE, MAX_IMAGE_BYTES)
                out.outputStream().use { Photos.writeJpeg(bmp, it) }
                bmp.recycle()
                out
            } catch (_: IOException) {
                out.delete()
                bad++
                null
            } catch (_: SecurityException) {
                bad++
                null
            }
        }
        draft = draft.copy(images = (draft.images + made).take(MAX_IMAGES))
        when {
            bad > 0 -> "Có $bad ảnh không thêm được vì bị hỏng hoặc nặng hơn 20 MB."
            uris.size > room -> "Mỗi lần gửi tối đa $MAX_IMAGES ảnh."
            else -> null
        }
    }

    fun removeImage(file: File) {
        draft = draft.copy(images = draft.images - file)
        file.delete()
    }

    /** Cất bản đang viết thành một báo lỗi rồi gửi ngay. Trả về null nếu đã gửi, hoặc lý do còn nằm lại trên máy. */
    suspend fun send(ctx: Context, sessionId: String): String? = withContext(Dispatchers.IO) {
        val d = draft
        val text = d.text.trim()
        if (text.isEmpty()) throw BugError("Bạn viết vài chữ mô tả vấn đề nhé.")
        if (folders(ctx).size >= MAX_WAITING) throw BugError("Đang có $MAX_WAITING báo lỗi chờ gửi. Kiểm tra lại kết nối GitHub trước nhé.")
        val now = Date()
        val key = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now) + "-android-%04x".format(SecureRandom().nextInt(0x10000))
        val folder = File(root(ctx), "cho-gui/$key")
        try {
            folder.mkdirs()
            val names = d.images.mapIndexed { i, f -> "anh-${i + 1}.jpg".also { f.copyTo(File(folder, it), overwrite = true) } }
            val report = JSONObject().put("id", key).put("kind", if (d.idea) "idea" else "bug").put("title", title(text)).put("text", text.take(MAX_TEXT))
                .put("images", JSONArray(names)).put("app", "Android").put("version", "#${AppUpdater.currentRun} · ${AppUpdater.currentSha.take(7).ifEmpty { "bản build tại máy" }}")
                .put("device", "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
                .put("at", SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(now)).put("log", if (d.withLog) log(ctx, sessionId) else "")
            save(File(folder, FILE), report.toString())
        } catch (_: IOException) {
            folder.deleteRecursively()
            throw BugError("Không cất được báo lỗi. Kiểm tra dung lượng trống của máy.")
        }
        d.images.forEach { it.delete() }
        draft = Draft(idea = d.idea)
        flush(ctx)
        state.value.waiting.firstOrNull { it.id == key }?.let { it.error.ifEmpty { "Nối kho góp ý ở bên dưới là mình gửi ngay." } }
    }

    fun discard(ctx: Context, id: String) {
        scope.launch {
            lock.withLock { folders(ctx).firstOrNull { it.name == id }?.deleteRecursively() }
            refresh(ctx)
        }
    }

    /** Lần chạy gần nhất của phiên đang mở, viết thành chữ. Không kèm ảnh màn hình. */
    internal fun log(ctx: Context, sessionId: String): String {
        val run = RunLog.load(ctx, RunLog.latestOf(ctx, sessionId) ?: return "") ?: return ""
        val steps = run.entries.map { e -> "${e.n}. ${e.action}${if (e.ok) "" else " (lỗi)"}${if (e.note.isBlank()) "" else ": ${e.note}"}" }
        return (listOf(RunLog.summaryText(run)) + steps).joinToString("\n").takeLast(MAX_LOG)
    }

    internal fun title(text: String): String {
        val line = text.trim().split(Regex("\\s+")).joinToString(" ")
        return if (line.codePointCount(0, line.length) <= 70) line else line.substring(0, line.offsetByCodePoints(0, 70))
    }

    /** Nội dung bao-loi.md. Ba app viết cùng một mẫu (lumi-doi-chieu/bug_pages.json). */
    internal fun page(r: JSONObject, images: List<String>): String {
        val lines = mutableListOf(
            "# ${kind(r)}: ${r.getString("title")}", "", "- Ứng dụng: ${r.getString("app")}", "- Phiên bản: ${r.getString("version")}",
            "- Máy: ${r.getString("device")}", "- Lúc gửi: ${r.getString("at")}", "", "## Mô tả", "", r.getString("text"),
        )
        if (images.isNotEmpty()) lines += listOf("", "## Ảnh", "") + images.map { "![$it]($it)" }
        val log = r.optString("log")
        if (log.isNotEmpty()) lines += listOf("", "## Nhật ký lượt chạy", "", "```", log.replace("```", "'''"), "```")
        return lines.joinToString("\n") + "\n"
    }

    private fun kind(r: JSONObject) = if (r.optString("kind") == "idea") "Góp ý" else "Lỗi"

    // ---------- gửi ----------
    /** Gửi mọi báo lỗi đang chờ. Lý do chưa gửi được ghi vào chính báo lỗi đó. Còn báo lỗi kẹt vì mạng thì hẹn gửi lại. */
    suspend fun flush(ctx: Context) {
        if (trySend(ctx)) sendSoon(ctx, RETRY_MS)
    }

    private suspend fun trySend(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val (token, repo) = account() ?: return@withLock false.also { refresh(ctx) }
            var offline = false
            for (folder in folders(ctx)) {
                try {
                    val r = JSONObject(File(folder, FILE).readText())
                    val names = r.getJSONArray("images").let { a -> List(a.length()) { a.getString(it) } }
                    val files = listOf("bao-loi.md" to page(r, names).toByteArray()) + names.map { it to File(folder, it).readBytes() }
                    val url = try {
                        BugHub(token, api).push(repo, r.getString("id"), "${kind(r)}: ${r.getString("title")}", files)
                    } catch (e: BugError) {
                        save(File(folder, FILE), r.put("error", e.message).toString())
                        offline = e is BugOffline
                        null
                    }
                    if (url != null) {
                        val sent = listOf(Sent(r.getString("id"), r.getString("title"), url)) + readSent(ctx)
                        save(File(root(ctx), SENT), JSONArray(sent.take(KEEP_SENT).map { JSONObject().put("id", it.id).put("title", it.title).put("url", it.url) }).toString())
                        folder.deleteRecursively()
                    }
                } catch (e: Exception) {
                    // Đĩa đầy hoặc tệp hỏng: để nguyên, báo lỗi khác vẫn gửi được.
                    AppState.log("Hệ thống", "Báo lỗi ${folder.name}: ${e.message}")
                }
                if (offline) break
            }
            refresh(ctx)
            offline
        }
    }

    @Synchronized
    private fun sendSoon(ctx: Context, wait: Long = 0) {
        if (retry?.isActive == true) return
        retry = scope.launch {
            delay(wait)
            while (trySend(ctx)) delay(RETRY_MS)
        }
    }

    private const val SENT = "da-gui.json"

    private fun readSent(ctx: Context): List<Sent> = try {
        val a = JSONArray(File(root(ctx), SENT).readText())
        List(a.length()) { i -> a.getJSONObject(i).let { Sent(it.getString("id"), it.getString("title"), it.getString("url")) } }
    } catch (_: Exception) {
        emptyList()
    }

    private fun refresh(ctx: Context) {
        val waiting = folders(ctx).mapNotNull { f ->
            runCatching { JSONObject(File(f, FILE).readText()).let { Waiting(it.getString("id"), it.getString("title"), it.optString("error")) } }.getOrNull()
        }
        state.value = State(account()?.second.orEmpty(), waiting, readSent(ctx))
    }

    private fun save(file: File, text: String) {
        file.parentFile?.mkdirs()
        val part = File(file.path + ".tmp")
        part.writeText(text)
        if (!part.renameTo(file)) throw IOException()
    }
}
