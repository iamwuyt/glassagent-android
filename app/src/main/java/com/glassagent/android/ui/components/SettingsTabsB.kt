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
import com.glassagent.android.bridge.ClipboardSyncManager
import com.glassagent.android.bridge.PairingCodec
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.bridge.Peer
import com.glassagent.android.bridge.PinPairing
import com.glassagent.android.data.AppState
import com.glassagent.android.data.DailySkills
import com.glassagent.android.data.ScheduleItem
import com.glassagent.android.data.ScheduleRepository
import com.glassagent.android.data.Skill
import com.glassagent.android.data.SkillRepository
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

@Composable
fun SkillsTab() {
    val p = LocalGlass.current
    val cs = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().background(p.cardFill, cs).border(1.dp, p.cardBorder, cs).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        listOf("Điều khiển", "Thư viện", "Lịch, An toàn", "Có sẵn").forEachIndexed { i, t ->
            val sel = AppState.skillsSub == i
            if (sel) GBtn(t, { AppState.skillsSub = i }, Modifier.weight(1f), warm = true, size = 10.5f, h = 6.dp, v = 6.dp)
            else Box(Modifier.weight(1f).tap { AppState.skillsSub = i }.padding(horizontal = 6.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
                GText(t, size = 10.5f, weight = FontWeight.SemiBold, alpha = 0.75f, maxLines = 1)
            }
        }
    }
    when (AppState.skillsSub) {
        0 -> ControlSub()
        1 -> LibrarySub()
        DAILY_SUB -> DailySkillsSub()
        else -> ScheduleSub()
    }
}

@Composable
private fun ControlSub() {
    val mode = AppState.runMode.value
    SCard("Chế độ điều khiển") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("hybrid" to "Kết hợp", "script" to "Thuần kịch bản", "ai" to "Thuần AI").forEach { (k, l) ->
                OptionBtn(l, mode == k, { AppState.runMode.set(k) }, Modifier.weight(1f), size = 10f, v = 7.dp)
            }
        }
        if (mode == "hybrid") ToggleRow("Kết hợp Nâng cao (Giống người)", AppState.humanize.value) { AppState.humanize.set(it) }
        ToggleRow("AI tự học sau mỗi lần chạy", AppState.autoLearn.value) { AppState.autoLearn.set(it) }
        ToggleRow("AI tự cứu hộ khi lệch hướng", AppState.autoRecover.value) { AppState.autoRecover.set(it) }
    }
    SCard("Độ bền khi chạy") {
        ToggleRow("Chờ theo điều kiện (thấy chữ, màn hình đứng yên)", AppState.waitSmart.value) { AppState.waitSmart.set(it) }
        ToggleRow("Kiểm tra sau mỗi bước, thử lại 1 lần", AppState.verifyStep.value) { AppState.verifyStep.set(it) }
        ToggleRow("Điểm neo ảnh khi không thấy phần tử", AppState.imageAnchor.value) { AppState.imageAnchor.set(it) }
        ToggleRow("Phát hiện kẹt (5 lần không đổi thì dừng)", AppState.stuckDetect.value) { AppState.stuckDetect.set(it) }
        ToggleRow("Giữ phím giảm âm lượng 2 giây để dừng", AppState.volumeStop.value) { AppState.volumeStop.set(it) }
        ToggleRow("Lắc máy để dừng", AppState.shakeStop.value) { AppState.shakeStop.set(it) }
        ToggleRow("Giữ màn hình sáng khi đang chạy", AppState.keepScreenOn.value) { AppState.keepScreenOn.set(it) }
        ToggleRow("Chạy thử từng bước (bấm Tiếp trên Mini-Bar)", AppState.dryRun.value) { AppState.dryRun.set(it) }
        ToggleRow("Ghi nhật ký từng bước kèm ảnh lỗi", AppState.runLogOn.value) { AppState.runLogOn.set(it) }
        GText("Bấm theo phần tử trước (resource-id, chữ, vị trí), không thấy mới dùng ảnh neo rồi tọa độ %. Không bao giờ chạm vào thanh trạng thái, thanh điều hướng hay Mini-Bar.", size = 10f, alpha = 0.65f)
    }
    SCard("Năng lực OS Agent") {
        ToggleRow("Đọc UI Tree + Vision dự phòng", AppState.uiTreeVision.value) { AppState.uiTreeVision.set(it) }
        ToggleRow("Tác vụ xuyên nhiều ứng dụng", AppState.crossApp.value) { AppState.crossApp.set(it) }
        ToggleRow("Hiểu ngữ cảnh màn hình từ Mini-Bar", AppState.screenAware.value) { AppState.screenAware.set(it) }
    }
    val status = if (mode == "ai") "Thuần AI" else if (AppState.loopInfinite.value) "Vô hạn (∞)" else (AppState.durationSec.value / 60).toString() + " phút"
    SCard("Thời gian và vòng lặp", trailing = { GText(status, size = 10f, sub = true, maxLines = 1) }) {
        if (mode == "ai") {
            GText("Thuần AI tự quyết định từng bước và tự dừng khi xong việc, không cần đặt thời gian hay nhịp chạm.", size = 10.5f, sub = true)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OptionBtn("Theo thời gian", !AppState.loopInfinite.value, { AppState.loopInfinite.set(false) }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
                OptionBtn("Vòng lặp vô hạn (∞)", AppState.loopInfinite.value, { AppState.loopInfinite.set(true) }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
            }
            if (!AppState.loopInfinite.value) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf(1, 3, 5, 10, 30).forEach { m ->
                        OptionBtn(m.toString() + "p", AppState.durationSec.value == m * 60, { AppState.durationSec.set(m * 60) }, Modifier.weight(1f), size = 10f, shape = RoundedCornerShape(50), v = 5.dp)
                    }
                }
                Stepper("Thời gian chạy", (AppState.durationSec.value / 60).toString() + " phút",
                    { AppState.durationSec.set((AppState.durationSec.value - 60).coerceAtLeast(60)) },
                    { AppState.durationSec.set((AppState.durationSec.value + 60).coerceAtMost(7200)) })
            }
            Divider()
            GText("Nhịp chạm mỗi bước", size = 11f, weight = FontWeight.SemiBold, maxLines = 1)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OptionBtn("Cố định", !AppState.tapRandom.value, { AppState.tapRandom.set(false) }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
                OptionBtn("Ngẫu nhiên", AppState.tapRandom.value, { AppState.tapRandom.set(true) }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
            }
            if (!AppState.tapRandom.value) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(0.5f, 1.2f, 2.5f, 5.0f).forEach { v ->
                        OptionBtn(f1(v) + "s", Math.abs(AppState.tapFixed.value - v) < 0.05f, { AppState.tapFixed.set(v) }, Modifier.weight(1f), size = 10f, shape = RoundedCornerShape(50), v = 5.dp)
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(0.5f to 1.5f, 0.8f to 2.4f, 1.5f to 4.0f, 3.0f to 6.0f).forEach { (a, b) ->
                        val on = Math.abs(AppState.tapMin.value - a) < 0.05f && Math.abs(AppState.tapMax.value - b) < 0.05f
                        OptionBtn(f1(a) + "–" + f1(b), on, { AppState.tapMin.set(a); AppState.tapMax.set(b) }, Modifier.weight(1f), size = 9f, shape = RoundedCornerShape(50), v = 5.dp)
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

@Composable
private fun LibrarySub() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = LocalGlass.current
    var desc by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf<Skill?>(null) }
    var memText by remember { mutableStateOf("") }
    SCard("Tạo Kĩ Năng bằng AI") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassField(desc, { desc = it }, "Mô tả việc cần làm (VD: Mở Shopee điểm danh)...", Modifier.weight(1f))
            GBtn("AI tạo", {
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
            }, warm = true, size = 11f, v = 7.dp)
        }
        if (msg.isNotEmpty()) GText(msg, size = 10.5f, sub = true)
        val d = draft
        if (d != null) {
            val ds = RoundedCornerShape(12.dp)
            Column(Modifier.fillMaxWidth().background(p.unselFill, ds).border(1.dp, p.unselBorder, ds).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                GText(d.name, size = 11.5f, weight = FontWeight.Bold, maxLines = 1)
                d.steps.take(6).forEach { s ->
                    GText((s.order + 1).toString() + ". " + s.type + (if (s.targetText.isNotBlank()) " · " + s.targetText else ""), size = 10f, alpha = 0.8f, maxLines = 1)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GBtn("Lưu và Cài ngay", { AppState.upsertSkill(d); draft = null; msg = "Đã cài: " + d.name }, Modifier.weight(1f), warm = true, size = 10.5f, v = 6.dp)
                    GBtn("Hủy bản nháp", { draft = null }, Modifier.weight(1f), size = 10.5f, v = 6.dp)
                }
            }
        }
    }
    if (AppState.pcPlaybooks.isNotEmpty()) {
        SCard("Quy trình trên PC (" + AppState.pcPlaybooks.size + ")") {
            GText("Chạy trên máy tính bằng Chrome/computer use, không chạy trên điện thoại.", size = 9.5f, alpha = 0.7f)
            AppState.pcPlaybooks.toList().forEach { pb ->
                val rs = RoundedCornerShape(12.dp)
                Row(Modifier.fillMaxWidth().background(p.unselFill, rs).border(1.dp, p.unselBorder, rs).padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        GText(pb.title, size = 11f, weight = FontWeight.SemiBold, maxLines = 1)
                        GText(pb.steps.size.toString() + " bước · " + pb.steps.firstOrNull().orEmpty(), size = 9.5f, alpha = 0.7f, maxLines = 1)
                    }
                    GBtn("Chạy trên PC", { msg = if (PcBridge.runPlaybookOnPc(pb)) "Đã nhờ PC chạy: " + pb.title else "Chưa kết nối PC" }, enabled = PcBridge.connected, warm = true, size = 10f, h = 10.dp, v = 4.dp)
                }
            }
        }
    }
    SCard("Kĩ năng đã cài (" + AppState.skills.size + ")") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GBtn("Xuất .json", {
                val arr = JSONArray()
                AppState.skills.toList().forEach { arr.put(SkillRepository.skillToJson(it)) }
                Pickers.exportText("glassagent_skills.json", JSONObject().put("skills", arr).toString(2), "application/json")
            }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
            GBtn("Nhập .json", {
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
            }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
        }
        AppState.skills.toList().forEach { s ->
            val rs = RoundedCornerShape(12.dp)
            Row(Modifier.fillMaxWidth().background(p.unselFill, rs).border(1.dp, p.unselBorder, rs).padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    GText(s.name, size = 11f, weight = FontWeight.SemiBold, maxLines = 1)
                    GText(s.steps.size.toString() + " bước · Đạt " + s.successRate + "% · Học " + s.memories.size + " lần", size = 9.5f, alpha = 0.7f, maxLines = 1)
                    RoundsPicker(s.rounds) { n -> AppState.upsertSkill(s.copy(rounds = n)) }
                }
                GBtn("Chạy", {
                    AppState.settingsOpen = false
                    val err = AgentRuntime.ready(ctx)
                    if (err != null) AppState.addMsg(com.glassagent.android.data.Msg("ai", err), AppState.currentSessionId, "agent")
                    else if (!AgentRuntime.overlayOk(ctx)) Pickers.requestOverlay()
                    else AgentRuntime.startSkill(ctx, s, sessionId = AppState.currentSessionId)
                }, warm = true, size = 10f, h = 10.dp, v = 4.dp)
                if (PcBridge.connected) {
                    GBtn("Gửi PC", { msg = if (PcBridge.pushSkill(s)) "Đã gửi lên PC: " + s.name else "Chưa kết nối PC" }, size = 10f, h = 10.dp, v = 4.dp)
                }
                GSwitch(s.enabled) { AppState.upsertSkill(s.copy(enabled = it)) }
                GText("Xóa", modifier = Modifier.tap { AppState.removeSkill(s.id) }, size = 10f, weight = FontWeight.SemiBold, color = RoseC, maxLines = 1)
            }
        }
    }
    SCard("Bộ nhớ AI (" + AppState.memories.size + ")") {
        AppState.memories.toList().forEachIndexed { i, m ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.background(Color(0x33FB923C), RoundedCornerShape(50)).padding(horizontal = 6.dp, vertical = 1.dp)) {
                    GText(m.tag, size = 9f, weight = FontWeight.Bold, color = p.label, maxLines = 1)
                }
                GText(m.text, modifier = Modifier.weight(1f), size = 10.5f, maxLines = 2)
                GText("Xóa", modifier = Modifier.tap { AppState.memories.removeAt(i); AppState.saveMemories() }, size = 10f, weight = FontWeight.SemiBold, color = RoseC, maxLines = 1)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassField(memText, { memText = it }, "Dạy thêm quy tắc mới...", Modifier.weight(1f))
            GBtn("Lưu", {
                if (memText.isNotBlank()) {
                    AppState.addMemory("Quy tắc", memText)
                    memText = ""
                }
            }, warm = true, size = 11f, v = 7.dp)
        }
    }
}

/** Chọn số lượt chạy; bớt xuống dưới 1 là lặp theo mục Thời lượng chạy. */
@Composable
private fun RoundsPicker(value: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SmallRound("−") { onChange(Rounds.clamp(value - 1)) }
        GText(Rounds.label(value), modifier = Modifier.weight(1f, fill = false), size = 9.5f, maxLines = 1)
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
private fun ScheduleSub() {
    val ctx = LocalContext.current
    val p = LocalGlass.current
    var time by remember { mutableStateOf("09:00") }
    var freq by remember { mutableStateOf("daily") }
    var src by remember { mutableStateOf("current") }
    var rounds by remember { mutableStateOf(Rounds.DEFAULT) }
    var err by remember { mutableStateOf("") }
    SCard("Lên lịch chạy tự động (" + AppState.schedules.size + ")") {
        AppState.schedules.toList().forEach { it0 ->
            val rs = RoundedCornerShape(12.dp)
            Row(Modifier.fillMaxWidth().background(p.unselFill, rs).border(1.dp, p.unselBorder, rs).padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    GText("%02d:%02d".format(it0.hour, it0.minute) + " · " + it0.sourceName, size = 11f, weight = FontWeight.SemiBold, maxLines = 1)
                    GText(ScheduleRepository.freqLabel(it0.freq) + " · " + Rounds.label(it0.rounds), size = 9.5f, alpha = 0.7f, maxLines = 1)
                }
                GText("Xóa", modifier = Modifier.tap {
                    ScheduleRepository.cancel(ctx, it0)
                    AppState.schedules.removeAll { x -> x.id == it0.id }
                    AppState.saveSchedules()
                }, size = 10f, weight = FontWeight.SemiBold, color = RoseC, maxLines = 1)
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
        if (AppState.schedules.isEmpty()) GText("Chưa có lịch nào", size = 10.5f, alpha = 0.6f)
        Divider()
        val skillOpts = listOf("current" to "Kịch bản vừa ghi") + AppState.skills.toList().map { it.id to it.name } +
            // Quy trình cần hỏi thêm thông tin thì không hẹn giờ được.
            DailySkills.all.filter { it.ask.isEmpty() }.map { it.id to "Có sẵn: ${it.name}" }
        SelectBox(src, skillOpts, { src = it }, Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassField(time, { time = it }, "HH:MM", Modifier.weight(0.8f), mono = true)
            SelectBox(freq, listOf("daily", "weekdays", "once").map { it to ScheduleRepository.freqLabel(it) }, { freq = it }, Modifier.weight(1.2f))
        }
        RoundsPicker(rounds) { rounds = it }
        if (err.isNotEmpty()) GText(err, size = 10f, color = RoseC)
        GBtn("Hẹn giờ", {
            val t = parseTime(time)
            if (t == null) err = "Giờ chưa đúng, nhập dạng 09:30" else {
                err = ""
                val name = if (src == "current") "Kịch bản vừa ghi" else AppState.findSkill(src)?.name ?: "Kĩ Năng"
                val item = ScheduleItem("sc" + System.currentTimeMillis(), src, name, t.first, t.second, freq, true, rounds)
                AppState.schedules.add(item)
                AppState.saveSchedules()
                ScheduleRepository.schedule(ctx, item)
            }
        }, Modifier.fillMaxWidth(), warm = true, size = 11f, v = 7.dp)
    }
    SCard("3 tầng an toàn theo rủi ro", Modifier.spot("safety")) {
        RiskRow(Color(0xFF10B981), "Xanh", "Tự chạy đọc, tìm, cuộn", AppState.riskGreen.value) { AppState.riskGreen.set(it) }
        RiskRow(Color(0xFFF97316), "Cam", "Hỏi duyệt gửi, đăng, xóa", AppState.riskOrange.value) { if (it) Sounds.sfx("shield_pulse"); AppState.riskOrange.set(it) }
        RiskRow(Color(0xFFEF4444), "Đỏ", "Luôn khóa tiền, OTP, mật khẩu; bạn tự làm bước này")
    }
    SCard("Điều kiện dừng thông minh") {
        ToggleRow("Pin dưới 20%", AppState.lowBattery.value) { AppState.lowBattery.set(it) }
        ToggleRow("Mất Wi-Fi", AppState.wifiLost.value) { AppState.wifiLost.set(it) }
        ToggleRow("Phát hiện Captcha / Xác minh", AppState.captcha.value) { AppState.captcha.set(it) }
        ToggleRow("Đủ số lượt mục tiêu", AppState.targetLimitOn.value) { AppState.targetLimitOn.set(it) }
        if (AppState.targetLimitOn.value) {
            Stepper("Mục tiêu dừng sau: " + AppState.targetLimit.value + " lượt", "",
                { AppState.targetLimit.set((AppState.targetLimit.value - 5).coerceAtLeast(5)) },
                { AppState.targetLimit.set((AppState.targetLimit.value + 5).coerceAtMost(500)) })
        }
    }
}

@Composable
private fun RiskRow(color: Color, name: String, desc: String, on: Boolean = true, onChange: ((Boolean) -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Dot(color, 7)
        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            GText(name, size = 11f, weight = FontWeight.SemiBold, maxLines = 1)
            GText(desc, size = 9.5f, alpha = 0.7f, maxLines = 2)
        }
        if (onChange != null) GSwitch(on, onChange) else GText("Luôn bật", size = 9.5f, alpha = 0.7f, maxLines = 1)
    }
}

@Composable
fun PcTab() {
    val ctx = LocalContext.current
    val p = LocalGlass.current
    var manual by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    SCard("Kết nối PC cùng Wi-Fi", trailing = {
        val s = RoundedCornerShape(50)
        val on = PcBridge.connected
        Box(Modifier.background((if (on) EmeraldC else Color(0xFF94A3B8)).copy(alpha = 0.2f), s).padding(horizontal = 7.dp, vertical = 1.dp)) {
            GText(if (on) "LAN" + (if (PcBridge.latencyMs >= 0) " · " + PcBridge.latencyMs + " ms" else "") else if (PcBridge.wanted) "Đang nối" else "Đã ngắt", size = 9f, weight = FontWeight.Bold, color = if (on) EmeraldC else null, sub = !on, maxLines = 1)
        }
    }) {
        GText(if (PcBridge.connected) PcBridge.pcName else if (PcBridge.connecting) "Đang kết nối..." else if (PcBridge.wanted) "Mất kết nối, đang tự nối lại" else "Chưa ghép với PC", size = 12f, weight = FontWeight.SemiBold, maxLines = 1)
        if (PcBridge.connected) {
            LanSceneView(lanNames(), PcBridge.latencyMs)
            GText(PcBridge.address + (if (PcBridge.secure) " · Đã mã hóa" else ""), size = 10f, mono = true, alpha = 0.7f, maxLines = 1)
            if (!PcBridge.secure) GText("PC đang dùng bản cũ, kết nối chưa mã hóa. Hãy cập nhật GlassAgent trên PC.", size = 10f, sub = true)
            PcBridge.peers.filter { it.id != Peer.PC }.forEach { d ->
                GText("${d.name} (${d.kind})" + (if (d.proto < 2) " · cần cập nhật app" else ""), size = 10.5f, maxLines = 1)
            }
        } else if (PcBridge.statusMsg.isNotEmpty()) GText(PcBridge.statusMsg, size = 10f, sub = true)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GBtn("Quét QR", { Pickers.scanQr { json -> if (json != null) PcBridge.connect(ctx, json) } }, Modifier.weight(1f), warm = true, size = 10.5f, v = 7.dp)
            GBtn("Nhận lệnh", { AppState.acceptAgent.set(!AppState.acceptAgent.value) }, Modifier.weight(1f), warm = AppState.acceptAgent.value, size = 10.5f, v = 7.dp)
            if (PcBridge.wanted) GBtn("Ngắt", { PcBridge.disconnect() }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
            else GBtn("Kết nối", {
                if (AppState.lastPairing.value.isNotBlank()) PcBridge.connect(ctx, AppState.lastPairing.value)
                else if (manual.isNotBlank()) PcBridge.connect(ctx, manual)
                else msg = "Quét QR hoặc dán mã ghép đôi trước"
            }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
        }
        GlassField(manual, { manual = it }, "Dán mã QR dạng JSON {host, port, token, pcName}", Modifier.fillMaxWidth(), mono = true)
    }
    if (!PcBridge.connected) {
        ApartWatch()
        PinCard()
    }
    RemoteCommandCard()
    PcFilesCard()
    val keyFrom = Peer.options(PcBridge.peers, "keys", all = false)
    var keyPeer by remember { mutableStateOf(Peer.PC) }
    val keySource = if (keyFrom.any { it.first == keyPeer }) keyPeer else Peer.PC
    SCard("Đồng bộ API key") {
        GText("Lấy API key của máy khác về điện thoại này: chỉ thêm key chưa có, key trùng bỏ qua, key đã có giữ nguyên. Muốn PC lấy key của điện thoại thì bấm \"Lấy key từ điện thoại\" trên PC.", size = 10f, alpha = 0.7f)
        if (keyFrom.size > 1) SelectBox(keySource, keyFrom, { keyPeer = it }, Modifier.fillMaxWidth())
        GBtn(if (PcBridge.keySyncBusy) "Đang đồng bộ..." else if (keySource == Peer.PC) "Lấy key từ PC" else "Lấy key từ máy đã chọn", { PcBridge.requestKeys(keySource) }, Modifier.fillMaxWidth(), enabled = PcBridge.connected && !PcBridge.keySyncBusy, warm = true, size = 10.5f, v = 7.dp)
        if (PcBridge.keySyncMsg.isNotEmpty()) GText(PcBridge.keySyncMsg, size = 10.5f, sub = true)
    }
    SCard("Clipboard và Micro / Camera phụ") {
        val qs = RoundedCornerShape(12.dp)
        Box(Modifier.fillMaxWidth().background(p.unselFill, qs).border(1.dp, p.unselBorder, qs).padding(8.dp)) {
            GText(if (AppState.pcClipboard.isBlank()) "Chưa có nội dung từ PC" else AppState.pcClipboard.take(160), size = 10.5f, alpha = 0.85f, maxLines = 3)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GBtn("Dán vào Chat", {
                if (AppState.pcClipboard.isNotBlank()) {
                    AppState.composerDraft = AppState.composerDraft + AppState.pcClipboard
                    AppState.settingsOpen = false
                } else msg = "PC chưa gửi nội dung"
            }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
            GBtn("Gửi ĐT → PC", {
                msg = if (ClipboardSyncManager.pushToPc(ClipboardSyncManager.readLocal(ctx))) "Đã gửi clipboard" else "Chưa kết nối PC"
            }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GBtn(if (AppState.micToPc) "Micro PC: Bật" else "Micro → PC", {
                if (!AppState.micToPc) Perms.ask?.invoke(Manifest.permission.RECORD_AUDIO) { AppState.micCam.set(true); AppState.micToPc = true } else AppState.micToPc = false
            }, Modifier.weight(1f), warm = AppState.micToPc, size = 10.5f, v = 7.dp)
            GBtn(if (AppState.camToPc) "Camera: Bật" else "Camera → PC", {
                if (!AppState.camToPc) Perms.ask?.invoke(Manifest.permission.CAMERA) { AppState.micCam.set(true); AppState.camToPc = true } else AppState.camToPc = false
            }, Modifier.weight(1f), warm = AppState.camToPc, size = 10.5f, v = 7.dp)
        }
        if (msg.isNotEmpty()) GText(msg, size = 10.5f, sub = true)
    }
    SCard("Tùy chọn đồng bộ LAN (7 mục)", trailing = {
        Row(Modifier.tap { expanded = !expanded }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            GText(if (expanded) "Thu gọn" else "Mở rộng", size = 10f, weight = FontWeight.SemiBold, maxLines = 1)
            FoldGlyph(expanded)
        }
    }) {
        if (expanded) {
            ToggleRow("API Key và Model", AppState.syncKeys.value) { AppState.syncKeys.set(it) }
            ToggleRow("Lịch sử hội thoại", AppState.syncHistory.value) { AppState.syncHistory.set(it) }
            ToggleRow("Chuyển video và tệp qua Wi-Fi", AppState.syncFiles.value) { AppState.syncFiles.set(it) }
            ToggleRow("Gửi lệnh chạy Agent sang PC", AppState.lanControl.value) { AppState.lanControl.set(it) }
            ToggleRow("Nhận lệnh chạy Agent từ máy khác", AppState.acceptAgent.value) { AppState.acceptAgent.set(it) }
            ToggleRow("Clipboard 2 chiều tức thì", AppState.syncClipboard.value) { AppState.syncClipboard.set(it) }
            ToggleRow("Micro và Camera phụ cho PC", AppState.micCam.value) {
                AppState.micCam.set(it)
                if (!it) { AppState.micToPc = false; AppState.camToPc = false }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GBtn("Đồng bộ ngay", {
                    msg = if (!PcBridge.connected) "Chưa kết nối PC"
                    else if (AppState.syncKeys.value && PcBridge.requestKeys()) "Đang lấy API key từ PC (xem thẻ Đồng bộ API key)"
                    else "Đã yêu cầu đồng bộ"
                }, Modifier.weight(1f), warm = true, size = 10.5f, v = 7.dp)
                GBtn("Kiểm tra LAN", { msg = if (PcBridge.connected) "LAN ổn định" else "Chưa kết nối PC" }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
            }
        } else {
            GText("Chạm Mở rộng để chọn dữ liệu đồng bộ giữa điện thoại và PC.", size = 10f, alpha = 0.65f)
        }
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
                GText("Hai máy không truyền trực tiếp qua LAN được.", size = 11f, sub = true, lineHeight = 16.5f)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ApartSide(pcName, at.pc, "Mạng PC dùng lần trước", Modifier.weight(1f))
            ApartSide("Điện thoại này", at.phone.ifEmpty { "Chưa vào Wi-Fi" }, if (at.phone.isEmpty()) "Đang dùng 5G di động" else "Wi-Fi khác", Modifier.weight(1f))
        }
        GText("Cách sửa: nối điện thoại vào cùng Wi-Fi với PC, không dùng 5G hay Wi-Fi khách.", size = 11f, lineHeight = 16.5f)
        GBtn("Đã chuyển cùng Wi-Fi · Quét lại", onRetry, Modifier.fillMaxWidth(), warm = true, size = 10.5f, v = 7.dp)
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
        GText(name, size = 11f, weight = FontWeight.SemiBold, maxLines = 1)
        GText(address, size = 11f, mono = address.first().isDigit(), maxLines = 1)
        GText(note, size = 10f, sub = true, maxLines = 1)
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
    SCard("Nhập địa chỉ và mã PIN") {
        GText("Khi không quét được QR: trên PC mở Kết nối điện thoại, bấm \"Tạo mã PIN để nhập tay\" rồi nhập hai dòng PC hiện ra.", size = 10f, alpha = 0.7f)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassField(host, { host = it.trim(); msg = "" }, "Địa chỉ, ví dụ 192.168.1.42", Modifier.weight(1.7f), mono = true)
            GlassField(pin, { pin = it.filter(Char::isDigit).take(6); msg = "" }, "Mã PIN", Modifier.weight(1f), mono = true, number = true)
        }
        at?.let { PinPairing.otherNetwork(it.host) }?.let {
            GText("Điện thoại đang ở mạng $it, khác mạng của PC. Hãy nối cả hai vào cùng một Wi-Fi.", size = 10.5f, sub = true, lineHeight = 15f)
        }
        if (msg.isNotEmpty()) GText(msg, size = 10.5f, sub = true, lineHeight = 15f)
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
        }, Modifier.fillMaxWidth(), enabled = at != null && pin.length == 6 && !busy, warm = true, size = 10.5f, v = 7.dp)
    }
}

@Composable
internal fun PermRow(label: String, ok: Boolean, onFix: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        GText(label, modifier = Modifier.weight(1f).padding(end = 10.dp), size = 11.5f, weight = FontWeight.Medium, maxLines = 2)
        GSwitch(ok) { if (!ok) onFix() else onFix() }
    }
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

@Composable
private fun VendorGuideCard() {
    val ctx = LocalContext.current
    val maker = Build.MANUFACTURER ?: ""
    SCard("Giữ app chạy nền trên " + maker.replaceFirstChar { it.uppercase() }) {
        com.glassagent.android.agent.VendorGuide.steps(maker).forEachIndexed { i, st ->
            GText((i + 1).toString() + ". " + st, size = 10.5f)
        }
        GBtn("Mở cài đặt pin của app", {
            try {
                ctx.startActivity(
                    android.content.Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + ctx.packageName))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
            }
        }, Modifier.fillMaxWidth(), size = 10.5f, v = 7.dp)
    }
}

@Composable
fun PermTab() {
    val ctx = LocalContext.current
    AppState.permTick
    SCard("Hướng dẫn") {
        GBtn("Hướng dẫn sử dụng chi tiết", { AppState.settingsTab = GUIDE_PAGE }, Modifier.fillMaxWidth(), warm = true, size = 11f, v = 8.dp)
        GBtn(REPLAY_TOUR, Welcome::replayTour, Modifier.fillMaxWidth(), size = 11f, v = 8.dp)
    }
    fun granted(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    SCard("Quyền hệ thống") {
        PermRow("Dịch vụ Trợ năng (Accessibility)", GlassAccessibilityService.isEnabled(ctx)) { Pickers.openAccessibility() }
        PermRow("Hiển thị trên ứng dụng khác", Settings.canDrawOverlays(ctx)) { Pickers.requestOverlay() }
        if (Build.VERSION.SDK_INT >= 30) {
            PermRow("Lưu và sửa tệp bộ nhớ máy", Environment.isExternalStorageManager()) { Pickers.requestAllFiles() }
        }
        PermRow("Micro", granted(Manifest.permission.RECORD_AUDIO)) { Perms.ask?.invoke(Manifest.permission.RECORD_AUDIO) {} }
        PermRow("Camera", granted(Manifest.permission.CAMERA)) { Perms.ask?.invoke(Manifest.permission.CAMERA) {} }
        if (Build.VERSION.SDK_INT >= 33) {
            PermRow("Thông báo", granted(Manifest.permission.POST_NOTIFICATIONS)) { Pickers.requestNotifications() }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val am = ctx.getSystemService(android.content.Context.ALARM_SERVICE) as android.app.AlarmManager
            PermRow("Báo thức chính xác", am.canScheduleExactAlarms()) { Pickers.requestExactAlarm() }
        }
        PermRow("Không bị tối ưu pin (chạy nền ổn định)", batteryOk(ctx)) { openBatterySettings(ctx) }
        Divider()
        ToggleRow("Nhịp chạm tự nhiên (±8 px)", AppState.naturalTap.value) { AppState.naturalTap.set(it) }
        ToggleRow("Xin duyệt trước khi Đăng", AppState.askBeforePost.value) { AppState.askBeforePost.set(it) }
        GText("Mọi thao tác nhạy cảm như tiền, mật khẩu, OTP luôn bị khóa cứng và không thể bỏ qua.", size = 10f, alpha = 0.65f)
    }
    VendorGuideCard()
}
