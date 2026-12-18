package com.glassagent.android.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.glassagent.android.ui.theme.glass

val SpringCurve = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** Menu nổi dạng kính: dropFromTop (gốc trên giữa) hoặc bloomFromBottomLeft (gốc dưới trái). */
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
        enter = fadeIn(tween(durationMs - 20)) + scaleIn(tween(durationMs, easing = SpringCurve), initialScale = 0.86f, transformOrigin = origin),
        exit = fadeOut(tween(110)) + scaleOut(tween(120), targetScale = 0.92f, transformOrigin = origin),
    ) {
        Column(Modifier.width(width).glass(RoundedCornerShape(22.dp), solid = true).padding(6.dp)) { content() }
    }
}

@Composable
fun MenuItem(
    title: String,
    subtitle: String? = null,
    selected: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).tap(onClick).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            GText(title, size = 13f, weight = FontWeight.SemiBold, maxLines = 1)
            if (subtitle != null) GText(subtitle, size = 10.5f, sub = true, maxLines = 1)
        }
        if (trailing != null) trailing()
        if (selected) {
            Dot()
        }
    }
}
