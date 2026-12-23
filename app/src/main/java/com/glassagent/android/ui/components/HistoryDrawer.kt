package com.glassagent.android.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Mode
import com.glassagent.android.data.Session
import com.glassagent.android.data.SessionList
import com.glassagent.android.data.SessionStatus
import com.glassagent.android.ui.SessionStatuses
import com.glassagent.android.ui.theme.backdropBlur
import com.glassagent.android.ui.theme.LocalGlass

private val Rose = Color(0xFFFB7185)

@Composable
fun HistoryDrawer() {
    val p = LocalGlass.current
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(AppState.drawerOpen, enter = fadeIn(tween(150)), exit = fadeOut(tween(120))) {
            Box(Modifier.fillMaxSize().background(if (p.liquid || p.light) Color(0x38020617) else Color(0x6B020617)).tap { AppState.drawerOpen = false })
        }
        // Maket: @keyframes slideFromLeft — trượt 18px từ trái, độ mờ 0.4 → 1 trong 150ms ease-out.
        val shift = with(LocalDensity.current) { 18.dp.roundToPx() }
        AnimatedVisibility(
            AppState.drawerOpen,
            enter = slideInHorizontally(tween(150, easing = LinearOutSlowInEasing)) { -shift } +
                fadeIn(tween(150, easing = LinearOutSlowInEasing), initialAlpha = 0.4f),
            exit = slideOutHorizontally(tween(120)) { -shift } + fadeOut(tween(120)),
        ) {
            DrawerBody()
        }
    }
}

@Composable
private fun DrawerBody() {
    val p = LocalGlass.current
    var openMenu by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf<String?>(null) }
    val run by AgentRuntime.ui.collectAsState()
    val halted by AgentRuntime.halted.collectAsState()
    fun status(id: String) = SessionStatuses.of(id, run, halted, id in AppState.busySessions, AppState.problems[id], id in AppState.unseen)
    val all = AppState.sessions.filter { it.id != AppState.trash?.id }
    val list = SessionList.shown(all, query, filter, ::status)
    val shape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)
    Column(
        Modifier.fillMaxHeight().width(284.dp)
            .backdropBlur(shape).background(p.drawerFill, shape).border(1.25.dp, p.panelBorder, shape).clip(shape)
            .tap { }
            .statusBarsPadding().navigationBarsPadding()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GText("Phiên làm việc (${all.size})", Modifier.weight(1f), size = 13.5f, weight = FontWeight.Bold, maxLines = 1)
            GBtn("+ Phiên mới", { AppState.newSession() }, warm = true, size = 11f, weight = FontWeight.Bold, h = 10.dp, v = 6.dp)
            Box(
                Modifier.size(28.dp).background(p.whisperFill, CircleShape).border(1.dp, p.whisperBorder, CircleShape).clip(CircleShape).tap { AppState.drawerOpen = false },
                contentAlignment = Alignment.Center,
            ) { GText("✕", size = 11f, maxLines = 1) }
        }
        GlassField(query, { query = it }, "Tìm tên phiên hoặc nội dung...", Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val pill = RoundedCornerShape(50)
            OptionBtn("Tất cả", filter == null, { filter = null }, size = 10f, shape = pill, v = 4.dp)
            listOf(Mode.CHAT, Mode.AGENT, Mode.IMAGE, Mode.CODE).forEach { m ->
                OptionBtn(m.label, filter == m.key, { filter = m.key }, size = 10f, shape = pill, v = 4.dp)
            }
        }
        if (list.isEmpty()) {
            GText(if (all.isEmpty()) "Chưa có phiên nào" else "Không tìm thấy phiên phù hợp", modifier = Modifier.padding(top = 6.dp), size = 11f, alpha = 0.6f)
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list, key = { it.id }) { s ->
                SessionRow(
                    s, status(s.id), menuOpen = openMenu == s.id,
                    renaming = renaming == s.id, renameText = renameText,
                    onRenameText = { renameText = it },
                    onOpen = { AppState.openSession(s.id) },
                    onMenu = { openMenu = if (openMenu == s.id) null else s.id },
                    onPin = { AppState.togglePin(s.id); openMenu = null },
                    onRenameStart = { renaming = s.id; renameText = s.title; openMenu = null },
                    onRenameDone = { AppState.rename(s.id, renameText); renaming = null },
                    onRenameCancel = { renaming = null },
                    onDuplicate = { AppState.duplicate(s.id); openMenu = null },
                    onDelete = { AppState.delete(s.id); openMenu = null },
                )
            }
        }
        AppState.trash?.let { UndoBar(it.title) }
        Divider()
        GBtn("Báo lỗi hoặc góp ý", {
            AppState.drawerOpen = false
            AppState.settingsTab = BUG_PAGE
            AppState.settingsOpen = true
        }, Modifier.fillMaxWidth(), size = 11f, v = 7.dp)
        GText("HÌNH NỀN", size = 10f, weight = FontWeight.SemiBold, alpha = 0.7f, maxLines = 1, spacing = 0.05f)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("white" to "Trắng", "black" to "Đen", "classic" to "Video").forEach { (k, l) ->
                val on = AppState.effectiveTheme().key == k
                OptionBtn(l, on, { AppState.pickWallpaper(k) }, Modifier.weight(1f), size = 11f, v = 6.dp)
            }
        }
    }
}

/** Thanh hoàn tác, tự biến mất sau 5 giây; hết giờ thì phiên bị xóa hẳn. */
@Composable
private fun UndoBar(title: String) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().background(Color(0xF20F172A), shape).padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GText("Đã xóa \"$title\"", Modifier.weight(1f), size = 11f, color = Color.White, maxLines = 1)
        Box(Modifier.clip(RoundedCornerShape(8.dp)).tap { AppState.undoDelete() }.padding(horizontal = 8.dp, vertical = 5.dp)) {
            GText("Hoàn tác", size = 11f, weight = FontWeight.Bold, color = Color(0xFFFDBA74), maxLines = 1)
        }
    }
}

@Composable
private fun SessionRow(
    s: Session, status: SessionStatus?, menuOpen: Boolean, renaming: Boolean, renameText: String,
    onRenameText: (String) -> Unit, onOpen: () -> Unit, onMenu: () -> Unit, onPin: () -> Unit,
    onRenameStart: () -> Unit, onRenameDone: () -> Unit, onRenameCancel: () -> Unit, onDuplicate: () -> Unit, onDelete: () -> Unit,
) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(14.dp)
    val open = s.id == AppState.currentSessionId
    val fill = if (open) Color(0x24F97316) else if (p.light) Color(0x0A0F172A) else Color(0x14FFFFFF)
    val line = if (open) Color(0x73F97316) else p.cardBorder
    Column(Modifier.fillMaxWidth().background(fill, shape).border(1.dp, line, shape).clip(shape)) {
        if (renaming) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GlassField(renameText, onRenameText, "Tên mới", Modifier.weight(1f))
                GBtn("Lưu", onRenameDone, warm = true, size = 10f, h = 8.dp, v = 4.dp)
                GBtn("Hủy", onRenameCancel, size = 10f, h = 8.dp, v = 4.dp)
            }
        } else {
            Row(Modifier.fillMaxWidth().tap(onOpen).padding(start = 11.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GText(
                            Mode.fromKey(s.mode).label.uppercase() + if (s.pinned) " · ĐÃ GHIM" else "",
                            Modifier.weight(1f), size = 9f, weight = FontWeight.Bold, color = p.label, maxLines = 1, spacing = 0.04f,
                        )
                        GText(SessionList.ago(s.updatedAt, System.currentTimeMillis()), size = 9f, sub = true, maxLines = 1)
                    }
                    GText(s.title, size = 12f, weight = FontWeight.SemiBold, maxLines = 1)
                    if (status != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            if (status.ask) Dot(Color(0xFFF97316), 6)
                            GText(status.text, size = 10f, weight = FontWeight.Medium, color = toneColor(status.tone, p.light), maxLines = 1)
                        }
                    }
                }
                Box(Modifier.size(28.dp).clip(CircleShape).tap(onMenu), contentAlignment = Alignment.Center) { GText("⋯", size = 14f, weight = FontWeight.Bold, maxLines = 1) }
            }
            AnimatedVisibility(menuOpen) {
                val ms = RoundedCornerShape(12.dp)
                Column(
                    Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp).glassPanel(ms).padding(4.dp),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    MenuLine(if (s.pinned) "Bỏ ghim" else "Ghim lên đầu", null, onPin)
                    MenuLine("Đổi tên", null, onRenameStart)
                    MenuLine("Nhân bản", null, onDuplicate)
                    Box(Modifier.fillMaxWidth().height(1.dp).background(p.divider))
                    MenuLine("Xóa", Rose, onDelete)
                }
            }
        }
    }
}

private fun toneColor(t: SessionStatus.Tone, light: Boolean): Color = when (t) {
    SessionStatus.Tone.ASK, SessionStatus.Tone.PAUSE -> if (light) Color(0xFFB45309) else Color(0xFFFCD34D)
    SessionStatus.Tone.LIVE -> if (light) Color(0xFF0369A1) else Color(0xFF7DD3FC)
    SessionStatus.Tone.BAD -> if (light) Color(0xFFBE123C) else Color(0xFFFDA4AF)
    SessionStatus.Tone.DONE -> if (light) Color(0xFF047857) else Color(0xFF6EE7B7)
}

@Composable
private fun MenuLine(text: String, color: Color?, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).tap(onClick).padding(horizontal = 8.dp, vertical = 6.dp)) {
        GText(text, size = 11f, weight = FontWeight.Medium, color = color, maxLines = 1)
    }
}
