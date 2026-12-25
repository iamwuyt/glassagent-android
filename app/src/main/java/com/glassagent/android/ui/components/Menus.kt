package com.glassagent.android.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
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

/** Dòng menu: chấm màu và tên; dòng đang chọn có nền xám nhạt, không viền. */
@Composable
fun MenuItem(title: String, selected: Boolean = false, dot: Color, onClick: () -> Unit) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (selected) p.chip else Color.Transparent).tap(onClick).padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Dot(dot, 8)
        GText(title, size = 14f, weight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
    }
}
