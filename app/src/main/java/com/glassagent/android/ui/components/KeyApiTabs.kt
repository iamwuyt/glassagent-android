package com.glassagent.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import com.glassagent.android.ai.KeySlots
import com.glassagent.android.ai.KeyTestResult
import com.glassagent.android.ai.KeyTester
import com.glassagent.android.ai.LiveModels
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.ModelCatalog
import com.glassagent.android.ai.ModelQuota
import com.glassagent.android.ai.ProviderRouter
import com.glassagent.android.ai.QuotaReport
import com.glassagent.android.ai.QuotaRow
import com.glassagent.android.ai.SubAgentSlot
import com.glassagent.android.data.AppKeySource
import com.glassagent.android.data.AppState
import com.glassagent.android.data.SettingsPage
import com.glassagent.android.ui.theme.LocalGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val AmberC = Color(0xFFF59E0B)
private val SlateC = Color(0xFF94A3B8)

private fun healthOf(k: KeyRef): KeyHealth = AppKeySource.instance?.health(k.id) ?: KeyHealth()

@Composable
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
internal fun runTest(k: KeyRef, model: String?): KeyTestResult {
    LlmGateway.limiter.record(k.id) // lượt kiểm tra cũng tính vào giới hạn mỗi phút
    LlmGateway.quota.forgetBlocks(k.ref) // người dùng muốn thử lại ngay
    val r = KeyTester.test(k.provider, k.key, model)
    if (r.ok) LlmGateway.quota.succeeded(k.ref, r.modelTested)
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
private fun StatusBox(status: String) {
    if (status.isNotEmpty()) GText(status, size = 12.5f, sub = true, maxLines = 8, lineHeight = 18f)
}

/** Chọn model cho từng loại việc; phần tải lại và thử model gập lại vì ít dùng. */
@Composable
fun ModelTab() {
    AppState.keysTick
    val free = AppState.onlyFree.value
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val all = ProviderRouter.providers.flatMap { pr ->
            ModelCatalog.available(pr).filter { !free || it.free }
                .map { it.id to (ProviderRouter.providerLabel(pr) + " · " + ProviderRouter.modelLabel(it.id) + if (it.free) " (Miễn phí)" else "") }
        }
        RoleRow("Trò chuyện", AppState.roleChat.value, all) { AppState.roleChat.set(it) }
        RoleRow("Agent", AppState.roleAgent.value, all) { AppState.roleAgent.set(it) }
        RoleRow("Code Web", AppState.roleCode.value, all) { AppState.roleCode.set(it) }
        val imgs = ProviderRouter.imageModels.filter { !free || it.free }.map { it.id to ProviderRouter.imageLabel(it.id) }
        RoleRow("Tạo ảnh", AppState.roleImage.value, imgs) { AppState.roleImage.set(it) }
        ToggleRow("Chỉ hiện model miễn phí", free) { AppState.onlyFree.set(it) }
    }
    Fold("Kiểm tra model") { ModelCheck() }
}

@Composable
private fun ModelCheck() {
    val scope = rememberCoroutineScope()
    var prov by remember { mutableStateOf(AppState.provider.value) }
    var status by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    ProviderPick(prov) { prov = it; status = ""; model = "" }
    val list = ModelCatalog.available(prov).filter { (!AppState.onlyFree.value || it.free) && !ModelQuota.isAuto(it.id) }
    val cur = if (list.any { it.id == model }) model else list.firstOrNull()?.id ?: ""
    SelectBox(cur, list.map { it.id to (it.id + if (it.free) " (Miễn phí)" else "") }, { model = it }, Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GBtn("Tải lại danh sách", {
            val k = AppState.keys.activeKey(prov)
            if (k == null) status = "Chưa có key ${ProviderRouter.providerLabel(prov)}" else {
                status = "Đang tải..."
                scope.launch {
                    status = try {
                        val ids = withContext(Dispatchers.IO) { LiveModels.list(prov, k, force = true) }
                        val chat = ids.filter { LiveModels.isChatModel(it) }
                        model = ""
                        AppState.keysTick++
                        "Đã tải " + chat.size + " model, " + chat.count { ModelCatalog.isFree(prov, it) } + " miễn phí"
                    } catch (e: Exception) {
                        "Không tải được danh sách: " + com.glassagent.android.ai.Http.friendly(e)
                    }
                }
            }
        }, Modifier.weight(1f), size = 12.5f, v = 7.dp)
        GBtn("Thử model", {
            val k = AppState.keys.activeKey(prov)
            if (k == null) status = "Chưa có key ${ProviderRouter.providerLabel(prov)}" else {
                status = "Đang thử " + cur + "..."
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runTest(KeyRef(prov, k), cur) }
                    status = r.summary()
                    AppState.keysTick++
                }
            }
        }, Modifier.weight(1f), size = 12.5f, v = 7.dp)
    }
    StatusBox(status)
}

/** Các hãng xếp ba nút một hàng để tên dài như OpenRouter không bị cắt. */
@Composable
fun ProviderButtons(picked: String, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ProviderRouter.providers.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { OptionBtn(ProviderRouter.providerLabel(it), picked == it, { onPick(it) }, Modifier.weight(1f), size = 12.5f, v = 7.dp) }
            }
        }
    }
}

@Composable
private fun ProviderPick(prov: String, onPick: (String) -> Unit) {
    ProviderButtons(prov) { AppState.provider.set(it); onPick(it) }
}

/** Mọi key của các hãng trong một danh sách; chạm vào một key để kiểm tra, dùng hoặc xóa. */
@Composable
fun KeysTab() {
    AppState.keysTick
    AppState.keyHealthTick
    val scope = rememberCoroutineScope()
    var prov by remember { mutableStateOf(AppState.provider.value) }
    var newKey by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf("") }
    val all = ProviderRouter.providers.flatMap { pr -> AppState.keys.keys(pr).mapIndexed { i, k -> KeyRef(pr, k) to i } }

    if (all.isNotEmpty()) Column {
        all.forEach { (ref, i) ->
            KeyRow(ref, i, open == ref.id, { open = if (open == ref.id) "" else ref.id }, {
                status = "Đang kiểm tra..."
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runTest(ref, null) }
                    status = keyName(ref, i) + ": " + r.summary()
                    AppState.keysTick++
                }
            })
        }
        if (all.size > 1) GText(if (busy) "Đang kiểm tra..." else "Kiểm tra tất cả", Modifier.tap {
            if (busy) return@tap
            busy = true
            status = ""
            scope.launch {
                status = withContext(Dispatchers.IO) {
                    all.joinToString("\n") { (ref, i) ->
                        val r = runTest(ref, null)
                        keyName(ref, i) + ": " + (if (r.ok) "tốt, ${r.latencyMs} ms" else r.error.take(90))
                    }
                }
                AppState.keysTick++
                busy = false
            }
        }.padding(vertical = 11.dp), size = 13.5f, weight = FontWeight.Medium, color = LocalGlass.current.label, maxLines = 1)
    }
    SCard("Thêm key") {
        ProviderPick(prov) { prov = it }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassField(newKey, { newKey = it }, "Dán API Key", Modifier.weight(1f), password = !showKey, mono = true)
            GText(if (showKey) "Ẩn" else "Hiện", modifier = Modifier.tap { showKey = !showKey }.padding(4.dp), size = 12.5f, weight = FontWeight.SemiBold, maxLines = 1)
        }
        MainBtn("Thêm key", {
            val raw = newKey
            // Dán nhầm hãng thì xếp vào đúng hãng theo tiền tố key.
            val to = KeyHints.guess(raw) ?: prov
            AppState.keys.add(to, raw)
            newKey = ""
            AppState.keysTick++
            AppState.keys.activeKey(to)?.let { k ->
                status = "Đang kiểm tra..."
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runTest(KeyRef(to, k), null) }
                    status = "Đã thêm vào " + ProviderRouter.providerLabel(to) + ". " + r.summary()
                    AppState.keysTick++
                }
            }
        }, enabled = newKey.isNotBlank())
        StatusBox(status)
    }
    PageRow(SettingsPage.ROLES, if (AppState.keyRolesEnabled.value) "Bật" else "Tắt")
}

/** Lượt đã dùng hôm nay của từng model, gộp mọi key cùng hãng. */
@Composable
fun QuotaTab() {
    AppState.keysTick
    AppState.keyHealthTick
    val src = AppKeySource.instance ?: return
    val now = System.currentTimeMillis()
    val groups = QuotaReport.of(src, LlmGateway.quota, now)
    if (groups.isEmpty()) GText("Chưa có key nào", size = 13.5f, sub = true)
    groups.forEach { g ->
        SCard(ProviderRouter.providerLabel(g.provider) + if (g.keys > 1) ", ${g.keys} key" else "", trailing = {
            if (g.resetAt != null) GText("Có lượt mới lúc " + clockText(g.resetAt, now), size = 12.5f, sub = true, maxLines = 1)
        }) {
            g.shared?.let { QuotaLine("Mọi model miễn phí", it, now, g.resetAt) }
            g.rows.filter { it.limit != null || it.used > 0 || it.restUntil > 0 }.forEach { QuotaLine(it.model, it, now, g.resetAt) }
            if (g.shared == null && g.rows.isEmpty()) GText("Hôm nay chưa dùng", size = 13.5f, sub = true)
        }
    }
}

@Composable
private fun QuotaLine(name: String, r: QuotaRow, now: Long, resetAt: Long?) {
    val out = r.restUntil > now || r.limit != null && r.used >= r.limit
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Dot(if (out) AmberC else if (r.used > 0) EmeraldC else SlateC, 7)
        GText(name.removeSuffix(":free").substringAfter('/'), Modifier.weight(1f), size = 14f, maxLines = 1)
        // Nghỉ tới ngày mới thì dòng đầu nhóm đã ghi giờ.
        val rest = if (r.restUntil > now && (resetAt == null || r.restUntil < resetAt - 60_000L)) "nghỉ tới " + clockText(r.restUntil, now) + " · " else ""
        GText(rest + r.used + if (r.limit != null) "/${r.limit}" else " lượt", size = 13f, sub = true, maxLines = 1)
    }
}

private fun clockText(at: Long, now: Long): String =
    SimpleDateFormat(if (at - now < 60_000L) "HH:mm:ss" else "HH:mm", Locale.US).format(Date(at))

private fun keyName(k: KeyRef, i: Int) = ProviderRouter.providerLabel(k.provider) + " " + (i + 1)

@Composable
private fun KeyRow(ref: KeyRef, i: Int, open: Boolean, onOpen: () -> Unit, onTest: () -> Unit) {
    val h = healthOf(ref)
    val active = AppState.keys.activeIndex(ref.provider) == i
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().tap(onOpen).padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Dot(healthColor(h), 7)
            GText(keyName(ref, i), Modifier.weight(1f), size = 15f, maxLines = 1)
            val bad = h.status == "invalid" || h.coolingDown(System.currentTimeMillis())
            GText(if (bad) KeyHealthPolicy.label(h) else if (active) "Đang dùng" else "", size = 13f, sub = true, maxLines = 1)
            FoldGlyph(open)
        }
        if (!open) return@Column
        Column(Modifier.padding(start = 17.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GText(ref.masked + if (h.model.isBlank()) "" else " · " + h.model, size = 14f, sub = true, maxLines = 1)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!active) GBtn("Dùng key này", { AppState.keys.setActive(ref.provider, i); AppState.keysTick++ }, size = 12.5f, v = 6.dp)
                GBtn("Kiểm tra", onTest, size = 12.5f, v = 6.dp)
                GBtn("Xóa", {
                    if (AppState.coordinatorKey.value == ref.ref) AppState.coordinatorKey.set("")
                    AppState.keys.remove(ref.provider, i)
                    AppState.keysTick++
                }, size = 12.5f, v = 6.dp, textColor = RoseC)
            }
        }
    }
}

/** Dòng nhập số lần gọi mỗi phút; để trống = không giới hạn. */
@Composable
private fun RpmRow(value: Int, onSave: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GText("Số lần gọi mỗi phút", Modifier.weight(1f), size = 13.5f, maxLines = 1)
        GlassField(
            if (value > 0) value.toString() else "",
            { t -> onSave((t.filter { it.isDigit() }.take(5).toIntOrNull() ?: 0).coerceAtMost(KeySlots.MAX_RPM)) },
            "Không giới hạn", Modifier.width(130.dp), number = true,
        )
    }
}

@Composable
fun KeyModeTab() {
    AppState.keysTick
    AppState.keyHealthTick
    val all = ProviderRouter.providers.flatMap { pr -> AppState.keys.keys(pr).map { KeyRef(pr, it) } }
    val coordRef = AppState.coordinatorKey.value
    val coord = all.firstOrNull { it.ref == coordRef }

    SCard("") {
        ToggleRow("Chia việc cho nhiều key", AppState.keyRolesEnabled.value) { on ->
            AppState.keyRolesEnabled.set(on)
            if (on && coord == null && all.isNotEmpty()) AppState.coordinatorKey.set(all.first().ref)
        }
        ToggleRow("Đổi key khi lỗi hoặc hết lượt", AppState.autoRotate.value) { AppState.autoRotate.set(it) }
    }

    if (all.isEmpty()) GText("Chưa có key nào", size = 13.5f, sub = true)
    if (all.isEmpty() || !AppState.keyRolesEnabled.value) return

    fun name(k: KeyRef) = ProviderRouter.providerLabel(k.provider) + " " + k.masked.takeLast(4)
    SCard("Điều phối") {
        SelectBox(coordRef, all.map { it.ref to name(it) }, { AppState.coordinatorKey.set(it) }, Modifier.fillMaxWidth())
        if (coord != null) RpmRow(AppState.coordinatorRpm.value) { AppState.coordinatorRpm.set(it) }
    }

    val src = AppKeySource.instance ?: return
    val slots = KeySlots.decode(AppState.subAgents.value)
    val assigned = KeySlots.assign(src)
    fun save(i: Int, s: SubAgentSlot) = AppState.subAgents.set(KeySlots.encode(slots.mapIndexed { j, o -> if (j == i) s else o }))

    SCard("Sub-Agent") {
        var open by remember { mutableStateOf(-1) }
        slots.forEachIndexed { i, s ->
            val f = assigned.filled.firstOrNull { it.index == i }
            val own = f != null && f.key.ref == s.key
            Row(Modifier.fillMaxWidth().tap { open = if (open == i) -1 else i }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Dot(if (f == null) SlateC else healthColor(healthOf(f.key)), 7)
                GText("Sub-Agent " + (i + 1), Modifier.weight(1f), size = 15f, maxLines = 1)
                GText(if (f == null) "Chưa có key" else name(f.key), size = 13f, sub = true, maxLines = 1)
                FoldGlyph(open == i)
            }
            if (open != i) return@forEachIndexed
            // Không cho chọn key Điều phối hoặc key đã nằm ở ô khác.
            val taken = assigned.filled.filter { it.index != i && it.key.ref == slots[it.index].key }.map { it.key.ref }.toSet()
            val keyOpts = listOf("" to "Key tự động") + all.filter { it.ref != coordRef && it.ref !in taken }.map { it.ref to name(it) }
            SelectBox(if (own) s.key else "", keyOpts, { save(i, s.copy(key = it, model = "")) }, Modifier.fillMaxWidth())
            if (own) {
                val models = (listOf(s.model) + ModelCatalog.available(f!!.key.provider).map { it.id }).filter { it.isNotBlank() && !ModelQuota.isAuto(it) }.distinct()
                SelectBox(s.model, listOf("" to "Model tự động") + models.map { it to it }, { save(i, s.copy(model = it)) }, Modifier.fillMaxWidth())
            }
            RpmRow(s.rpm) { save(i, s.copy(rpm = it)) }
        }
    }
    if (assigned.reserves.isNotEmpty()) SCard("Dự phòng, ${assigned.reserves.size} key") {
        RpmRow(AppState.reserveRpm.value) { AppState.reserveRpm.set(it) }
    }
    val order = KeyRouter.plan(AppState.roleChat.value, src)
    if (order.isNotEmpty()) Fold("Thứ tự gọi key") {
        order.take(6).forEachIndexed { i, it -> GText("${i + 1}. " + name(it.key), size = 13.5f, sub = true, maxLines = 1) }
    }
}
