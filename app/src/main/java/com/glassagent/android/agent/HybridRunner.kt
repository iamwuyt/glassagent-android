package com.glassagent.android.agent

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.glassagent.android.ai.ChatTurn
import com.glassagent.android.ai.GeminiClient
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.data.AppState
import com.glassagent.android.data.MemoryItem
import com.glassagent.android.data.Msg
import com.glassagent.android.data.Skill
import com.glassagent.android.data.SkillRepository
import com.glassagent.android.data.SkillStep
import com.glassagent.android.overlay.MiniBarService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.random.Random

data class RunUi(
    val visible: Boolean = false,
    val running: Boolean = false,
    val paused: Boolean = false,
    val title: String = "",
    val desc: String = "",
    val remainingSec: Int = 0,
    val infinite: Boolean = false,
    val approvalText: String? = null,
    val recording: Boolean = false,
    val dotCount: Int = 0,
    val swipeCount: Int = 0,
    val rounds: Int = 0,
    val pulse: Int = 0,
)

data class RunRequest(
    val label: String,
    val prompt: String?,
    val skill: Skill?,
    val runMode: String,
    val humanize: Boolean,
    val infinite: Boolean,
    val durationSec: Int,
    val targetLimit: Int?,
)

data class AgentAction(
    val action: String,
    val text: String = "",
    val index: Int = -1,
    val x: Float = -1f,
    val y: Float = -1f,
    val dir: String = "",
    val reason: String = "",
)

class RunStop(val summary: String, val success: Boolean) : Exception(summary)

object AgentRuntime {
    val ui = MutableStateFlow(RunUi())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var tick: Job? = null
    private var approval: CompletableDeferred<Boolean>? = null

    @Volatile
    private var deadline: Long = Long.MAX_VALUE

    @Volatile
    private var roundsDone: Int = 0

    @Volatile
    private var runCounter: Int = 0

    @Volatile
    private var runSession: String? = null

    @Volatile
    private var runSkill: Skill? = null

    private const val SYSTEM_AGENT =
        "Bạn là OS Agent điều khiển điện thoại Android qua Trợ năng. Mỗi lượt chỉ trả về MỘT đối tượng JSON, không giải thích thêm, " +
            "dạng: {\"action\":\"tap|swipe|input|back|home|open_app|wait|done|ask\",\"index\":số thứ tự phần tử hoặc -1," +
            "\"x\":tỷ lệ 0 đến 1,\"y\":tỷ lệ 0 đến 1,\"dir\":\"up|down|left|right\",\"text\":\"chữ cần nhập, tên ứng dụng, câu hỏi hoặc tóm tắt khi xong\"," +
            "\"reason\":\"lý do ngắn\"}. Ưu tiên dùng index trong danh sách phần tử. Khi mục tiêu đã hoàn thành trả action done. " +
            "Tuyệt đối không nhập OTP, mật khẩu, mã PIN và không chuyển tiền."

    // ---------------- Điều kiện sẵn sàng ----------------
    fun ready(ctx: Context): String? {
        if (!GlassAccessibilityService.isEnabled(ctx) || GlassAccessibilityService.instance == null) {
            return "Chưa bật Dịch vụ Trợ năng. Mở Cài đặt, tab Quyền để bật."
        }
        return null
    }

    fun overlayOk(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

    // ---------------- Điểm vào ----------------
    fun startPrompt(ctx: Context, prompt: String, sessionId: String? = null) {
        val req = RunRequest(
            label = prompt.take(60), prompt = prompt, skill = null, runMode = "ai",
            humanize = AppState.humanize.value, infinite = false,
            durationSec = AppState.durationSec.value.coerceAtLeast(120), targetLimit = null,
        )
        begin(ctx, req, sessionId)
    }

    fun startSkill(ctx: Context, skill: Skill, fromSchedule: Boolean = false, sessionId: String? = null) {
        val req = RunRequest(
            label = skill.name, prompt = null, skill = skill, runMode = AppState.runMode.value,
            humanize = AppState.humanize.value, infinite = AppState.loopInfinite.value,
            durationSec = AppState.durationSec.value,
            targetLimit = if (AppState.targetLimitOn.value) AppState.targetLimit.value else null,
        )
        begin(ctx, req, sessionId)
    }

    fun startFromPc(ctx: Context, prompt: String?, skillId: String?) {
        val skill = skillId?.let { id -> AppState.skills.firstOrNull { it.id == id } }
        if (skill != null) startSkill(ctx, skill) else if (!prompt.isNullOrBlank()) startPrompt(ctx, prompt)
    }

    fun startCurrentScript(ctx: Context, sessionId: String?) {
        val s = AppState.currentScript
        if (s == null) say(sessionId, "Chưa có kịch bản Auto Click. Dùng Chấm thao tác để ghi trước.") else startSkill(ctx, s, sessionId = sessionId)
    }

    private fun begin(ctx: Context, req: RunRequest, sessionId: String?) {
        val err = ready(ctx)
        if (err != null) {
            say(sessionId, err)
            AppState.log("Agent", err)
            return
        }
        stopInternal()
        val myId = ++runCounter
        runSession = sessionId
        runSkill = req.skill
        roundsDone = 0
        deadline = if (req.infinite) Long.MAX_VALUE else System.currentTimeMillis() + req.durationSec * 1000L
        ui.value = RunUi(
            visible = true, running = true, title = "Bắt đầu", desc = req.label,
            remainingSec = req.durationSec, infinite = req.infinite,
        )
        MiniBarService.show(ctx)
        tick = scope.launch {
            while (isActive) {
                delay(1000)
                val s = ui.value
                if (!s.running) continue
                if (s.paused) {
                    if (deadline != Long.MAX_VALUE) deadline += 1000
                } else if (!s.infinite) {
                    val rem = ((deadline - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(0)
                    if (rem != s.remainingSec) ui.update { it.copy(remainingSec = rem) }
                }
            }
        }
        job = scope.launch {
            try {
                execute(ctx, req, sessionId)
                if (myId == runCounter) finish(sessionId, "Hoàn tất ${roundsDone} lượt", true, req.skill)
            } catch (e: RunStop) {
                if (myId == runCounter) finish(sessionId, e.summary, e.success, req.skill)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (myId == runCounter) finish(sessionId, "Lỗi: ${e.message?.take(120)}", false, req.skill)
            }
        }
    }

    // ---------------- Điều khiển từ Mini-Bar ----------------
    fun togglePause() = ui.update { if (it.running) it.copy(paused = !it.paused) else it }

    fun stop() {
        approval?.complete(false)
        val had = ui.value.running
        runCounter++
        stopInternal()
        if (had) {
            finish(runSession, "Đã dừng", false, runSkill)
        } else {
            ui.update { it.copy(running = false, paused = false, approvalText = null, recording = false) }
            hideLater()
        }
    }

    private fun stopInternal() {
        job?.cancel()
        tick?.cancel()
        job = null
        tick = null
    }

    fun resolveApproval(ok: Boolean) {
        approval?.complete(ok)
    }

    private fun hideLater() {
        scope.launch {
            delay(5000)
            val s = ui.value
            if (!s.running && !s.recording) ui.update { it.copy(visible = false) }
        }
    }

    private fun say(sessionId: String?, text: String) {
        AppState.addMsg(Msg("ai", text), sessionId ?: AppState.currentSessionId, "agent")
    }

    private fun setStep(title: String, desc: String) {
        ui.update { it.copy(title = title, desc = desc, pulse = it.pulse + 1) }
    }

    private fun finish(sessionId: String?, summary: String, success: Boolean, skill: Skill?) {
        tick?.cancel()
        ui.update { it.copy(running = false, paused = false, approvalText = null, title = summary, desc = "", rounds = roundsDone) }
        AppState.log("Agent", summary)
        say(sessionId, summary)
        if (skill != null) updateSkillStats(skill, success)
        if (AppState.autoLearn.value && skill != null && roundsDone > 0) {
            AppState.addMemory("Tự học", "Chạy ${skill.name}: $roundsDone lượt. $summary")
        }
        hideLater()
    }

    private fun updateSkillStats(skill: Skill, success: Boolean) {
        val cur = AppState.skills.firstOrNull { it.id == skill.id } ?: return
        val runs = cur.runs + 1
        val rate = ((cur.successRate * cur.runs) + (if (success) 100 else 0)) / runs
        AppState.upsertSkill(cur.copy(runs = runs, successRate = rate))
    }

    // ---------------- Ghi thao tác ----------------
    fun startRecording(ctx: Context) {
        val err = ready(ctx)
        if (err != null) {
            AppState.log("Ghi", err)
            return
        }
        if (!overlayOk(ctx)) {
            AppState.log("Ghi", "Chưa cấp quyền Hiển thị trên ứng dụng khác")
            return
        }
        stopInternal()
        ui.value = RunUi(visible = true, recording = true, title = "Chấm thao tác", desc = "Chạm hoặc vuốt trên màn hình để ghi")
        MiniBarService.show(ctx)
    }

    fun recordCount(dots: Int, swipes: Int) {
        ui.update { it.copy(dotCount = dots, swipeCount = swipes, pulse = it.pulse + 1) }
    }

    fun finishRecording(steps: List<SkillStep>) {
        if (steps.isNotEmpty()) {
            val skill = Skill(
                id = "sk_rec_" + System.currentTimeMillis(),
                name = "Kĩ Năng ghi ${steps.size} bước",
                trigger = "",
                mode = "hybrid",
                humanize = true,
                steps = steps,
                memories = emptyList(),
            )
            AppState.upsertSkill(skill)
            AppState.onMain { AppState.currentScript = skill }
            AppState.log("Ghi", "Đã lưu ${steps.size} thao tác thành Kĩ Năng mới")
        } else {
            AppState.log("Ghi", "Không có thao tác nào được ghi")
        }
        ui.update { it.copy(recording = false, title = if (steps.isEmpty()) "Chưa ghi gì" else "Đã lưu Kĩ Năng", desc = "") }
        hideLater()
    }

    // ---------------- Đọc ngữ cảnh màn hình ----------------
    fun readScreen(ctx: Context) {
        val svc = GlassAccessibilityService.instance ?: return
        scope.launch {
            ui.update { it.copy(title = "Đang đọc", desc = "Phân tích màn hình hiện tại") }
            try {
                val nodes = svc.nodesNow()
                val (w, h) = svc.displaySize()
                val text = if (nodes.size >= 3) UiTreeParser.toPrompt(nodes, w, h) else ""
                val prompt = "Đây là nội dung màn hình điện thoại (ứng dụng ${svc.currentPackage()}):\n$text\n" +
                    "Hãy tóm tắt ngắn gọn trong 2 câu và đề xuất 1 hành động tiếp theo hữu ích."
                var answer: String? = null
                if (nodes.size < 3 && AppState.uiTreeVision.value) {
                    val key = AppState.keys.activeKey("gemini")
                    val b64 = VisionFallbackEngine.screenshotBase64()
                    if (key != null && b64 != null) {
                        answer = kotlinx.coroutines.withContext(Dispatchers.IO) {
                            GeminiClient.vision(key, "gemini-2.5-flash", "Tóm tắt ngắn gọn ảnh chụp màn hình này bằng tiếng Việt và đề xuất 1 hành động tiếp theo.", b64)
                        }
                    }
                }
                if (answer == null) {
                    answer = LlmGateway.complete(
                        AppState.roleAgent.value, listOf(ChatTurn("user", prompt)), null,
                        keyFor = { AppState.keys.activeKey(it) },
                    ).text
                }
                val ans: String = answer ?: ""
                ui.update { it.copy(title = "Màn hình hiện tại", desc = ans.take(260)) }
                AppState.log("Agent", "Đọc màn hình: " + ans.take(120))
            } catch (e: Exception) {
                ui.update { it.copy(title = "Không đọc được", desc = e.message?.take(100) ?: "") }
            }
        }
    }

    // ---------------- Thực thi ----------------
    private suspend fun execute(ctx: Context, req: RunRequest, sessionId: String?) {
        val svc = GlassAccessibilityService.instance ?: throw RunStop("Chưa bật Dịch vụ Trợ năng", false)
        val stopCfg = StopConfig(
            AppState.lowBattery.value, AppState.wifiLost.value, AppState.captcha.value, req.targetLimit,
        )
        say(sessionId, "Bắt đầu: ${req.label}")
        val skill = req.skill
        if (skill != null && req.runMode != "ai" && !SkillRepository.needsAi(skill)) {
            while (true) {
                currentCoroutineContext().ensureActive()
                checkStop(ctx, svc, stopCfg)
                runSkillOnce(ctx, svc, skill, req)
                roundsDone++
                ui.update { it.copy(rounds = roundsDone) }
                if (!req.infinite && System.currentTimeMillis() >= deadline) break
            }
        } else {
            val goal = if (skill != null) {
                "Thực hiện Kĩ Năng \"${skill.name}\". Các bước gợi ý: " +
                    skill.steps.joinToString("; ") {
                        if (it.type == "instruction") "${it.order}. ${it.text}" else "${it.order}. ${it.type} ${it.targetText}"
                    } + skill.memories.joinToString("") { "\nLưu ý: " + it.text }
            } else req.prompt ?: ""
            runAi(ctx, svc, goal, stopCfg)
            roundsDone = maxOf(roundsDone, 1)
        }
    }

    private fun checkStop(ctx: Context, svc: GlassAccessibilityService, cfg: StopConfig) {
        val text = if (cfg.captchaDetect) svc.screenText() else ""
        val reason = SmartStopMonitor.evaluate(cfg, SmartStopMonitor.snapshot(ctx, text, roundsDone))
        if (reason != null) {
            throw RunStop("Dừng thông minh: ${reason.label}", roundsDone > 0)
        }
    }

    private suspend fun waitIfPaused() {
        while (ui.value.paused) {
            delay(200)
            currentCoroutineContext().ensureActive()
        }
    }

    private fun nextDelayMs(req: RunRequest): Long {
        val base = if (AppState.tapRandom.value) {
            val lo = minOf(AppState.tapMin.value, AppState.tapMax.value)
            val hi = maxOf(AppState.tapMin.value, AppState.tapMax.value)
            lo + Random.nextFloat() * (hi - lo)
        } else AppState.tapFixed.value
        val f = if (req.humanize) 0.9f + Random.nextFloat() * 0.3f else 1f
        return (base * f * 1000f).toLong().coerceAtLeast(150L)
    }

    private fun riskCfg() = RiskConfig(
        orangeAsk = AppState.riskOrange.value || AppState.askBeforePost.value,
        redLock = AppState.riskRed.value,
    )

    private fun tierFor(label: String, pkg: String?, stepTier: String? = null): RiskTier {
        val cfg = riskCfg()
        var t = RiskGuard.classify(label, pkg, cfg)
        if (stepTier != null) {
            var s = RiskGuard.fromKey(stepTier)
            if (s == RiskTier.RED && !cfg.redLock) s = RiskTier.ORANGE
            t = RiskGuard.max(t, s)
        }
        if (t == RiskTier.GREEN && !AppState.riskGreen.value) t = RiskTier.ORANGE
        return t
    }

    private suspend fun gate(tier: RiskTier, label: String) {
        when (tier) {
            RiskTier.RED -> throw RunStop("Tầng Đỏ khóa cứng: $label", false)
            RiskTier.ORANGE -> {
                val ok = askApproval(label)
                if (!ok) throw RunStop("Đã hủy ở bước cần duyệt: $label", false)
            }
            RiskTier.GREEN -> {}
        }
    }

    private suspend fun askApproval(text: String): Boolean {
        if (!overlayOk(AppState.app)) {
            AppState.log("Agent", "Cần duyệt nhưng chưa có quyền hiển thị Mini-Bar, bỏ qua bước: $text")
            return false
        }
        val d = CompletableDeferred<Boolean>()
        approval = d
        ui.update { it.copy(approvalText = text) }
        val r = withTimeoutOrNull(60_000L) { d.await() } ?: false
        ui.update { it.copy(approvalText = null) }
        approval = null
        return r
    }

    private fun describe(s: SkillStep): String = when (s.type) {
        "tap" -> "Chạm " + (if (s.targetText.isNotEmpty()) s.targetText else "(%.0f%%, %.0f%%)".format(s.xRatio * 100, s.yRatio * 100))
        "swipe" -> "Vuốt"
        "input" -> "Nhập chữ"
        "wait" -> "Chờ"
        "back" -> "Quay lại"
        "home" -> "Về màn hình chính"
        "instruction" -> s.text.take(40)
        else -> s.type
    }

    private suspend fun runSkillOnce(ctx: Context, svc: GlassAccessibilityService, skill: Skill, req: RunRequest) {
        val n = skill.steps.size
        for ((i, step) in skill.steps.withIndex()) {
            currentCoroutineContext().ensureActive()
            waitIfPaused()
            if (!req.infinite && System.currentTimeMillis() >= deadline) return
            setStep("Bước ${i + 1}/$n", describe(step))
            val label = listOf(step.targetText, step.resourceId.substringAfterLast("/"), step.text).joinToString(" ")
            gate(tierFor(label, svc.currentPackage(), step.riskTier), "Bước ${i + 1}: ${describe(step)}")
            val ok = doStep(svc, step, req)
            if (!ok) {
                AppState.log("Agent", "Bước ${i + 1} không thành công")
                if (!AppState.autoRecover.value) throw RunStop("Lỗi ở bước ${i + 1}", false)
            }
            delay(nextDelayMs(req))
        }
    }

    private fun jitter(): Float {
        val on = AppState.naturalTap.value
        return if (on) (Random.nextFloat() * 2f - 1f) * 8f else 0f
    }

    private suspend fun doStep(svc: GlassAccessibilityService, step: SkillStep, req: RunRequest): Boolean {
        val (w, h) = svc.displaySize()
        when (step.type) {
            "tap" -> {
                var ok = false
                if (req.runMode != "script" && AppState.uiTreeVision.value) {
                    ok = (step.resourceId.isNotEmpty() && svc.clickByResId(step.resourceId)) ||
                        (step.targetText.isNotEmpty() && svc.clickByText(step.targetText))
                }
                if (!ok) ok = svc.tap((step.xRatio * w).toFloat() + jitter(), (step.yRatio * h).toFloat() + jitter())
                if (!ok && AppState.autoRecover.value && step.targetText.isNotEmpty()) {
                    val p = VisionFallbackEngine.locate(step.targetText)
                    if (p != null) ok = svc.tap(p.first * w, p.second * h)
                }
                return ok
            }
            "swipe" -> return svc.swipe(
                (step.fromX * w).toFloat() + jitter(), (step.fromY * h).toFloat() + jitter(),
                (step.toX * w).toFloat() + jitter(), (step.toY * h).toFloat() + jitter(),
                step.durationMs.toLong(),
            )
            "input" -> return svc.inputText(step.text)
            "wait" -> {
                delay(step.durationMs.toLong())
                return true
            }
            "back" -> return svc.back()
            "home" -> return svc.home()
        }
        return false
    }

    // ---------------- Chế độ AI ----------------
    fun parseAction(text: String): AgentAction? {
        val a = text.indexOf('{')
        val b = text.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return try {
            val o = JSONObject(text.substring(a, b + 1))
            AgentAction(
                action = o.optString("action", "").lowercase(),
                text = o.optString("text", ""),
                index = o.optInt("index", -1),
                x = o.optDouble("x", -1.0).toFloat(),
                y = o.optDouble("y", -1.0).toFloat(),
                dir = o.optString("dir", ""),
                reason = o.optString("reason", ""),
            )
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun runAi(ctx: Context, svc: GlassAccessibilityService, goal: String, stopCfg: StopConfig) {
        val history = ArrayList<String>()
        for (step in 1..30) {
            currentCoroutineContext().ensureActive()
            waitIfPaused()
            if (System.currentTimeMillis() >= deadline) throw RunStop("Hết thời gian chạy", false)
            checkStop(ctx, svc, stopCfg)

            val nodes = svc.nodesNow()
            val (w, h) = svc.displaySize()
            val needVision = nodes.size < 3 && AppState.uiTreeVision.value
            val b64 = if (needVision) VisionFallbackEngine.screenshotBase64() else null
            val mem = AppState.memories.takeLast(5).joinToString("\n") { "- " + it.text }
            val prompt = "Mục tiêu: $goal\nỨng dụng hiện tại: ${svc.currentPackage()}\nMàn hình: ${w}x$h\n" +
                "Ghi nhớ:\n$mem\nĐã làm:\n${history.takeLast(6).joinToString("\n")}\n" +
                (if (b64 != null) "Cây giao diện trống, hãy nhìn ảnh chụp và trả x, y theo tỷ lệ.\n" else "Phần tử trên màn hình:\n${UiTreeParser.toPrompt(nodes, w, h)}")
            setStep("Agent suy nghĩ", "Bước $step")

            val raw: String = run {
                val gKey = AppState.keys.activeKey("gemini")
                if (b64 != null && gKey != null) {
                    kotlinx.coroutines.withContext(Dispatchers.IO) { GeminiClient.vision(gKey, "gemini-2.5-flash", SYSTEM_AGENT + "\n\n" + prompt, b64) }
                } else {
                    LlmGateway.complete(
                        AppState.roleAgent.value, listOf(ChatTurn("user", prompt)), SYSTEM_AGENT,
                        keyFor = { AppState.keys.activeKey(it) },
                    ).text
                }
            }
            val act = parseAction(raw) ?: throw RunStop("Agent trả về định dạng không hiểu được", false)
            val node = nodes.getOrNull(act.index)
            val label = listOf(node?.label ?: "", node?.resId?.substringAfterLast("/") ?: "", if (act.action == "input") act.text else "").joinToString(" ")
            val desc = act.action + (if (node != null) " " + node.label else if (act.text.isNotEmpty()) " " + act.text.take(30) else "")
            setStep("Bước $step", desc)

            when (act.action) {
                "done" -> {
                    roundsDone = 1
                    throw RunStop(if (act.text.isNotBlank()) act.text.take(200) else "Đã hoàn thành mục tiêu", true)
                }
                "ask" -> throw RunStop("Cần bạn trả lời: " + act.text.take(160), false)
                "wait" -> delay(1500)
                "back" -> svc.back()
                "home" -> svc.home()
                "open_app" -> {
                    gate(tierFor(act.text, null), "Mở ứng dụng ${act.text}")
                    if (!launchApp(ctx, act.text)) history.add("Không mở được ứng dụng ${act.text}")
                    delay(1500)
                }
                "input" -> {
                    gate(tierFor(label, svc.currentPackage()), "Nhập chữ")
                    val ok = svc.inputText(act.text)
                    if (!ok) history.add("Nhập chữ thất bại")
                }
                "swipe" -> {
                    val (fx, fy, tx, ty) = when (act.dir) {
                        "down" -> listOf(0.5f, 0.30f, 0.5f, 0.75f)
                        "left" -> listOf(0.8f, 0.5f, 0.2f, 0.5f)
                        "right" -> listOf(0.2f, 0.5f, 0.8f, 0.5f)
                        else -> listOf(0.5f, 0.75f, 0.5f, 0.30f)
                    }
                    svc.swipe(fx * w, fy * h, tx * w, ty * h, 400)
                }
                "tap" -> {
                    gate(tierFor(label, svc.currentPackage()), "Chạm ${node?.label ?: ""}".trim())
                    val ok = if (node != null) svc.tap(node.cx + jitter(), node.cy + jitter())
                    else if (act.x in 0f..1f && act.y in 0f..1f) svc.tap(act.x * w + jitter(), act.y * h + jitter())
                    else false
                    if (!ok) history.add("Chạm thất bại")
                }
                else -> throw RunStop("Hành động lạ: ${act.action}", false)
            }
            history.add("Bước $step: $desc")
            delay(1200)
        }
        throw RunStop("Đã chạy tối đa 30 bước", false)
    }

    fun launchApp(ctx: Context, name: String): Boolean {
        return try {
            val pm = ctx.packageManager
            val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val list = pm.queryIntentActivities(main, 0)
            val q = RiskGuard.normalize(name).trim()
            val match = list.firstOrNull { RiskGuard.normalize(it.loadLabel(pm).toString()).trim() == q }
                ?: list.firstOrNull { RiskGuard.normalize(it.loadLabel(pm).toString()).contains(q) }
                ?: list.firstOrNull { it.activityInfo.packageName.contains(q.replace(" ", ""), true) }
                ?: return false
            val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return false
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(launch)
            true
        } catch (e: Exception) {
            false
        }
    }
}

/** Tạo Kĩ Năng từ mô tả ngắn bằng AI. */
object SkillAi {
    private const val SYSTEM =
        "Bạn tạo Kĩ Năng tự động hóa Android. Chỉ trả về JSON hợp lệ theo mẫu: {\"id\":\"sk_ai\",\"name\":\"Tên ngắn\",\"trigger\":\"từ khóa\"," +
            "\"mode\":\"hybrid\",\"humanize\":true,\"steps\":[{\"order\":1,\"type\":\"tap\",\"xRatio\":0.5,\"yRatio\":0.9,\"targetText\":\"nhãn nút\"," +
            "\"delayRangeSec\":[0.8,1.8],\"riskTier\":\"green\"},{\"order\":2,\"type\":\"swipe\",\"fromRatio\":[0.5,0.78],\"toRatio\":[0.5,0.25],\"durationMs\":420," +
            "\"delayRangeSec\":[1.0,2.4],\"riskTier\":\"green\"}],\"memories\":[]}. type chỉ gồm tap, swipe, input, wait, back, home. " +
            "Bước gửi, đăng, xóa đặt riskTier là orange. Bước liên quan tiền, OTP, mật khẩu đặt riskTier là red."

    suspend fun generate(description: String): Skill {
        val reply = LlmGateway.complete(
            AppState.roleAgent.value, listOf(ChatTurn("user", description)), SYSTEM,
            keyFor = { AppState.keys.activeKey(it) },
        )
        val a = reply.text.indexOf('{')
        val b = reply.text.lastIndexOf('}')
        require(a >= 0 && b > a) { "AI không trả về JSON" }
        val s = SkillRepository.importJson(reply.text.substring(a, b + 1))
        return s.copy(id = "sk_ai_" + System.currentTimeMillis(), memories = s.memories + MemoryItem("Tự học", "Tạo bằng AI từ mô tả: " + description.take(60)))
    }
}
