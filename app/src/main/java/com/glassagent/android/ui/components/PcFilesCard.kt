package com.glassagent.android.ui.components

import android.Manifest
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.bridge.FileItem
import com.glassagent.android.bridge.FileState
import com.glassagent.android.bridge.MediaSaver
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.bridge.PcFiles
import com.glassagent.android.data.AppState
import com.glassagent.android.ui.Pickers
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.Orange
import java.util.Locale

private fun fmtSize(n: Long): String = when {
    n < 0 -> "?"
    n < 1024 * 1024 -> "${maxOf(1, n / 1024)} KB"
    n < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", n / 1048576.0)
    else -> String.format(Locale.US, "%.2f GB", n / 1073741824.0)
}

private fun stateText(f: FileItem): String = when (f.state) {
    FileState.WAITING -> "Đang chờ · " + fmtSize(f.size)
    FileState.RUNNING -> fmtSize(f.done) + " / " + fmtSize(f.size)
    FileState.DONE -> if (f.outgoing) "Đã gửi lên PC" else "Đã lưu vào Thư viện"
    FileState.ERROR -> f.error
    FileState.CANCELED -> f.error.ifEmpty { "Đã hủy" }
}

/** Gửi ảnh, video lên PC và danh sách tệp đang chuyển (tab Kết nối PC). */
@Composable
fun PcFilesCard() {
    val ctx = LocalContext.current
    AppState.permTick // vẽ lại sau khi được cấp quyền
    SCard("Chuyển ảnh, video", trailing = {
        if (PcFiles.items.any { !it.active }) {
            GText("Xóa danh sách", modifier = Modifier.tap { PcFiles.clearFinished() }, size = 10f, weight = FontWeight.SemiBold, maxLines = 1)
        }
    }) {
        GText("Gửi qua Wi-Fi, giữ nguyên chất lượng gốc. Ảnh, video PC gửi xuống tự lưu vào Thư viện, thư mục GlassAgent.", size = 10f, alpha = 0.7f)
        GBtn(
            "Gửi ảnh, video lên PC",
            { Pickers.pickMedia { uris -> PcFiles.send(ctx, uris) } },
            Modifier.fillMaxWidth(), enabled = PcBridge.connected, warm = true, size = 10.5f, v = 7.dp,
        )
        if (MediaSaver.needsPermission(ctx)) {
            GBtn("Cấp quyền lưu ảnh", { Perms.ask?.invoke(Manifest.permission.WRITE_EXTERNAL_STORAGE) {} }, Modifier.fillMaxWidth(), size = 10.5f, v = 7.dp)
        }
        PcFiles.items.take(12).forEach { FileRow(it) }
        if (PcFiles.items.size > 12) GText("và ${PcFiles.items.size - 12} tệp khác", size = 9.5f, alpha = 0.6f)
    }
}

@Composable
private fun FileRow(f: FileItem) {
    val ctx = LocalContext.current
    val p = LocalGlass.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                GText((if (f.outgoing) "↑ " else "↓ ") + f.name, size = 11f, weight = FontWeight.SemiBold, maxLines = 1)
                GText(stateText(f), size = 9.5f, alpha = 0.8f, color = if (f.state == FileState.ERROR) RoseC else null, maxLines = 2)
            }
            when {
                f.active -> GBtn("Hủy", { PcFiles.cancel(f) }, size = 10f, h = 10.dp, v = 4.dp)
                f.outgoing && f.state != FileState.DONE ->
                    GBtn("Gửi lại", { PcFiles.resend(ctx, f) }, enabled = PcBridge.connected, size = 10f, h = 10.dp, v = 4.dp)
                !f.outgoing && f.uri != null -> GBtn("Xem", { PcFiles.view(ctx, f) }, size = 10f, h = 10.dp, v = 4.dp)
            }
        }
        if (f.state == FileState.RUNNING && f.size > 0) {
            val s = RoundedCornerShape(50)
            Box(Modifier.fillMaxWidth().height(3.dp).background(p.unselBorder, s)) {
                Box(Modifier.fillMaxWidth((f.done.toFloat() / f.size).coerceIn(0f, 1f)).height(3.dp).background(Orange, s))
            }
        }
    }
}
