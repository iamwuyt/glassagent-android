package com.glassagent.android.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.agent.SkillAi
import com.glassagent.android.bridge.ClipboardSyncManager
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.data.AppState
import com.glassagent.android.data.ScheduleItem
import com.glassagent.android.data.ScheduleRepository
import com.glassagent.android.data.Skill
import com.glassagent.android.data.SkillRepository
import com.glassagent.android.ui.Pickers
import com.glassagent.android.ui.theme.Orange
import kotlinx.coroutines.launch

private fun f1(v: Float): String = String.format(java.util.Locale.US, "%.1f", v)

@Composable
fun SkillsTab() {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        listOf("Điều khiển", "Thư viện", "Lịch và An toàn").forEachIndexed { i, t ->
            Chip(t, AppState.skillsSub == i, { AppState.skillsSub = i }, Modifier.weight(1f))
        }
    }
    when (AppState.skillsSub) {
        0 -> ControlSub()
        1 -> LibrarySub()
        else -> ScheduleSub()
    }
}

@Composable
private fun ControlSub() {
    val ctx = LocalContext.current
    SectionLabel("Chế độ chạy")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("hybrid" to "Kết hợp", "script" to "Kịch bản", "ai" to "AI").forEach { (k, l) ->
            Chip(l, AppState.runMode.value == k, { AppState.runMode.set(k) })
        }
    }
    SectionLabel("Hành vi")
    ToggleRow("Giả lập thao tác tự nhiên", AppState.humanize.value) { AppState.humanize.set(it) }
    ToggleRow("Tự học từ lần chạy thành công", AppState.autoLearn.value) { AppState.autoLearn.set(it) }
    ToggleRow("Tự sửa khi gặp lỗi", AppState.autoRecover.value) { AppState.autoRecover.set(it) }
    ToggleRow("Đọc cây giao diện kèm Vision", AppState.uiTreeVision.value) { AppState.uiTreeVision.set(it) }
    ToggleRow("Chạy xuyên nhiều ứng dụng", AppState.crossApp.value) { AppState.crossApp.set(it) }
    ToggleRow("Nhận biết màn hình hiện tại", AppState.screenAware.value) { AppState.screenAware.set(it) }
    SectionLabel("Thời lượng")
    ToggleRow("Lặp vô hạn", AppState.loopInfinite.value) { AppState.loopInfinite.set(it) }
    if (!AppState.loopInfinite.value) {
        Stepper("Thời gian chạy", AppState.durationSec.value.let { if (it >= 60) "${it / 60} phút" else "$it giây" },
            { AppState.durationSec.set((AppState.durationSec.value - 30).coerceAtLeast(30)) },
            { AppState.durationSec.set((AppState.durationSec.value + 30).coerceAtMost(7200)) })
    }
    SectionLabel("Nhịp chạm")
    ToggleRow("Nhịp ngẫu nhiên", AppState.tapRandom.value) { AppState.tapRandom.set(it) }
    if (AppState.tapRandom.value) {
        Stepper("Nhanh nhất", f1(AppState.tapMin.value) + " giây",
            { AppState.tapMin.set((AppState.tapMin.value - 0.2f).coerceAtLeast(0.2f)) },
            { AppState.tapMin.set((AppState.tapMin.value + 0.2f).coerceAtMost(AppState.tapMax.value)) })
        Stepper("Chậm nhất", f1(AppState.tapMax.value) + " giây",
            { AppState.tapMax.set((AppState.tapMax.value - 0.2f).coerceAtLeast(AppState.tapMin.value)) },
            { AppState.tapMax.set((AppState.tapMax.value + 0.2f).coerceAtMost(30f)) })
    } else {
        Stepper("Cố định", f1(AppState.tapFixed.value) + " giây",
            { AppState.tapFixed.set((AppState.tapFixed.value - 0.2f).coerceAtLeast(0.2f)) },
            { AppState.tapFixed.set((AppState.tapFixed.value + 0.2f).coerceAtMost(30f)) })
    }
    SpacedRow(Modifier.padding(top = 12.dp)) {
        GlassButton("Chấm thao tác", {
            AppState.settingsOpen = false
            if (!AgentRuntime.overlayOk(ctx)) Pickers.requestOverlay() else AgentRuntime.startRecording(ctx)
        }, primary = true)
        GlassButton("Chạy kịch bản", {
            AppState.settingsOpen = false
            AgentRuntime.startCurrentScript(ctx, AppState.currentSessionId)
        })
    }
}

@Composable
private fun LibrarySub() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var desc by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var memTag by remember { mutableStateOf("") }
    var memText by remember { mutableStateOf("") }
    SectionLabel("Tạo Kĩ Năng bằng AI")
    GlassField(desc, { desc = it }, "Ví dụ: mở TikTok và cuộn 5 video", Modifier.fillMaxWidth())
    SpacedRow(Modifier.padding(top = 8.dp)) {
        GlassButton("Tạo", {
            if (desc.isNotBlank()) {
                msg = "Đang tạo..."
                scope.launch {
                    msg = try {
                        val s = SkillAi.generate(desc)
                        AppState.upsertSkill(s)
                        desc = ""
                        "Đã tạo: " + s.name
                    } catch (e: Exception) {
                        "Không tạo được: " + (e.message ?: "lỗi").take(80)
                    }
                }
            }
        }, primary = true)
        GlassButton("Nhập .json", {
            Pickers.importText { text ->
                if (text != null) {
                    msg = try {
                        val s = SkillRepository.importJson(text)
                        AppState.upsertSkill(s.copy(id = "sk_imp_" + System.currentTimeMillis()))
                        "Đã nhập: " + s.name
                    } catch (e: Exception) {
                        "Tệp không hợp lệ"
                    }
                }
            }
        })
    }
    if (msg.isNotEmpty()) GText(msg, modifier = Modifier.padding(top = 6.dp), size = 11.5f, sub = true)
    SectionLabel("Thư viện (" + AppState.skills.size + ")")
    AppState.skills.toList().forEach { s -> SkillRow(s) }
    SectionLabel("Bộ nhớ")
    AppState.memories.toList().forEachIndexed { i, m ->
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            GText(m.tag, size = 10.5f, color = Orange, weight = FontWeight.SemiBold, maxLines = 1)
            GText("  " + m.text, modifier = Modifier.weight(1f), size = 11.5f, maxLines = 2)
            GText("✕", modifier = Modifier.tap { AppState.memories.removeAt(i); AppState.saveMemories() }.padding(6.dp), size = 11f, maxLines = 1)
        }
    }
    SpacedRow(Modifier.padding(top = 6.dp)) {
        GlassField(memTag, { memTag = it }, "Nhãn", Modifier.weight(0.35f))
        GlassField(memText, { memText = it }, "Ghi nhớ", Modifier.weight(0.65f))
    }
    GlassButton("Thêm ghi nhớ", {
        if (memText.isNotBlank()) {
            AppState.addMemory(memTag.ifBlank { "Ghi chú" }, memText)
            memTag = ""
            memText = ""
        }
    }, Modifier.padding(top = 8.dp))
}

@Composable
private fun SkillRow(s: Skill) {
    val ctx = LocalContext.current
    GlassCard(Modifier.padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GText(s.name, modifier = Modifier.weight(1f), size = 13f, weight = FontWeight.SemiBold, maxLines = 1)
            GSwitch(s.enabled) { AppState.upsertSkill(s.copy(enabled = it)) }
        }
        GText(s.steps.size.toString() + " bước  " + s.runs + " lần chạy  " + s.successRate + " phần trăm thành công", modifier = Modifier.padding(top = 2.dp), size = 10.5f, sub = true, maxLines = 1)
        SpacedRow(Modifier.padding(top = 8.dp)) {
            GlassButton("Chạy", {
                AppState.settingsOpen = false
                val err = AgentRuntime.ready(ctx)
                if (err != null) AppState.addMsg(com.glassagent.android.data.Msg("ai", err), AppState.currentSessionId, "agent")
                else if (!AgentRuntime.overlayOk(ctx)) Pickers.requestOverlay()
                else AgentRuntime.startSkill(ctx, s, sessionId = AppState.currentSessionId)
            }, primary = true, fontSize = 11.5f)
            GlassButton("Xuất", { Pickers.exportText(s.name.replace(" ", "_") + ".json", SkillRepository.exportJson(s), "application/json") }, fontSize = 11.5f)
            GlassButton("Xóa", { AppState.removeSkill(s.id) }, fontSize = 11.5f)
        }
    }
}

@Composable
private fun ScheduleSub() {
    val ctx = LocalContext.current
    var hour by remember { mutableStateOf(9) }
    var minute by remember { mutableStateOf(0) }
    var freq by remember { mutableStateOf("daily") }
    var src by remember { mutableStateOf("current") }
    SectionLabel("Hẹn giờ chạy")
    AppState.schedules.toList().forEach { it0 ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            GText(
                "%02d:%02d  ".format(it0.hour, it0.minute) + ScheduleRepository.freqLabel(it0.freq) + "  " + it0.sourceName,
                modifier = Modifier.weight(1f), size = 12f, maxLines = 1,
            )
            GSwitch(it0.enabled) { on ->
                val i = AppState.schedules.indexOfFirst { x -> x.id == it0.id }
                if (i >= 0) {
                    val upd = it0.copy(enabled = on)
                    AppState.schedules[i] = upd
                    AppState.saveSchedules()
                    if (on) ScheduleRepository.schedule(ctx, upd) else ScheduleRepository.cancel(ctx, upd)
                }
            }
            GText("✕", modifier = Modifier.tap {
                ScheduleRepository.cancel(ctx, it0)
                AppState.schedules.removeAll { x -> x.id == it0.id }
                AppState.saveSchedules()
            }.padding(8.dp), size = 12f, maxLines = 1)
        }
    }
    if (AppState.schedules.isEmpty()) GText("Chưa có lịch nào", size = 12f, sub = true)
    SectionLabel("Thêm lịch mới")
    Stepper("Giờ", "%02d".format(hour), { hour = (hour + 23) % 24 }, { hour = (hour + 1) % 24 })
    Stepper("Phút", "%02d".format(minute), { minute = (minute + 55) % 60 }, { minute = (minute + 5) % 60 })
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("once", "daily", "weekdays").forEach { f -> Chip(ScheduleRepository.freqLabel(f), freq == f, { freq = f }) }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("Kịch bản vừa ghi", src == "current", { src = "current" })
        AppState.skills.toList().forEach { s -> Chip(s.name, src == s.id, { src = s.id }) }
    }
    GlassButton("Thêm lịch", {
        val name = if (src == "current") "Kịch bản vừa ghi" else AppState.skills.firstOrNull { it.id == src }?.name ?: "Kĩ Năng"
        val item = ScheduleItem("sc" + System.currentTimeMillis(), src, name, hour, minute, freq, true)
        AppState.schedules.add(item)
        AppState.saveSchedules()
        ScheduleRepository.schedule(ctx, item)
    }, Modifier.padding(top = 8.dp), primary = true)

    SectionLabel("Phân loại rủi ro")
    ToggleRow("Xanh: tự động chạy", AppState.riskGreen.value) { AppState.riskGreen.set(it) }
    ToggleRow("Cam: hỏi duyệt trước khi chạy", AppState.riskOrange.value) { AppState.riskOrange.set(it) }
    ToggleRow("Đỏ: khóa cứng, không bao giờ chạy", AppState.riskRed.value) { AppState.riskRed.set(it) }
    SectionLabel("Tự dừng khi")
    ToggleRow("Pin yếu", AppState.lowBattery.value) { AppState.lowBattery.set(it) }
    ToggleRow("Mất Wi-Fi", AppState.wifiLost.value) { AppState.wifiLost.set(it) }
    ToggleRow("Gặp CAPTCHA", AppState.captcha.value) { AppState.captcha.set(it) }
    ToggleRow("Giới hạn số mục tiêu", AppState.targetLimitOn.value) { AppState.targetLimitOn.set(it) }
    if (AppState.targetLimitOn.value) {
        Stepper("Số mục tiêu", AppState.targetLimit.value.toString(),
            { AppState.targetLimit.set((AppState.targetLimit.value - 1).coerceAtLeast(1)) },
            { AppState.targetLimit.set((AppState.targetLimit.value + 1).coerceAtMost(500)) })
    }
}

@Composable
fun PcTab() {
    val ctx = LocalContext.current
    var manual by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    GlassCard(Modifier.padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(if (PcBridge.connected) Orange else androidx.compose.ui.graphics.Color(0xFF94A3B8), 8)
            GText(
                when {
                    PcBridge.connected -> "  Đã kết nối " + PcBridge.pcName
                    PcBridge.connecting -> "  Đang kết nối..."
                    else -> "  Chưa kết nối"
                },
                size = 13f, weight = FontWeight.SemiBold, maxLines = 1,
            )
        }
        if (PcBridge.connected) {
            GText(PcBridge.address + (if (PcBridge.latencyMs >= 0) "  " + PcBridge.latencyMs + " ms" else ""), modifier = Modifier.padding(top = 3.dp), size = 11f, sub = true, maxLines = 1)
        }
    }
    SpacedRow(Modifier.padding(top = 10.dp)) {
        GlassButton("Quét QR", { Pickers.scanQr { json -> if (json != null) PcBridge.connect(ctx, json) } }, primary = true)
        if (PcBridge.connected) GlassButton("Ngắt kết nối", { PcBridge.disconnect() })
        else if (AppState.lastPairing.value.isNotBlank()) GlassButton("Kết nối lại", { PcBridge.connect(ctx, AppState.lastPairing.value) })
    }
    SectionLabel("Hoặc dán mã QR dạng JSON")
    GlassField(manual, { manual = it }, "{host, port, token, pcName}", Modifier.fillMaxWidth(), mono = true)
    GlassButton("Kết nối", { if (manual.isNotBlank()) PcBridge.connect(ctx, manual) }, Modifier.padding(top = 8.dp))
    SectionLabel("Đồng bộ")
    ToggleRow("Đồng bộ API Key", AppState.syncKeys.value) { AppState.syncKeys.set(it) }
    ToggleRow("Đồng bộ lịch sử", AppState.syncHistory.value) { AppState.syncHistory.set(it) }
    ToggleRow("Nhận tệp từ PC", AppState.syncFiles.value) { AppState.syncFiles.set(it) }
    ToggleRow("Điều khiển qua mạng LAN", AppState.lanControl.value) { AppState.lanControl.set(it) }
    ToggleRow("Nhận lệnh Agent từ PC", AppState.acceptAgent.value) { AppState.acceptAgent.set(it) }
    ToggleRow("Đồng bộ clipboard", AppState.syncClipboard.value) { AppState.syncClipboard.set(it) }
    ToggleRow("Cho phép Micro và Camera phụ", AppState.micCam.value) {
        AppState.micCam.set(it)
        if (!it) { AppState.micToPc = false; AppState.camToPc = false }
    }
    if (AppState.micCam.value) {
        ToggleRow("Gửi giọng nói sang PC", AppState.micToPc) {
            if (it) Perms.ask?.invoke(Manifest.permission.RECORD_AUDIO) { AppState.micToPc = true } else AppState.micToPc = false
        }
        ToggleRow("Gửi hình camera sang PC", AppState.camToPc) {
            if (it) Perms.ask?.invoke(Manifest.permission.CAMERA) { AppState.camToPc = true } else AppState.camToPc = false
        }
    }
    SectionLabel("Clipboard")
    SpacedRow {
        GlassButton("Đẩy lên PC", {
            msg = if (ClipboardSyncManager.pushToPc(ClipboardSyncManager.readLocal(ctx))) "Đã gửi clipboard" else "Chưa kết nối PC"
        })
        GlassButton("Lấy từ PC", {
            if (AppState.pcClipboard.isNotBlank()) {
                ClipboardSyncManager.setLocal(ctx, AppState.pcClipboard)
                msg = "Đã chép vào clipboard"
            } else msg = "PC chưa gửi nội dung"
        })
    }
    if (msg.isNotEmpty()) GText(msg, modifier = Modifier.padding(top = 6.dp), size = 11.5f, sub = true)
}

@Composable
private fun PermRow(label: String, ok: Boolean, onFix: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(if (ok) Orange else androidx.compose.ui.graphics.Color(0xFF94A3B8), 8)
        GText("  " + label, modifier = Modifier.weight(1f), size = 12.5f, maxLines = 1)
        if (ok) GText("Đã cấp", size = 11f, sub = true, maxLines = 1) else GlassButton("Cấp quyền", onFix, fontSize = 11f)
    }
}

@Composable
fun PermTab() {
    val ctx = LocalContext.current
    AppState.permTick
    fun granted(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    SectionLabel("Quyền hệ thống")
    PermRow("Dịch vụ Trợ năng", GlassAccessibilityService.isEnabled(ctx)) { Pickers.openAccessibility() }
    PermRow("Hiển thị trên ứng dụng khác", Settings.canDrawOverlays(ctx)) { Pickers.requestOverlay() }
    PermRow("Micro", granted(Manifest.permission.RECORD_AUDIO)) { Perms.ask?.invoke(Manifest.permission.RECORD_AUDIO) {} }
    PermRow("Camera", granted(Manifest.permission.CAMERA)) { Perms.ask?.invoke(Manifest.permission.CAMERA) {} }
    if (Build.VERSION.SDK_INT >= 33) {
        PermRow("Thông báo", granted(Manifest.permission.POST_NOTIFICATIONS)) { Pickers.requestNotifications() }
    }
    if (Build.VERSION.SDK_INT >= 31) {
        val am = ctx.getSystemService(android.content.Context.ALARM_SERVICE) as android.app.AlarmManager
        PermRow("Báo thức chính xác", am.canScheduleExactAlarms()) { Pickers.requestExactAlarm() }
    }
    if (Build.VERSION.SDK_INT >= 30) {
        PermRow("Truy cập mọi tệp", Environment.isExternalStorageManager()) { Pickers.requestAllFiles() }
    }
    SectionLabel("Hành vi an toàn")
    ToggleRow("Chạm tự nhiên có độ lệch nhỏ", AppState.naturalTap.value) { AppState.naturalTap.set(it) }
    ToggleRow("Hỏi trước khi đăng hoặc gửi", AppState.askBeforePost.value) { AppState.askBeforePost.set(it) }
    GText("Mọi thao tác nhạy cảm như tiền, mật khẩu, OTP luôn bị khóa cứng và không thể bỏ qua.", modifier = Modifier.padding(top = 10.dp), size = 11f, sub = true)
}
