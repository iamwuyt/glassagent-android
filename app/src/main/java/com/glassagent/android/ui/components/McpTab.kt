package com.glassagent.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.glassagent.android.mcp.McpException
import com.glassagent.android.mcp.McpHub
import com.glassagent.android.mcp.McpSafety
import com.glassagent.android.mcp.McpServer

/** Máy chủ MCP nối thẳng từ điện thoại, và các máy chủ đang nối trên máy tính. */
@Composable
fun McpTab() {
    var adding by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { McpHub.refresh() }
    if (adding) AddServer { adding = false } else MainBtn("Thêm máy chủ", { adding = true })
    val (pc, mine) = McpHub.servers.partition { it.onPc }
    if (McpHub.servers.isEmpty() && !adding) GText("Chưa nối máy chủ nào", size = 13.5f, sub = true)
    if (mine.isNotEmpty()) SCard("") { mine.forEach { ServerRow(it) } }
    if (pc.isNotEmpty()) SCard("Trên máy tính") { pc.forEach { ServerRow(it) } }
}

@Composable
private fun AddServer(onDone: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        GlassField(name, { name = it }, "Tên", Modifier.fillMaxWidth())
        GlassField(url, { url = it; wrong = "" }, "Địa chỉ https://", Modifier.fillMaxWidth(), mono = true)
        GlassField(token, { token = it }, "Mã truy cập, nếu có", Modifier.fillMaxWidth(), password = true, mono = true)
        if (wrong.isNotEmpty()) GText(wrong, size = 13f, color = RoseC)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            MainBtn("Kết nối", {
                try {
                    McpHub.add(name, url, token)
                    onDone()
                } catch (e: McpException) {
                    wrong = e.message.orEmpty()
                }
            }, enabled = url.isNotBlank())
            QuietBtn("Hủy", onDone)
        }
    }
}

@Composable
private fun ServerRow(s: McpServer) {
    var open by remember(s.name, s.onPc) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().tap { open = !open }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Dot(when (s.state) { "on", "idle" -> EmeraldC; "connecting" -> Color(0xFFF97316); "error" -> RoseC; else -> Color(0xFF94A3B8) }, 7)
        GText(s.name, Modifier.weight(1f), size = 15f, maxLines = 1)
        GText(if (s.state == "connecting") "Đang nối" else if (s.tools.isEmpty()) "" else "${s.tools.size} công cụ", size = 13f, sub = true, maxLines = 1)
        FoldGlyph(open)
    }
    if (s.error.isNotEmpty()) GText(s.error, size = 12.5f, sub = true)
    if (!open) return
    s.tools.forEach { t ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GText(t.name, Modifier.weight(1f), size = 13f, maxLines = 1)
            GText(when (t.tier) { McpSafety.GREEN -> "An toàn"; McpSafety.RED -> "Khóa"; else -> "Cần duyệt" }, size = 12.5f, sub = true, maxLines = 1)
        }
    }
    if (!s.onPc) GBtn("Xóa", { McpHub.remove(s.name) }, size = 12f, h = 12.dp, v = 6.dp, textColor = RoseC)
}
