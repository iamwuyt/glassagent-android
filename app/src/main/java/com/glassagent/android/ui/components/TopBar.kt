package com.glassagent.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.data.AppState
import com.glassagent.android.sound.Sounds
import com.glassagent.android.ui.lumi.tourSpot
import com.glassagent.android.ui.theme.LocalGlass

/** Nút chỉ có icon, vùng chạm 40. */
@Composable
internal fun IconBtn(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = LocalGlass.current.text, size: Dp = 16.dp, draw: DrawScope.(Color) -> Unit) {
    Box(
        modifier.size(40.dp).clip(CircleShape).semantics { contentDescription = label }.tap(onClick),
        contentAlignment = Alignment.Center,
    ) { Canvas(Modifier.size(size)) { draw(color.copy(alpha = 0.8f)) } }
}

/** Thanh đầu: danh sách phiên, chế độ đang dùng, cuộc trò chuyện mới. Chấm xanh là đang nối với máy khác. */
@Composable
fun TopBar() {
    val p = LocalGlass.current
    val focus = LocalFocusManager.current
    fun closeMenus() {
        AppState.modeMenuOpen = false
        AppState.plusMenuOpen = false
    }
    fun openSessions() {
        closeMenus()
        focus.clearFocus()
        AppState.drawerOpen = true
        Sounds.sfx("glass_slide")
    }
    Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn("Danh sách phiên", ::openSessions, Modifier.tourSpot("sessions"), p.onWp) { hamburger(it) }
        Row(
            Modifier.tourSpot("mode").clip(RoundedCornerShape(10.dp)).tap {
                AppState.plusMenuOpen = false
                AppState.modeMenuOpen = !AppState.modeMenuOpen
            }.padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GText(AppState.mode.label, modifier = Modifier.padding(end = 6.dp), size = 14.5f, weight = FontWeight.SemiBold, color = p.onWp, maxLines = 1)
            FoldGlyph(false, color = p.onWp.copy(alpha = 0.6f))
        }
        if (PcBridge.connected) {
            Box(Modifier.padding(start = 4.dp).semantics { contentDescription = "Đang nối ${PcBridge.pcName}" }) { Dot(Color(0xFF10B981), 7) }
        }
        Spacer(Modifier.weight(1f))
        IconBtn("Cuộc trò chuyện mới", { closeMenus(); AppState.newSession() }, color = p.onWp) { pen(it) }
    }
}
