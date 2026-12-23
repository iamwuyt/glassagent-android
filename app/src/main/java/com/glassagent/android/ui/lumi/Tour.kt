package com.glassagent.android.ui.lumi

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.sound.Sounds
import com.glassagent.android.ui.components.GText
import com.glassagent.android.ui.components.tap
import com.glassagent.android.ui.theme.Orange

/** Vị trí các nút mà hướng dẫn có thể chỉ vào. */
private val spots = mutableStateMapOf<String, Rect>()

/** Đánh dấu một nút để hướng dẫn khoanh sáng, tên trùng với `target` trong lumi/tour.json. */
fun Modifier.tourSpot(name: String): Modifier = composed {
    DisposableEffect(name) { onDispose { spots.remove(name) } }
    onGloballyPositioned { spots[name] = it.boundsInRoot() }
}

/** Hướng dẫn 8 bước: Lumi chỉ vào từng nút thật trên màn hình. */
@Composable
fun Tour(steps: List<LumiScript.Step>, light: Boolean, start: Int = 0, onDone: () -> Unit) {
    var at by remember { mutableIntStateOf(start) }
    var origin by remember { mutableStateOf(Rect.Zero) }
    val step = steps[at]
    val last = at == steps.lastIndex
    val target = step.target?.let { spots[it] }?.translate(-origin.left, -origin.top)
    val glide by animateRectAsState(target ?: Rect.Zero, tween(350), label = "spot")
    // Lần đầu có nút để chỉ thì khoanh ngay tại chỗ, không trượt từ góc màn hình tới.
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(target != null) { settled = target != null }

    LaunchedEffect(Unit) { Sounds.track("guide") }
    LaunchedEffect(at) { Sounds.sfx(step.sfx) }

    fun finish(completed: Boolean) {
        Sounds.stopMusic()
        if (completed) Sounds.track("sunset") else Sounds.sfx("reject_cancel")
        onDone()
    }
    BackHandler { if (at > 0) at-- else finish(false) }

    val fill = if (light) Color.White else Color(0xFF151B27)
    val ink = if (light) Color(0xFF0F172A) else Color(0xFFF1F5F9)
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.boundsInRoot() }.tap {}) {
        Canvas(Modifier.fillMaxSize()) {
            val shade = Color(0xFF0F172A).copy(alpha = 0.46f)
            if (target == null) {
                drawRect(shade)
                return@Canvas
            }
            val pad = 6.dp.toPx()
            val r = (if (settled) glide else target).inflate(pad)
            val hole = RoundRect(r, CornerRadius(18.dp.toPx()))
            drawPath(Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(0f, 0f, size.width, size.height))
                addRoundRect(hole)
            }, shade)
            drawPath(Path().apply { addRoundRect(hole) }, Orange, style = Stroke(2.dp.toPx()))
        }
        // Nút ở nửa trên thì thẻ nằm dưới, nút ở nửa dưới thì thẻ nằm trên, để không che nút đang giới thiệu.
        val low = target != null && target.center.y < origin.height / 2
        val high = target != null && !low
        val density = androidx.compose.ui.platform.LocalDensity.current
        val gap = with(density) {
            when {
                low -> target!!.bottom.toDp() + 20.dp
                high -> (origin.height - target!!.top).toDp() + 20.dp
                else -> 0.dp
            }
        }
        Column(
            Modifier.align(if (low) Alignment.TopCenter else if (high) Alignment.BottomCenter else Alignment.Center)
                .then(if (target == null) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier)
                .padding(start = 14.dp, end = 14.dp, top = if (low) gap else 0.dp, bottom = if (high) gap else 0.dp)
                .fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(fill)
                .border(1.dp, ink.copy(alpha = 0.12f), RoundedCornerShape(24.dp)).padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Lumi(74.dp, light, mood = step.mood)
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GText(step.title, modifier = Modifier.weight(1f), size = 14.5f, weight = FontWeight.SemiBold, color = ink)
                        GText("${at + 1}/${steps.size}", size = 11f, color = ink.copy(alpha = 0.7f))
                    }
                    GText(step.body, modifier = Modifier.padding(top = 5.dp), size = 12.5f, color = ink, lineHeight = 19f)
                    GText(step.tip, modifier = Modifier.padding(top = 5.dp), size = 11f, color = ink.copy(alpha = 0.7f), lineHeight = 16f)
                }
            }
            val progress by animateFloatAsState((at + 1f) / steps.size, tween(350), label = "progress")
            Box(Modifier.padding(vertical = 12.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(3.dp)).background(ink.copy(alpha = 0.12f)).drawBehind {
                drawRect(Orange, size = Size(size.width * progress, size.height))
            })
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val quiet = ink.copy(alpha = 0.07f)
                PlainPill("Bỏ qua", quiet, ink, { finish(false) }, v = 10.dp)
                Spacer(Modifier.weight(1f))
                PlainPill("Quay lại", quiet, ink, { at-- }, v = 10.dp, enabled = at > 0)
                PlainPill(if (last) "Hoàn tất" else "Tiếp theo", OrangeDeep, Color.White, { if (last) finish(true) else at++ }, v = 10.dp)
            }
        }
    }
}
