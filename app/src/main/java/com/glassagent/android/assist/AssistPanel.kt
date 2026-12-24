package com.glassagent.android.assist

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.glassagent.android.ui.components.GBtn
import com.glassagent.android.ui.components.GText
import com.glassagent.android.ui.components.GlassField
import com.glassagent.android.ui.components.LocalAskCard
import com.glassagent.android.ui.components.tap
import com.glassagent.android.ui.lumi.Lumi
import com.glassagent.android.ui.lumi.LumiMood
import com.glassagent.android.ui.theme.LocalGlass

/** Khung trợ lý ở cuối màn hình: Lumi nghe, câu đang nói, câu trả lời và ô gõ chữ dự phòng. */
@Composable
fun AssistPanel(onOrb: () -> Unit, onSubmit: (String) -> Unit, onFix: (Assistant.Fix) -> Unit, onClose: () -> Unit) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(26.dp)
    var typed by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize().background(Color(0x4D020617)).tap(onClose)) {
        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(12.dp).fillMaxWidth()
                .clip(shape)
                // Khung nằm trên ứng dụng khác nên cần nền gần đặc để chữ luôn đọc được.
                .background(if (p.light) Color(0xF5FFFFFF) else Color(0xF20E1524))
                .border(1.dp, p.panelBorder, shape).tap { }.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GText(
                when (Assistant.phase) {
                    Assistant.Phase.LISTENING -> if (Assistant.toPc) "Nói việc cho máy tính" else "Đang nghe..."
                    Assistant.Phase.THINKING -> "Đang hiểu yêu cầu..."
                    Assistant.Phase.ASK -> "Lumi hỏi lại cho chắc"
                    Assistant.Phase.ANSWER -> "Chạm vào Lumi để nói tiếp"
                    Assistant.Phase.PROBLEM -> "Chưa thực hiện được"
                },
                size = 11f, weight = FontWeight.SemiBold, color = p.label, maxLines = 1,
            )
            if (Assistant.heard.isNotEmpty()) {
                GText(Assistant.heard, size = 15f, weight = FontWeight.SemiBold, align = TextAlign.Center, maxLines = 4)
            }
            if (Assistant.reply.isNotEmpty()) {
                Box(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                    GText(Assistant.reply, size = 13f, align = TextAlign.Center, lineHeight = 19f)
                }
            } else if (Assistant.heard.isEmpty() && Assistant.phase == Assistant.Phase.LISTENING) {
                GText(if (Assistant.toPc) "Ví dụ: \"Mở Chrome\", \"Khóa máy tính\"" else "Ví dụ: \"Đặt báo thức 6 giờ sáng\", \"Đọc thông báo\", \"Mở YouTube tìm nhạc Trịnh\"", size = 11f, sub = true, align = TextAlign.Center)
            }
            LocalAskCard()
            Assistant.fix?.let { f ->
                GBtn(
                    when (f) {
                        Assistant.Fix.MIC -> "Mở quyền micro"
                        Assistant.Fix.ACCESSIBILITY -> "Mở Trợ năng"
                        Assistant.Fix.OVERLAY -> "Mở quyền hiển thị"
                        Assistant.Fix.KEY -> "Thêm API Key"
                    },
                    { onFix(f) }, warm = true, size = 11.5f,
                )
            }
            Orb(onOrb)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GlassField(typed, { typed = it }, "Hoặc gõ yêu cầu...", Modifier.weight(1f))
                GBtn("Gửi", {
                    if (typed.isNotBlank() && Assistant.phase != Assistant.Phase.THINKING) {
                        onSubmit(typed)
                        typed = ""
                    }
                }, warm = true, size = 11f, v = 7.dp)
            }
        }
    }
}

/** Lumi thay cho nút nói: nghe thì hiện sóng âm, nghĩ thì đảo mắt, gặp lỗi thì hỏi. */
@Composable
private fun Orb(onTap: () -> Unit) {
    val phase = Assistant.phase
    val listening = phase == Assistant.Phase.LISTENING
    val thinking = phase == Assistant.Phase.THINKING
    val level by animateFloatAsState(if (listening) Assistant.level else 0f, tween(120), label = "level")
    val label = if (thinking) "Hủy" else if (listening) "Đang nghe" else "Nói"
    val mood = when (phase) {
        Assistant.Phase.LISTENING -> LumiMood.VOICE
        Assistant.Phase.THINKING -> LumiMood.THINK
        Assistant.Phase.PROBLEM, Assistant.Phase.ASK -> LumiMood.ASK
        Assistant.Phase.ANSWER -> null
    }
    Column(Modifier.semantics { contentDescription = label }.tap(onTap), horizontalAlignment = Alignment.CenterHorizontally) {
        Lumi(104.dp, LocalGlass.current.light, Modifier.graphicsLayer { scaleX = 1f + 0.12f * level; scaleY = scaleX }, mood)
        if (!listening) GText(label, size = 12f, weight = FontWeight.SemiBold, color = LocalGlass.current.label, maxLines = 1)
    }
}
