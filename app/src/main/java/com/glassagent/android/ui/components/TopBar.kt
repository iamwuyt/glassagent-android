package com.glassagent.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.data.AppState
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.modeDot
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun WhisperButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    val p = LocalGlass.current
    Box(
        Modifier.size(34.dp).background(p.whisperFill, CircleShape).border(1.dp, p.whisperBorder, CircleShape).clip(CircleShape).tap(onClick),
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

@Composable
fun TopBar() {
    val p = LocalGlass.current
    Box(Modifier.fillMaxWidth().height(44.dp).padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 4.dp)) {
        Box(Modifier.align(Alignment.CenterStart)) {
            WhisperButton({
                AppState.modeMenuOpen = false
                AppState.plusMenuOpen = false
                AppState.drawerOpen = true
            }) { Canvas(Modifier.size(15.dp)) { hamburger(p.text) } }
        }
        Box(Modifier.align(Alignment.Center)) {
            val pill = RoundedCornerShape(50)
            Row(
                Modifier.background(p.btnFill, pill).border(1.dp, p.btnBorder, pill).clip(pill).tap {
                    AppState.plusMenuOpen = false
                    AppState.modeMenuOpen = !AppState.modeMenuOpen
                }.padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Dot(modeDot(AppState.mode), 8)
                GText(AppState.mode.label, modifier = Modifier.padding(start = 6.dp, end = 6.dp), size = 11.5f, weight = FontWeight.SemiBold, color = p.btnText, maxLines = 1)
                GText("▾", size = 12f, color = p.btnText, maxLines = 1)
            }
        }
        Box(Modifier.align(Alignment.CenterEnd)) {
            WhisperButton({
                AppState.modeMenuOpen = false
                AppState.plusMenuOpen = false
                AppState.settingsOpen = true
            }) { Canvas(Modifier.size(15.dp)) { gear(p.text) } }
        }
    }
}
