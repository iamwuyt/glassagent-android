package com.glassagent.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.update.AppUpdater
import com.glassagent.android.update.AppUpdater.Phase
import kotlinx.coroutines.launch

/** Tab Cài đặt > Cập nhật: tải bản APK mới nhất (CI build từ nhánh main) và cài đè, giữ nguyên dữ liệu. */
@Composable
fun UpdateTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ph = AppUpdater.phase
    val busy = ph == Phase.Checking || ph == Phase.Downloading || ph == Phase.Installing
    LaunchedEffect(Unit) {
        if (AppUpdater.phase == Phase.Idle) AppUpdater.check()
    }
    SCard("") {
        val sha = AppUpdater.currentSha.take(7)
        GText(
            "Bản đang dùng: #${AppUpdater.currentRun}" + (if (sha.isNotBlank()) " · $sha" else ""),
            size = 14f, weight = FontWeight.SemiBold, maxLines = 1,
        )
        AppUpdater.remote?.let { r ->
            if (r.message.isNotBlank()) GText("Thay đổi: ${r.message}", size = 12.5f, alpha = 0.75f, maxLines = 3)
        }
        if (AppUpdater.message.isNotBlank()) {
            val color = when (ph) {
                Phase.Error -> Color(0xFFFB7185)
                Phase.Done, Phase.UpToDate -> Color(0xFF34D399)
                else -> null
            }
            GText(AppUpdater.message, size = 13f, color = color, sub = color == null)
        }
        if (ph == Phase.Downloading) {
            val s = RoundedCornerShape(50)
            Box(Modifier.fillMaxWidth().height(5.dp).clip(s).background(Color(0x33FFFFFF))) {
                Box(Modifier.fillMaxWidth(AppUpdater.percent.coerceIn(3, 100) / 100f).fillMaxHeight().background(Color(0xFF7DD3FC)))
            }
        }
        if (busy || ph == Phase.Available || ph == Phase.NeedPermission) {
            MainBtn(if (busy) "Đang làm..." else "Cập nhật ngay", { scope.launch { AppUpdater.update(ctx) } }, enabled = !busy)
        } else GBtn("Kiểm tra lại", { scope.launch { AppUpdater.check() } }, Modifier.fillMaxWidth(), size = 14f, shape = RoundedCornerShape(50), v = 11.dp)
    }
}
