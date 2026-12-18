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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Session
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
    val list = AppState.sortedSessions()
    val shape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)
    Column(
        Modifier.fillMaxHeight().width(262.dp)
            .backdropBlur(shape).background(p.drawerFill, shape).border(1.25.dp, p.panelBorder, shape).clip(shape)
            .tap { }
            .statusBarsPadding().navigationBarsPadding()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                GText("GlassAgent", size = 14f, weight = FontWeight.Bold, maxLines = 1)
                GText("Lịch sử và Giao diện", size = 10.5f, sub = true, maxLines = 1)
            }
            Box(
                Modifier.size(28.dp).background(p.whisperFill, CircleShape).border(1.dp, p.whisperBorder, CircleShape).clip(CircleShape).tap { AppState.drawerOpen = false },
                contentAlignment = Alignment.Center,
            ) { GText("✕", size = 11f, maxLines = 1) }
        }
        Divider()
        GBtn("+ Cuộc trò chuyện mới", { AppState.newSession() }, Modifier.fillMaxWidth(), warm = true, size = 12f, weight = FontWeight.Bold, v = 8.dp)
        GText("GẦN ĐÂY", size = 10f, weight = FontWeight.SemiBold, alpha = 0.7f, maxLines = 1, spacing = 0.05f)
        if (list.isEmpty()) {
            GText("Chưa có cuộc trò chuyện nào", modifier = Modifier.padding(top = 6.dp), size = 11f, alpha = 0.6f)
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list, key = { it.id }) { s ->
                SessionRow(
                    s, menuOpen = openMenu == s.id,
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
        Divider()
        GText("NỀN VIDEO DESKTOP", size = 10f, weight = FontWeight.SemiBold, alpha = 0.7f, maxLines = 1, spacing = 0.05f)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("classic" to "Hồ", "terranova" to "Sáng", "lumen" to "Tối").forEach { (k, l) ->
                val on = AppState.effectiveTheme().key == k
                OptionBtn(l, on, { AppState.autoTheme.set(false); AppState.theme.set(k) }, Modifier.weight(1f), size = 11f, v = 6.dp)
            }
        }
    }
}

@Composable
private fun SessionRow(
    s: Session, menuOpen: Boolean, renaming: Boolean, renameText: String,
    onRenameText: (String) -> Unit, onOpen: () -> Unit, onMenu: () -> Unit, onPin: () -> Unit,
    onRenameStart: () -> Unit, onRenameDone: () -> Unit, onRenameCancel: () -> Unit, onDuplicate: () -> Unit, onDelete: () -> Unit,
) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().background(Color(0x1AFFFFFF).let { if (p.light) Color(0x0F0F172A) else it }, shape).clip(shape)) {
        if (renaming) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GlassField(renameText, onRenameText, "Tên mới", Modifier.weight(1f))
                GBtn("Lưu", onRenameDone, warm = true, size = 10f, h = 8.dp, v = 4.dp)
                GBtn("Hủy", onRenameCancel, size = 10f, h = 8.dp, v = 4.dp)
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(start = 10.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).tap(onOpen).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    GText(s.title, modifier = Modifier.weight(1f, fill = false), size = 12f, weight = if (s.id == AppState.currentSessionId) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
                    if (s.pinned) {
                        val b = RoundedCornerShape(50)
                        Box(Modifier.padding(start = 6.dp).background(p.chip, b).padding(horizontal = 6.dp, vertical = 1.dp)) {
                            GText("Ghim", size = 9f, weight = FontWeight.SemiBold, maxLines = 1)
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

@Composable
private fun MenuLine(text: String, color: Color?, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).tap(onClick).padding(horizontal = 8.dp, vertical = 6.dp)) {
        GText(text, size = 11f, weight = FontWeight.Medium, color = color, maxLines = 1)
    }
}
