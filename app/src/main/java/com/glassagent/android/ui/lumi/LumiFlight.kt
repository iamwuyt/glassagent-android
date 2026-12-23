package com.glassagent.android.ui.lumi

import android.os.SystemClock
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity

/** Lúc bắt đầu trò chuyện, Lumi lớn giữa màn hình bay xuống và thu nhỏ vào vòng quanh nút gửi, không biến mất rồi hiện lại. */
object LumiFlight {
    const val MS = 560
    private const val FRESH_MS = 300L

    internal var home = Rect.Zero
    internal var leftAt = 0L
    /** Lớp bay đang có mặt. Không có thì không ai kết thúc chuyến bay, nên không cho cất cánh. */
    internal var layer = false
    internal var seat by mutableStateOf(Rect.Zero)
    /** Khung xuất phát; null khi không bay. */
    internal var from by mutableStateOf<Rect?>(null)

    /** Chỉ bay khi Lumi vừa rời màn hình chính, không bay khi mở lại một phiên cũ từ nơi khác. */
    internal fun depart(now: Long) {
        if (layer && home.width > 0f && now - leftAt < FRESH_MS) from = home
    }

    /** Khung của Lumi sau khi đi được phần [k] của quãng đường. */
    fun at(from: Rect, to: Rect, k: Float): Rect {
        val size = from.width + (to.width - from.width) * k
        val c = from.center + (to.center - from.center) * k
        return Rect(c.x - size / 2, c.y - size / 2, c.x + size / 2, c.y + size / 2)
    }
}

/** Gắn vào Lumi giữa màn hình chính. */
fun Modifier.lumiHome(): Modifier = composed {
    DisposableEffect(Unit) { onDispose { LumiFlight.leftAt = SystemClock.uptimeMillis() } }
    onGloballyPositioned { LumiFlight.home = it.boundsInRoot() }
}

/** Gắn vào vòng quanh nút gửi. [chatting] vừa bật thì Lumi lớn bay vào đây; đang bay thì chỗ này để trống. */
fun Modifier.lumiSeat(chatting: Boolean): Modifier = composed {
    DisposableEffect(chatting) {
        if (chatting) LumiFlight.depart(SystemClock.uptimeMillis())
        onDispose { LumiFlight.from = null }
    }
    onGloballyPositioned { LumiFlight.seat = it.boundsInRoot() }.graphicsLayer { alpha = if (LumiFlight.from == null) 1f else 0f }
}

/** Lớp trên cùng của app, nơi Lumi bay qua. */
@Composable
fun LumiFlightLayer(light: Boolean) {
    DisposableEffect(Unit) {
        LumiFlight.layer = true
        onDispose { LumiFlight.layer = false }
    }
    val from = LumiFlight.from ?: return
    val mood = rememberLumiMood()
    var k by remember(from) { mutableFloatStateOf(0f) }
    LaunchedEffect(from) {
        animate(0f, 1f, animationSpec = tween(LumiFlight.MS, easing = CubicBezierEasing(0.6f, 0f, 0.2f, 1f))) { v, _ -> k = v }
        LumiFlight.from = null
    }
    val size = with(LocalDensity.current) { from.width.toDp() }
    Lumi(
        size, light,
        Modifier.graphicsLayer {
            val now = LumiFlight.at(from, LumiFlight.seat.takeIf { it.width > 0f } ?: from, k)
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
            translationX = now.left
            translationY = now.top
            scaleX = now.width / from.width
            scaleY = scaleX
        },
        mood = mood,
    )
}
