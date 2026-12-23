package com.glassagent.android.ui.components

import com.glassagent.android.ui.lumi.LumiEyes
import com.glassagent.android.ui.lumi.Welcome

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.ai.ProviderRouter
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.data.AppState
import com.glassagent.android.data.GlassMode
import com.glassagent.android.data.Greetings
import com.glassagent.android.data.ThemeInfo
import com.glassagent.android.data.Themes
import com.glassagent.android.sound.Sounds
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.Orange
import com.glassagent.android.ui.theme.drawWallpaper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Đỏ và xanh báo trạng thái: đậm hơn trên nền sáng để chữ đọc rõ. */
internal val RoseC: Color @Composable get() = if (LocalGlass.current.light) Color(0xFFBE123C) else Color(0xFFFB7185)
internal val EmeraldC: Color @Composable get() = if (LocalGlass.current.light) Color(0xFF047857) else Color(0xFF34D399)

/** Ô chọn dạng danh sách xổ xuống ngay bên dưới (giống thẻ select của maket). */
@Composable
fun SelectBox(value: String, options: List<Pair<String, String>>, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    val p = LocalGlass.current
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(11.dp)
    val cur = options.firstOrNull { it.first == value }?.second ?: value
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().background(p.fieldFill, shape).border(1.dp, p.fieldBorder, shape).clip(shape)
                .tap { open = !open }.padding(horizontal = 9.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GText(cur, modifier = Modifier.weight(1f), size = 11f, maxLines = 1)
            GText(if (open) "▴" else "▾", size = 10f, sub = true, maxLines = 1)
        }
        if (open) {
            Column(
                Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(max = 170.dp).background(p.menuFill, shape).border(1.dp, p.fieldBorder, shape)
                    .clip(shape).verticalScroll(rememberScrollState()),
            ) {
                options.forEach { (k, l) ->
                    Box(Modifier.fillMaxWidth().tap { onPick(k); open = false }.padding(horizontal = 9.dp, vertical = 7.dp)) {
                        GText(l, size = 11f, weight = if (k == value) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
internal fun Badge(text: String, color: Color) {
    val s = RoundedCornerShape(50)
    Box(Modifier.background(color.copy(alpha = 0.18f), s).border(1.dp, color.copy(alpha = 0.4f), s).padding(horizontal = 7.dp, vertical = 1.dp)) {
        GText(text, size = 9f, weight = FontWeight.SemiBold, color = if (LocalGlass.current.light) lerp(color, Color(0xFF0F172A), 0.55f) else color, maxLines = 1)
    }
}

@Composable
internal fun RoleRow(label: String, value: String, options: List<Pair<String, String>>, onPick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GText(label, modifier = Modifier.weight(1f).padding(top = 8.dp), size = 11f, weight = FontWeight.Medium, maxLines = 2)
        SelectBox(value, options, onPick, Modifier.width(160.dp))
    }
}

@Composable
fun LookTab() {
    var name by remember { mutableStateOf(AppState.userName.value) }
    SCard("Tên và câu chào", trailing = {
        GBtn("Đổi câu", { AppState.greetSeed.set(AppState.greetSeed.value + 1) }, size = 10f, shape = RoundedCornerShape(50), h = 10.dp, v = 3.dp)
    }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassField(name, { name = it }, "Quýt", Modifier.weight(1f))
            GBtn("Lưu", { AppState.userName.set(name.trim().ifBlank { "Quýt" }) }, warm = true, size = 11f, v = 7.dp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("auto" to "Tự động", "morning" to "Sáng", "afternoon" to "Chiều", "evening" to "Tối", "night" to "Đêm").forEach { (k, l) ->
                OptionBtn(l, AppState.greetSlot.value == k, { AppState.greetSlot.set(k) }, Modifier.weight(1f), size = 9.5f, v = 5.dp)
            }
        }
        // Xem trước mọi câu của khung giờ đang chọn, với tên vừa gõ.
        var open by remember { mutableStateOf(false) }
        val lines = Greetings.listFor(AppState.currentSlot())
        GBtn(if (open) "Ẩn các câu chào" else "Xem ${lines.size} câu của khung giờ này (có ${Greetings.total()} câu)", { open = !open }, Modifier.fillMaxWidth(), size = 10.5f, v = 7.dp)
        if (open) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            lines.indices.forEach { GText(Greetings.pick(name.trim(), AppState.currentSlot(), it), size = 11f, sub = true, lineHeight = 16f) }
        }
    }
    SCard("Màu giao diện") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassMode.values().forEach { g ->
                OptionBtn(g.label, AppState.glassMode.value == g.key, { pickLook(g) }, Modifier.weight(1f), size = 10.5f, v = 8.dp)
            }
        }
    }
    SCard("Hình nền") {
        Themes.all.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { t ->
                    WallpaperBtn(t, AppState.wallpaperAuto.value == "off" && AppState.theme.value == t.key, Modifier.weight(1f)) {
                        AppState.pickWallpaper(t.key)
                        Sounds.sfx("theme_switch")
                    }
                }
            }
        }
        Divider()
        ToggleRow("Gợn sóng khi chạm", AppState.ripple.value) { AppState.ripple.set(it) }
        GText("Tự đổi hình nền", size = 11f, weight = FontWeight.Medium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("off" to "Tự chọn", "time" to "Theo giờ", "mode" to "Theo chế độ").forEach { (k, l) ->
                OptionBtn(l, AppState.wallpaperAuto.value == k, { AppState.wallpaperAuto.set(k); Sounds.sfx("theme_switch") }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
            }
        }
    }
    SCard("Màu mắt Lumi") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LumiEyes.entries.forEach { e ->
                OptionBtn(e.label, AppState.lumiEyes.value == e.key, { AppState.pickEyes(e); Sounds.sfx("blink") }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
            }
        }
    }
    SoundCard()
    SCard("Lumi chào khi mở app") {
        ToggleRow("Phát một đoạn mở đầu ngắn", AppState.introOnOpen.value) { AppState.introOnOpen.set(it) }
        GBtn("Xem lại hướng dẫn 8 bước", Welcome::replayTour, Modifier.fillMaxWidth(), size = 10.5f, v = 7.dp)
    }
}

private fun pickLook(g: GlassMode) {
    if (AppState.glassMode.value == g.key) return
    AppState.glassMode.set(g.key)
    Sounds.sfx("theme_switch")
    if (g == GlassMode.DARK) Sounds.track("night")
}

@Composable
private fun WallpaperBtn(theme: ThemeInfo, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(12.dp)
    Column(modifier.tap(onClick), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(
            Modifier.fillMaxWidth().height(52.dp).clip(shape)
                .border(if (selected) 2.dp else 1.dp, if (selected) Orange else p.unselBorder, shape),
        ) { drawWallpaper(theme.key) }
        GText(theme.label, size = 10f, weight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
    }
}

@Composable
fun LogTab() {
    val ctx = LocalContext.current
    val p = LocalGlass.current
    var cat by remember { mutableStateOf("Tất cả") }
    var copied by remember { mutableStateOf(false) }
    val shown = AppState.logs.filter { cat == "Tất cả" || AppState.logCategory(it.tag) == cat }
    SCard("Nhật ký hệ thống và trợ năng", trailing = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Dot(EmeraldC, 7)
            GText(AppState.logs.size.toString() + " dòng", size = 10f, sub = true, maxLines = 1)
        }
    }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("Tất cả", "Agent", "PC", "Kĩ Năng", "Hệ thống").forEach { c ->
                OptionBtn(c, cat == c, { cat = c }, Modifier.weight(1f), size = 9.5f, shape = RoundedCornerShape(50), v = 4.dp)
            }
        }
        val bs = RoundedCornerShape(12.dp)
        Box(
            Modifier.fillMaxWidth().height(208.dp).background(if (p.light) Color(0xB3FFFFFF) else Color(0xA6020617), bs).border(1.dp, p.cardBorder, bs).clip(bs)
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState(), reverseScrolling = true).padding(8.dp)) {
                if (shown.isEmpty()) {
                    GText("Chưa có nhật ký nào trong mục này", modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp), size = 10.5f, alpha = 0.6f, align = androidx.compose.ui.text.style.TextAlign.Center)
                }
                shown.takeLast(120).forEach {
                    Row(Modifier.padding(vertical = 2.dp)) {
                        GText("[" + it.time + "] ", size = 10f, mono = true, color = if (p.light) Color(0xFF64748B) else Color(0xFF94A3B8))
                        GText(it.tag + " ", size = 10f, mono = true, weight = FontWeight.SemiBold, color = if (p.light) Color(0xFFEA580C) else Color(0xFFFDBA74))
                        GText(it.msg, modifier = Modifier.weight(1f), size = 10f, mono = true, color = if (p.light) Color(0xFF1E293B) else Color(0xFFF1F5F9))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GBtn("Kiểm tra", {
                AppState.log("Hệ thống", "Trợ năng: " + (if (GlassAccessibilityService.isEnabled(ctx)) "hoạt động" else "đang tắt") + " · PC: " + (if (PcBridge.connected) "đã kết nối" else "chưa ghép"))
            }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
            GBtn(if (copied) "Đã chép" else "Sao chép", {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                Sounds.sfx("copy_clip")
                cm.setPrimaryClip(ClipData.newPlainText("log", shown.joinToString("\n") { "[" + it.time + "] " + it.tag + " " + it.msg }))
                copied = true
            }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
            GBtn("Xóa log", { AppState.logs.clear(); copied = false }, Modifier.weight(1f), size = 10.5f, v = 7.dp, textColor = RoseC)
        }
    }
    RunLogCard()
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GText("AccessibilityService", modifier = Modifier.weight(1f), size = 11f, weight = FontWeight.Medium, maxLines = 1)
            GText(if (GlassAccessibilityService.isEnabled(ctx)) "Hoạt động" else "Đang tắt", size = 11f, weight = FontWeight.SemiBold, color = if (GlassAccessibilityService.isEnabled(ctx)) EmeraldC else RoseC, maxLines = 1)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            GText("LAN PC", modifier = Modifier.weight(1f), size = 11f, weight = FontWeight.Medium, maxLines = 1)
            GText(if (PcBridge.connected) (if (PcBridge.latencyMs >= 0) PcBridge.latencyMs.toString() + " ms" else "Đã ghép") else "Chưa ghép", size = 11f, weight = FontWeight.SemiBold, color = if (PcBridge.connected) EmeraldC else null, sub = !PcBridge.connected, maxLines = 1)
        }
    }
}

/** Nhật ký từng lần chạy (bước, thời gian, kết quả, ảnh lỗi) — xuất 1 tệp JSON để gửi PC hoặc nhờ Claude đọc. */
@Composable
private fun RunLogCard() {
    val ctx = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val runs = remember(tick, AppState.logs.size) { com.glassagent.android.agent.RunLog.list(ctx) }
    SCard("Nhật ký từng lần chạy (" + runs.size + ")") {
        if (runs.isEmpty()) GText("Chưa có lần chạy nào được ghi.", size = 10.5f, alpha = 0.6f)
        runs.take(8).forEach { r ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    GText(r.label, size = 11f, weight = FontWeight.Medium, maxLines = 1)
                    GText(com.glassagent.android.agent.RunLog.fmt(r.startedAt) + " · " + r.steps + " bước · " + r.failed + " lỗi · " + r.summary, size = 9.5f, sub = true, maxLines = 2)
                }
                GBtn("Xem", { AppState.logRunId = r.id }, warm = true, size = 10f, v = 5.dp)
                Box(Modifier.width(6.dp))
                GBtn("Xuất", {
                    com.glassagent.android.ui.Pickers.exportText(r.id + ".json", com.glassagent.android.agent.RunLog.exportAll(ctx, r.id), "application/json")
                }, size = 10f, v = 5.dp)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GBtn("Xuất tất cả", {
                com.glassagent.android.ui.Pickers.exportText("glassagent_runlogs.json", com.glassagent.android.agent.RunLog.exportAll(ctx), "application/json")
            }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
            GBtn("Xóa", { com.glassagent.android.agent.RunLog.clear(ctx); tick++ }, Modifier.weight(1f), size = 10.5f, v = 7.dp, textColor = RoseC)
        }
    }
}
