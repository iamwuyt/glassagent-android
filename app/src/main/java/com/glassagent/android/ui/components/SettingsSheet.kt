package com.glassagent.android.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.data.AppState
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.Orange
import com.glassagent.android.ui.theme.glass

private val TABS = listOf("Model AI", "Kĩ Năng", "Kết nối PC", "Giao diện", "Nhật ký", "Quyền")

@Composable
fun SettingsSheet() {
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(AppState.settingsOpen, enter = fadeIn(tween(200)), exit = fadeOut(tween(160))) {
            Box(Modifier.fillMaxSize().background(Color(0x73000000)).tap { AppState.settingsOpen = false })
        }
        AnimatedVisibility(
            AppState.settingsOpen,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(340, easing = SpringCurve)) { it },
            exit = slideOutVertically(tween(240)) { it },
        ) {
            SheetBody()
        }
    }
}

@Composable
private fun SheetBody() {
    Column(
        Modifier.fillMaxWidth().fillMaxHeight(0.93f).glass(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp), solid = true)
            .padding(horizontal = 16.dp).padding(top = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GText("Cài đặt", modifier = Modifier.weight(1f), size = 17f, weight = FontWeight.SemiBold, maxLines = 1)
            GText("✕", modifier = Modifier.tap { AppState.settingsOpen = false }.padding(8.dp), size = 15f, maxLines = 1)
        }
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (r in 0 until 2) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (c in 0 until 3) {
                        val i = r * 3 + c
                        Chip(TABS[i], AppState.settingsTab == i, { AppState.settingsTab = i }, Modifier.weight(1f))
                    }
                }
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 28.dp)) {
            when (AppState.settingsTab) {
                0 -> ModelTab()
                1 -> SkillsTab()
                2 -> PcTab()
                3 -> LookTab()
                4 -> LogTab()
                else -> PermTab()
            }
        }
    }
}
