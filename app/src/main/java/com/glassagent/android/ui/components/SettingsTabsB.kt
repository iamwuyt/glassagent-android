package com.glassagent.android.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.agent.Rounds
import com.glassagent.android.agent.SkillAi
import com.glassagent.android.agent.skills.SkillPhrase
import com.glassagent.android.bridge.ClipboardSyncManager
import com.glassagent.android.bridge.PairingCodec
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.bridge.PcFiles
import com.glassagent.android.bridge.Peer
import com.glassagent.android.bridge.PinPairing
import com.glassagent.android.data.AppState
import com.glassagent.android.data.DailySkills
import com.glassagent.android.data.ScheduleItem
import com.glassagent.android.data.ScheduleRepository
import com.glassagent.android.data.SettingsPage
import com.glassagent.android.data.Skill
import com.glassagent.android.data.SkillRepository
import com.glassagent.android.mcp.McpHub
import com.glassagent.android.sound.Sounds
import com.glassagent.android.ui.Pickers
import com.glassagent.android.ui.lumi.LanSceneView
import com.glassagent.android.ui.lumi.Lumi
import com.glassagent.android.ui.lumi.LumiMood
import com.glassagent.android.ui.lumi.lanNames
import com.glassagent.android.ui.lumi.Welcome
import com.glassagent.android.ui.theme.LocalGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private fun f1(v: Float): String = String.format(java.util.Locale.US, "%.1f", v)

/** Agent chạy Kĩ Năng thế nào: cách điều khiển, độ bền, thời gian và nhịp chạm. */
@Composable
fun RunTab() {
    val mode = AppState.runMode.value
    SCard("Cách điều khiển") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("hybrid" to "Kết hợp", "script" to "Kịch bản", "ai" to "AI").forEach { (k, l) ->
                OptionBtn(l, mode == k, { AppState.runMode.set(k) }, Modifier.weight(1f), size = 12f, v = 7.dp)
            }
        }
        if (mode == "hybrid") ToggleRow("Thao tác giống người", AppState.humanize.value) { AppState.humanize.set(it) }
        ToggleRow("Tự học sau mỗi lần chạy", AppState.autoLearn.value) { AppState.autoLearn.set(it) }
        ToggleRow("Tự sửa khi lệch hướng", AppState.autoRecover.value) { AppState.autoRecover.set(it) }
    }
    SCard("Khi chạy") {
        ToggleRow("Chờ màn hình sẵn sàng", AppState.waitSmart.value) { AppState.waitSmart.set(it) }
        ToggleRow("Kiểm tra sau mỗi bước", AppState.verifyStep.value) { AppState.verifyStep.set(it) }
        ToggleRow("Tìm nút bằng ảnh", AppState.imageAnchor.value) { AppState.imageAnchor.set(it) }
        ToggleRow("Dừng khi bị kẹt", AppState.stuckDetect.value) { AppState.stuckDetect.set(it) }
        ToggleRow("Giữ màn hình sáng khi đang chạy", AppState.keepScreenOn.value) { AppState.keepScreenOn.set(it) }
        ToggleRow("Chạy từng bước", AppState.dryRun.value) { AppState.dryRun.set(it) }
        ToggleRow("Ghi nhật ký từng bước", AppState.runLogOn.value) { AppState.runLogOn.set(it) }
    }
    SCard("Khả năng") {
        ToggleRow("Nhìn màn hình khi cần", AppState.uiTreeVision.value) { AppState.uiTreeVision.set(it) }
        ToggleRow("Dùng nhiều ứng dụng", AppState.crossApp.value) { AppState.crossApp.set(it) }
        ToggleRow("Hiểu màn hình đang mở", AppState.screenAware.value) { AppState.screenAware.set(it) }
    }
    val status = if (mode == "ai") "" else if (AppState.loopInfinite.value) "Lặp mãi" else (AppState.durationSec.value / 60).toString() + " phút"
    SCard("Thời gian và vòng lặp", trailing = { GText(status, size = 12f, sub = true, maxLines = 1) }) {
        if (mode == "ai") {
            GText("AI tự dừng khi xong việc", size = 13.5f, sub = true)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OptionBtn("Theo thời gian", !AppState.loopInfinite.value, { AppState.loopInfinite.set(false) }, Modifier.weight(1f), size = 12.5f, v = 7.dp)
                OptionBtn("Lặp mãi", AppState.loopInfinite.value, { AppState.loopInfinite.set(true) }, Modifier.weight(1f), size = 12.5f, v = 7.dp)
            }
            if (!AppState.loopInfinite.value) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf(1, 3, 5, 10, 30).forEach { m ->
                        OptionBtn(m.toString() + "p", AppState.durationSec.value == m * 60, { AppState.durationSec.set(m * 60) }, Modifier.weight(1f), size = 12f, shape = RoundedCornerShape(50), v = 5.dp)
                    }
                }
                Stepper("Thời gian chạy", (AppState.durationSec.value / 60).toString() + " phút",
                    { AppState.durationSec.set((AppState.durationSec.value - 60).coerceAtLeast(60)) },
                    { AppState.durationSec.set((AppState.durationSec.value + 60).coerceAtMost(7200)) })
            }
                GText("Nhịp chạm", size = 13.5f, maxLines = 1)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OptionBtn("Cố định", !AppState.tapRandom.value, { AppState.tapRandom.set(false) }, Modifier.weight(1f), size = 12.5f, v = 7.dp)
                OptionBtn("Ngẫu nhiên", AppState.tapRandom.value, { AppState.tapRandom.set(true) }, Modifier.weight(1f), size = 12.5f, v = 7.dp)
            }
            if (!AppState.tapRandom.value) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(0.5f, 1.2f, 2.5f, 5.0f).forEach { v ->
                        OptionBtn(f1(v) + "s", Math.abs(AppState.tapFixed.value - v) < 0.05f, { AppState.tapFixed.set(v) }, Modifier.weight(1f), size = 12f, shape = RoundedCornerShape(50), v = 5.dp)
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(0.5f to 1.5f, 0.8f to 2.4f, 1.5f to 4.0f, 3.0f to 6.0f).forEach { (a, b) ->
                        val on = Math.abs(AppState.tapMin.value - a) < 0.05f && Math.abs(AppState.tapMax.value - b) < 0.05f
                        OptionBtn(f1(a) + "–" + f1(b), on, { AppState.tapMin.set(a); AppState.tapMax.set(b) }, Modifier.weight(1f), size = 11f, shape = RoundedCornerShape(50), v = 5.dp)
                    }
                }
                Stepper("Từ", f1(AppState.tapMin.value) + "s",
                    { AppState.tapMin.set((AppState.tapMin.value - 0.2f).coerceAtLeast(0.2f)) },
                    { AppState.tapMin.set((AppState.tapMin.value + 0.2f).coerceAtMost(AppState.tapMax.value)) })
                Stepper("Đến", f1(AppState.tapMax.value) + "s",
                    { AppState.tapMax.set((AppState.tapMax.value - 0.2f).coerceAtLeast(AppState.tapMin.value)) },
                    { AppState.tapMax.set((AppState.tapMax.value + 0.2f).coerceAtMost(30f)) })
            }
        }
    }
}

/** Kĩ Năng đã cài, tạo mới bằng AI, và lối vào các trang con. */
@Composable
fun SkillsTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = LocalGlass.current
    var desc by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf<Skill?>(null) }
    var memText by remember { mutableStateOf("") }
    Column {
        PageRow(SettingsPage.DAILY, "${DailySkills.all.size}")
        PageRow(SettingsPage.SCHEDULES, if (AppState.schedules.isEmpty()) "" else "${AppState.schedules.size}")
        PageRow(SettingsPage.RUN)
        PageRow(SettingsPage.MCP, McpHub.servers.size.let { if (it == 0) "" else "$it" })
    }
    if (AppState.skills.isNotEmpty()) SCard("Của bạn") {
        AppState.skills.toList().forEach { s -> SkillRow(s) { msg = it } }
    }
    SCard("Tạo bằng AI") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassField(desc, { desc = it }, "Ví dụ: mở Shopee điểm danh", Modifier.weight(1f))
            GBtn("Tạo", {
                if (desc.isNotBlank()) {
                    msg = "Đang tạo..."
                    scope.launch {
                        try {
                            draft = SkillAi.generate(desc)
                            msg = ""
                        } catch (e: Exception) {
                            msg = "Không tạo được: " + (e.message ?: "lỗi").take(80)
                        }
                    }
                }
            }, warm = true, size = 13f, v = 7.dp)
        }
        if (msg.isNotEmpty()) GText(msg, size = 12.5f, sub = true)
        val d = draft
        if (d != null) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                GText(d.name, size = 13.5f, weight = FontWeight.Bold, maxLines = 1)
                d.steps.take(6).forEach { s ->
                    GText((s.order + 1).toString() + ". " + s.type + (if (s.targetText.isNotBlank()) " · " + s.targetText else ""), size = 12f, alpha = 0.8f, maxLines = 1)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GBtn("Lưu", { AppState.upsertSkill(d); draft = null; msg = "Đã cài: " + d.name }, Modifier.weight(1f), warm = true, size = 12.5f, v = 6.dp)
                    GBtn("Bỏ", { draft = null }, Modifier.weight(1f), size = 12.5f, v = 6.dp)
                }
            }
        }
    }
    if (AppState.pcPlaybooks.isNotEmpty()) SCard("Trên máy tính") {
        AppState.pcPlaybooks.toList().forEach { pb ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GText(pb.title, Modifier.weight(1f), size = 15f, maxLines = 1)
                GBtn("Chạy", { msg = if (PcBridge.runPlaybookOnPc(pb)) "Đã nhờ PC chạy: " + pb.title else "Chưa kết nối PC" }, enabled = PcBridge.connected, size = 12f, h = 12.dp, v = 6.dp)
            }
        }
    }
    Fold("Quy tắc đã dạy AI") {
        AppState.memories.toList().forEachIndexed { i, m ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.background(Color(0x33FB923C), RoundedCornerShape(50)).padding(horizontal = 6.dp, vertical = 1.dp)) {
                    GText(m.tag, size = 11f, weight = FontWeight.Bold, color = p.label, maxLines = 1)
                }
                GText(m.text, modifier = Modifier.weight(1f), size = 12.5f, maxLines = 2)
                GText("Xóa", modifier = Modifier.tap { AppState.memories.removeAt(i); AppState.saveMemories() }, size = 12f, weight = FontWeight.SemiBold, color = RoseC, maxLines = 1)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassField(memText, { memText = it }, "Dạy thêm quy tắc mới...", Modifier.weight(1f))
            GBtn("Lưu", {
                if (memText.isNotBlank()) {
                    AppState.addMemory("Quy tắc", memText)
                    memText = ""
                }
            }, warm = true, size = 13f, v = 7.dp)
        }
    }
    Fold("Xuất và nhập") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GBtn("Xuất", {
                val arr = JSONArray()
                AppState.skills.toList().forEach { arr.put(SkillRepository.skillToJson(it)) }
                Pickers.exportText("glassagent_skills.json", JSONObject().put("skills", arr).toString(2), "application/json")
            }, Modifier.weight(1f), size = 12.5f, v = 7.dp)
            GBtn("Nhập", {
                Pickers.importText { text ->
                    if (text != null) {
                        msg = try {
                            val o = JSONObject(text)
                            if (o.has("skills")) {
                                val arr = o.getJSONArray("skills")
                                for (i in 0 until arr.length()) {
                                    val s = SkillRepository.skillFromJson(arr.getJSONObject(i))
                                    AppState.upsertSkill(s.copy(id = "sk_imp_" + System.currentTimeMillis() + "_" + i))
                                }
                                "Đã nhập " + arr.length() + " Kĩ Năng"
                            } else {
                                val s = SkillRepository.importJson(text)
                                AppState.upsertSkill(s.copy(id = "sk_imp_" + System.currentTimeMillis()))
                                "Đã nhập: " + s.name
                            }
                        } catch (e: Exception) {
                            "Tệp không hợp lệ"
                        }
                    }
                }
            }, Modifier.weight(1f), size = 12.5f, v = 7.dp)
        }
    }
}

/** Một Kĩ Năng: chạm để mở các việc ít dùng. */
@Composable
private fun SkillRow(s: Skill, say: (String) -> Unit) {
    val ctx = LocalContext.current
    var open by remember(s.id) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        GText(s.name, Modifier.weight(1f).tap { open = !open }.padding(vertical = 6.dp), size = 15f, alpha = if (s.enabled) 1f else 0.5f, maxLines = 1)
        GBtn("Chạy", {
            AppState.settingsOpen = false
            val err = AgentRuntime.ready(ctx)
            if (err != null) AppState.addMsg(com.glassagent.android.data.Msg("ai", err), AppState.currentSessionId, "agent")
            else if (!AgentRuntime.overlayOk(ctx)) Pickers.requestOverlay()
            else AgentRuntime.startSkill(ctx, s, sessionId = AppState.currentSessionId)
        }, size = 12f, h = 12.dp, v = 6.dp)
        FoldGlyph(open, Modifier.tap { open = !open }.padding(4.dp))
    }
    if (!open) return
    GText(
        if (s.phrase.isEmpty()) "${s.steps.size} bước, đạt ${s.successRate}%" else "${s.steps.size} bước, ${s.runs} lần, đỡ tốn ${String.format(java.util.Locale.GERMANY, "%,d", s.saved)} token",
        size = 13f, sub = true, maxLines = 1,
    )
    if (s.phrase.isNotEmpty()) PhraseEdit(s)
    ToggleRow("Đang bật", s.enabled) { AppState.upsertSkill(s.copy(enabled = it)) }
    RoundsPicker(s.rounds) { n -> AppState.upsertSkill(s.copy(rounds = n)) }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (PcBridge.connected) GBtn("Gửi PC", { say(if (PcBridge.pushSkill(s)) "Đã gửi lên PC: " + s.name else "Chưa kết nối PC") }, size = 12f, h = 12.dp, v = 6.dp)
        GBtn("Xóa", { AppState.removeSkill(s.id) }, size = 12f, h = 12.dp, v = 6.dp, textColor = RoseC)
    }
}

/** Câu gọi của Kĩ Năng tự học, chỗ thay đổi viết là {{tên}}. */
@Composable
private fun PhraseEdit(s: Skill) {
    var text by remember(s.phrase) { mutableStateOf(s.phrase) }
    var wrong by remember(s.phrase) { mutableStateOf("") }
    GlassField(text, { text = it; wrong = "" }, "Câu gọi", Modifier.fillMaxWidth(), singleLine = false)
    if (wrong.isNotEmpty()) GText(wrong, size = 12.5f, sub = true)
    if (text != s.phrase) GBtn("Lưu câu gọi", {
        try {
            AppState.upsertSkill(s.copy(phrase = SkillPhrase.checked(s, text, AppState.skills.toList())))
        } catch (e: IllegalArgumentException) {
            wrong = e.message.orEmpty()
        }
    }, size = 12f, h = 12.dp, v = 6.dp)
}

/** Chọn số lượt chạy; bớt xuống dưới 1 là lặp theo mục Thời lượng chạy. */
@Composable
private fun RoundsPicker(value: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SmallRound("−") { onChange(Rounds.clamp(value - 1)) }
        GText(Rounds.label(value), modifier = Modifier.weight(1f, fill = false), size = 11.5f, maxLines = 1)
        SmallRound("+") { onChange(Rounds.clamp(value + 1)) }
    }
}

private fun parseTime(t: String): Pair<Int, Int>? {
    val m = Regex("^\\s*(\\d{1,2})\\s*[:hH]\\s*(\\d{1,2})\\s*$").find(t) ?: return null
    val h = m.groupValues[1].toInt()
    val mi = m.groupValues[2].toInt()
    return if (h in 0..23 && mi in 0..59) h to mi else null
}

@Composable
fun ScheduleTab() {
    val ctx = LocalContext.current
    val p = LocalGlass.current
    var time by remember { mutableStateOf("09:00") }
    var freq by remember { mutableStateOf("daily") }
    var src by remember { mutableStateOf("current") }
    var rounds by remember { mutableStateOf(Rounds.DEFAULT) }
    var err by remember { mutableStateOf("") }
    SCard("") {
        AppState.schedules.toList().forEach { it0 ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    GText("%02d:%02d".format(it0.hour, it0.minute) + " · " + it0.sourceName, size = 13f, weight = FontWeight.SemiBold, maxLines = 1)
                    GText(ScheduleRepository.freqLabel(it0.freq) + " · " + Rounds.label(it0.rounds), size = 11.5f, alpha = 0.7f, maxLines = 1)
                }
                GText("Xóa", modifier = Modifier.tap {
                    ScheduleRepository.cancel(ctx, it0)
                    AppState.schedules.removeAll { x -> x.id == it0.id }
                    AppState.saveSchedules()
                }, size = 12f, weight = FontWeight.SemiBold, color = RoseC, maxLines = 1)
                GSwitch(it0.enabled) { on ->
                    val i = AppState.schedules.indexOfFirst { x -> x.id == it0.id }
                    if (i >= 0) {
                        val upd = it0.copy(enabled = on)
                        AppState.schedules[i] = upd
                        AppState.saveSchedules()
                        if (on) ScheduleRepository.schedule(ctx, upd) else ScheduleRepository.cancel(ctx, upd)
                    }
                }
            }
        }
        if (AppState.schedules.isEmpty()) GText("Chưa có lịch nào", size = 12.5f, alpha = 0.6f)
    }
    SCard("Thêm lịch") {
        val skillOpts = listOf("current" to "Kịch bản vừa ghi") + AppState.skills.toList().map { it.id to it.name } +
            // Quy trình cần hỏi thêm thông tin thì không hẹn giờ được.
            DailySkills.all.filter { it.ask.isEmpty() }.map { it.id to "Có sẵn: ${it.name}" }
        SelectBox(src, skillOpts, { src = it }, Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassField(time, { time = it }, "HH:MM", Modifier.weight(0.8f), mono = true)
            SelectBox(freq, listOf("daily", "weekdays", "once").map { it to ScheduleRepository.freqLabel(it) }, { freq = it }, Modifier.weight(1.2f))
        }
        RoundsPicker(rounds) { rounds = it }
        if (err.isNotEmpty()) GText(err, size = 12f, color = RoseC)
        MainBtn("Hẹn giờ", {
            val t = parseTime(time)
            if (t == null) err = "Giờ chưa đúng, nhập dạng 09:30" else {
                err = ""
                val name = if (src == "current") "Kịch bản vừa ghi" else AppState.findSkill(src)?.name ?: "Kĩ Năng"
                val item = ScheduleItem("sc" + System.currentTimeMillis(), src, name, t.first, t.second, freq, true, rounds)
                AppState.schedules.add(item)
                AppState.saveSchedules()
                ScheduleRepository.schedule(ctx, item)
            }
        })
    }
}

/** Ba tầng rủi ro, khi nào Agent tự dừng và cách dừng nhanh. */
@Composable
fun SafetyTab() {
    SCard("") {
        RiskRow(Color(0xFF10B981), "Đọc, tìm, cuộn: tự chạy", AppState.riskGreen.value) { AppState.riskGreen.set(it) }
        RiskRow(Color(0xFFF97316), "Gửi, đăng, xóa: luôn hỏi", AppState.riskOrange.value) { if (it) Sounds.sfx("shield_pulse"); AppState.riskOrange.set(it) }
        RiskRow(Color(0xFFEF4444), "Tiền, OTP, mật khẩu: luôn khóa")
    }
    SCard("Tự dừng khi") {
        ToggleRow("Pin dưới 20%", AppState.lowBattery.value) { AppState.lowBattery.set(it) }
        ToggleRow("Mất Wi-Fi", AppState.wifiLost.value) { AppState.wifiLost.set(it) }
        ToggleRow("Gặp Captcha", AppState.captcha.value) { AppState.captcha.set(it) }
        ToggleRow("Đủ số lượt", AppState.targetLimitOn.value) { AppState.targetLimitOn.set(it) }
        if (AppState.targetLimitOn.value) {
            Stepper("Số lượt", "${AppState.targetLimit.value}",
                { AppState.targetLimit.set((AppState.targetLimit.value - 5).coerceAtLeast(5)) },
                { AppState.targetLimit.set((AppState.targetLimit.value + 5).coerceAtMost(500)) })
        }
    }
    SCard("Khi Agent thao tác") {
        ToggleRow("Xin duyệt trước khi đăng", AppState.askBeforePost.value) { AppState.askBeforePost.set(it) }
        ToggleRow("Nhịp chạm tự nhiên", AppState.naturalTap.value) { AppState.naturalTap.set(it) }
    }
    SCard("Dừng nhanh") {
        ToggleRow("Giữ phím giảm âm lượng 2 giây", AppState.volumeStop.value) { AppState.volumeStop.set(it) }
        ToggleRow("Lắc máy", AppState.shakeStop.value) { AppState.shakeStop.set(it) }
    }
}

@Composable
private fun RiskRow(color: Color, name: String, on: Boolean = true, onChange: ((Boolean) -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Dot(color, 7)
        GText(name, Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 3.dp), size = 13.5f, maxLines = 2)
        if (onChange != null) GSwitch(on, onChange)
    }
}

@Composable
fun PcTab() {
    val ctx = LocalContext.current
    val on = PcBridge.connected
    var msg by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (on || PcBridge.wanted) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Dot(if (on) EmeraldC else Color(0xFFF97316), 7)
            GText(if (on) PcBridge.pcName else if (PcBridge.connecting) "Đang kết nối" else "Đang nối lại", Modifier.weight(1f), size = 15f, maxLines = 1)
            if (on && PcBridge.latencyMs >= 0) GText("LAN ${PcBridge.latencyMs} ms", size = 13f, sub = true, maxLines = 1)
            GBtn("Ngắt", { PcBridge.disconnect() }, size = 12f, h = 12.dp, v = 6.dp)
        }
        if (on) {
            PcBridge.peers.filter { it.id != Peer.PC }.forEach { d ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Dot(EmeraldC, 7)
                    GText(d.name, Modifier.weight(1f), size = 15f, maxLines = 1)
                    if (d.proto < 2) GText("Cần cập nhật app", size = 13f, sub = true, maxLines = 1)
                }
            }
            LanSceneView(lanNames(), PcBridge.latencyMs)
            if (!PcBridge.secure) GText("Kết nối chưa mã hóa. Hãy cập nhật GlassAgent trên PC.", size = 13.5f, color = RoseC)
        } else {
            if (!PcBridge.wanted) Column(Modifier.fillMaxWidth().padding(vertical = 44.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Lumi(110.dp, LocalGlass.current.light)
                GText("Chưa nối máy nào", size = 17f, weight = FontWeight.Medium, maxLines = 1)
            }
            if (PcBridge.statusMsg.isNotEmpty()) GText(PcBridge.statusMsg, size = 13.5f, sub = true)
            MainBtn("Quét mã QR", { Pickers.scanQr { json -> if (json != null) PcBridge.connect(ctx, json) } })
            if (!PcBridge.wanted && AppState.lastPairing.value.isNotBlank()) {
                GBtn("Nối lại máy lần trước", { PcBridge.connect(ctx, AppState.lastPairing.value) }, Modifier.fillMaxWidth(), size = 14f, v = 10.dp)
            }
        }
    }
    if (!on) {
        ApartWatch()
        Fold("Nhập mã PIN") { PinCard() }
        Fold("Dán mã ghép nối") {
            var manual by remember { mutableStateOf("") }
            GlassField(manual, { manual = it }, "Mã ghép nối", Modifier.fillMaxWidth(), mono = true)
            GBtn("Kết nối", { PcBridge.connect(ctx, manual) }, Modifier.fillMaxWidth(), enabled = manual.isNotBlank(), size = 12.5f, v = 7.dp)
        }
    }
    if (on || PcBridge.commands.isNotEmpty()) RemoteCommandCard()
    if (on || PcFiles.items.isNotEmpty()) PcFilesCard()
    if (on) SCard("Dùng chung") {
        ToggleRow("Micro cho PC", AppState.micToPc) {
            if (it) Perms.ask?.invoke(Manifest.permission.RECORD_AUDIO) { AppState.micCam.set(true); AppState.micToPc = true } else AppState.micToPc = false
        }
        ToggleRow("Máy ảnh cho PC", AppState.camToPc) {
            if (it) Perms.ask?.invoke(Manifest.permission.CAMERA) { AppState.micCam.set(true); AppState.camToPc = true } else AppState.camToPc = false
        }
        if (AppState.pcClipboard.isNotBlank()) GText(AppState.pcClipboard.take(160), size = 13.5f, sub = true, maxLines = 2)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GBtn("Gửi clipboard", {
                msg = if (ClipboardSyncManager.pushToPc(ClipboardSyncManager.readLocal(ctx))) "Đã gửi clipboard" else "Chưa kết nối PC"
            }, Modifier.weight(1f), size = 12.5f, v = 7.dp)
            GBtn("Dán vào Chat", { AppState.composerDraft += AppState.pcClipboard; AppState.settingsOpen = false }, Modifier.weight(1f), enabled = AppState.pcClipboard.isNotBlank(), size = 12.5f, v = 7.dp)
        }
        if (msg.isNotEmpty()) GText(msg, size = 12.5f, sub = true)
    }
    if (on) Fold("Lấy API Key từ máy khác") {
        val from = Peer.options(PcBridge.peers, "keys", all = false)
        var picked by remember { mutableStateOf(Peer.PC) }
        val source = if (from.any { it.first == picked }) picked else Peer.PC
        if (from.size > 1) SelectBox(source, from, { picked = it }, Modifier.fillMaxWidth())
        GBtn(if (PcBridge.keySyncBusy) "Đang lấy..." else if (source == Peer.PC) "Lấy key từ PC" else "Lấy key từ máy đã chọn", { PcBridge.requestKeys(source) }, Modifier.fillMaxWidth(), enabled = !PcBridge.keySyncBusy, size = 12.5f, v = 7.dp)
        if (PcBridge.keySyncMsg.isNotEmpty()) GText(PcBridge.keySyncMsg, size = 12.5f, sub = true)
    }
    Fold("Tùy chọn đồng bộ") {
        ToggleRow("API Key và Model", AppState.syncKeys.value) { AppState.syncKeys.set(it) }
        ToggleRow("Lịch sử trò chuyện", AppState.syncHistory.value) { AppState.syncHistory.set(it) }
        ToggleRow("Ảnh, video và tệp", AppState.syncFiles.value) { AppState.syncFiles.set(it) }
        ToggleRow("Clipboard hai chiều", AppState.syncClipboard.value) { AppState.syncClipboard.set(it) }
        ToggleRow("Gửi lệnh sang máy khác", AppState.lanControl.value) { AppState.lanControl.set(it) }
        ToggleRow("Nhận lệnh từ máy khác", AppState.acceptAgent.value) { AppState.acceptAgent.set(it) }
        ToggleRow("Micro và máy ảnh cho PC", AppState.micCam.value) {
            AppState.micCam.set(it)
            if (!it) { AppState.micToPc = false; AppState.camToPc = false }
        }
        GBtn("Đồng bộ ngay", {
            msg = if (!on) "Chưa kết nối PC" else if (AppState.syncKeys.value && PcBridge.requestKeys()) "Đang lấy API Key từ PC" else "Đã yêu cầu đồng bộ"
        }, Modifier.fillMaxWidth(), enabled = on, size = 12.5f, v = 7.dp)
    }
}

/** Xem lại mỗi 3 giây, để điện thoại vừa vào đúng Wi-Fi là thẻ tự ẩn. */
@Composable
private fun ApartWatch() {
    val ctx = LocalContext.current
    val saved = AppState.lastPairing.value
    val pc = remember(saved) { PairingCodec.parse(saved) } ?: return
    var apart by remember(pc) { mutableStateOf<PinPairing.Apart?>(null) }
    LaunchedEffect(pc) {
        while (true) {
            apart = withContext(Dispatchers.IO) { PinPairing.apart(pc.hosts) }
            delay(3_000)
        }
    }
    apart?.let { ApartCard(it, pc.pcName) { PcBridge.connect(ctx, saved) } }
}

/** PC và điện thoại ở hai dải mạng khác nhau: chỉ cách nối lại cùng một Wi-Fi. */
@Composable
internal fun ApartCard(at: PinPairing.Apart, pcName: String, onRetry: () -> Unit) {
    val p = LocalGlass.current
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Lumi(56.dp, p.light, mood = LumiMood.ASK)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                GText("PC và Điện thoại đang ở hai dải mạng khác nhau", size = 13f, weight = FontWeight.Bold, lineHeight = 18f)
                GText("Hai máy không truyền trực tiếp qua LAN được.", size = 13f, sub = true, lineHeight = 16.5f)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ApartSide(pcName, at.pc, "Mạng PC dùng lần trước", Modifier.weight(1f))
            ApartSide("Điện thoại này", at.phone.ifEmpty { "Chưa vào Wi-Fi" }, if (at.phone.isEmpty()) "Đang dùng 5G di động" else "Wi-Fi khác", Modifier.weight(1f))
        }
        GText("Cách sửa: nối điện thoại vào cùng Wi-Fi với PC, không dùng 5G hay Wi-Fi khách.", size = 13f, lineHeight = 16.5f)
        GBtn("Đã chuyển cùng Wi-Fi · Quét lại", onRetry, Modifier.fillMaxWidth(), warm = true, size = 12.5f, v = 7.dp)
    }
}

@Composable
private fun ApartSide(name: String, address: String, note: String, modifier: Modifier) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier.background(p.unselFill, shape).border(1.dp, p.unselBorder, shape).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        GText(name, size = 13f, weight = FontWeight.SemiBold, maxLines = 1)
        GText(address, size = 13f, mono = address.first().isDigit(), maxLines = 1)
        GText(note, size = 12f, sub = true, maxLines = 1)
    }
}

/** Ghép với PC bằng địa chỉ và mã PIN 6 số khi không quét được QR. */
@Composable
private fun PinCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val at = PinPairing.parseAddress(host)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassField(host, { host = it.trim(); msg = "" }, "Địa chỉ PC hiện ra", Modifier.weight(1.7f), mono = true)
            GlassField(pin, { pin = it.filter(Char::isDigit).take(6); msg = "" }, "Mã PIN", Modifier.weight(1f), mono = true, number = true)
        }
        at?.let { PinPairing.otherNetwork(it.host) }?.let {
            GText("Điện thoại đang ở mạng $it, khác mạng của PC. Hãy nối cả hai vào cùng một Wi-Fi.", size = 12.5f, sub = true, lineHeight = 15f)
        }
        if (msg.isNotEmpty()) GText(msg, size = 12.5f, sub = true, lineHeight = 15f)
        GBtn(if (busy) "Đang kết nối..." else "Kết nối bằng mã PIN", {
            if (at != null) {
                busy = true
                scope.launch {
                    when (val r = PinPairing.redeem(com.glassagent.android.ai.Http.client, at, pin, Build.MODEL)) {
                        is PinPairing.Result.Ok -> PcBridge.connect(ctx, r.json)
                        is PinPairing.Result.Failed -> msg = r.message
                    }
                    busy = false
                }
            }
        }, Modifier.fillMaxWidth(), enabled = at != null && pin.length == 6 && !busy, warm = true, size = 12.5f, v = 7.dp)
    }
}

@Composable
internal fun PermRow(label: String, ok: Boolean, onFix: () -> Unit) {
    ToggleRow(label, ok) { onFix() }
}

internal fun batteryOk(ctx: android.content.Context): Boolean {
    val pm = ctx.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
    return pm.isIgnoringBatteryOptimizations(ctx.packageName)
}

internal fun openBatterySettings(ctx: android.content.Context) {
    val direct = android.content.Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:" + ctx.packageName))
        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        ctx.startActivity(direct)
    } catch (_: Exception) {
        try {
            ctx.startActivity(android.content.Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
    }
}

/** Một quyền Android mà app dùng tới. */
internal class Right(val name: String, val ok: Boolean, val fix: () -> Unit)

internal fun rights(ctx: android.content.Context): List<Right> = buildList {
    fun granted(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    add(Right("Trợ năng", GlassAccessibilityService.isEnabled(ctx)) { Pickers.openAccessibility() })
    add(Right("Hiển thị trên ứng dụng khác", Settings.canDrawOverlays(ctx)) { Pickers.requestOverlay() })
    if (Build.VERSION.SDK_INT >= 30) add(Right("Tệp trong máy", Environment.isExternalStorageManager()) { Pickers.requestAllFiles() })
    add(Right("Micro", granted(Manifest.permission.RECORD_AUDIO)) { Perms.ask?.invoke(Manifest.permission.RECORD_AUDIO) {} })
    add(Right("Máy ảnh", granted(Manifest.permission.CAMERA)) { Perms.ask?.invoke(Manifest.permission.CAMERA) {} })
    if (Build.VERSION.SDK_INT >= 33) add(Right("Thông báo", granted(Manifest.permission.POST_NOTIFICATIONS)) { Pickers.requestNotifications() })
    if (Build.VERSION.SDK_INT >= 31) {
        val am = ctx.getSystemService(android.content.Context.ALARM_SERVICE) as android.app.AlarmManager
        add(Right("Báo thức chính xác", am.canScheduleExactAlarms()) { Pickers.requestExactAlarm() })
    }
    add(Right("Chạy nền, không bị tối ưu pin", batteryOk(ctx)) { openBatterySettings(ctx) })
}

@Composable
fun PermTab() {
    val ctx = LocalContext.current
    AppState.permTick
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { rights(ctx).forEach { PermRow(it.name, it.ok, it.fix) } }
    val maker = Build.MANUFACTURER ?: ""
    Fold("Giữ app chạy nền trên " + maker.replaceFirstChar { it.uppercase() }) {
        val more = if (maker.lowercase() in setOf("xiaomi", "poco", "redmi")) listOf("Mở Thông tin ứng dụng, Quyền khác, bật Hiển thị cửa sổ bật lên khi chạy trong nền để phím âm lượng gọi được trợ lý.") else emptyList()
        (com.glassagent.android.agent.VendorGuide.steps(maker) + more).forEachIndexed { i, st -> GText("${i + 1}. $st", size = 13.5f, lineHeight = 18f) }
        GBtn("Mở cài đặt pin của app", {
            try {
                ctx.startActivity(
                    android.content.Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + ctx.packageName))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
            }
        }, Modifier.fillMaxWidth(), size = 12.5f, v = 7.dp)
    }
}
