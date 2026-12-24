package com.glassagent.android.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Mode
import com.glassagent.android.data.Session
import com.glassagent.android.data.SessionList
import com.glassagent.android.data.SessionStatus
import com.glassagent.android.sound.Sounds
import com.glassagent.android.ui.SessionStatuses
import com.glassagent.android.ui.theme.Inter
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.Orange
import com.glassagent.android.ui.theme.backdropBlur

private val Rose = Color(0xFFFB7185)

@Composable
fun HistoryDrawer() {
    val p = LocalGlass.current
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(AppState.drawerOpen, enter = fadeIn(tween(150)), exit = fadeOut(tween(120))) {
            Box(Modifier.fillMaxSize().background(if (p.liquid || p.light) Color(0x38020617) else Color(0x6B020617)))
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
    var finding by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf<String?>(null) }
    val run by AgentRuntime.ui.collectAsState()
    val halted by AgentRuntime.halted.collectAsState()
    fun status(id: String) = SessionStatuses.of(id, run, halted, id in AppState.busySessions, AppState.problems[id], id in AppState.unseen)
    val all = AppState.sessions.filter { it.id != AppState.trash?.id }
    val list = SessionList.shown(all, query, filter, ::status)
    val searching = finding || query.isNotEmpty() || filter != null
    Column(
        Modifier.fillMaxSize().backdropBlur(RectangleShape).background(p.drawerFill).tap { }
            .statusBarsPadding().navigationBarsPadding().imePadding(),
    ) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn("Quay lại", { AppState.drawerOpen = false }) { chevronLeft(it) }
            Spacer(Modifier.weight(1f))
            IconBtn("Cuộc trò chuyện mới", { AppState.newSession() }) { pen(it) }
        }
        GText("Phiên", Modifier.padding(start = 18.dp, top = 4.dp, bottom = 10.dp).semantics { heading() }, size = 24f, weight = FontWeight.Bold, maxLines = 1)
        if (list.isEmpty()) {
            GText(if (searching) "Không tìm thấy" else "Chưa có phiên nào", Modifier.padding(horizontal = 18.dp, vertical = 11.dp), size = 13.5f, sub = true)
        }
        LazyColumn(Modifier.weight(1f)) {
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
        AppState.trash?.let { Box(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) { UndoBar(it.title) } }
        if (searching) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val pill = RoundedCornerShape(50)
                OptionBtn("Tất cả", filter == null, { filter = null }, size = 11f, shape = pill)
                listOf(Mode.CHAT, Mode.AGENT, Mode.IMAGE, Mode.CODE).forEach { m -> OptionBtn(m.label, filter == m.key, { filter = m.key }, size = 11f, shape = pill) }
            }
        }
        Row(Modifier.fillMaxWidth().height(54.dp).padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(16.dp)) { search(p.text.copy(alpha = 0.7f)) }
            Box(Modifier.weight(1f).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) GText("Tìm", size = 13.5f, sub = true, maxLines = 1)
                BasicTextField(
                    query, { query = it }, singleLine = true, cursorBrush = SolidColor(Orange),
                    textStyle = TextStyle(color = p.text, fontSize = 13.5.sp, fontFamily = Inter),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).onFocusChanged { finding = it.isFocused }.semantics { contentDescription = "Tìm phiên" },
                )
            }
            IconBtn("Cài đặt", { AppState.drawerOpen = false; AppState.settingsOpen = true; Sounds.sfx("glass_slide") }) { gear(it) }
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

/** Một dòng: tên và thời gian, chấm màu là trạng thái. Nhấn giữ để ghim, đổi tên, nhân bản hoặc xóa. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(
    s: Session, status: SessionStatus?, menuOpen: Boolean, renaming: Boolean, renameText: String,
    onRenameText: (String) -> Unit, onOpen: () -> Unit, onMenu: () -> Unit, onPin: () -> Unit,
    onRenameStart: () -> Unit, onRenameDone: () -> Unit, onRenameCancel: () -> Unit, onDuplicate: () -> Unit, onDelete: () -> Unit,
) {
    val p = LocalGlass.current
    if (renaming) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassField(renameText, onRenameText, "Tên mới", Modifier.weight(1f))
            GBtn("Lưu", onRenameDone, warm = true, size = 11f, h = 10.dp, v = 6.dp)
            GBtn("Hủy", onRenameCancel, size = 11f, h = 10.dp, v = 6.dp)
        }
        return
    }
    Row(
        Modifier.fillMaxWidth()
            .combinedClickable(remember { MutableInteractionSource() }, indication = null, onLongClickLabel = "Tùy chọn của phiên", onLongClick = onMenu, onClick = onOpen)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            GText(s.title, size = 13.5f, weight = if (s.id == AppState.currentSessionId) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
            if (status?.needsWords == true) GText(status.text, size = 11.5f, color = toneColor(status.tone, p.light), maxLines = 1)
        }
        GText((if (s.pinned) "Ghim · " else "") + SessionList.ago(s.updatedAt, System.currentTimeMillis()), size = 12f, sub = true, maxLines = 1)
        if (status != null) Box(Modifier.semantics { contentDescription = status.text }) { Dot(dotColor(status.tone), 7) }
    }
    AnimatedVisibility(menuOpen) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            MenuLine(if (s.pinned) "Bỏ ghim" else "Ghim", null, onPin)
            MenuLine("Đổi tên", null, onRenameStart)
            MenuLine("Nhân bản", null, onDuplicate)
            MenuLine("Xóa", Rose, onDelete)
        }
    }
}

private fun dotColor(t: SessionStatus.Tone): Color = when (t) {
    SessionStatus.Tone.ASK, SessionStatus.Tone.PAUSE, SessionStatus.Tone.LIVE -> Color(0xFFF97316)
    SessionStatus.Tone.BAD -> Color(0xFFE11D48)
    SessionStatus.Tone.DONE -> Color(0xFF10B981)
}

/** Chữ nói rõ vì sao phiên cần người dùng. */
private fun toneColor(t: SessionStatus.Tone, light: Boolean): Color =
    if (t == SessionStatus.Tone.BAD) (if (light) Color(0xFFBE123C) else Color(0xFFFDA4AF)) else if (light) Color(0xFFB45309) else Color(0xFFFCD34D)

@Composable
private fun MenuLine(text: String, color: Color?, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(8.dp)).tap(onClick).padding(horizontal = 8.dp, vertical = 7.dp)) {
        GText(text, size = 12.5f, weight = FontWeight.Medium, color = color, maxLines = 1)
    }
}
