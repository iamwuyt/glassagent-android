package com.glassagent.android.assist

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.agent.SkillGuide
import com.glassagent.android.agent.VoiceRunEvent
import com.glassagent.android.agent.local.Choice
import com.glassagent.android.agent.local.LocalActionExecutor
import com.glassagent.android.agent.local.LocalActionExecutor.Decision
import com.glassagent.android.agent.local.LocalActionRegistry
import com.glassagent.android.agent.local.LocalAsk
import com.glassagent.android.agent.local.LocalGuess
import com.glassagent.android.agent.local.LocalMatch
import com.glassagent.android.agent.local.Question
import com.glassagent.android.ai.ChatTurn
import com.glassagent.android.ai.Http
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.NoKeyException
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.bridge.Peer
import com.glassagent.android.data.AppState
import com.glassagent.android.data.DailySkills
import com.glassagent.android.data.Msg
import com.glassagent.android.sound.Sounds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Trợ lý giọng nói: nhận 1 câu, tự trả lời hoặc giao cho Agent thao tác, rồi đọc kết quả. */
object Assistant {
    /** ASK: Lumi hỏi lại trước khi chạy một lệnh dễ nhầm, trả lời bằng nút trên thẻ hoặc bằng lời. */
    enum class Phase { LISTENING, THINKING, ASK, ANSWER, PROBLEM }

    /** Quyền còn thiếu, để hiện nút mở đúng trang cài đặt. */
    enum class Fix { MIC, ACCESSIBILITY, OVERLAY, KEY }

    var phase by mutableStateOf(Phase.LISTENING)
    var heard by mutableStateOf("")
    var reply by mutableStateOf("")
    var level by mutableFloatStateOf(0f)
    var fix by mutableStateOf<Fix?>(null)

    /** [skillId] khác null: đang hỏi thông tin còn thiếu của một quy trình chưa chạy, [goal] là câu người dùng đã nói. */
    private class FollowUp(val goal: String, val question: String, val skillId: String? = null, val at: Long = System.currentTimeMillis())

    private var followUp: FollowUp? = null

    /** Ô "Điều khiển PC" vừa bấm lúc nào, và khung đang mở có gửi câu nói cho máy tính không. Không đi qua Intent vì ứng dụng khác cũng mở được khung này. */
    private var pcAskedAt = 0L
    var toPc by mutableStateOf(false)
        private set

    /** Câu lệnh đang được hỏi lại. */
    private var asked = ""
    /** Bật micro của khung trợ lý đang mở. */
    var listen: (() -> Unit)? = null
    private var byVoice = false
    var shown = false
        private set
    private var lastGoal = ""
    private var pausedRun = false
    private var job: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Lịch sử trợ lý gom theo ngày, xem lại được trong Lịch sử. */
    private fun sessionId() = "voice-" + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    fun init() {
        AgentRuntime.onVoiceRun = { e -> AppState.onMain { onRunEvent(e) } }
    }

    /** Mở trợ lý từ phím tắt. Dùng dịch vụ Trợ năng để được phép mở khi app đang ở nền. */
    fun open(ctx: Context) {
        val from: Context = GlassAccessibilityService.instance ?: ctx
        try {
            from.startActivity(Intent(ctx, AssistActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            AppState.log("Agent", "Không mở được trợ lý: ${e.message}")
        }
    }

    fun askForPc() {
        pcAskedAt = System.currentTimeMillis()
    }

    fun locked(ctx: Context): Boolean = (ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked

    /** Màn hình trợ lý hiện lên. Trả về câu cần đọc trước khi nghe (khi Agent đang hỏi lại), hoặc null. */
    fun onOpen(): String? {
        Speaker.stop()
        shown = true
        toPc = System.currentTimeMillis() - pcAskedAt < 10_000L
        pcAskedAt = 0L
        // Câu hỏi cũ quá 2 phút thì bỏ, coi như yêu cầu mới.
        if (System.currentTimeMillis() - (followUp?.at ?: 0L) > 120_000L) followUp = null
        // Agent đang chạy thì tạm dừng, nếu không nó sẽ bấm nhầm vào khung trợ lý.
        val run = AgentRuntime.ui.value
        if (run.running && !run.paused) {
            AgentRuntime.togglePause()
            pausedRun = true
        }
        return followUp?.question
    }

    fun onClose() {
        shown = false
        toPc = false
        job?.cancel()
        job = null
        Speaker.stop()
        followUp = null
        resumeRun()
    }

    private fun resumeRun() {
        if (pausedRun && AgentRuntime.ui.value.let { it.running && it.paused }) AgentRuntime.togglePause()
        pausedRun = false
    }

    fun listening() {
        // Nhạc đang phát sẽ lọt vào micro.
        Sounds.stopMusic()
        phase = Phase.LISTENING
        heard = ""
        reply = followUp?.question ?: ""
        fix = null
        level = 0f
    }

    fun problem(text: String, need: Fix? = null) {
        Sounds.sfx("confused_tilt")
        phase = Phase.PROBLEM
        reply = text
        fix = need
    }

    private fun answer(ctx: Context, text: String, msg: Msg = Msg("ai", text), sound: String = "done") {
        phase = Phase.ANSWER
        Sounds.sfx(sound)
        reply = text
        fix = null
        AppState.addMsg(msg, sessionId(), "agent")
        Speaker.speak(ctx, text)
    }

    /** Lumi vừa hiện thẻ hỏi lại: đọc câu hỏi, rồi nghe tiếp nếu người dùng đang ra lệnh bằng giọng nói. */
    fun askAloud(q: Question) {
        if (q.others == null) return // việc Tầng Cam phải bấm nút, không duyệt bằng lời
        asked = heard
        phase = Phase.ASK
        Speaker.speak(AppState.app, q.text) {
            if (byVoice) scope.launch {
                delay(500) // cho tiếng báo tắt hẳn, khỏi lọt vào micro
                if (LocalAsk.now === q) listen?.invoke()
            }
        }
    }

    /** "Đúng rồi", "hủy" hoặc "hỏi AI". Nói câu khác thì vẫn chờ, không đoán bừa. */
    private fun replyAloud(text: String) {
        val choice = when (LocalActionRegistry.router.answer(text)) {
            "yes" -> Choice.RUN
            "no" -> Choice.NO
            "ai" -> Choice.AI
            else -> null
        }
        heard = asked
        if (choice == null) {
            phase = Phase.ASK
            Sounds.sfx("confused_tilt")
            reply = "Mình chưa rõ. Bạn nói \"đúng rồi\", \"hủy\", \"hỏi AI\" hoặc bấm nút trên thẻ nhé."
        } else {
            reply = ""
            LocalAsk.reply(choice)
        }
    }

    /** Xử lý 1 câu; [close] đóng khung trợ lý để Agent thao tác trên ứng dụng phía sau. */
    fun handle(ctx: Context, said: String, spoken: Boolean = false, close: () -> Unit) {
        val text = said.trim()
        if (text.isEmpty() || phase == Phase.THINKING) return
        if (LocalAsk.now?.others != null) return replyAloud(text)
        byVoice = spoken
        Sounds.sfx("voice_stop")
        heard = text
        reply = ""
        fix = null
        phase = Phase.THINKING
        val history = AppState.session(sessionId())?.messages.orEmpty().takeLast(6)
            .map { ChatTurn(if (it.role == "user") "user" else "assistant", it.text) }
        AppState.addMsg(Msg("user", text), sessionId(), "agent")
        val skills = AppState.skills.toList() + DailySkills.all
        val follow = followUp
        followUp = null
        val quick = VoiceRouter.local(text, skills)
        if (toPc) {
            act(ctx, if (quick is VoiceIntent.Pc || quick == VoiceIntent.Stop) quick else VoiceIntent.Pc(text), close)
            return
        }
        if (follow?.skillId != null && quick != VoiceIntent.Stop) {
            heard = "${follow.goal} $text"
            act(ctx, VoiceIntent.RunSkill(follow.skillId, text), close)
            return
        }
        if (follow != null && quick != VoiceIntent.Stop) {
            act(ctx, VoiceIntent.Do(VoiceRouter.followUpGoal(follow.goal, follow.question, text)), close)
            return
        }
        val local = VoiceRouter.instant(text, skills, near = AppState.localConfirm.value != LocalGuess.OFF, habits = AppState.habits)
        if (local == null && quick != null && quick !is VoiceIntent.OpenApp) {
            act(ctx, quick, close)
            return
        }
        job = scope.launch {
            // Việc làm được tại máy thì xong ngay, không gọi AI. Không có ứng dụng nào khớp tên thì để AI hiểu lại câu nói.
            if (local != null && runLocal(ctx, local, text, close)) return@launch
            try {
                val now = SimpleDateFormat("HH:mm EEEE dd/MM/yyyy", Locale("vi", "VN")).format(Date())
                val r = LlmGateway.complete(
                    AppState.roleAgent.value, history + ChatTurn("user", text),
                    VoiceRouter.system(now, skills, text), AppState.webSearch.value, json = true, fit = true,
                )
                act(ctx, VoiceRouter.parse(r.text, text, skills), close)
            } catch (e: CancellationException) {
                throw e
            } catch (e: NoKeyException) {
                problem("Chưa có API Key nên trợ lý chưa hiểu được yêu cầu.", Fix.KEY)
            } catch (e: Exception) {
                AppState.log("Agent", "Trợ lý không gọi được AI: " + Http.friendly(e).take(200))
                problem("Không gọi được AI. Kiểm tra mạng và API Key rồi thử lại.")
            }
        }
    }

    /** Trình chọn ảnh, chọn tệp che khung trợ lý nên khung đóng ngay; việc vẫn chạy tiếp và được đọc kết quả khi xong. */
    private fun runBehind(ctx: Context, m: LocalMatch, said: String, close: () -> Unit) {
        val app = ctx.applicationContext
        stopOldRun()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val r = LocalActionExecutor.run(app, m, said, sessionId()) ?: return@launch
            AppState.addMsg(r.msg, sessionId(), "agent")
            Speaker.speak(app, r.text)
        }
        close()
    }

    private suspend fun runLocal(ctx: Context, g: LocalGuess, said: String, close: () -> Unit): Boolean {
        val next = LocalActionExecutor.decide(ctx, g, said, sessionId())
        phase = Phase.THINKING
        val m = when (next) {
            is Decision.Run -> next.m
            is Decision.Stop -> {
                answer(ctx, next.out.text, next.out.msg, "reject_cancel")
                return true
            }
            Decision.ToAi -> return false
        }
        if (LocalActionRegistry.picks(m)) {
            runBehind(ctx, m, said, close)
            return true
        }
        val r = LocalActionExecutor.run(ctx, m, said, sessionId()) ?: return false
        if (r.ok && r.opened) {
            // Vừa mở màn hình khác: nhường chỗ, và Agent không được bấm tiếp lên màn hình đó.
            stopOldRun()
            Sounds.sfx("done")
            AppState.addMsg(r.msg, sessionId(), "agent")
            close()
        } else if (r.ok) answer(ctx, r.text, r.msg)
        else {
            AppState.addMsg(r.msg, sessionId(), "agent")
            problem(r.text)
        }
        return true
    }

    private fun act(ctx: Context, intent: VoiceIntent, close: () -> Unit) {
        when (intent) {
            is VoiceIntent.Answer -> answer(ctx, intent.text)
            is VoiceIntent.Stop -> {
                if (AgentRuntime.ui.value.running) stopOldRun()
                if (toPc) PcBridge.stopCommands()
                close()
            }
            is VoiceIntent.Pc -> {
                val sent = PcBridge.connected && PcBridge.command(Peer.PC, intent.command) { r ->
                    // PC làm xong thì đọc kết quả, dù khung trợ lý đã đóng.
                    val t = if (r.state == "done") r.message.ifBlank { "Máy tính đã làm xong." } else "Máy tính chưa làm được. ${r.message}"
                    AppState.addMsg(Msg("ai", t), sessionId(), "agent")
                    if (!AgentRuntime.ui.value.running) Speaker.speak(ctx.applicationContext, t)
                }
                if (sent) answer(ctx, "Đã nhờ máy tính làm.") else problem("Chưa kết nối với máy tính. Mở Cài đặt, mục Thiết bị.")
            }
            is VoiceIntent.OpenApp -> Unit // tác vụ tại máy số 171 lo việc này
            is VoiceIntent.RunSkill -> {
                val s = AppState.findSkill(intent.skillId)
                if (s == null) problem("Không tìm thấy Kĩ Năng này.")
                else if (!canRun(ctx)) Unit
                else if (SkillGuide.missingDetail(s, intent.detail)) {
                    // Hỏi ngay trong khung trợ lý rồi nghe tiếp, chưa chạy gì.
                    followUp = FollowUp(heard, s.ask, s.id)
                    phase = Phase.ANSWER
                    open(ctx)
                } else {
                    pausedRun = false
                    val guided = s.guide.isNotEmpty()
                    lastGoal = if (guided) SkillGuide.goal(s, intent.detail, heard) else "Chạy Kĩ Năng \"${s.name}\""
                    AgentRuntime.startSkill(ctx.applicationContext, s, sessionId = sessionId(), rounds = 1, voice = true,
                        detail = intent.detail, heard = if (guided || s.phrase.isNotEmpty()) heard else "", values = intent.values)
                    close()
                    Speaker.speak(ctx, if (guided) "Vâng, ${s.name}" else "Đang chạy ${s.name}")
                }
            }
            is VoiceIntent.Do -> if (canRun(ctx)) {
                pausedRun = false
                lastGoal = intent.goal
                AgentRuntime.startPrompt(ctx.applicationContext, intent.goal, sessionId(), voice = true, heard = heard)
                close()
                Speaker.speak(ctx, "Vâng, mình làm ngay")
            }
        }
    }

    private fun stopOldRun() {
        pausedRun = false
        if (AgentRuntime.ui.value.running) AgentRuntime.stop()
    }

    private fun canRun(ctx: Context): Boolean {
        val err = AgentRuntime.ready(ctx)
        return when {
            err != null -> {
                problem("Cần bật Dịch vụ Trợ năng để trợ lý tự bấm trên màn hình.", Fix.ACCESSIBILITY)
                false
            }
            !AgentRuntime.overlayOk(ctx) -> {
                problem("Cần quyền Hiển thị trên ứng dụng khác để hiện Mini-Bar và nút dừng.", Fix.OVERLAY)
                false
            }
            else -> true
        }
    }

    private fun onRunEvent(e: VoiceRunEvent) {
        val ctx = AppState.app
        when (e) {
            is VoiceRunEvent.Approval -> Speaker.speak(ctx, "Cần bạn duyệt trên màn hình. " + e.label)
            is VoiceRunEvent.Done -> {
                val q = e.question
                if (q != null) {
                    followUp = FollowUp(lastGoal, q)
                    open(ctx)
                    // Máy chặn mở cửa sổ khi chạy nền (hay gặp trên Xiaomi) thì ít nhất vẫn đọc câu hỏi.
                    scope.launch {
                        delay(1500)
                        if (!shown) Speaker.speak(ctx, "$q Mở trợ lý để trả lời.")
                    }
                } else {
                    // Thông báo lỗi kỹ thuật dài thì chỉ đọc câu ngắn, chi tiết đã nằm trong lịch sử.
                    Speaker.speak(ctx, if (e.summary.startsWith("Lỗi")) "Mình chưa làm được, chi tiết có trong ứng dụng." else e.summary)
                }
            }
        }
    }
}
