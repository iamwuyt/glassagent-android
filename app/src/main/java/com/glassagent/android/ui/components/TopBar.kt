package com.glassagent.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.data.AppState
import com.glassagent.android.sound.Sounds
import com.glassagent.android.ui.lumi.Lumi
import com.glassagent.android.ui.lumi.rememberLumiMood
import com.glassagent.android.ui.lumi.tourSpot
import com.glassagent.android.ui.theme.LocalGlass
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
private fun WhisperButton(label: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(38.dp).clip(CircleShape).semantics { contentDescription = label }.tap(onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

private fun DrawScope.hamburger(c: Color) {
    val w = size.width
    val h = size.height
    val sw = 1.6.dp.toPx()
    drawLine(c, Offset(w * 0.12f, h * 0.25f), Offset(w * 0.88f, h * 0.25f), sw, StrokeCap.Round)
    drawLine(c, Offset(w * 0.12f, h * 0.50f), Offset(w * 0.66f, h * 0.50f), sw, StrokeCap.Round)
    drawLine(c, Offset(w * 0.12f, h * 0.75f), Offset(w * 0.88f, h * 0.75f), sw, StrokeCap.Round)
}

private fun DrawScope.gear(c: Color) {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val r = size.width / 2f
    val sw = 1.4.dp.toPx()
    for (i in 0 until 8) {
        val a = i * PI / 4.0
        drawLine(
            c,
            Offset(cx + (r * 0.70f * cos(a)).toFloat(), cy + (r * 0.70f * sin(a)).toFloat()),
            Offset(cx + (r * 0.98f * cos(a)).toFloat(), cy + (r * 0.98f * sin(a)).toFloat()),
            sw, StrokeCap.Round,
        )
    }
    drawCircle(c, r * 0.62f, Offset(cx, cy), style = Stroke(sw))
    drawCircle(c, r * 0.22f, Offset(cx, cy), style = Stroke(sw))
}

/** Mũi tên nhỏ cạnh tên chế độ, vẽ tay vì phông chữ không có ký tự này. */
private fun DrawScope.caret(c: Color) = drawPath(
    Path().apply {
        moveTo(0f, 0f)
        lineTo(size.width, 0f)
        lineTo(size.width / 2, size.height)
        close()
    },
    c,
)

private fun DrawScope.plus(c: Color) {
    val sw = 1.6.dp.toPx()
    drawLine(c, Offset(size.width / 2, size.height * 0.08f), Offset(size.width / 2, size.height * 0.92f), sw, StrokeCap.Round)
    drawLine(c, Offset(size.width * 0.08f, size.height / 2), Offset(size.width * 0.92f, size.height / 2), sw, StrokeCap.Round)
}

/** Thanh đầu: Lịch sử và chế độ đang dùng bên trái, cuộc trò chuyện mới và Cài đặt bên phải. */
@Composable
fun TopBar() {
    val p = LocalGlass.current
    fun closeMenus() {
        AppState.modeMenuOpen = false
        AppState.plusMenuOpen = false
    }
    Row(
        Modifier.fillMaxWidth().height(48.dp)
            .drawBehind { drawLine(p.onWp.copy(alpha = 0.10f), Offset(16.dp.toPx(), size.height), Offset(size.width - 16.dp.toPx(), size.height), 1.dp.toPx()) }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WhisperButton("Lịch sử", { closeMenus(); AppState.drawerOpen = true; Sounds.sfx("glass_slide") }) { Canvas(Modifier.size(14.dp)) { hamburger(p.onWp.copy(alpha = 0.75f)) } }
        if (AppState.currentMessages().isNotEmpty()) {
            Lumi(24.dp, p.wpLight, Modifier.padding(start = 2.dp), mood = rememberLumiMood())
        }
        Row(
            Modifier.tourSpot("mode").clip(RoundedCornerShape(10.dp)).tap {
                AppState.plusMenuOpen = false
                AppState.modeMenuOpen = !AppState.modeMenuOpen
            }.padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GText(AppState.mode.label, modifier = Modifier.padding(end = 5.dp), size = 14f, weight = FontWeight.SemiBold, color = p.onWp, maxLines = 1)
            Canvas(Modifier.size(8.dp, 6.dp)) { caret(p.onWp.copy(alpha = 0.6f)) }
        }
        Spacer(Modifier.weight(1f))
        WhisperButton("Cuộc trò chuyện mới", { closeMenus(); AppState.newSession() }) { Canvas(Modifier.size(11.dp)) { plus(p.onWp.copy(alpha = 0.75f)) } }
        Box(Modifier.tourSpot("settings")) { WhisperButton("Cài đặt", { closeMenus(); AppState.settingsOpen = true; Sounds.sfx("glass_slide") }) { Canvas(Modifier.size(14.dp)) { gear(p.onWp.copy(alpha = 0.75f)) } } }
    }
}
