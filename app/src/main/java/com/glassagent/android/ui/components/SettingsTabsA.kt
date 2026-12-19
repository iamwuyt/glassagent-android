package com.glassagent.android.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.ai.ClaudeClient
import com.glassagent.android.ai.GeminiClient
import com.glassagent.android.ai.OpenAICompatClient
import com.glassagent.android.ai.ProviderRouter
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.data.AppState
import com.glassagent.android.data.GlassMode
import com.glassagent.android.ui.theme.LocalGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val RoseC = Color(0xFFFB7185)
internal val EmeraldC = Color(0xFF34D399)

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
private fun Badge(text: String, color: Color) {
    val s = RoundedCornerShape(50)
    Box(Modifier.background(color.copy(alpha = 0.18f), s).border(1.dp, color.copy(alpha = 0.4f), s).padding(horizontal = 7.dp, vertical = 1.dp)) {
        GText(text, size = 9f, weight = FontWeight.SemiBold, color = color, maxLines = 1)
    }
}

@Composable
private fun RoleRow(label: String, value: String, options: List<Pair<String, String>>, onPick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GText(label, modifier = Modifier.weight(1f).padding(top = 8.dp), size = 11f, weight = FontWeight.Medium, maxLines = 2)
        SelectBox(value, options, onPick, Modifier.width(160.dp))
    }
}

@Composable
fun ModelTab() {
    AppState.keysTick
    val scope = rememberCoroutineScope()
    var prov by remember { mutableStateOf(AppState.provider.value) }
    var newKey by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    val p = LocalGlass.current

    SCard("Nhà cung cấp API") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ProviderRouter.providers.forEach { pr ->
                OptionBtn(ProviderRouter.providerLabel(pr), prov == pr, { prov = pr; AppState.provider.set(pr); status = ""; model = "" }, Modifier.weight(1f), size = 10.5f, v = 6.dp)
            }
        }
        val keys = AppState.keys.keys(prov)
        val active = AppState.keys.activeIndex(prov)
        Row(verticalAlignment = Alignment.CenterVertically) {
            GText("Danh sách API Key (" + keys.size + ")", modifier = Modifier.weight(1f), size = 11f, weight = FontWeight.SemiBold, maxLines = 1)
            GText(ProviderRouter.providerLabel(prov), size = 10f, sub = true, maxLines = 1)
        }
        if (keys.isEmpty()) GText("Chưa có Key nào", size = 10.5f, alpha = 0.6f)
        keys.forEachIndexed { i, k ->
            val rs = RoundedCornerShape(12.dp)
            Row(
                Modifier.fillMaxWidth().background(p.unselFill, rs).border(1.dp, p.unselBorder, rs).clip(rs)
                    .tap { AppState.keys.setActive(prov, i); AppState.keysTick++ }.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GText("Key " + (i + 1), size = 11f, weight = FontWeight.SemiBold, maxLines = 1)
                        if (i == active) Badge("Đang dùng", EmeraldC)
                    }
                    GText(k.take(4) + "••••••••" + k.takeLast(4), size = 10f, mono = true, alpha = 0.75f, maxLines = 1)
                }
                GText("Xóa", modifier = Modifier.tap { AppState.keys.remove(prov, i); AppState.keysTick++ }.padding(4.dp), size = 10.5f, weight = FontWeight.SemiBold, color = RoseC, maxLines = 1)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassField(newKey, { newKey = it }, "Dán API Key...", Modifier.weight(1f), password = !showKey, mono = true)
            GText(if (showKey) "Ẩn" else "Hiện", modifier = Modifier.tap { showKey = !showKey }.padding(4.dp), size = 10.5f, weight = FontWeight.SemiBold, maxLines = 1)
        }
        GBtn("+ Lưu API Key mới", {
            if (newKey.isNotBlank()) {
                val guess = com.glassagent.android.ai.KeyHints.guess(newKey)
                AppState.keys.add(prov, newKey)
                newKey = ""
                AppState.keysTick++
                status = if (guess != null && guess != prov) {
                    "Đã lưu, nhưng key này có vẻ là key " + ProviderRouter.providerLabel(guess) +
                        ", không phải " + ProviderRouter.providerLabel(prov) + ". Hãy xóa và dán vào đúng tab."
                } else "Đã lưu Key. Bấm Kiểm tra kết nối để thử."
            }
        }, Modifier.fillMaxWidth(), warm = true, size = 11f, v = 7.dp)
    }

    SCard("Model kiểm tra và bộ lọc") {
        ToggleRow("Chỉ miễn phí", AppState.onlyFree.value) { AppState.onlyFree.set(it) }
        val list = ProviderRouter.models(prov).filter { !AppState.onlyFree.value || it.free }
        val opts = list.map { it.id to (it.id + if (it.free) " (Miễn phí)" else "") }
        val cur = if (list.any { it.id == model }) model else list.firstOrNull()?.id ?: ""
        SelectBox(cur, opts, { model = it }, Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GBtn("Tải lại danh sách", {
                model = ""
                val k = AppState.keys.activeKey(prov)
                if (k == null) status = "Chưa có Key để tải danh sách" else {
                    status = "Đang lấy danh sách model của key..."
                    scope.launch {
                        status = try {
                            val ids = withContext(Dispatchers.IO) { com.glassagent.android.ai.LiveModels.list(prov, k) }
                                .filter { com.glassagent.android.ai.LiveModels.isChatModel(it) }
                            val ok = ProviderRouter.models(prov).filter { ids.contains(it.id) }.map { it.id }
                            "Key dùng được " + ids.size + " model chat. Có sẵn trong app: " + (ok.ifEmpty { listOf("không") }).joinToString(", ")
                        } catch (e: Exception) {
                            "Không lấy được danh sách: " + com.glassagent.android.ai.Http.friendly(e)
                        }
                    }
                }
            }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
            GBtn("Kiểm tra kết nối", {
                val k = AppState.keys.activeKey(prov)
                if (k == null) status = "Chưa có Key để kiểm tra" else {
                    status = "Đang kiểm tra..."
                    scope.launch {
                        status = try {
                            withContext(Dispatchers.IO) {
                                when (prov) {
                                    "gemini" -> GeminiClient.ping(k)
                                    "anthropic" -> ClaudeClient.ping(k)
                                    "deepseek" -> OpenAICompatClient.ping("https://api.deepseek.com/models", k)
                                    else -> OpenAICompatClient.ping("https://api.groq.com/openai/v1/models", k)
                                }
                                // Gọi thử 1 câu thật với model đang chọn: key đúng nhưng model hỏng vẫn bị phát hiện.
                                com.glassagent.android.ai.LlmGateway.callProvider(
                                    com.glassagent.android.ai.Resolved(prov, cur.ifBlank { ProviderRouter.models(prov).first().id }, k),
                                    listOf(com.glassagent.android.ai.ChatTurn("user", "Trả lời đúng 1 từ: OK")),
                                    null, false, false,
                                )
                            }
                            "Kết nối thành công, model trả lời được"
                        } catch (e: Exception) {
                            "Không kết nối được: " + com.glassagent.android.ai.Http.friendly(e)
                        }
                    }
                }
            }, Modifier.weight(1f), warm = true, size = 10.5f, v = 7.dp)
        }
        if (status.isNotEmpty()) {
            val fs = RoundedCornerShape(12.dp)
            Box(Modifier.fillMaxWidth().background(p.unselFill, fs).border(1.dp, p.unselBorder, fs).padding(8.dp)) {
                GText(status, size = 10.5f, maxLines = 5)
            }
        }
    }

    SCard("Phân vai model theo tác vụ") {
        val all = ProviderRouter.providers.flatMap { pr -> ProviderRouter.models(pr).filter { !AppState.onlyFree.value || it.free }.map { it.id to (it.id + if (it.free) " (Miễn phí)" else "") } }
        RoleRow("Chat và Tìm kiếm", AppState.roleChat.value, all) { AppState.roleChat.set(it) }
        RoleRow("Viết Code Web", AppState.roleCode.value, all) { AppState.roleCode.set(it) }
        RoleRow("Agent Auto Click", AppState.roleAgent.value, all) { AppState.roleAgent.set(it) }
        val imgs = ProviderRouter.imageModels.filter { !AppState.onlyFree.value || it.free }.map { it.id to ProviderRouter.imageLabel(it.id) }
        RoleRow("Tạo ảnh", AppState.roleImage.value, imgs) { AppState.roleImage.set(it) }
        GText("Chuỗi dự phòng ảnh: Pollinations → AI Horde → Gemini", size = 10f, alpha = 0.65f)
    }
}

private val THEME_DOTS = listOf(
    Triple("classic", "Hoàng hôn", Color(0xFFFB923C)),
    Triple("terranova", "Terranova", Color(0xFF38BDF8)),
    Triple("consentinel", "ConSentinel", Color(0xFFF472B6)),
    Triple("equilibrium", "Equilibrium", Color(0xFF34D399)),
    Triple("lumen", "LŪMEN", Color(0xFF818CF8)),
)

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
    }
    SCard("Chất liệu kính") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassMode.values().forEach { g ->
                OptionBtn(g.label, AppState.glassMode.value == g.key, { AppState.glassMode.set(g.key) }, Modifier.weight(1f), size = 10.5f, v = 8.dp)
            }
        }
    }
    SCard("Nền động") {
        for (r in 0 until 3) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (c in 0 until 2) {
                    val i = r * 2 + c
                    if (i < THEME_DOTS.size) {
                        val (k, l, col) = THEME_DOTS[i]
                        Box(Modifier.weight(1f)) {
                            ThemeBtn(l, col, AppState.effectiveTheme().key == k) { AppState.autoTheme.set(false); AppState.theme.set(k) }
                        }
                    } else Box(Modifier.weight(1f))
                }
            }
        }
        Divider()
        ToggleRow("Gợn sóng khi chạm", AppState.ripple.value) { AppState.ripple.set(it) }
        ToggleRow("Đổi nền theo chế độ", AppState.autoTheme.value) { AppState.autoTheme.set(it) }
    }
}

@Composable
private fun ThemeBtn(label: String, dot: Color, selected: Boolean, onClick: () -> Unit) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(12.dp)
    val fill = if (selected) p.warmFill else androidx.compose.ui.graphics.SolidColor(p.unselFill)
    val bd = if (selected) p.warmBorder else p.unselBorder
    val tc = if (selected) p.warmText else p.unselText
    Row(
        Modifier.fillMaxWidth().background(fill, shape).border(1.dp, bd, shape).clip(shape).tap(onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dot(dot, 8)
        GText(label, modifier = Modifier.padding(start = 7.dp), size = 10.5f, weight = FontWeight.SemiBold, color = tc, maxLines = 1)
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
                cm.setPrimaryClip(ClipData.newPlainText("log", shown.joinToString("\n") { "[" + it.time + "] " + it.tag + " " + it.msg }))
                copied = true
            }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
            GBtn("Xóa log", { AppState.logs.clear(); copied = false }, Modifier.weight(1f), size = 10.5f, v = 7.dp, textColor = RoseC)
        }
    }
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
