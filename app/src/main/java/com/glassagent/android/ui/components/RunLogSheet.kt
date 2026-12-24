package com.glassagent.android.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.RunLog
import com.glassagent.android.agent.RunUi
import com.glassagent.android.data.AppState
import com.glassagent.android.ui.Pickers
import com.glassagent.android.ui.lumi.Lumi
import com.glassagent.android.ui.lumi.LumiMood
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.backdropBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Nút mở nhật ký của phiên đang xem, chỉ hiện khi phiên đã có lần chạy. */
@Composable
fun RunLogPill() {
    val ctx = LocalContext.current
    val p = LocalGlass.current
    val sid = AppState.currentSessionId
    val run by AgentRuntime.ui.collectAsState()
    var id by remember(sid) { mutableStateOf<String?>(null) }
    LaunchedEffect(sid, run.running) { id = withContext(Dispatchers.IO) { RunLog.latestOf(ctx, sid) } }
    val shown = id ?: return
    val pill = RoundedCornerShape(50)
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.End) {
        Row(
            Modifier.background(p.bubbleFill, pill).border(1.dp, p.border, pill).clip(pill).tap { AppState.logRunId = shown }.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (run.running && run.sessionId == sid) Dot(size = 6)
            GText("Nhật ký Agent", size = 10.5f, weight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** Nhật ký từng bước của một lần chạy: lọc theo tầng, xem chi tiết, xuất tệp, điều khiển việc đang dừng. */
@Composable
fun RunLogSheet() {
    val ctx = LocalContext.current
    val id = AppState.logRunId
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(id != null, enter = fadeIn(tween(150)), exit = fadeOut(tween(120))) {
            Box(Modifier.fillMaxSize().background(Color(0x6B020617)).tap { AppState.logRunId = null })
        }
        var run by remember { mutableStateOf<RunLog.Run?>(null) }
        val changed by RunLog.changed.collectAsState()
        LaunchedEffect(id, changed) {
            if (id != null) run = withContext(Dispatchers.IO) { RunLog.load(ctx, id) }
        }
        AnimatedVisibility(id != null && run != null, enter = slideInVertically(tween(220)) { it / 3 } + fadeIn(tween(180)), exit = slideOutVertically(tween(160)) { it / 3 } + fadeOut(tween(120))) {
            val live by AgentRuntime.ui.collectAsState()
            run?.let { RunLogContent(it, live.takeIf { l -> l.running && it.endedAt == 0L }) }
        }
    }
}

@Composable
internal fun RunLogContent(run: RunLog.Run, live: RunUi?) {
    val ctx = LocalContext.current
    val p = LocalGlass.current
    var tier by remember(run.id) { mutableStateOf<RunLog.Tier?>(null) }
    var open by remember(run.id) { mutableIntStateOf(-1) }
    var copied by remember { mutableStateOf(false) }
    val list = run.entries.filter { tier == null || it.tier == tier }
    val state = rememberLazyListState()
    // Đang chạy thì theo bước mới nhất, trừ khi người dùng đang mở chi tiết một bước.
    LaunchedEffect(run.entries.size, tier) { if (live != null && open < 0 && list.isNotEmpty()) state.scrollToItem(list.size - 1) }
    val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    Column(
        Modifier.fillMaxWidth().fillMaxHeight(0.88f)
            .backdropBlur(shape).background(p.sheetFill, shape).border(1.25.dp, p.panelBorder, shape).clip(shape).tap { }
            .navigationBarsPadding().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                GText("Nhật ký Agent · " + RunLog.fmt(run.startedAt).dropLast(3), size = 10.5f, weight = FontWeight.SemiBold, color = p.label, maxLines = 1)
                GText(run.label + " (" + (run.entries.lastOrNull()?.n ?: 0) + " bước)", size = 14f, weight = FontWeight.Bold, maxLines = 2, lineHeight = 19f)
            }
            Box(
                Modifier.size(28.dp).background(p.whisperFill, CircleShape).border(1.dp, p.whisperBorder, CircleShape).clip(CircleShape).tap { AppState.logRunId = null },
                contentAlignment = Alignment.Center,
            ) { CloseGlyph() }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GBtn("Xuất .JSON", { Pickers.exportText(run.id + ".json", RunLog.export(run), "application/json") }, Modifier.weight(1f), size = 11f, v = 7.dp)
            GBtn(if (copied) "Đã sao chép" else "Sao chép tóm tắt", {
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("GlassAgent", RunLog.summaryText(run)))
                copied = true
            }, Modifier.weight(1f), size = 11f, v = 7.dp)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val pill = RoundedCornerShape(50)
            OptionBtn("Tất cả (${run.entries.size})", tier == null, { tier = null }, size = 10f, shape = pill, v = 4.dp)
            RunLog.Tier.entries.forEach { t ->
                val n = run.entries.count { it.tier == t }
                OptionBtn(t.label + if (n > 0) " ($n)" else "", tier == t, { tier = t }, size = 10f, shape = pill, v = 4.dp)
            }
        }
        GText("Tổng thời gian: " + RunLog.duration(run), size = 10.5f, sub = true, maxLines = 1)
        RunLog.thinking(run).let { if (it.isNotEmpty()) GText(it, size = 10.5f, sub = true, maxLines = 2, lineHeight = 15f) }
        RunLog.models(run).let { if (it.isNotEmpty()) GText("Model: $it", size = 10.5f, sub = true, maxLines = 3, lineHeight = 15f) }
        if (list.isEmpty()) {
            GText(if (run.entries.isEmpty()) "Chưa có bước nào được ghi." else "Không có bước nào thuộc nhóm này.", size = 11f, alpha = 0.6f)
        }
        LazyColumn(Modifier.weight(1f), state = state, verticalArrangement = Arrangement.spacedBy(7.dp)) {
            items(list, key = { it.n }) { e -> EntryRow(e, open == e.n) { open = if (open == e.n) -1 else e.n } }
            if (run.summary.isNotBlank()) item(key = "end") { GText(run.summary, Modifier.padding(vertical = 4.dp), size = 11f, sub = true, lineHeight = 16f) }
        }
        if (live != null) LiveBar(live)
    }
}

@Composable
private fun EntryRow(e: RunLog.Entry, open: Boolean, onTap: () -> Unit) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().background(p.cardFill, shape).border(1.dp, p.cardBorder, shape).clip(shape).tap(onTap).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GText("#" + e.n + " · " + SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(e.t)), size = 9.5f, sub = true, maxLines = 1)
            TierPill(e)
            if (e.ms > 0) GText(e.ms.toString() + " ms", size = 9.5f, sub = true, maxLines = 1)
            Box(Modifier.weight(1f))
            GText(if (open) "Thu gọn" else "Chi tiết", size = 10f, sub = true, maxLines = 1)
        }
        GText(e.action, size = 11.5f, weight = FontWeight.SemiBold, lineHeight = 16f)
        if (open) {
            Detail("Vị trí", e.step)
            if (e.x >= 0) Detail("Tọa độ (0 đến 1)", "%.2f, %.2f".format(Locale.US, e.x, e.y))
            Detail("Kết quả", if (e.ok) "Thành công" else "Không thành công")
            Detail("Model", e.model)
            if (e.thinkMs > 0) Detail("AI trả lời", RunLog.seconds(e.thinkMs))
            if (e.note.isNotBlank()) Detail("Ghi chú", e.note)
            if (e.thumb != null) {
                val bmp = remember(e.thumb) { runCatching { Base64.decode(e.thumb, Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) } }.getOrNull() }
                if (bmp != null) Image(bmp.asImageBitmap(), "Ảnh màn hình lúc lỗi", Modifier.padding(top = 4.dp).width(120.dp).clip(RoundedCornerShape(8.dp)))
            }
        }
    }
}

@Composable
private fun Detail(name: String, value: String) {
    if (value.isBlank()) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GText(name, Modifier.width(92.dp), size = 10f, sub = true, maxLines = 1)
        GText(value, Modifier.weight(1f), size = 10f, lineHeight = 14.5f)
    }
}

@Composable
private fun TierPill(e: RunLog.Entry) {
    val light = LocalGlass.current.light
    val (base, ink) = when (e.tier) {
        RunLog.Tier.GREEN -> if (e.ok) Color(0xFF10B981) to (if (light) Color(0xFF047857) else Color(0xFF6EE7B7)) else Color(0xFFF43F5E) to (if (light) Color(0xFFBE123C) else Color(0xFFFDA4AF))
        RunLog.Tier.ORANGE -> Color(0xFFF59E0B) to (if (light) Color(0xFFB45309) else Color(0xFFFCD34D))
        RunLog.Tier.RED -> Color(0xFFF43F5E) to (if (light) Color(0xFFBE123C) else Color(0xFFFDA4AF))
        RunLog.Tier.STOP -> Color(0xFF0EA5E9) to (if (light) Color(0xFF0369A1) else Color(0xFF7DD3FC))
    }
    val text = e.tier.label + when {
        e.ok || e.tier == RunLog.Tier.STOP -> ""
        e.tier == RunLog.Tier.RED -> " · Đã chặn"
        else -> " · Lỗi".takeIf { e.note != "Không được duyệt" } ?: " · Từ chối"
    }
    val pill = RoundedCornerShape(50)
    Box(Modifier.background(base.copy(alpha = 0.16f), pill).border(1.dp, base.copy(alpha = 0.4f), pill).padding(horizontal = 7.dp, vertical = 1.5.dp)) {
        GText(text, size = 9f, weight = FontWeight.SemiBold, color = ink, maxLines = 1)
    }
}

/** Thanh dưới cùng khi việc còn đang chạy: duyệt, tạm dừng, chạy tiếp hoặc dừng hẳn ngay tại nhật ký. */
@Composable
private fun LiveBar(s: RunUi) {
    val p = LocalGlass.current
    val ask = s.approvalText
    val step = s.approvalKind == "step"
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lumi(36.dp, p.light, mood = if (ask != null) LumiMood.ASK else if (s.paused) LumiMood.PAUSE else LumiMood.THINK)
            Column(Modifier.weight(1f)) {
                GText(if (ask != null) "Lumi xin phép" else if (s.paused) "Đang tạm dừng" else "Đang chạy", size = 12.5f, sub = true, maxLines = 1)
                // Câu xin phép phải đọc được trọn vẹn, không cắt.
                GText(ask ?: s.desc.ifBlank { s.title }, size = 14.5f, weight = FontWeight.SemiBold, maxLines = if (ask != null) Int.MAX_VALUE else 2, lineHeight = 20f)
            }
        }
        if (ask != null) {
            MainBtn(if (step) "Tiếp" else "Cho phép", { AgentRuntime.resolveApproval(true) })
            QuietBtn(if (step) "Dừng" else "Từ chối", { AgentRuntime.resolveApproval(false) }, Modifier.fillMaxWidth())
        } else {
            Row(Modifier.fillMaxWidth()) {
                QuietBtn(if (s.paused) "Tiếp tục" else "Tạm dừng", { AgentRuntime.togglePause() }, Modifier.weight(1f))
                QuietBtn("Dừng hẳn", { AgentRuntime.stop() }, Modifier.weight(1f))
            }
        }
    }
}
