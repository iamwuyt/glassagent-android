package com.glassagent.android.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.bridge.Peer
import com.glassagent.android.bridge.RemoteCommand

/** Ra lệnh cho PC hoặc điện thoại khác chạy, và xem kết quả máy đó báo về. */
@Composable
fun RemoteCommandCard() {
    var picked by remember { mutableStateOf(Peer.PC) }
    var text by remember { mutableStateOf("") }
    var skill by remember { mutableStateOf("") }
    val options = Peer.options(PcBridge.peers, "agent", all = true)
    val to = if (options.any { it.first == picked }) picked else Peer.PC
    val hasSkills = PcBridge.peers.any { it.id == to && it.can("skills") }
    LaunchedEffect(to, hasSkills) {
        skill = ""
        if (hasSkills) PcBridge.askSkills(to)
    }
    SCard("Ra lệnh cho máy khác", trailing = {
        if (PcBridge.commands.any { it.final || it.state == RemoteCommand.SENT }) {
            GText("Xóa danh sách", modifier = Modifier.tap { PcBridge.clearCommands() }, size = 10f, weight = FontWeight.SemiBold, maxLines = 1)
        }
    }) {
        GText("Máy được chọn tự chạy Agent của nó rồi báo kết quả về đây. Các điện thoại nối với nhau qua PC nên PC cần đang mở.", size = 10f, alpha = 0.7f)
        if (options.size > 1) SelectBox(to, options, { picked = it }, Modifier.fillMaxWidth())
        GlassField(text, { text = it }, "Ví dụ: mở YouTube tìm nhạc thư giãn", Modifier.fillMaxWidth())
        GBtn("Gửi lệnh", {
            if (PcBridge.command(to, text.trim())) text = ""
        }, Modifier.fillMaxWidth(), enabled = PcBridge.connected && text.isNotBlank(), warm = true, size = 10.5f, v = 7.dp)
        val skills = if (hasSkills) PcBridge.remoteSkills[to].orEmpty() else emptyList()
        if (skills.isNotEmpty()) {
            SelectBox(skill, listOf("" to "Chọn Kĩ Năng của máy đó") + skills.map { it.id to it.name }, { skill = it }, Modifier.fillMaxWidth())
            val s = skills.firstOrNull { it.id == skill }
            GBtn("Chạy Kĩ Năng", { if (s != null) PcBridge.command(to, "", skillId = s.id, label = s.name) },
                Modifier.fillMaxWidth(), enabled = PcBridge.connected && s != null, size = 10.5f, v = 7.dp)
        }
        PcBridge.commands.forEach { c ->
            GText("${c.peerName} · ${c.text}", size = 10.5f, weight = FontWeight.SemiBold, maxLines = 1)
            GText(c.label, size = 10f, alpha = 0.85f, color = if (c.state == "error" || c.state == "rejected") RoseC else null, maxLines = 8)
        }
    }
}
