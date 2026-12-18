package com.glassagent.android.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Mode
import com.glassagent.android.data.Session
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.glass

@Composable
fun HistoryDrawer() {
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(AppState.drawerOpen, enter = fadeIn(tween(200)), exit = fadeOut(tween(160))) {
            Box(Modifier.fillMaxSize().background(Color(0x66000000)).tap { AppState.drawerOpen = false })
        }
        AnimatedVisibility(
            AppState.drawerOpen,
            enter = slideInHorizontally(tween(320, easing = SpringCurve)) { -it },
            exit = slideOutHorizontally(tween(220)) { -it },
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
    Column(
        Modifier.fillMaxHeight().width(304.dp).glass(RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp), solid = true)
            .padding(top = 44.dp, start = 14.dp, end = 14.dp, bottom = 16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GText("Lịch sử", modifier = Modifier.weight(1f), size = 17f, weight = FontWeight.SemiBold, maxLines = 1)
            GText("✕", modifier = Modifier.tap { AppState.drawerOpen = false }.padding(8.dp), size = 15f, maxLines = 1)
        }
        GlassButton("Phiên mới", { AppState.newSession() }, Modifier.padding(top = 8.dp, bottom = 10.dp), primary = true)
        if (list.isEmpty()) {
            GText("Chưa có cuộc trò chuyện nào", modifier = Modifier.padding(top = 20.dp), size = 12.5f, sub = true)
        }
        LazyColumn(Modifier.weight(1f)) {
            items(list, key = { it.id }) { s ->
                SessionRow(
                    s, selected = s.id == AppState.currentSessionId, menuOpen = openMenu == s.id,
                    renaming = renaming == s.id, renameText = renameText,
                    onRenameText = { renameText = it },
                    onOpen = { AppState.openSession(s.id) },
                    onMenu = { openMenu = if (openMenu == s.id) null else s.id },
                    onPin = { AppState.togglePin(s.id); openMenu = null },
                    onRenameStart = { renaming = s.id; renameText = s.title; openMenu = null },
                    onRenameDone = { AppState.rename(s.id, renameText); renaming = null },
                    onDuplicate = { AppState.duplicate(s.id); openMenu = null },
                    onDelete = { AppState.delete(s.id); openMenu = null },
                )
            }
        }
    }
}

@Composable
private fun SessionRow(
    s: Session, selected: Boolean, menuOpen: Boolean, renaming: Boolean, renameText: String,
    onRenameText: (String) -> Unit, onOpen: () -> Unit, onMenu: () -> Unit, onPin: () -> Unit,
    onRenameStart: () -> Unit, onRenameDone: () -> Unit, onDuplicate: () -> Unit, onDelete: () -> Unit,
) {
    val p = LocalGlass.current
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(16.dp)).background(if (selected) p.chip else Color.Transparent)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).tap(onOpen)) {
                if (renaming) {
                    GlassField(renameText, onRenameText, "Tên mới", Modifier.fillMaxWidth())
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (s.pinned) {
                            Dot(com.glassagent.android.ui.theme.Orange, 6)
                            Box(Modifier.width(6.dp))
                        }
                        GText(s.title, size = 13f, weight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
                    }
                    GText(Mode.fromKey(s.mode).label, size = 10.5f, sub = true, maxLines = 1)
                }
            }
            if (renaming) {
                GText("Lưu", modifier = Modifier.tap(onRenameDone).padding(10.dp), size = 12f, weight = FontWeight.SemiBold, color = com.glassagent.android.ui.theme.Orange, maxLines = 1)
            } else {
                GText("⋯", modifier = Modifier.tap(onMenu).padding(horizontal = 12.dp, vertical = 4.dp), size = 18f, weight = FontWeight.Bold, maxLines = 1)
            }
        }
        AnimatedVisibility(menuOpen) {
            Column(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                MenuItem(if (s.pinned) "Bỏ ghim" else "Ghim", null, onClick = onPin)
                MenuItem("Đổi tên", null, onClick = onRenameStart)
                MenuItem("Nhân bản", null, onClick = onDuplicate)
                MenuItem("Xóa", null, onClick = onDelete)
            }
        }
    }
}
