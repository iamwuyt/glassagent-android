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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.glassagent.android.bridge.Peer
import com.glassagent.android.bridge.displayOrder
import com.glassagent.android.data.AppState
import com.glassagent.android.ui.Pickers
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.Orange
import java.util.Locale

private const val SHOWN = 12

private fun fmtSize(n: Long): String = when {
    n < 0 -> "?"
    n < 1024 * 1024 -> "${maxOf(1, n / 1024)} KB"
    n < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", n / 1048576.0)
    else -> String.format(Locale.US, "%.2f GB", n / 1073741824.0)
}

private fun stateText(f: FileItem): String = when (f.state) {
    FileState.WAITING -> "Đang chờ · " + fmtSize(f.size)
    FileState.RUNNING -> fmtSize(f.done) + " / " + fmtSize(f.size)
    FileState.DONE -> when {
        !f.outgoing -> "Đã lưu vào Thư viện · từ ${f.peerName}"
        f.peerId == Peer.PC -> "Đã gửi lên PC"
        f.relay.isEmpty() -> "Đang chuyển tới ${f.peerName}"
        else -> f.relay.entries.joinToString(" · ") { "${it.key}: ${it.value}" }
    }
    FileState.ERROR -> f.error
    FileState.CANCELED -> f.error.ifEmpty { "Đã hủy" }
}

/** Gửi ảnh, video cho PC hoặc điện thoại khác, và danh sách tệp đang chuyển (tab Kết nối PC). */
@Composable
fun PcFilesCard() {
    val ctx = LocalContext.current
    AppState.permTick // vẽ lại sau khi được cấp quyền
    var picked by remember { mutableStateOf(Peer.PC) }
    val options = Peer.options(PcBridge.peers, "files", all = true)
    // Máy đã chọn vừa rời mạng thì quay về PC.
    val to = if (options.any { it.first == picked }) picked else Peer.PC
    val toName = when (to) {
        Peer.PC -> "PC"
        Peer.ALL -> "mọi máy"
        else -> PcBridge.peers.first { it.id == to }.name
    }
    SCard("Chuyển ảnh, video", trailing = {
        if (PcFiles.items.any { !it.active }) {
            GText("Xóa danh sách", modifier = Modifier.tap { PcFiles.clearFinished() }, size = 10f, weight = FontWeight.SemiBold, maxLines = 1)
        }
    }) {
        GText("Gửi qua Wi-Fi, giữ nguyên chất lượng gốc. Ảnh, video máy khác gửi tới tự lưu vào Thư viện, thư mục GlassAgent.", size = 10f, alpha = 0.7f)
        if (options.size > 1) SelectBox(to, options, { picked = it }, Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GBtn(
                if (to == Peer.PC) "Gửi ảnh, video lên PC" else "Gửi ảnh, video",
                { Pickers.pickMedia { uris -> PcFiles.send(ctx, uris, to, toName) } },
                Modifier.weight(1.25f), enabled = PcBridge.connected, warm = true, size = 10.5f, v = 7.dp,
            )
            GBtn(
                "Chọn tới ${PcFiles.MAX_SEND} tệp",
                { Pickers.pickManyMedia { uris -> PcFiles.send(ctx, uris, to, toName) } },
                Modifier.weight(1f), enabled = PcBridge.connected, size = 10.5f, v = 7.dp,
            )
        }
        GText("Lưới ảnh của Android chỉ cho chọn khoảng 100 tệp. Muốn gửi nhiều hơn thì dùng nút bên phải, mở album rồi bấm Chọn tất cả.", size = 9.5f, alpha = 0.6f)
        if (PcFiles.notice.isNotEmpty()) GText(PcFiles.notice, size = 10.5f, sub = true)
        if (MediaSaver.needsPermission(ctx)) {
            GBtn("Cấp quyền lưu ảnh", { Perms.ask?.invoke(Manifest.permission.WRITE_EXTERNAL_STORAGE) {} }, Modifier.fillMaxWidth(), size = 10.5f, v = 7.dp)
        }
        val left = PcFiles.items.count { it.active }
        if (left > 1) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                GText("Còn $left tệp đang chuyển", modifier = Modifier.weight(1f), size = 11f, weight = FontWeight.SemiBold, maxLines = 1)
                GBtn("Hủy tất cả", { PcFiles.cancelAll() }, size = 10f, h = 10.dp, v = 4.dp)
            }
        }
        displayOrder(PcFiles.items).take(SHOWN).forEach { FileRow(it) }
        if (PcFiles.items.size > SHOWN) GText("và ${PcFiles.items.size - SHOWN} tệp khác", size = 9.5f, alpha = 0.6f)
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
