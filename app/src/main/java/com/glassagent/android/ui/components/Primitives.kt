package com.glassagent.android.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.glassagent.android.ui.lumi.OrangeDeep
import com.glassagent.android.ui.theme.Inter
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.Orange

@Composable
fun Modifier.tap(onClick: () -> Unit): Modifier =
    this.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)

@Composable
fun GText(
    text: String,
    modifier: Modifier = Modifier,
    size: Float = 12f,
    weight: FontWeight = FontWeight.Normal,
    sub: Boolean = false,
    color: Color? = null,
    maxLines: Int = Int.MAX_VALUE,
    align: TextAlign? = null,
    mono: Boolean = false,
    lineHeight: Float = 0f,
    spacing: Float = 0f,
    alpha: Float = 1f,
) = GText(
    AnnotatedString(text), modifier, size, weight, sub, color, maxLines, align, mono, lineHeight, spacing, alpha,
)

@Composable
fun GText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    size: Float = 12f,
    weight: FontWeight = FontWeight.Normal,
    sub: Boolean = false,
    color: Color? = null,
    maxLines: Int = Int.MAX_VALUE,
    align: TextAlign? = null,
    mono: Boolean = false,
    lineHeight: Float = 0f,
    spacing: Float = 0f,
    alpha: Float = 1f,
) {
    val p = LocalGlass.current
    val base = color ?: if (sub) p.sub else p.text
    val c = if (alpha < 1f) base.copy(alpha = base.alpha * alpha) else base
    val shadow = if (p.shadowText) Shadow(Color(0x7A000000), Offset(0f, 1f), 4f) else null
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
            fontFamily = if (mono) FontFamily.Monospace else Inter,
            shadow = shadow,
            letterSpacing = if (spacing != 0f) spacing.em else androidx.compose.ui.unit.TextUnit.Unspecified,
            lineHeight = if (lineHeight > 0f) lineHeight.sp else androidx.compose.ui.unit.TextUnit.Unspecified,
        ),
    )
}

/** Nút kính chuẩn của maket (.glass-btn); warm = biến thể cam (.gb-warm, .gb-sky, .gb-emerald...). */
@Composable
fun GBtn(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    warm: Boolean = false,
    enabled: Boolean = true,
    size: Float = 12f,
    weight: FontWeight = FontWeight.SemiBold,
    shape: Shape = RoundedCornerShape(12.dp),
    h: Dp = 12.dp,
    v: Dp = 8.dp,
    textColor: Color? = null,
) {
    val p = LocalGlass.current
    val fill = if (warm) p.warmFill else p.btnFill
    val bd = if (warm) p.warmBorder else p.btnBorder
    val tc = textColor ?: if (warm) p.warmText else p.btnText
    Box(
        modifier.alpha(if (enabled) 1f else 0.45f)
            .background(fill, shape).border(1.dp, bd, shape).clip(shape)
            .drawBehind { drawLine(p.highlight, Offset(this.size.height * 0.35f, 1f), Offset(this.size.width - this.size.height * 0.35f, 1f), 1.5f) }
            .tap { if (enabled) onClick() }
            .padding(horizontal = h, vertical = v),
        contentAlignment = Alignment.Center,
    ) {
        GText(text, size = size, weight = weight, color = tc, maxLines = 1, align = TextAlign.Center)
    }
}

@Composable
fun GlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    fontSize: Float = 11f,
) {
    GBtn(text, onClick, modifier, warm = primary, enabled = enabled, size = fontSize, v = 7.dp)
}

/** Nút chính của trang: viên thuốc cam đặc, mỗi trang chỉ một nút. */
@Composable
fun MainBtn(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f).clip(shape).background(OrangeDeep, shape).tap { if (enabled) onClick() }.padding(vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) { GText(text, size = 15f, weight = FontWeight.SemiBold, color = Color.White, maxLines = 1) }
}

/** Nút phụ đi cùng [MainBtn]: chỉ có chữ, không khung. */
@Composable
fun QuietBtn(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(modifier.alpha(if (enabled) 1f else 0.4f).clip(RoundedCornerShape(50)).tap { if (enabled) onClick() }.padding(horizontal = 8.dp, vertical = 11.dp), contentAlignment = Alignment.Center) {
        GText(text, size = 14f, sub = true, weight = FontWeight.Medium, maxLines = 1, align = TextAlign.Center)
    }
}

/** Nền của thẻ hỏi và thẻ lỗi: một khung duy nhất, viền mảnh. */
@Composable
fun Modifier.askSurface(): Modifier {
    val light = LocalGlass.current.light
    val shape = RoundedCornerShape(24.dp)
    return fillMaxWidth().clip(shape).background(if (light) Color(0xFCFFFFFF) else Color(0xF7101726)).border(1.dp, if (light) Color(0x1A0F172A) else Color(0x24FFFFFF), shape)
        .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 8.dp)
}

/** Nút lựa chọn: đang chọn = nút cam, chưa chọn = viền mờ (.border bg-white/8). */
@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OptionBtn(text, selected, onClick, modifier)
}

@Composable
fun OptionBtn(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Float = 10.5f,
    shape: Shape = RoundedCornerShape(12.dp),
    v: Dp = 6.dp,
) {
    val p = LocalGlass.current
    if (selected) {
        GBtn(text, onClick, modifier, warm = true, size = size, shape = shape, h = 8.dp, v = v)
    } else {
        Box(
            modifier.background(p.unselFill, shape).border(1.dp, p.unselBorder, shape).clip(shape).tap(onClick)
                .padding(horizontal = 8.dp, vertical = v),
            contentAlignment = Alignment.Center,
        ) { GText(text, size = size, weight = FontWeight.SemiBold, color = p.unselText, maxLines = 1, align = TextAlign.Center) }
    }
}

/** Công tắc 36x20 của maket: tắt xám, bật gradient cam có quầng sáng, núm trắng 16. */
@Composable
fun GSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val x by animateDpAsState(if (checked) 16.dp else 0.dp, spring(dampingRatio = 0.6f, stiffness = 500f), label = "sw")
    val track = if (checked) {
        Modifier.background(Brush.linearGradient(listOf(Color(0xFFFB923C), Color(0xFFEA580C))), CircleShape)
    } else {
        Modifier.background(Color(0x59949FB8), CircleShape)
    }
    Box(Modifier.size(36.dp, 20.dp).then(track).clip(CircleShape).tap { onChange(!checked) }.padding(2.dp)) {
        Box(Modifier.offset(x = x).size(16.dp).clip(CircleShape).background(Color.White))
    }
}

/** Dòng công tắc: chữ 11.5 đậm vừa bên trái, công tắc bên phải. */
@Composable
fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        GText(label, modifier = Modifier.weight(1f).padding(end = 10.dp), size = 13.5f, maxLines = 2)
        GSwitch(checked, onChange)
    }
}

/** Giữ lại cho các màn hình cũ: dòng tích chọn dùng công tắc của maket. */
@Composable
fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        GText(label, modifier = Modifier.weight(1f).padding(end = 10.dp), size = 13.5f, maxLines = 2)
        if (trailing != null) trailing()
        GSwitch(checked, onChange)
    }
}

/** Tiêu đề mục trong thẻ: 10px đậm, chữ hoa, màu cam nhạt. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    val p = LocalGlass.current
    GText(text.uppercase(), modifier = modifier.padding(top = 4.dp, bottom = 2.dp), size = 10f, weight = FontWeight.Bold, color = p.label, maxLines = 1, spacing = 0.05f)
}

@Composable
fun Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        GText(label, modifier = Modifier.weight(1f), size = 13.5f, maxLines = 1)
        SmallRound("−", onMinus)
        GText(value, modifier = Modifier.width(62.dp), size = 13f, weight = FontWeight.SemiBold, align = TextAlign.Center, maxLines = 1)
        SmallRound("+", onPlus)
    }
}

@Composable
fun SmallRound(symbol: String, onClick: () -> Unit) {
    val p = LocalGlass.current
    Box(
        Modifier.size(28.dp).clip(CircleShape).background(p.unselFill).border(1.dp, p.unselBorder, CircleShape).tap(onClick),
        contentAlignment = Alignment.Center,
    ) { GText(symbol, size = 13f, weight = FontWeight.Bold, color = p.unselText, maxLines = 1) }
}

/** Ô nhập một dòng hoặc nhiều dòng. */
@Composable
fun GlassField(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    singleLine: Boolean = true,
    mono: Boolean = false,
    number: Boolean = false,
) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(11.dp)
    Box(
        modifier.clip(shape).background(p.fieldFill, shape).border(1.dp, p.fieldBorder, shape).padding(horizontal = 11.dp, vertical = 9.dp),
        contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
    ) {
        if (value.isEmpty()) GText(hint, size = 13f, color = p.text.copy(alpha = 0.5f), maxLines = if (singleLine) 1 else Int.MAX_VALUE)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = singleLine,
            keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
            textStyle = TextStyle(
                color = p.text, fontSize = 13.sp,
                fontFamily = if (mono) FontFamily.Monospace else Inter,
            ),
            cursorBrush = SolidColor(Orange),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Thẻ trong Cài đặt: bo 16, viền mờ, đệm 10, các mục cách nhau 10. */
@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(p.cardFill, shape).border(1.dp, p.cardBorder, shape).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

/** Một nhóm trong trang Cài đặt: tên nhóm nhỏ và phần bên phải tùy chọn, không đóng khung. [title] rỗng thì không có tên. */
@Composable
fun SCard(title: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (title.isNotEmpty() || trailing != null) Row(verticalAlignment = Alignment.CenterVertically) {
            GText(title, modifier = Modifier.weight(1f), size = 12.5f, weight = FontWeight.SemiBold, sub = true, maxLines = 1)
            if (trailing != null) trailing()
        }
        content()
    }
}

/** Phần ít dùng, gập lại sau một dòng. */
@Composable
fun Fold(title: String, content: @Composable () -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().tap { open = !open }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            GText(title, Modifier.weight(1f), size = 13.5f, weight = FontWeight.Medium, maxLines = 1)
            FoldGlyph(open)
        }
        if (open) content()
    }
}

@Composable
fun Divider() {
    val p = LocalGlass.current
    Box(Modifier.fillMaxWidth().height(1.dp).background(p.divider))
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
