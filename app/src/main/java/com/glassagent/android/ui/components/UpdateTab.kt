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
    SCard("Cập nhật từ GitHub") {
        val sha = AppUpdater.currentSha.take(7)
        GText(
            "Bản đang chạy: #${AppUpdater.currentRun}" + (if (sha.isNotBlank()) " · $sha" else " · bản build tại máy"),
            size = 12f, weight = FontWeight.SemiBold, maxLines = 1,
        )
        AppUpdater.remote?.let { r ->
            GText("Bản mới nhất trên GitHub: #${r.run} · ${r.sha.take(7)}", size = 11f, alpha = 0.8f, maxLines = 1)
            if (r.message.isNotBlank()) GText("Thay đổi: ${r.message}", size = 10.5f, alpha = 0.75f, maxLines = 3)
        }
        if (AppUpdater.message.isNotBlank()) {
            val color = when (ph) {
                Phase.Error -> Color(0xFFFB7185)
                Phase.Done, Phase.UpToDate -> Color(0xFF34D399)
                else -> null
            }
            GText(AppUpdater.message, size = 11f, color = color, sub = color == null)
        }
        if (ph == Phase.Downloading) {
            val s = RoundedCornerShape(50)
            Box(Modifier.fillMaxWidth().height(5.dp).clip(s).background(Color(0x33FFFFFF))) {
                Box(Modifier.fillMaxWidth(AppUpdater.percent.coerceIn(3, 100) / 100f).fillMaxHeight().background(Color(0xFF7DD3FC)))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GBtn("Kiểm tra", { scope.launch { AppUpdater.check() } }, Modifier.weight(1f), enabled = !busy, size = 10.5f, v = 7.dp)
            GBtn(
                if (busy) "Đang cập nhật…" else "Cập nhật ngay",
                { scope.launch { AppUpdater.update(ctx) } },
                Modifier.weight(1f), warm = true,
                enabled = !busy && (ph == Phase.Available || ph == Phase.NeedPermission || ph == Phase.Error),
                size = 10.5f, v = 7.dp,
            )
        }
        Divider()
        GText(
            "Bấm Cập nhật ngay: app tải APK mới nhất (GitHub tự build mỗi khi có thay đổi), Android hỏi xác nhận, bấm Cập nhật. " +
                "Cài xong sẽ có thông báo; mở lại app là chạy bản mới. Key API, Kĩ Năng, lịch và cài đặt được giữ nguyên.",
            size = 10f, alpha = 0.65f,
        )
    }
}
