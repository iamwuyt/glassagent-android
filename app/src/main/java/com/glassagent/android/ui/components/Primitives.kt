package com.glassagent.android.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.Orange
import com.glassagent.android.ui.theme.OrangeDark
import com.glassagent.android.ui.theme.OrangeLight
import kotlinx.coroutines.launch

@Composable
fun Modifier.tap(onClick: () -> Unit): Modifier =
    this.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)

@Composable
fun GText(
    text: String,
    modifier: Modifier = Modifier,
    size: Float = 13f,
    weight: FontWeight = FontWeight.Normal,
    sub: Boolean = false,
    color: Color? = null,
    maxLines: Int = Int.MAX_VALUE,
    align: TextAlign? = null,
    mono: Boolean = false,
    lineHeight: Float = 0f,
) {
    val p = LocalGlass.current
    val c = color ?: if (sub) p.sub else p.text
    val shadow = if (p.liquid && !p.light) Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 1f), 4f) else null
    BasicText(
        text = text,
        modifier = modifier,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(
            color = c,
            fontSize = size.sp,
            fontWeight = weight,
            textAlign = align ?: TextAlign.Unspecified,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            shadow = shadow,
            lineHeight = if (lineHeight > 0f) lineHeight.sp else androidx.compose.ui.unit.TextUnit.Unspecified,
        ),
    )
}

@Composable
fun GlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    fontSize: Float = 12f,
) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(50)
    val sheen = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val bg: Modifier = if (primary) {
        Modifier.background(Brush.linearGradient(listOf(OrangeLight, Orange, OrangeDark)), shape)
    } else {
        Modifier.background(p.chip, shape).border(1.dp, p.border, shape)
    }
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .then(bg)
            .clip(shape)
            .drawWithContent {
                drawContent()
                val f = sheen.value
                if (f > 0f && f < 1f) {
                    val x = -size.width * 0.4f + f * size.width * 1.8f
                    drawRect(
                        brush = Brush.horizontalGradient(
                            listOf(Color.Transparent, Color.White.copy(alpha = 0.38f), Color.Transparent),
                            startX = x, endX = x + size.width * 0.4f,
                        )
                    )
                }
            }
            .tap {
                if (enabled) {
                    scope.launch {
                        sheen.snapTo(0f)
                        sheen.animateTo(1f, tween(320))
                    }
                    onClick()
                }
            }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        GText(text, size = fontSize, weight = FontWeight.SemiBold, color = if (primary) Color.White else null, maxLines = 1)
    }
}

@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(50)
    val bg = if (selected) Modifier.background(Brush.linearGradient(listOf(OrangeLight, Orange, OrangeDark)), shape)
    else Modifier.background(p.chip, shape).border(1.dp, p.border, shape)
    Box(modifier.then(bg).clip(shape).tap(onClick).padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
        GText(text, size = 11.5f, weight = FontWeight.Medium, color = if (selected) Color.White else null, maxLines = 1)
    }
}

@Composable
fun GSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val p = LocalGlass.current
    val x by animateDpAsState(if (checked) 16.dp else 0.dp, tween(160), label = "sw")
    Box(
        Modifier.size(38.dp, 22.dp).clip(CircleShape)
            .background(if (checked) Orange else p.sub.copy(alpha = 0.35f))
            .tap { onChange(!checked) }.padding(3.dp)
    ) {
        Box(Modifier.offset(x = x).size(16.dp).clip(CircleShape).background(Color.White))
    }
}

/** Dòng công tắc gọn đúng 1 dòng. */
@Composable
fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        GText(label, modifier = Modifier.weight(1f).padding(end = 10.dp), size = 12.5f, maxLines = 1)
        GSwitch(checked, onChange)
    }
}

/** Dòng tích chọn gọn đúng 1 dòng. */
@Composable
fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, trailing: (@Composable () -> Unit)? = null) {
    val p = LocalGlass.current
    Row(Modifier.fillMaxWidth().tap { onChange(!checked) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(18.dp).clip(RoundedCornerShape(5.dp))
                .background(if (checked) Orange else Color.Transparent)
                .border(1.5.dp, if (checked) Orange else p.sub, RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                Canvas(Modifier.size(12.dp)) {
                    val path = Path().apply {
                        moveTo(size.width * 0.12f, size.height * 0.55f)
                        lineTo(size.width * 0.42f, size.height * 0.85f)
                        lineTo(size.width * 0.9f, size.height * 0.18f)
                    }
                    drawPath(path, Color.White, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round))
                }
            }
        }
        GText(label, modifier = Modifier.weight(1f).padding(start = 10.dp), size = 12.5f, maxLines = 1)
        if (trailing != null) trailing()
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    GText(text.uppercase(), modifier = modifier.padding(top = 12.dp, bottom = 4.dp), size = 10.5f, weight = FontWeight.SemiBold, sub = true, maxLines = 1)
}

@Composable
fun Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        GText(label, modifier = Modifier.weight(1f), size = 12.5f, maxLines = 1)
        SmallRound("-", onMinus)
        GText(value, modifier = Modifier.width(58.dp), size = 12.5f, weight = FontWeight.SemiBold, align = TextAlign.Center, maxLines = 1)
        SmallRound("+", onPlus)
    }
}

@Composable
fun SmallRound(symbol: String, onClick: () -> Unit) {
    val p = LocalGlass.current
    Box(
        Modifier.size(28.dp).clip(CircleShape).background(p.chip).border(1.dp, p.border, CircleShape).tap(onClick),
        contentAlignment = Alignment.Center,
    ) { GText(symbol, size = 15f, weight = FontWeight.Bold, maxLines = 1) }
}

@Composable
fun GlassField(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    singleLine: Boolean = true,
    mono: Boolean = false,
) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier.clip(shape).background(p.chip).border(1.dp, p.border, shape).padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) GText(hint, size = 12.5f, sub = true, maxLines = 1)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = singleLine,
            textStyle = TextStyle(
                color = p.text, fontSize = 12.5.sp,
                fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            ),
            cursorBrush = SolidColor(Orange),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(18.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(p.chip, shape).border(1.dp, p.border, shape).padding(12.dp)) { content() }
}

@Composable
fun Dot(color: Color = Orange, size: Int = 8) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(color))
}

@Composable
fun VSpace(h: Int) {
    Box(Modifier.height(h.dp))
}

@Composable
fun SpacedRow(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}
