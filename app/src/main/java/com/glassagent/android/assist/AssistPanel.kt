package com.glassagent.android.assist

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.glassagent.android.ui.components.GText
import com.glassagent.android.ui.components.LocalAskCard
import com.glassagent.android.ui.components.MainBtn
import com.glassagent.android.ui.components.arrowUp
import com.glassagent.android.ui.components.tap
import com.glassagent.android.ui.lumi.Lumi
import com.glassagent.android.ui.lumi.LumiMood
import com.glassagent.android.ui.theme.Inter
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.Orange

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
                size = 12f, sub = true, maxLines = 1,
            )
            if (Assistant.heard.isNotEmpty()) {
                GText(Assistant.heard, size = 15f, weight = FontWeight.SemiBold, align = TextAlign.Center, maxLines = 4)
            }
            if (Assistant.reply.isNotEmpty()) {
                Box(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                    GText(Assistant.reply, size = 13f, align = TextAlign.Center, lineHeight = 19f)
                }
            }
            LocalAskCard()
            Assistant.fix?.let { f ->
                MainBtn(
                    when (f) {
                        Assistant.Fix.MIC -> "Mở quyền micro"
                        Assistant.Fix.ACCESSIBILITY -> "Mở Trợ năng"
                        Assistant.Fix.OVERLAY -> "Mở quyền hiển thị"
                        Assistant.Fix.KEY -> "Thêm API Key"
                    },
                    { onFix(f) },
                )
            }
            Orb(onOrb)
            TypeBar(typed, { typed = it }) {
                if (typed.isNotBlank() && Assistant.phase != Assistant.Phase.THINKING) {
                    onSubmit(typed)
                    typed = ""
                }
            }
        }
    }
}

/** Ô gõ thay cho nói: viên thuốc viền mảnh, mũi tên giữa vòng Lumi, như thanh nhập của app. */
@Composable
private fun TypeBar(text: String, onChange: (String) -> Unit, onSend: () -> Unit) {
    val p = LocalGlass.current
    val pill = RoundedCornerShape(50)
    Row(
        Modifier.fillMaxWidth().height(50.dp).clip(pill).background(p.fieldFill).border(1.dp, p.fieldBorder, pill).padding(start = 16.dp, end = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) GText("Hoặc gõ yêu cầu", size = 13f, sub = true, maxLines = 1)
            BasicTextField(
                text, onChange, Modifier.fillMaxWidth(), singleLine = true,
                textStyle = TextStyle(color = p.text, fontSize = 13.sp, fontFamily = Inter), cursorBrush = SolidColor(Orange),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { onSend() }),
            )
        }
        Box(Modifier.size(42.dp).clip(CircleShape).semantics { contentDescription = "Gửi" }.tap(onSend), contentAlignment = Alignment.Center) {
            Lumi(42.dp, p.light, eyes = false)
            Canvas(Modifier.size(11.dp)) { arrowUp(p.text) }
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
        if (!listening) GText(label, size = 13f, sub = true, weight = FontWeight.Medium, maxLines = 1)
    }
}
