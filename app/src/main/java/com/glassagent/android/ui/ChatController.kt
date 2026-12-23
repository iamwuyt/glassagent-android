package com.glassagent.android.ui

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.mutableStateListOf
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.Halted
import com.glassagent.android.ai.AiProblem
import com.glassagent.android.ai.ChatTurn
import com.glassagent.android.ai.DocText
import com.glassagent.android.ai.ImageFallbackClient
import com.glassagent.android.ai.KeyRouter
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.ProviderRouter
import com.glassagent.android.data.AppKeySource
import com.glassagent.android.data.AppState
import com.glassagent.android.data.AttachReader
import com.glassagent.android.data.Attached
import com.glassagent.android.data.Msg
import com.glassagent.android.data.PendingProblem
import com.glassagent.android.data.UnreadableFile
import com.glassagent.android.sound.Sounds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Gửi tin nhắn cho 4 chế độ và ghi kết quả vào đúng phiên đã hỏi. Mọi hàm chạy trên luồng giao diện. */
object ChatController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val jobs = HashMap<String, Job>()
    private val retries = HashMap<String, Job>()
    private var focus: Job? = null

    /** Ảnh đính kèm chờ gửi (JPEG base64) và đường dẫn xem trước. */
    val pendingImages = mutableStateListOf<String>()

    /** Tệp đính kèm đã đọc xong, chỉ dùng cho Chat. */
    val pendingFiles = mutableStateListOf<Attached>()

    private const val CHAT_SYSTEM =
        "Bạn là Lumi, trợ lý AI của app GlassAgent, trả lời bằng tiếng Việt, ngắn gọn, rõ ràng, thân thiện. Không dùng emoji."
    private const val CODE_SYSTEM =
        "Bạn là chuyên gia viết website. Trả lời bằng tiếng Việt, kèm đúng một khối mã html đầy đủ dạng ```html ... ``` " +
            "gồm HTML, CSS, JS trong một tệp duy nhất, responsive cho điện thoại, không phụ thuộc tệp ngoài. Không dùng emoji."

    /** Lịch sử của phiên kèm tin nhắn vừa thêm (tin này đã nằm trong phiên nên bỏ ra rồi thêm lại kèm ảnh). */
    private fun turns(sid: String, extraUser: String, images: List<String>): List<ChatTurn> {
        val hist = AppState.session(sid)?.messages.orEmpty().dropLast(1).takeLast(12)
            .map { ChatTurn(if (it.role == "user") "user" else "assistant", it.text + it.fileText) }
        return hist + ChatTurn("user", extraUser, images)
    }

    fun extractHtml(text: String): String? {
        val m = Regex("```html\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(text)
        if (m != null) return m.groupValues[1].trim()
        val t = text.trim()
        return if (t.startsWith("<!DOCTYPE", true) || t.startsWith("<html", true)) t else null
    }

    /** Đọc tệp vừa chọn. Tệp là ảnh thì vào chung với ảnh đính kèm. */
    fun attach(ctx: Context, uri: Uri) {
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { AttachReader.read(ctx, uri) }
                if (file.text.isEmpty() && ctx.contentResolver.getType(uri)?.startsWith("image/") == true) pendingImages += file.images else pendingFiles += file
                Sounds.sfx("file_drop")
            } catch (e: UnreadableFile) {
                Sounds.sfx("confused_tilt")
                Toast.makeText(ctx, e.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    fun send(ctx: Context) {
        val text = AppState.composerDraft.trim()
        val files = AppState.mode == com.glassagent.android.data.Mode.CHAT && pendingFiles.isNotEmpty()
        if (text.isEmpty() && pendingImages.isEmpty() && !files) return
        if (AppState.busy) return
        AppState.composerDraft = ""
        val sid = AppState.currentSessionId
        when (AppState.mode) {
            com.glassagent.android.data.Mode.CHAT -> chat(text, sid)
            com.glassagent.android.data.Mode.CODE -> code(text, sid)
            com.glassagent.android.data.Mode.IMAGE -> image(ctx, text, sid)
            com.glassagent.android.data.Mode.AGENT -> agent(ctx, text, sid)
        }
    }

    /**
     * Gọi AI cho một phiên. Mỗi phiên có việc riêng nên chuyển sang phiên khác vẫn hỏi tiếp được.
     * Lỗi thì giữ nguyên [work] để "Gửi lại" không phải chép lại tin nhắn; mất mạng thì tự thử lại vài lần.
     */
    private fun launch(sid: String, modeKey: String, attempt: Int = 0, work: suspend () -> Msg) {
        clearProblem(sid)
        AppState.busySessions += sid
        AppState.lastRunFailed = false
        Sounds.sfx("step")
        if (focus?.isActive != true) focus = scope.launch {
            // Nghĩ lâu thì có một đoạn nhạc tập trung.
            delay(2_500)
            Sounds.sfx("thinking_loop")
            delay(3_500)
            Sounds.track("focus")
        }
        jobs[sid] = scope.launch {
            try {
                AppState.addMsg(work(), sid, modeKey)
                if (attempt > 0) Sounds.sfx("sigh_relief") // vừa có mạng lại sau mấy lần thử
                settle(sid, failed = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(sid, modeKey, attempt, e, work)
                settle(sid, failed = true)
            }
        }
    }

    private fun fail(sid: String, modeKey: String, attempt: Int, e: Exception, work: suspend () -> Msg) {
        val problem = AiProblem.of(e)
        AppState.log("AI", e.message?.take(400) ?: problem.title)
        val again = { launch(sid, modeKey, 0, work) }
        val wait = AiProblem.NETWORK_RETRY_SEC.getOrNull(attempt)?.takeIf { problem.kind == AiProblem.Kind.NETWORK }
        AppState.problems[sid] = PendingProblem(problem, retry = again, autoAt = if (wait != null) System.currentTimeMillis() + wait * 1000L else 0)
        if (wait != null) retries[sid] = scope.launch {
            delay(wait * 1000L)
            retries.remove(sid)
            launch(sid, modeKey, attempt + 1, work)
        }
    }

    private fun settle(sid: String, failed: Boolean) {
        jobs.remove(sid)
        AppState.lastRunFailed = failed
        AppState.busySessions -= sid
        if (sid != AppState.currentSessionId) AppState.unseen += sid
        if (AppState.busySessions.isEmpty()) {
            focus?.cancel()
            Sounds.stopMusic()
        }
        Sounds.sfx(if (failed) "confused_tilt" else "done")
    }

    private fun clearProblem(sid: String) {
        retries.remove(sid)?.cancel()
        AppState.problems.remove(sid)
    }

    /** Để sau: cất thẻ lỗi, ghi lại một dòng để cuộc trò chuyện không bị cụt. */
    fun dismissProblem(sid: String) {
        val p = AppState.problems[sid] ?: return
        clearProblem(sid)
        AppState.addMsg(Msg("ai", p.problem.title + ". Bạn gửi lại tin nhắn khi sẵn sàng."), sid)
    }

    fun retry(sid: String) {
        val again = AppState.problems[sid]?.retry ?: return
        clearProblem(sid)
        again()
    }

    private fun chat(text: String, sid: String) {
        val photos = pendingImages.toList()
        val files = pendingFiles.toList()
        pendingImages.clear()
        pendingFiles.clear()
        val ask = text.ifBlank { if (files.isEmpty()) "Mô tả giúp tôi ảnh này" else "Tóm tắt giúp tôi tệp này" }
        val fileText = files.filter { it.text.isNotBlank() }.joinToString("") { DocText.block(it.name, it.text) }
        AppState.addMsg(Msg("user", ask, attachments = photos.map { Msg.PHOTO } + files.map { it.name }, fileText = fileText), sid)
        val turns = turns(sid, ask + fileText, photos + files.flatMap { it.images })
        launch(sid, "chat") {
            val r = LlmGateway.complete(AppState.roleChat.value, turns, CHAT_SYSTEM, AppState.webSearch.value, AppState.thinking.value)
            Msg("ai", r.text, thinking = r.thinking, sources = r.sources)
        }
    }

    private fun code(text: String, sid: String) {
        AppState.addMsg(Msg("user", text), sid)
        val turns = turns(sid, text, emptyList())
        launch(sid, "code") {
            val r = LlmGateway.complete(AppState.roleCode.value, turns, CODE_SYSTEM, false, AppState.thinking.value)
            val html = extractHtml(r.text)
            if (html != null) AppState.setCodeHtml(html, sid)
            val shown = if (html != null) r.text.replace(Regex("```html[\\s\\S]*?```", RegexOption.IGNORE_CASE), "").trim().ifBlank { "Đã tạo trang. Mở Xem trước để xem kết quả." } else r.text
            Msg("ai", shown)
        }
    }

    private fun image(ctx: Context, text: String, sid: String) {
        val ref = pendingImages.firstOrNull()
        pendingImages.clear()
        AppState.addMsg(Msg("user", text, attachments = if (ref != null) listOf("ảnh tham chiếu") else emptyList()), sid, "img")
        val ratio = AppState.imgRatio.value
        val style = AppState.imgStyle.value
        launch(sid, "img") {
            val src = AppKeySource.instance
            val gk = src?.let { KeyRouter.imageKey(it, LlmGateway.limiter) }
            val chain = ProviderRouter.imageChain(AppState.roleImage.value, gk != null)
            val res = ImageFallbackClient.generate(chain, text, ratio, style, ref, gk) { k ->
                if (src != null) LlmGateway.takeTurn(k, src)
            }
            val dir = File(ctx.filesDir, "images").apply { mkdirs() }
            val f = File(dir, "img_" + System.currentTimeMillis() + ".png")
            withContext(Dispatchers.IO) { f.writeBytes(res.bytes) }
            val note = if (res.notes.isEmpty()) "Nguồn: ${res.usedModel}" else "Nguồn: ${res.usedModel} (đã chuyển nguồn dự phòng)"
            Msg("ai", note, imagePath = f.absolutePath)
        }
    }

    private fun agent(ctx: Context, text: String, sid: String) {
        clearProblem(sid)
        AppState.addMsg(Msg("user", text), sid, "agent")
        startAgent(ctx, text, sid)
    }

    private fun startAgent(ctx: Context, text: String, sid: String) {
        if (AgentRuntime.ready(ctx) != null || !AgentRuntime.overlayOk(ctx)) {
            // Thẻ hướng dẫn cấp quyền hiện ngay dưới tin nhắn; đủ quyền thì bấm một nút là chạy.
            AgentRuntime.halted.value = Halted(text.take(60), wasRunning = false, sessionId = sid, retry = { startAgent(ctx, text, sid) })
            return
        }
        val next = AgentRuntime.continueAsk(sid, text)
        if (next != null) AgentRuntime.startPrompt(ctx, next, sid, label = text) else AgentRuntime.startPrompt(ctx, text, sid)
    }

    /** Phiên bị xóa hẳn: dừng mọi việc còn chạy của phiên đó. */
    fun onSessionDeleted(sid: String) {
        clearProblem(sid)
        jobs.remove(sid)?.cancel()
        if (sid in AppState.busySessions) {
            AppState.busySessions -= sid
            if (AppState.busySessions.isEmpty()) {
                focus?.cancel()
                Sounds.stopMusic()
            }
        }
        val run = AgentRuntime.ui.value
        if (run.running && run.sessionId == sid) AgentRuntime.stop()
    }
}
