package com.glassagent.android.ui

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.ai.ChatTurn
import com.glassagent.android.ai.ImageFallbackClient
import com.glassagent.android.ai.KeyRouter
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.NoKeyException
import com.glassagent.android.ai.ProviderRouter
import com.glassagent.android.data.AppKeySource
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Msg
import com.glassagent.android.sound.Sounds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/** Gửi tin nhắn cho 4 chế độ và ghi kết quả vào phiên hiện tại. */
object ChatController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var focus: Job? = null

    /** Ảnh đính kèm chờ gửi (JPEG base64) và đường dẫn xem trước. */
    val pendingImages = mutableStateListOf<String>()

    private const val CHAT_SYSTEM =
        "Bạn là Lumi, trợ lý AI của app GlassAgent, trả lời bằng tiếng Việt, ngắn gọn, rõ ràng, thân thiện. Không dùng emoji."
    private const val CODE_SYSTEM =
        "Bạn là chuyên gia viết website. Trả lời bằng tiếng Việt, kèm đúng một khối mã html đầy đủ dạng ```html ... ``` " +
            "gồm HTML, CSS, JS trong một tệp duy nhất, responsive cho điện thoại, không phụ thuộc tệp ngoài. Không dùng emoji."

    private fun turns(extraUser: String, images: List<String>): List<ChatTurn> {
        // Tin nhắn người dùng vừa thêm đã nằm trong phiên: bỏ nó khỏi lịch sử rồi thêm lại kèm ảnh.
        val hist = AppState.currentMessages().dropLast(1).takeLast(12)
            .map { ChatTurn(if (it.role == "user") "user" else "assistant", it.text) }
        return hist + ChatTurn("user", extraUser, images)
    }

    private fun errorText(e: Throwable): String = when (e) {
        is NoKeyException -> "Chưa có API Key. Mở Cài đặt, tab Model AI để thêm Key."
        is com.glassagent.android.ai.AllProvidersFailedException -> "Không gọi được AI:\n" + (e.message ?: "").take(800)
        else -> "Lỗi: " + com.glassagent.android.ai.Http.friendly(e)
    }

    fun extractHtml(text: String): String? {
        val m = Regex("```html\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(text)
        if (m != null) return m.groupValues[1].trim()
        val t = text.trim()
        return if (t.startsWith("<!DOCTYPE", true) || t.startsWith("<html", true)) t else null
    }

    fun send(ctx: Context) {
        val text = AppState.composerDraft.trim()
        if (text.isEmpty() && pendingImages.isEmpty()) return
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

    private fun begin() {
        AppState.busy = true
        AppState.lastRunFailed = false
        Sounds.sfx("step")
        focus?.cancel()
        focus = scope.launch {
            // Nghĩ lâu thì có một đoạn nhạc tập trung.
            delay(6_000)
            Sounds.track("focus")
        }
    }

    private fun settle() {
        focus?.cancel()
        if (!AppState.busy) return // người dùng đã bấm dừng, tiếng dừng đã phát
        AppState.busy = false
        Sounds.stopMusic()
        Sounds.sfx(if (AppState.lastRunFailed) "confused_tilt" else "done")
    }

    private fun chat(text: String, sid: String) {
        val imgs = pendingImages.toList()
        pendingImages.clear()
        AppState.addMsg(Msg("user", text.ifBlank { "Mô tả giúp tôi ảnh này" }, attachments = imgs.map { "ảnh" }), sid)
        begin()
        job = scope.launch {
            try {
                val r = LlmGateway.complete(
                    AppState.roleChat.value, turns(text.ifBlank { "Mô tả giúp tôi ảnh này" }, imgs),
                    CHAT_SYSTEM, AppState.webSearch.value, AppState.thinking.value,
                )
                AppState.addMsg(Msg("ai", r.text, thinking = r.thinking, sources = r.sources), sid)
            } catch (e: Exception) {
                AppState.lastRunFailed = true
                AppState.addMsg(Msg("ai", errorText(e)), sid)
            } finally {
                settle()
            }
        }
    }

    private fun code(text: String, sid: String) {
        AppState.addMsg(Msg("user", text), sid)
        begin()
        job = scope.launch {
            try {
                val r = LlmGateway.complete(
                    AppState.roleCode.value, turns(text, emptyList()),
                    CODE_SYSTEM, false, AppState.thinking.value,
                )
                val html = extractHtml(r.text)
                if (html != null) AppState.setCodeHtml(html, sid)
                val shown = if (html != null) r.text.replace(Regex("```html[\\s\\S]*?```", RegexOption.IGNORE_CASE), "").trim().ifBlank { "Đã tạo trang. Mở Xem trước để xem kết quả." } else r.text
                AppState.addMsg(Msg("ai", shown), sid, "code")
            } catch (e: Exception) {
                AppState.lastRunFailed = true
                AppState.addMsg(Msg("ai", errorText(e)), sid, "code")
            } finally {
                settle()
            }
        }
    }

    private fun image(ctx: Context, text: String, sid: String) {
        val ref = pendingImages.firstOrNull()
        pendingImages.clear()
        AppState.addMsg(Msg("user", text, attachments = if (ref != null) listOf("ảnh tham chiếu") else emptyList()), sid, "img")
        begin()
        job = scope.launch {
            try {
                val src = AppKeySource.instance
                val gk = src?.let { KeyRouter.imageKey(it, LlmGateway.limiter) }
                val chain = ProviderRouter.imageChain(AppState.roleImage.value, gk != null)
                val res = ImageFallbackClient.generate(chain, text, AppState.imgRatio.value, AppState.imgStyle.value, ref, gk) { k ->
                    if (src != null) LlmGateway.takeTurn(k, src)
                }
                val dir = File(ctx.filesDir, "images").apply { mkdirs() }
                val f = File(dir, "img_" + System.currentTimeMillis() + ".png")
                kotlinx.coroutines.withContext(Dispatchers.IO) { f.writeBytes(res.bytes) }
                val note = if (res.notes.isEmpty()) "Nguồn: ${res.usedModel}" else "Nguồn: ${res.usedModel} (đã chuyển nguồn dự phòng)"
                AppState.addMsg(Msg("ai", note, imagePath = f.absolutePath), sid, "img")
            } catch (e: Exception) {
                AppState.lastRunFailed = true
                AppState.addMsg(Msg("ai", errorText(e)), sid, "img")
            } finally {
                settle()
            }
        }
    }

    private fun agent(ctx: Context, text: String, sid: String) {
        AppState.addMsg(Msg("user", text), sid, "agent")
        val err = AgentRuntime.ready(ctx)
        if (err != null) {
            AppState.addMsg(Msg("ai", err), sid, "agent")
            return
        }
        if (!AgentRuntime.overlayOk(ctx)) {
            AppState.addMsg(Msg("ai", "Chưa cấp quyền hiển thị trên ứng dụng khác. Mở Cài đặt, tab Quyền."), sid, "agent")
            Pickers.requestOverlay()
            return
        }
        val next = AgentRuntime.continueAsk(sid, text)
        if (next != null) AgentRuntime.startPrompt(ctx, next, sid, label = text) else AgentRuntime.startPrompt(ctx, text, sid)
    }

    fun cancel() {
        Sounds.stopMusic()
        Sounds.sfx("reject_cancel")
        job?.cancel()
        AppState.lastRunFailed = true
        AppState.busy = false
    }
}
