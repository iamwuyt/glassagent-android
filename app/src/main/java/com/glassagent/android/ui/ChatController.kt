package com.glassagent.android.ui

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.mutableStateListOf
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.JobReport
import com.glassagent.android.agent.Orchestrator
import com.glassagent.android.agent.Plan
import com.glassagent.android.agent.RunCard
import com.glassagent.android.agent.RunItem
import com.glassagent.android.agent.RunLog
import com.glassagent.android.agent.Situation
import com.glassagent.android.agent.ToolCall
import com.glassagent.android.agent.UiTask
import com.glassagent.android.agent.local.LocalActionExecutor
import com.glassagent.android.agent.local.LocalActionExecutor.Decision
import com.glassagent.android.agent.local.LocalGuess
import com.glassagent.android.agent.skills.SkillPhrase
import com.glassagent.android.ai.AiProblem
import com.glassagent.android.ai.ChatTurn
import com.glassagent.android.ai.ContextPacker
import com.glassagent.android.ai.DocText
import com.glassagent.android.ai.ModelQuota
import com.glassagent.android.ai.ImageFallbackClient
import com.glassagent.android.ai.KeyRouter
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.ProviderRouter
import com.glassagent.android.assist.VoiceRouter
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.bridge.Peer
import com.glassagent.android.data.AppKeySource
import com.glassagent.android.data.AppState
import com.glassagent.android.mcp.McpTalk
import com.glassagent.android.agent.local.LocalAsk
import com.glassagent.android.data.AttachReader
import com.glassagent.android.data.Attached
import com.glassagent.android.data.DailySkills
import com.glassagent.android.data.Msg
import com.glassagent.android.data.PendingProblem
import com.glassagent.android.data.UnreadableFile
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.sound.Sounds
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    private const val CODE_SYSTEM =
        "Bạn là chuyên gia viết website. Trả lời bằng tiếng Việt, kèm đúng một khối mã html đầy đủ dạng ```html ... ``` " +
            "gồm HTML, CSS, JS trong một tệp duy nhất, responsive cho điện thoại, không phụ thuộc tệp ngoài. Không dùng emoji."

    /** Lịch sử của phiên kèm tin nhắn vừa thêm (tin này đã nằm trong phiên nên bỏ ra rồi thêm lại kèm ảnh). */
    private fun turns(sid: String, extraUser: String, images: List<String>): List<ChatTurn> {
        val hist = AppState.session(sid)?.messages.orEmpty().dropLast(1).takeLast(40)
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
            com.glassagent.android.data.Mode.CHAT -> chat(ctx, text, sid)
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
            } catch (e: Exception) {
                // Người dùng dừng thì phiên đã được dọn. Còn lại, kể cả bị hủy từ bên trong, phải mở khóa phiên, không thì nút Gửi im luôn.
                if (e is CancellationException && !isActive) throw e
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

    /** Bấm một gợi ý: làm ngay, chỉ gọi AI khi người dùng chọn "Để AI xử lý" trên thẻ hỏi lại. */
    fun runChip(ctx: Context, say: String) {
        val sid = AppState.currentSessionId
        val modeKey = AppState.mode.key
        AppState.addMsg(Msg("user", say), sid, modeKey)
        local(ctx, say, sid, modeKey) { if (modeKey == "agent") startAgent(ctx, say, sid) else askChat(say, emptyList(), sid) }
    }

    /** Câu làm được ngay tại máy thì làm luôn, 0 token; không được thì [ask] nhờ AI. Tin của người dùng đã nằm trong phiên. */
    private fun local(ctx: Context, text: String, sid: String, modeKey: String, ask: () -> Unit) {
        val g = VoiceRouter.instant(text, AppState.skills.toList() + DailySkills.all, near = AppState.localConfirm.value != LocalGuess.OFF, habits = AppState.habits) ?: return ask()
        clearProblem(sid)
        scope.launch {
            val r = when (val next = LocalActionExecutor.decide(ctx, g, text, sid)) {
                is Decision.Run -> LocalActionExecutor.run(ctx, next.m, text, sid) ?: return@launch ask()
                is Decision.Stop -> next.out
                Decision.ToAi -> return@launch ask()
            }
            AppState.addMsg(r.msg, sid, modeKey)
            aside(ctx, r.msg.text)
            Sounds.sfx(if (r.ok) "done" else if (r.stopped) "reject_cancel" else "confused_tilt")
        }
    }

    private fun chat(ctx: Context, text: String, sid: String) {
        val photos = pendingImages.toList()
        val files = pendingFiles.toList()
        pendingImages.clear()
        pendingFiles.clear()
        val ask = text.ifBlank { if (files.isEmpty()) "Mô tả giúp tôi ảnh này" else "Tóm tắt giúp tôi tệp này" }
        val fileText = files.filter { it.text.isNotBlank() }.joinToString("") { DocText.block(it.name, it.text) }
        AppState.addMsg(Msg("user", ask, attachments = photos.map { Msg.PHOTO } + files.map { it.name }, fileText = fileText), sid)
        val images = photos + files.flatMap { it.images }
        if (images.isEmpty() && fileText.isEmpty()) local(ctx, ask, sid, "chat") { askChat(ask, images, sid) } else askChat(ask + fileText, images, sid)
    }

    private fun askChat(ask: String, images: List<String>, sid: String) {
        val turns = turns(sid, ask, images)
        val kind = ModelQuota.chatKind(turns.filter { it.role == "user" }.map { it.text }, AppState.thinking.value)
        launch(sid, "chat") {
            val r = McpTalk.answer(ContextPacker.chatSystem(AppState.userName.value), turns, { LocalAsk.allowed(AppState.app, it) }) { system, talk ->
                LlmGateway.complete(AppState.roleChat.value, talk, system, AppState.webSearch.value, AppState.thinking.value, fit = true, kind = kind)
            }
            Msg("ai", r.text, thinking = r.thinking, sources = r.sources)
        }
    }

    private fun code(text: String, sid: String) {
        AppState.addMsg(Msg("user", text), sid)
        val turns = turns(sid, text, emptyList())
        launch(sid, "code") {
            val r = LlmGateway.complete(AppState.roleCode.value, turns, CODE_SYSTEM, false, AppState.thinking.value, kind = ModelQuota.DEEP)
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

    /** Nhắn từ Mini-Bar khi đang ở ứng dụng khác thì không thấy khung chat, nên nói thêm một câu ngắn trên màn hình. */
    private fun aside(ctx: Context, text: String) {
        if (!AppForeground.inApp.value) Toast.makeText(ctx, text.take(160), Toast.LENGTH_LONG).show()
    }

    fun agent(ctx: Context, text: String, sid: String) {
        clearProblem(sid)
        AppState.skillOffers.remove(sid)
        AppState.addMsg(Msg("user", text), sid, "agent")
        if (sid in asked || AgentRuntime.isAsking(sid)) startAgent(ctx, text, sid) else local(ctx, text, sid, "agent") { startAgent(ctx, text, sid) }
    }

    /** Tin nhắn đang chờ bộ não đọc, theo phiên: nhắn liền mấy tin thì đọc chung, không bỏ tin nào. */
    private val unread = HashMap<String, List<String>>()

    /** Phiên mà bộ não vừa hỏi lại: câu kế tiếp là lời đáp, không phải lệnh tại máy. */
    private val asked = HashSet<String>()

    init {
        AgentRuntime.onReport = ::report
    }

    /** Nhắn từ Mini-Bar cho việc đang chạy: bộ não đọc xem đây là lời dặn thêm, câu hỏi hay việc khác. false: không có việc nào đang nhận tin. */
    fun tellRunning(ctx: Context, text: String): Boolean {
        val sid = AgentRuntime.listeningIn() ?: return false
        clearProblem(sid)
        AppState.addMsg(Msg("user", text), sid, "agent")
        startAgent(ctx, text, sid)
        return true
    }

    /** Bộ não đọc cuộc trò chuyện rồi tự chọn: trả lời, hỏi lại, tra cứu hay giao việc cho Agent. */
    private fun startAgent(ctx: Context, text: String, sid: String) {
        val live = AgentRuntime.listeningIn() == sid
        // Câu gọi Kĩ Năng đã học thì chạy thẳng, không tốn lượt AI nào.
        if (!live && sid !in asked && !AgentRuntime.isAsking(sid) && SkillPhrase.match(text, AppState.skills.toList()) != null) return handOver(ctx, text, sid) { AgentRuntime.startAsk(ctx, text, sid) }
        asked -= sid
        // Nhắn thêm trong lúc bộ não còn đang đọc: đọc lại từ đầu cùng với tin trước.
        jobs.remove(sid)?.cancel()
        val texts = unread[sid].orEmpty() + (AgentRuntime.continueAsk(sid, text) ?: text)
        unread[sid] = texts
        think(ctx, texts, sid)
    }

    /** [texts]: các tin cần đọc, đều đã nằm trong phiên. */
    private fun think(ctx: Context, texts: List<String>, sid: String, attempt: Int = 0) {
        val said = texts.joinToString("\n")
        val label = AppState.session(sid)?.messages.orEmpty().lastOrNull { it.role == "user" }?.text ?: texts.last()
        clearProblem(sid)
        val live = AgentRuntime.listeningIn() == sid
        val me = Any()
        if (live) AgentRuntime.holdFor(me)
        AppState.busySessions += sid
        AgentRuntime.talk("Lumi đang đọc", label)
        jobs[sid] = scope.launch {
            try {
                val talk = AppState.session(sid)?.let { s ->
                    var left = texts.size
                    s.copy(messages = s.messages.dropLastWhile { it.role == "user" && left-- > 0 })
                }
                val now = if (live) AgentRuntime.situation() else Situation(talk?.messages?.lastOrNull { it.card.isNotEmpty() }?.card.orEmpty())
                val read = Orchestrator.decide(said, talk, now, { full -> withContext(Dispatchers.IO) { runLog(ctx, sid, full) } }) { LocalAsk.allowed(AppState.app, it) }
                if (read != null && read.memo.isNotEmpty() && talk != null && Orchestrator.wantsMemo(talk)) AppState.setMemo(read.memo, talk.messages.size - Orchestrator.KEEP, sid)
                val plan = read ?: Plan(listOf(ToolCall.Run(Orchestrator.settle(UiTask(), said, emptyList(), now.card))))
                settled(sid)
                plan.calls.forEach { act(ctx, it, said, label, sid, live, plan.sources) }
            } catch (e: Exception) {
                if (e is CancellationException && !isActive) throw e
                settled(sid)
                // Đang có việc chạy thì cứ chuyển lời cho Agent, bước sau nó tự đọc.
                if (!live || !AgentRuntime.tellMore(said)) stuck(ctx, texts, sid, attempt, e)
            } finally {
                // Thả ra sau khi lời dặn đã tới nơi, để Agent không kịp làm thêm bước nào theo ý cũ.
                AgentRuntime.release(me)
            }
        }
    }

    private fun settled(sid: String) {
        unread -= sid
        jobs.remove(sid)
        AppState.busySessions -= sid
    }

    private fun act(ctx: Context, call: ToolCall, said: String, label: String, sid: String, live: Boolean, sources: List<String>) {
        when (call) {
            is ToolCall.Reply -> tell(ctx, call.message, sid, sources)
            is ToolCall.Ask -> {
                asked += sid
                tell(ctx, call.question, sid)
            }
            is ToolCall.Run -> {
                val task = call.task
                if (live && !task.later && AgentRuntime.tellMore(task.prompt(said), task)) return
                handOver(ctx, label, sid) { AgentRuntime.startPrompt(ctx, task.prompt(said), sid, label = label, task = task, chat = true) }
            }
            else -> Unit // Tra cứu đã làm xong trong Orchestrator.
        }
    }

    private fun tell(ctx: Context, text: String, sid: String, sources: List<String> = emptyList(), card: String = "") {
        AppState.addMsg(Msg("ai", text, sources = sources, card = card), sid, "agent")
        if (sid != AppState.currentSessionId) AppState.unseen += sid
        if (!AgentRuntime.talk("Lumi trả lời", text)) aside(ctx, text)
    }

    /** Nguồn AI lỗi: hiện thẻ lỗi có nút thử lại; mất mạng thì tự thử lại vài lần. */
    private fun stuck(ctx: Context, texts: List<String>, sid: String, attempt: Int, e: Exception) {
        val problem = AiProblem.of(e)
        AppState.log("AI", e.message?.take(400) ?: problem.title)
        AgentRuntime.talk("Lumi chưa trả lời được", problem.title)
        val wait = AiProblem.NETWORK_RETRY_SEC.getOrNull(attempt)?.takeIf { problem.kind == AiProblem.Kind.NETWORK }
        AppState.problems[sid] = PendingProblem(problem, retry = { think(ctx, texts, sid) }, autoAt = if (wait != null) System.currentTimeMillis() + wait * 1000L else 0)
        Sounds.sfx("confused_tilt")
        if (wait != null) retries[sid] = scope.launch {
            delay(wait * 1000L)
            retries.remove(sid)
            think(ctx, texts, sid, attempt + 1)
        }
    }

    private fun runLog(ctx: Context, sid: String, full: Boolean): String = try {
        RunLog.latestOf(ctx, sid)?.let { RunLog.load(ctx, it) }?.let { if (full) JobReport.full(it) else JobReport.errors(it) }.orEmpty()
    } catch (_: Exception) {
        ""
    }

    /** Việc đọc giúp vừa xong: nhờ bộ não viết báo cáo từ thẻ; không viết được thì đưa thẳng các mục app đã ghi. */
    private fun report(sid: String, summary: String, card: String, items: List<RunItem>) {
        scope.launch {
            AgentRuntime.talk("Lumi đang viết báo cáo", summary)
            val text = try {
                Orchestrator.report(AppState.session(sid), card)
            } catch (e: Exception) {
                if (e is CancellationException && !isActive) throw e
                AppState.log("Agent", "Chưa viết được báo cáo: ${e.message?.take(120)}")
                null
            }
            tell(AppState.app, text ?: (summary + "\n\n" + RunCard.list(items)), sid, card = card)
        }
    }

    private fun handOver(ctx: Context, text: String, sid: String, go: () -> Unit) {
        // Thẻ hướng dẫn cấp quyền hiện ngay dưới tin nhắn; đủ quyền thì bấm một nút là chạy.
        if (AgentRuntime.askRights(ctx, text, sid) { handOver(ctx, text, sid, go) }) {
            AgentRuntime.talk("Lumi chưa làm được", "Thiếu quyền, mở GlassAgent để bật")
            return aside(ctx, "Lumi thiếu quyền để làm việc này. Mở GlassAgent để bật.")
        }
        go()
    }

    /** Phiên bị xóa hẳn: dừng mọi việc còn chạy của phiên đó. */
    fun onSessionDeleted(sid: String) {
        clearProblem(sid)
        jobs.remove(sid)?.cancel()
        unread -= sid
        asked -= sid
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
