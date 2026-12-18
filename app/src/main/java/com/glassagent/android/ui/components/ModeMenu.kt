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

/** Menu 4 chế độ thả xuống từ pill `Chat ▾`; chạm ra ngoài để đóng. */
@Composable
fun ModeMenu() {
    if (AppState.modeMenuOpen) {
        Box(Modifier.fillMaxSize().tap { AppState.modeMenuOpen = false })
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        PopMenu(
            visible = AppState.modeMenuOpen,
            origin = TransformOrigin(0.5f, 0f),
            modifier = Modifier.padding(top = 58.dp),
            width = 264.dp, durationMs = 320,
        ) {
            Mode.values().forEach { m ->
                MenuItem(m.label, m.subtitle, selected = AppState.mode == m) { AppState.switchMode(m) }
            }
        }
    }
}
