package com.glassagent.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.ai.KeyHealth
import com.glassagent.android.ai.KeyHealthPolicy
import com.glassagent.android.ai.KeyHints
import com.glassagent.android.ai.KeyRef
import com.glassagent.android.ai.KeyRouter
import com.glassagent.android.ai.KeyTestResult
import com.glassagent.android.ai.KeyTester
import com.glassagent.android.ai.LiveModels
import com.glassagent.android.ai.ModelCatalog
import com.glassagent.android.ai.ProviderRouter
import com.glassagent.android.data.AppKeySource
import com.glassagent.android.data.AppState
import com.glassagent.android.ui.theme.LocalGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val AmberC = Color(0xFFF59E0B)
private val SlateC = Color(0xFF94A3B8)

private fun healthOf(k: KeyRef): KeyHealth = AppKeySource.instance?.health(k.id) ?: KeyHealth()

private fun healthColor(h: KeyHealth): Color {
    val now = System.currentTimeMillis()
    return when {
        h.status == "invalid" -> RoseC
        h.coolingDown(now) -> AmberC
        h.status == "ok" -> EmeraldC
        else -> SlateC
    }
}

/** Kiểm tra 1 key và ghi trạng thái, model chạy được (giống PC). */
private fun runTest(k: KeyRef, model: String?): KeyTestResult {
    val r = KeyTester.test(k.provider, k.key, model)
    val src = AppKeySource.instance
    if (src != null) {
        val now = System.currentTimeMillis()
        val old = src.health(k.id)
        val h = if (r.ok) KeyHealthPolicy.onSuccess(old, r.modelTested, r.latencyMs, now)
        else old.copy(
            status = if (r.status == "error") old.status else r.status,
            cooldownUntil = if (r.status == "quota") now + KeyHealthPolicy.DEFAULT_QUOTA_COOLDOWN_MS else old.cooldownUntil,
            lastError = r.error.take(200), checkedAt = now,
        )
        src.setHealth(k.id, h)
        if (r.ok) AppKeySource.syncTested(k.provider, r.modelTested, r.chatModels)
    }
    return r
}

@Composable
fun ModelTab() {
    val p = LocalGlass.current
    val cs = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().background(p.cardFill, cs).border(1.dp, p.cardBorder, cs).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        listOf("Model AI", "Chế độ Key API").forEachIndexed { i, t ->
            val sel = AppState.modelSub == i
            if (sel) GBtn(t, { AppState.modelSub = i }, Modifier.weight(1f), warm = true, size = 10.5f, h = 6.dp, v = 6.dp)
            else Box(Modifier.weight(1f).tap { AppState.modelSub = i }.padding(horizontal = 6.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
                GText(t, size = 10.5f, weight = FontWeight.SemiBold, alpha = 0.75f, maxLines = 1)
            }
        }
    }
    if (AppState.modelSub == 0) ModelSub() else KeyModeSub()
}

@Composable
private fun StatusBox(status: String) {
    if (status.isEmpty()) return
    val p = LocalGlass.current
    val fs = RoundedCornerShape(12.dp)
    Box(Modifier.fillMaxWidth().background(p.unselFill, fs).border(1.dp, p.unselBorder, fs).padding(8.dp)) {
        GText(status, size = 10.5f, maxLines = 8)
    }
}

@Composable
private fun ModelSub() {
    AppState.keysTick
    AppState.keyHealthTick
    val scope = rememberCoroutineScope()
    var prov by remember { mutableStateOf(AppState.provider.value) }
    var newKey by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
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
            if (keys.size > 1) {
                GText(if (busy) "Đang test..." else "Test tất cả", modifier = Modifier.tap {
                    if (busy) return@tap
                    busy = true
                    status = "Đang kiểm tra " + keys.size + " key..."
                    scope.launch {
                        val lines = withContext(Dispatchers.IO) {
                            keys.mapIndexed { i, k ->
                                val r = runTest(KeyRef(prov, k), null)
                                "Key " + (i + 1) + ": " + (if (r.ok) "OK · " + r.latencyMs + " ms · " + r.modelTested else r.error.take(90))
                            }
                        }
                        status = lines.joinToString("\n")
                        busy = false
                    }
                }.padding(4.dp), size = 10.5f, weight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        if (keys.isEmpty()) GText("Chưa có Key nào", size = 10.5f, alpha = 0.6f)
        keys.forEachIndexed { i, k ->
            val ref = KeyRef(prov, k)
            val h = healthOf(ref)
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
                        if (AppState.keyRolesEnabled.value && AppState.coordinatorKey.value == ref.ref) Badge("Điều phối", AmberC)
                    }
                    GText(ref.masked, size = 10f, mono = true, alpha = 0.75f, maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Badge(KeyHealthPolicy.label(h), healthColor(h))
                        if (h.model.isNotBlank()) GText(h.model, size = 9f, alpha = 0.6f, maxLines = 1)
                    }
                }
                GText("Test", modifier = Modifier.tap {
                    status = "Đang kiểm tra Key " + (i + 1) + "..."
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { runTest(ref, model.ifBlank { null }) }
                        status = "Key " + (i + 1) + ": " + r.summary()
                        AppState.keysTick++
                    }
                }.padding(4.dp), size = 10.5f, weight = FontWeight.SemiBold, maxLines = 1)
                GText("Xóa", modifier = Modifier.tap {
                    if (AppState.coordinatorKey.value == ref.ref) AppState.coordinatorKey.set("")
                    AppState.keys.remove(prov, i); AppState.keysTick++
                }.padding(4.dp), size = 10.5f, weight = FontWeight.SemiBold, color = RoseC, maxLines = 1)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassField(newKey, { newKey = it }, "Dán API Key...", Modifier.weight(1f), password = !showKey, mono = true)
            GText(if (showKey) "Ẩn" else "Hiện", modifier = Modifier.tap { showKey = !showKey }.padding(4.dp), size = 10.5f, weight = FontWeight.SemiBold, maxLines = 1)
        }
        GBtn("+ Lưu và kiểm tra Key mới", {
            if (newKey.isNotBlank()) {
                val raw = newKey
                val guess = KeyHints.guess(raw)
                AppState.keys.add(prov, raw)
                newKey = ""
                AppState.keysTick++
                if (guess != null && guess != prov) {
                    status = "Đã lưu, nhưng key này có vẻ là key " + ProviderRouter.providerLabel(guess) +
                        ", không phải " + ProviderRouter.providerLabel(prov) + ". Hãy xóa và dán vào đúng tab."
                } else {
                    val k = AppState.keys.activeKey(prov)
                    if (k != null) {
                        status = "Đã lưu Key. Đang kiểm tra..."
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { runTest(KeyRef(prov, k), null) }
                            status = r.summary()
                            AppState.keysTick++
                        }
                    }
                }
            }
        }, Modifier.fillMaxWidth(), warm = true, size = 11f, v = 7.dp)
    }

    SCard("Model kiểm tra và bộ lọc") {
        ToggleRow("Chỉ miễn phí", AppState.onlyFree.value) { AppState.onlyFree.set(it) }
        val list = ModelCatalog.available(prov).filter { !AppState.onlyFree.value || it.free }
        val opts = list.map { it.id to (it.id + if (it.free) " (Miễn phí)" else "") }
        val cur = if (list.any { it.id == model }) model else list.firstOrNull()?.id ?: ""
        SelectBox(cur, opts, { model = it }, Modifier.fillMaxWidth())
        val cachedN = ModelCatalog.cached(prov).size
        GText(
            if (cachedN > 0) "Danh sách lấy từ " + ProviderRouter.providerLabel(prov) + ": " + cachedN + " model chat"
            else "Đang dùng danh sách cài sẵn. Bấm Tải lại để lấy model thật của key.",
            size = 9.5f, alpha = 0.65f,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GBtn("Tải lại model", {
                val k = AppState.keys.activeKey(prov)
                if (k == null) status = "Chưa có Key để tải danh sách" else {
                    status = "Đang tải danh sách model của key..."
                    scope.launch {
                        status = try {
                            val ids = withContext(Dispatchers.IO) { LiveModels.list(prov, k, force = true) }
                            val chat = ids.filter { LiveModels.isChatModel(it) }
                            model = ""
                            AppState.keysTick++
                            "Đã tải " + chat.size + " model chat (" + chat.count { ModelCatalog.isFree(prov, it) } + " miễn phí). Chọn model rồi bấm Test model."
                        } catch (e: Exception) {
                            "Không tải được danh sách: " + com.glassagent.android.ai.Http.friendly(e)
                        }
                    }
                }
            }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
            GBtn("Test model", {
                val k = AppState.keys.activeKey(prov)
                if (k == null) status = "Chưa có Key để kiểm tra" else {
                    status = "Đang kiểm tra " + cur + "..."
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { runTest(KeyRef(prov, k), cur) }
                        status = r.summary()
                        AppState.keysTick++
                    }
                }
            }, Modifier.weight(1f), warm = true, size = 10.5f, v = 7.dp)
        }
        StatusBox(status)
    }

    SCard("Phân vai model theo tác vụ") {
        val all = ProviderRouter.providers.flatMap { pr ->
            ModelCatalog.available(pr).filter { !AppState.onlyFree.value || it.free }
                .map { it.id to (ProviderRouter.providerLabel(pr) + " · " + it.id + if (it.free) " (Miễn phí)" else "") }
        }
        RoleRow("Chat và Tìm kiếm", AppState.roleChat.value, all) { AppState.roleChat.set(it) }
        RoleRow("Viết Code Web", AppState.roleCode.value, all) { AppState.roleCode.set(it) }
        RoleRow("Agent Auto Click", AppState.roleAgent.value, all) { AppState.roleAgent.set(it) }
        val imgs = ProviderRouter.imageModels.filter { !AppState.onlyFree.value || it.free }.map { it.id to ProviderRouter.imageLabel(it.id) }
        RoleRow("Tạo ảnh", AppState.roleImage.value, imgs) { AppState.roleImage.set(it) }
        GText("Chuỗi dự phòng ảnh: Pollinations → AI Horde → Gemini", size = 10f, alpha = 0.65f)
    }
}

@Composable
private fun KeyModeSub() {
    AppState.keysTick
    AppState.keyHealthTick
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    val p = LocalGlass.current
    val all = ProviderRouter.providers.flatMap { pr -> AppState.keys.keys(pr).map { KeyRef(pr, it) } }
    val coordRef = AppState.coordinatorKey.value
    val coord = all.firstOrNull { it.ref == coordRef }

    SCard("Chế độ Key API") {
        ToggleRow("Phân vai theo API key", AppState.keyRolesEnabled.value) { on ->
            AppState.keyRolesEnabled.set(on)
            if (on && coord == null && all.isNotEmpty()) AppState.coordinatorKey.set(all.first().ref)
        }
        GText(
            "1 key làm Điều phối, xử lý mọi việc ở mọi chế độ: Trò chuyện, Code, Tạo ảnh, đọc màn hình và Agent Auto Click. " +
                "Các key còn lại làm Sub-Agent, chỉ được gọi khi cần: key Điều phối lỗi hoặc hết hạn mức.",
            size = 10f, alpha = 0.7f,
        )
        ToggleRow("Tự xoay key khi lỗi hoặc hết hạn mức", AppState.autoRotate.value) { AppState.autoRotate.set(it) }
        GText(
            "Key bị giới hạn (HTTP 429) được ghi giờ hồi phục và tạm xếp cuối; key sai bị bỏ qua cho đến khi test lại đạt.",
            size = 10f, alpha = 0.7f,
        )
    }

    SCard("Key Điều phối") {
        if (all.isEmpty()) GText("Chưa có key nào. Thêm key ở mục Model AI.", size = 10.5f, alpha = 0.6f)
        all.forEach { k ->
            val h = healthOf(k)
            val sel = k.ref == coordRef
            val rs = RoundedCornerShape(12.dp)
            Row(
                Modifier.fillMaxWidth().background(if (sel) p.label.copy(alpha = 0.14f) else p.unselFill, rs).border(1.dp, if (sel) p.label.copy(alpha = 0.55f) else p.unselBorder, rs).clip(rs)
                    .tap { AppState.coordinatorKey.set(k.ref) }.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GText(if (sel) "◉" else "○", size = 12f, modifier = Modifier.padding(end = 8.dp), maxLines = 1)
                Column(Modifier.weight(1f)) {
                    GText(ProviderRouter.providerLabel(k.provider) + " · " + k.masked, size = 11f, weight = FontWeight.SemiBold, mono = true, maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Badge(KeyHealthPolicy.label(h), healthColor(h))
                        if (h.model.isNotBlank()) GText(h.model, size = 9f, alpha = 0.6f, maxLines = 1)
                    }
                }
            }
        }
    }

    val subs = all.filter { it.ref != coordRef }
    SCard("Key Sub-Agent (" + subs.size + ")") {
        if (subs.isEmpty()) GText("Chưa có key Sub-Agent. Thêm key thứ 2 để có key dự phòng.", size = 10.5f, alpha = 0.6f)
        subs.forEachIndexed { i, k ->
            val h = healthOf(k)
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                GText((i + 1).toString() + ". " + ProviderRouter.providerLabel(k.provider) + " · " + k.masked,
                    modifier = Modifier.weight(1f), size = 10.5f, mono = true, maxLines = 1)
                Badge(KeyHealthPolicy.label(h), healthColor(h))
            }
        }
        val order = KeyRouter.plan(AppState.roleChat.value, AppKeySource.instance ?: return@SCard)
        if (order.isNotEmpty()) {
            Divider()
            GText("Thứ tự gọi hiện tại (Chat):", size = 10f, weight = FontWeight.SemiBold, maxLines = 1)
            GText(order.take(6).joinToString("  →  ") { ProviderRouter.providerLabel(it.provider) + " " + it.key.masked.takeLast(4) + " (" + it.role + ")" },
                size = 9.5f, alpha = 0.7f, maxLines = 4)
        }
    }

    GBtn("Kiểm tra tất cả key", {
        if (all.isEmpty()) return@GBtn
        status = "Đang kiểm tra " + all.size + " key..."
        scope.launch {
            val lines = withContext(Dispatchers.IO) {
                all.map { k ->
                    val r = runTest(k, null)
                    ProviderRouter.providerLabel(k.provider) + " " + k.masked + ": " +
                        (if (r.ok) "OK · " + r.latencyMs + " ms · " + r.modelTested else r.error.take(80))
                }
            }
            status = lines.joinToString("\n")
            AppState.keysTick++
        }
    }, Modifier.fillMaxWidth(), warm = true, size = 11f, v = 8.dp)
    StatusBox(status)
}
