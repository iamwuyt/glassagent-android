package com.glassagent.android.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.dp
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Mode
import com.glassagent.android.ui.theme.modeDot

/** Menu 4 chế độ (rộng 208) thả xuống dưới tên chế độ; nền trong suốt, chạm ra ngoài để đóng. */
@Composable
fun ModeMenu() {
    if (AppState.modeMenuOpen) {
        Box(Modifier.fillMaxSize().tap { AppState.modeMenuOpen = false })
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
        PopMenu(
            visible = AppState.modeMenuOpen,
            origin = TransformOrigin(0.15f, 0f),
            modifier = Modifier.padding(top = 50.dp, start = 12.dp),
            width = 208.dp, durationMs = 230,
        ) {
            Mode.values().forEach { m ->
                MenuItem(m.label, m.subtitle, selected = AppState.mode == m, dot = modeDot(m)) { AppState.switchMode(m) }
            }
        }
    }
}
