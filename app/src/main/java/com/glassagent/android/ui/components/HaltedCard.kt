package com.glassagent.android.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    var dim by remember { mutableStateOf(false) }
    Column(Modifier.padding(vertical = 6.dp).askSurface(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Lumi(44.dp, p.light, mood = mood)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                GText(if (ready) "Đã đủ quyền" else if (h.wasRunning) "Agent đã tạm dừng" else "Agent cần thêm quyền", size = 16f, weight = FontWeight.SemiBold, lineHeight = 22f)
                GText(
                    when {
                        ready && h.resumes -> "Đang chạy tiếp \"${h.label}\" từ bước ${h.step}."
                        ready -> "\"${h.label}\" đang chờ bạn cho chạy."
                        h.wasRunning && h.resumes -> "Android vừa tắt quyền Trợ năng. Bật lại trong 30 phút là chạy tiếp từ bước ${h.step}."
                        h.wasRunning -> "Android vừa tắt quyền Trợ năng."
                        else -> "Yêu cầu \"${h.label}\" vẫn được giữ."
                    },
                    size = 14f, sub = true, lineHeight = 20f,
                )
            }
        }
        if (!ready) {
            Column {
                Need("Trợ năng", a11y) { Pickers.openAccessibility() }
                Need("Hiện trên app khác", overlay) { Pickers.requestOverlay() }
                Need("Chạy nền", battery) { openBatterySettings(ctx) }
            }
        }
        if (!a11y) {
            GText("Trong trang mở ra, chọn GlassAgent rồi bật.", size = 14f, lineHeight = 20f)
            if (dim) GText("Vào Cài đặt, Ứng dụng, GlassAgent, bấm ba chấm ở góc trên rồi chọn Cho phép chế độ cài đặt bị hạn chế.", size = 14f, sub = true, lineHeight = 20f)
            MainBtn("Mở trang Trợ năng", { Pickers.openAccessibility() })
        } else if (!overlay) {
            MainBtn("Cho hiện trên app khác", { Pickers.requestOverlay() })
        } else if (h.retry != null && !h.resumes) {
            MainBtn(if (h.wasRunning) "Chạy lại việc này" else "Bắt đầu", { h.retry.invoke() })
        }
        Row(Modifier.fillMaxWidth()) {
            if (!a11y && !dim && Build.VERSION.SDK_INT >= 33) QuietBtn("Công tắc bị mờ?", { dim = true }, Modifier.weight(1f))
            QuietBtn(if (ready) "Đóng" else "Để sau", { AgentRuntime.halted.value = null }, Modifier.weight(1f))
        }
    }
}

/** Một quyền: chấm màu và tên; đang tắt thì cả dòng là nút bật. */
@Composable
private fun Need(name: String, ok: Boolean, onFix: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().tap { if (!ok) onFix() }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(8.dp).background(if (ok) Color(0xFF10B981) else Color(0xFFF59E0B), CircleShape))
        GText(name, Modifier.weight(1f), size = 15f)
        GText(if (ok) "Đang bật" else "Bật", size = 14f, sub = ok, weight = if (ok) FontWeight.Normal else FontWeight.SemiBold, maxLines = 1)
    }
}
