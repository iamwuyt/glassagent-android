package com.glassagent.android.ui.components

import com.glassagent.android.ui.lumi.LumiEyes
import com.glassagent.android.ui.lumi.Welcome

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
            GText(cur, modifier = Modifier.weight(1f), size = 13f, maxLines = 1)
            FoldGlyph(open)
        }
        if (open) {
            Column(
                Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(max = 170.dp).background(p.menuFill, shape).border(1.dp, p.fieldBorder, shape)
                    .clip(shape).verticalScroll(rememberScrollState()),
            ) {
                options.forEach { (k, l) ->
                    Box(Modifier.fillMaxWidth().tap { onPick(k); open = false }.padding(horizontal = 9.dp, vertical = 7.dp)) {
                        GText(l, size = 13f, weight = if (k == value) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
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
        GText(text, size = 11f, weight = FontWeight.SemiBold, color = if (LocalGlass.current.light) lerp(color, Color(0xFF0F172A), 0.55f) else color, maxLines = 1)
    }
}

@Composable
internal fun RoleRow(label: String, value: String, options: List<Pair<String, String>>, onPick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GText(label, modifier = Modifier.weight(1f).padding(top = 9.dp), size = 13.5f, maxLines = 2)
        SelectBox(value, options, onPick, Modifier.width(210.dp))
    }
}

@Composable
fun LookTab() {
    SCard("Màu") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassMode.values().forEach { g ->
                OptionBtn(g.label, AppState.glassMode.value == g.key, { pickLook(g) }, Modifier.weight(1f), size = 12.5f, v = 8.dp)
            }
        }
    }
    SCard("Hình nền") {
        val auto = AppState.wallpaperAuto.value
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("off" to "Tự chọn", "time" to "Theo giờ", "mode" to "Theo chế độ").forEach { (k, l) ->
                OptionBtn(l, auto == k, { AppState.wallpaperAuto.set(k); Sounds.sfx("theme_switch") }, Modifier.weight(1f), size = 12.5f, v = 7.dp)
            }
        }
        if (auto == "off") Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Themes.all.forEach { t ->
                WallpaperBtn(t, AppState.theme.value == t.key, Modifier.width(72.dp)) {
                    AppState.pickWallpaper(t.key)
                    Sounds.sfx("theme_switch")
                }
            }
        }
        ToggleRow("Gợn sóng khi chạm", AppState.ripple.value) { AppState.ripple.set(it) }
    }
    SCard("Mắt Lumi") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LumiEyes.entries.forEach { e ->
                OptionBtn(e.label, AppState.lumiEyes.value == e.key, { AppState.pickEyes(e); Sounds.sfx("blink") }, Modifier.weight(1f), size = 12.5f, v = 7.dp)
            }
        }
    }
    SoundCard()
    SCard("Lời chào") {
        var name by remember { mutableStateOf(AppState.userName.value) }
        GlassField(name, { name = it; AppState.userName.set(it.trim().ifBlank { "Quýt" }) }, "Tên của bạn", Modifier.fillMaxWidth())
        ToggleRow("Lumi chào khi mở app", AppState.introOnOpen.value) { AppState.introOnOpen.set(it) }
    }
    Fold("Câu chào") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("auto" to "Tự động", "morning" to "Sáng", "afternoon" to "Chiều", "evening" to "Tối", "night" to "Đêm").forEach { (k, l) ->
                OptionBtn(l, AppState.greetSlot.value == k, { AppState.greetSlot.set(k) }, Modifier.weight(1f), size = 11.5f, v = 7.dp)
            }
        }
        Greetings.listFor(AppState.currentSlot()).indices.forEach { GText(Greetings.pick(AppState.userName.value, AppState.currentSlot(), it), size = 13.5f, sub = true, maxLines = 1) }
        GBtn("Đổi câu", { AppState.greetSeed.set(AppState.greetSeed.value + 1) }, Modifier.fillMaxWidth(), size = 12.5f, v = 7.dp)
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
            Modifier.fillMaxWidth().height(96.dp).clip(shape)
                .border(if (selected) 2.dp else 1.dp, if (selected) Orange else p.unselBorder, shape),
        ) { drawWallpaper(theme.key) }
        GText(theme.label, size = 12f, weight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
    }
}

/** Các lần Agent đã chạy; nhật ký máy gập lại phía dưới. */
@Composable
fun LogTab() {
    val ctx = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val runs = remember(tick, AppState.logs.size) { com.glassagent.android.agent.RunLog.list(ctx) }
    if (runs.isEmpty()) GText("Chưa có việc nào", size = 13.5f, sub = true)
    else Column {
        runs.take(8).forEach { r ->
            Row(Modifier.fillMaxWidth().tap { AppState.logRunId = r.id }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Dot(if (r.failed > 0) RoseC else EmeraldC, 7)
                GText(r.label, Modifier.weight(1f), size = 15f, maxLines = 1)
                GText(com.glassagent.android.agent.RunLog.fmt(r.startedAt), size = 13f, sub = true, maxLines = 1)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GBtn("Xuất tất cả", {
                com.glassagent.android.ui.Pickers.exportText("glassagent_runlogs.json", com.glassagent.android.agent.RunLog.exportAll(ctx), "application/json")
            }, Modifier.weight(1f), size = 12.5f, v = 7.dp)
            GBtn("Xóa", { com.glassagent.android.agent.RunLog.clear(ctx); tick++ }, Modifier.weight(1f), size = 12.5f, v = 7.dp, textColor = RoseC)
        }
    }
    Fold("Nhật ký máy") { SystemLog() }
}

@Composable
private fun SystemLog() {
    val ctx = LocalContext.current
    val p = LocalGlass.current
    var cat by remember { mutableStateOf("Tất cả") }
    var copied by remember { mutableStateOf(false) }
    val shown = AppState.logs.filter { cat == "Tất cả" || AppState.logCategory(it.tag) == cat }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("Tất cả", "Agent", "PC", "Kĩ Năng", "Hệ thống").forEach { c ->
            OptionBtn(c, cat == c, { cat = c }, Modifier.weight(1f), size = 11.5f, shape = RoundedCornerShape(50), v = 6.dp)
        }
    }
    Column(Modifier.fillMaxWidth().height(260.dp).verticalScroll(rememberScrollState(), reverseScrolling = true)) {
        if (shown.isEmpty()) GText("Chưa có dòng nào", size = 12.5f, sub = true)
        shown.takeLast(120).forEach {
            Row(Modifier.padding(vertical = 2.dp)) {
                GText("[" + it.time + "] ", size = 11f, mono = true, sub = true)
                GText(it.tag + " ", size = 11f, mono = true, weight = FontWeight.SemiBold, color = p.label)
                GText(it.msg, modifier = Modifier.weight(1f), size = 11f, mono = true)
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GBtn(if (copied) "Đã chép" else "Sao chép", {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            Sounds.sfx("copy_clip")
            cm.setPrimaryClip(ClipData.newPlainText("log", shown.joinToString("\n") { "[" + it.time + "] " + it.tag + " " + it.msg }))
            copied = true
        }, Modifier.weight(1f), size = 12.5f, v = 7.dp)
        GBtn("Xóa", { AppState.logs.clear(); copied = false }, Modifier.weight(1f), size = 12.5f, v = 7.dp, textColor = RoseC)
    }
}
