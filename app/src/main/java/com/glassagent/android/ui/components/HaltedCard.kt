package com.glassagent.android.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.Halted
import com.glassagent.android.data.AppState
import com.glassagent.android.ui.Pickers
import com.glassagent.android.ui.lumi.Lumi
import com.glassagent.android.ui.lumi.LumiMood
import com.glassagent.android.ui.theme.LocalGlass
import kotlinx.coroutines.delay

/** Hướng dẫn bật lại quyền Trợ năng khi Agent bị dở việc hoặc chưa bắt đầu được. */
@Composable
fun HaltedCard(h: Halted) {
    val ctx = LocalContext.current
    AppState.permTick // vẽ lại khi người dùng từ Cài đặt quay về
    HaltedContent(h, a11y = AgentRuntime.ready(ctx) == null, battery = batteryOk(ctx), overlay = AgentRuntime.overlayOk(ctx))
}

@Composable
internal fun HaltedContent(h: Halted, a11y: Boolean, battery: Boolean, overlay: Boolean) {
    val ctx = LocalContext.current
    val p = LocalGlass.current
    val ready = a11y && overlay
    var was by remember { mutableStateOf(ready) }
    var mood by remember { mutableStateOf(if (ready) LumiMood.HAPPY else LumiMood.ASK) }
    LaunchedEffect(ready) {
        if (ready && !was) {
            mood = LumiMood.RESUME
            delay(850)
        }
        was = ready
        mood = if (ready) LumiMood.HAPPY else LumiMood.ASK
    }
    val panel = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().glassPanel(panel).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Lumi(56.dp, p.light, mood = mood)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                GText(if (ready) "Đã đủ quyền" else if (h.wasRunning) "Agent đã tạm dừng an toàn" else "Agent cần thêm quyền để bắt đầu", size = 13f, weight = FontWeight.Bold, lineHeight = 18f)
                GText(
                    when {
                        ready && h.resumes -> "Agent đang chạy tiếp \"${h.label}\" từ bước ${h.step}."
                        ready -> "\"${h.label}\" đang chờ bạn cho chạy."
                        h.wasRunning -> "Android ${Build.VERSION.RELEASE} vừa thu hồi quyền Trợ năng khi đang làm \"${h.label}\"." +
                            if (h.resumes) " Bật lại trong 30 phút, Agent chạy tiếp từ bước ${h.step}." else ""
                        else -> "Yêu cầu \"${h.label}\" vẫn được giữ."
                    },
                    size = 11f, sub = true, lineHeight = 16.5f,
                )
            }
        }
        if (!ready) {
            Column(Modifier.fillMaxWidth().glassPanel(panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                GText("KIỂM TRA QUYỀN CẦN THIẾT", size = 10f, weight = FontWeight.Bold, color = p.label, maxLines = 1, spacing = 0.05f)
                Need("Dịch vụ Trợ năng", "Đọc cây giao diện để Agent bấm chính xác", a11y) { Pickers.openAccessibility() }
                Divider()
                Need("Pin nền: Không hạn chế", "Tránh hệ thống đóng Mini-Bar và cầu nối LAN", battery) { openBatterySettings(ctx) }
                Divider()
                Need("Hiển thị trên ứng dụng khác", "Cho phép nổi bong bóng Lumi và Mini-Bar", overlay) { Pickers.requestOverlay() }
            }
        }
        Column(Modifier.fillMaxWidth().glassPanel(panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!a11y) {
                GText("Cách bật lại nhanh", size = 12.5f, weight = FontWeight.Bold)
                GText("1. Bấm nút bên dưới. Nếu chưa thấy GlassAgent, mở mục Ứng dụng đã tải xuống.", size = 11f, lineHeight = 16.5f)
                GText("2. Chọn GlassAgent và bật Sử dụng GlassAgent.", size = 11f, lineHeight = 16.5f)
                if (Build.VERSION.SDK_INT >= 33) {
                    GText("Nếu công tắc bị mờ: vào Cài đặt, Ứng dụng, GlassAgent, bấm ba chấm ở góc trên rồi chọn Cho phép chế độ cài đặt bị hạn chế.", size = 10f, sub = true, lineHeight = 15f)
                }
                GText("Tầng Đỏ luôn khóa cứng mật khẩu, OTP và giao dịch ngân hàng.", size = 10f, sub = true, lineHeight = 15f)
                GBtn("Mở đúng trang Cài đặt Trợ năng", { Pickers.openAccessibility() }, Modifier.fillMaxWidth(), warm = true, size = 11.5f, weight = FontWeight.Bold, v = 9.dp)
            } else if (!overlay) {
                GBtn("Cho phép hiển thị trên ứng dụng khác", { Pickers.requestOverlay() }, Modifier.fillMaxWidth(), warm = true, size = 11.5f, weight = FontWeight.Bold, v = 9.dp)
            } else if (h.retry != null && !h.resumes) {
                GBtn(if (h.wasRunning) "Chạy lại việc này" else "Bắt đầu", { h.retry.invoke() }, Modifier.fillMaxWidth(), warm = true, size = 11.5f, weight = FontWeight.Bold, v = 9.dp)
            }
            GBtn(if (ready) "Đóng" else "Để sau", { AgentRuntime.halted.value = null }, Modifier.fillMaxWidth(), size = 11f, v = 7.dp)
        }
    }
}

@Composable
private fun Need(name: String, why: String, ok: Boolean, onFix: () -> Unit) {
    val p = LocalGlass.current
    val base = if (ok) Color(0xFF10B981) else Color(0xFFF59E0B)
    val ink = if (ok) (if (p.light) Color(0xFF047857) else Color(0xFF6EE7B7)) else (if (p.light) Color(0xFFB45309) else Color(0xFFFCD34D))
    val pill = RoundedCornerShape(10.dp)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            GText(name, size = 11.5f, weight = FontWeight.SemiBold)
            GText(why, size = 10f, sub = true, lineHeight = 14f)
        }
        Box(Modifier.background(base.copy(alpha = 0.16f), pill).border(1.dp, base.copy(alpha = 0.45f), pill).clip(pill).tap { if (!ok) onFix() }.padding(horizontal = 10.dp, vertical = 6.dp)) {
            GText(if (ok) "Đang bật" else "Đã tắt · Bật", size = 10f, weight = FontWeight.SemiBold, color = ink, maxLines = 1)
        }
    }
}
