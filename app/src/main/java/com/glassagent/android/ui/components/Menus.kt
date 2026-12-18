package com.glassagent.android.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.glassagent.android.ui.theme.BackdropBlurSupported
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.glass

val SpringCurve = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** Thẻ kính có nền mờ thật (Android 12+); máy cũ hơn thì làm tối nhẹ phía sau kính lỏng thay cho hiệu ứng mờ. */
@Composable
fun Modifier.glassPanel(shape: androidx.compose.ui.graphics.Shape): Modifier {
    val p = LocalGlass.current
    val under = if (p.liquid && !p.light && !BackdropBlurSupported) this.background(Color(0x59060A14), shape) else this
    return under.glass(shape, blur = true)
}

/** Menu nổi dạng kính (glass-surface): dropFromTop hoặc bloom từ góc dưới trái. */
@Composable
fun PopMenu(
    visible: Boolean,
    origin: TransformOrigin,
    modifier: Modifier,
    width: Dp,
    durationMs: Int,
    content: @Composable ColumnScope.() -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(durationMs - 20)) + scaleIn(tween(durationMs, easing = SpringCurve), initialScale = 0.9f, transformOrigin = origin),
        exit = fadeOut(tween(110)) + scaleOut(tween(120), targetScale = 0.94f, transformOrigin = origin),
    ) {
        Column(Modifier.width(width).glassPanel(RoundedCornerShape(20.dp)).padding(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { content() }
    }
}

/** Dòng menu của maket: px 12, py 8, bo 16, tên 12 đậm, mô tả 10; dòng đang chọn là nút cam. */
@Composable
fun MenuItem(
    title: String,
    subtitle: String? = null,
    selected: Boolean = false,
    dot: Color? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(16.dp)
    val bg = if (selected) Modifier.background(p.warmFill, shape).border(1.dp, p.warmBorder, shape) else Modifier
    Row(
        Modifier.fillMaxWidth().then(bg).clip(shape).tap(onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) {
            Dot(dot, 8)
            Column(Modifier.weight(1f).padding(start = 8.dp)) { MenuTexts(title, subtitle, selected) }
        } else {
            Column(Modifier.weight(1f)) { MenuTexts(title, subtitle, selected) }
        }
        if (trailing != null) trailing()
    }
}

@Composable
private fun MenuTexts(title: String, subtitle: String?, selected: Boolean) {
    val p = LocalGlass.current
    val c = if (selected) p.warmText else p.text
    GText(title, size = 12f, weight = FontWeight.SemiBold, color = c, maxLines = 1)
    if (subtitle != null) GText(subtitle, size = 10f, color = c, alpha = 0.7f, maxLines = 1)
}
