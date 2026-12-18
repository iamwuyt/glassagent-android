package com.glassagent.android.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.glassagent.android.ai.ClaudeClient
import com.glassagent.android.ai.GeminiClient
import com.glassagent.android.ai.OpenAICompatClient
import com.glassagent.android.ai.ProviderRouter
import com.glassagent.android.data.AppState
import com.glassagent.android.data.GlassMode
import com.glassagent.android.data.Themes
import com.glassagent.android.ui.theme.Orange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun ModelPicker(label: String, current: String, options: List<String>, display: (String) -> String, onPick: (String) -> Unit) {
    SectionLabel(label)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { m -> Chip(display(m), current == m, { onPick(m) }) }
    }
}

@Composable
fun ModelTab() {
    AppState.keysTick
    val scope = rememberCoroutineScope()
    var prov by remember { mutableStateOf(AppState.provider.value) }
    var newKey by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    SectionLabel("Nhà cung cấp")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ProviderRouter.providers.forEach { p ->
            Chip(ProviderRouter.providerLabel(p), prov == p, { prov = p; AppState.provider.set(p); status = "" })
        }
    }
    SectionLabel("API Key " + ProviderRouter.providerLabel(prov))
    val keys = AppState.keys.keys(prov)
    val active = AppState.keys.activeIndex(prov)
    if (keys.isEmpty()) GText("Chưa có Key nào", size = 12f, sub = true)
    keys.forEachIndexed { i, k ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            GText(
                (if (i == active) "Đang dùng  " else "") + k.take(4) + "..." + k.takeLast(4),
                modifier = Modifier.weight(1f).tap { AppState.keys.setActive(prov, i); AppState.keysTick++ },
                size = 12f, mono = true, weight = if (i == active) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1,
            )
            GText("Xóa", modifier = Modifier.tap { AppState.keys.remove(prov, i); AppState.keysTick++ }.padding(8.dp), size = 11.5f, color = Orange, maxLines = 1)
        }
    }
    GlassField(newKey, { newKey = it }, "Dán API Key mới", Modifier.fillMaxWidth().padding(top = 6.dp), password = true, mono = true)
    SpacedRow(Modifier.padding(top = 8.dp)) {
        GlassButton("Thêm Key", {
            if (newKey.isNotBlank()) {
                AppState.keys.add(prov, newKey)
                newKey = ""
                AppState.keysTick++
                status = "Đã lưu Key"
            }
        }, primary = true)
        GlassButton("Kiểm tra kết nối", {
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
                        }
                        "Kết nối thành công"
                    } catch (e: Exception) {
                        "Không kết nối được: " + (e.message ?: "lỗi").take(80)
                    }
                }
            }
        })
    }
    if (status.isNotEmpty()) GText(status, modifier = Modifier.padding(top = 6.dp), size = 11.5f, sub = true)

    SectionLabel("Lọc model")
    ToggleRow("Chỉ dùng model miễn phí", AppState.onlyFree.value) { AppState.onlyFree.set(it) }

    val all = ProviderRouter.providers.flatMap { p -> ProviderRouter.models(p).filter { !AppState.onlyFree.value || it.free }.map { it.id } }
    ModelPicker("Chat", AppState.roleChat.value, all, { it }) { AppState.roleChat.set(it) }
    ModelPicker("Code Web", AppState.roleCode.value, all, { it }) { AppState.roleCode.set(it) }
    ModelPicker("Agent", AppState.roleAgent.value, all, { it }) { AppState.roleAgent.set(it) }
    val imgs = ProviderRouter.imageModels.filter { !AppState.onlyFree.value || it.free }.map { it.id }
    ModelPicker("Tạo ảnh", AppState.roleImage.value, imgs, { ProviderRouter.imageLabel(it) }) { AppState.roleImage.set(it) }
    GText("Khi model được chọn thiếu Key, ứng dụng tự chuyển sang nhà cung cấp khác đã có Key.", modifier = Modifier.padding(top = 10.dp), size = 11f, sub = true)
}

@Composable
fun LookTab() {
    SectionLabel("Tên của bạn")
    GlassField(AppState.userName.value, { AppState.userName.set(it) }, "Quýt", Modifier.fillMaxWidth())
    SectionLabel("Kiểu kính")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        GlassMode.values().forEach { g -> Chip(g.label, AppState.glassMode.value == g.key, { AppState.glassMode.set(g.key) }) }
    }
    SectionLabel("Nền")
    ToggleRow("Tự đổi nền theo chế độ", AppState.autoTheme.value) { AppState.autoTheme.set(it) }
    if (!AppState.autoTheme.value) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Themes.all.forEach { t -> Chip(t.label, AppState.theme.value == t.key, { AppState.theme.set(t.key) }) }
        }
    }
    ToggleRow("Gợn sóng nước khi chạm", AppState.ripple.value) { AppState.ripple.set(it) }
    SectionLabel("Lời chào")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("auto" to "Tự động", "morning" to "Sáng", "afternoon" to "Chiều", "evening" to "Tối", "night" to "Khuya").forEach { (k, l) ->
            Chip(l, AppState.greetSlot.value == k, { AppState.greetSlot.set(k) })
        }
    }
    GlassButton("Đổi lời chào", { AppState.greetSeed.set(AppState.greetSeed.value + 1) }, Modifier.padding(top = 10.dp))
}

@Composable
fun LogTab() {
    var cat by remember { mutableStateOf("Tất cả") }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Tất cả", "Agent", "PC", "Kĩ Năng", "Hệ thống").forEach { c -> Chip(c, cat == c, { cat = c }) }
    }
    GlassButton("Xóa nhật ký", { AppState.logs.clear() }, Modifier.padding(top = 8.dp, bottom = 6.dp))
    val shown = AppState.logs.filter { cat == "Tất cả" || AppState.logCategory(it.tag) == cat }.asReversed().take(120)
    if (shown.isEmpty()) GText("Chưa có nhật ký", size = 12f, sub = true)
    shown.forEach {
        Row(Modifier.padding(vertical = 2.dp)) {
            GText(it.time, size = 10.5f, sub = true, mono = true, maxLines = 1)
            GText("  " + it.tag + "  ", size = 10.5f, color = Orange, weight = FontWeight.SemiBold, maxLines = 1)
            GText(it.msg, modifier = Modifier.weight(1f), size = 11.5f)
        }
    }
}
