package com.glassagent.android.ui.theme

import android.view.LayoutInflater
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.glassagent.android.R
import com.glassagent.android.data.AppState
import com.glassagent.android.data.GlassMode
import com.glassagent.android.data.ThemeInfo

val Orange = Color(0xFFF97316)
val OrangeLight = Color(0xFFFB923C)
val OrangeDark = Color(0xFFEA580C)

data class GlassPalette(
    val fill: Brush,
    val border: Color,
    val text: Color,
    val sub: Color,
    val light: Boolean,
    val liquid: Boolean,
    val chip: Color,
    val menuFill: Color,
    val userFill: Brush,
    val userBorder: Color,
    val userText: Color,
)

fun paletteFor(mode: GlassMode, themeKey: String): GlassPalette {
    val white = Color.White
    return when {
        mode == GlassMode.LIQUID && themeKey == "terranova" -> GlassPalette(
            fill = Brush.linearGradient(listOf(white.copy(alpha = 0.42f), white.copy(alpha = 0.18f), white.copy(alpha = 0.34f))),
            border = white.copy(alpha = 0.85f), text = Color(0xFF0B1220), sub = Color(0xA60B1220),
            light = true, liquid = true, chip = Color(0x14000000), menuFill = white.copy(alpha = 0.90f),
            userFill = Brush.linearGradient(listOf(white.copy(alpha = 0.64f), white.copy(alpha = 0.34f))),
            userBorder = white.copy(alpha = 0.92f), userText = Color(0xFF0B1220),
        )
        mode == GlassMode.LIQUID -> GlassPalette(
            fill = Brush.linearGradient(listOf(white.copy(alpha = 0.24f), white.copy(alpha = 0.08f), white.copy(alpha = 0.17f))),
            border = white.copy(alpha = 0.44f), text = white, sub = white.copy(alpha = 0.72f),
            light = false, liquid = true, chip = white.copy(alpha = 0.14f), menuFill = Color(0xE6161320),
            userFill = Brush.linearGradient(listOf(white.copy(alpha = 0.34f), white.copy(alpha = 0.14f), white.copy(alpha = 0.24f))),
            userBorder = white.copy(alpha = 0.62f), userText = white,
        )
        mode == GlassMode.LIGHT -> GlassPalette(
            fill = SolidColor(white.copy(alpha = 0.78f)),
            border = Color(0x1A0F172A), text = Color(0xFF0F172A), sub = Color(0xFF475569),
            light = true, liquid = false, chip = Color(0x140F172A), menuFill = white.copy(alpha = 0.95f),
            userFill = SolidColor(white.copy(alpha = 0.94f)), userBorder = Color(0x290F172A), userText = Color(0xFF0F172A),
        )
        else -> GlassPalette(
            fill = SolidColor(Color(0xD10E1016)),
            border = white.copy(alpha = 0.12f), text = Color(0xFFF8FAFC), sub = Color(0xFF94A3B8),
            light = false, liquid = false, chip = white.copy(alpha = 0.10f), menuFill = Color(0xF20E1016),
            userFill = SolidColor(Color(0xE61E2430)), userBorder = white.copy(alpha = 0.16f), userText = Color(0xFFF8FAFC),
        )
    }
}

val LocalGlass = compositionLocalOf { paletteFor(GlassMode.LIQUID, "classic") }

@Composable
fun GlassTheme(content: @Composable () -> Unit) {
    val mode = AppState.glass()
    val themeKey = AppState.effectiveTheme().key
    val p = remember(mode, themeKey) { paletteFor(mode, themeKey) }
    CompositionLocalProvider(LocalGlass provides p) { content() }
}

/** Nền thẻ kính: gradient mờ, viền sáng mỏng và vệt highlight đỉnh. */
@Composable
fun Modifier.glass(shape: Shape = RoundedCornerShape(20.dp), solid: Boolean = false): Modifier {
    val p = LocalGlass.current
    val base = if (solid) this.background(SolidColor(p.menuFill), shape) else this.background(p.fill, shape)
    val bordered = base.border(1.dp, p.border, shape)
    return if (p.liquid) {
        bordered.drawBehind {
            drawLine(Color.White.copy(alpha = 0.55f), Offset(size.height * 0.4f, 1.5f), Offset(size.width - size.height * 0.4f, 1.5f), 2f)
        }
    } else bordered
}

private fun fallbackBrush(key: String): Brush = when (key) {
    "terranova" -> Brush.verticalGradient(listOf(Color(0xFFE8F1FB), Color(0xFFD6E6F7), Color(0xFFEFF5FC)))
    "consentinel" -> Brush.verticalGradient(listOf(Color(0xFF130B24), Color(0xFF24123D), Color(0xFF0E172A)))
    "equilibrium" -> Brush.verticalGradient(listOf(Color(0xFF07131A), Color(0xFF0D2230), Color(0xFF09111E)))
    "lumen" -> Brush.verticalGradient(listOf(Color(0xFF060A14), Color(0xFF0F172A), Color(0xFF111827)))
    else -> Brush.verticalGradient(listOf(Color(0xFF3B1D0F), Color(0xFF7C2D12), Color(0xFF0C1322)))
}

@Composable
private fun VideoSurface(url: String) {
    val ctx = LocalContext.current
    val player = remember(url) {
        ExoPlayer.Builder(ctx).build().apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = true
            setMediaItem(MediaItem.fromUri(url))
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { c ->
            val v = LayoutInflater.from(c).inflate(R.layout.view_bg_player, null) as PlayerView
            v.player = player
            v
        },
        update = { it.player = player },
    )
}

/** Nền video động lặp vô hạn, tắt tiếng, kèm lớp phủ tương phản thích ứng. */
@Composable
fun BackgroundVideo(theme: ThemeInfo) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(fallbackBrush(theme.key)))
        key(theme.videoUrl) { VideoSurface(theme.videoUrl) }
        val scrim = if (theme.key == "terranova") {
            Brush.verticalGradient(listOf(Color(0x61F8FAFC), Color(0x2EF8FAFC), Color(0x70F8FAFC)))
        } else {
            Brush.verticalGradient(listOf(Color(0x57060A14), Color(0x1F060A14), Color(0x7A060A14)))
        }
        Box(Modifier.fillMaxSize().background(scrim))
    }
}

private class Ripple(val x: Float, val y: Float, val t0: Long)

/** Vòng gợn sóng nước lan tỏa khi chạm, không chặn sự kiện của thành phần bên dưới. */
@Composable
fun RippleLayer(enabled: Boolean, content: @Composable () -> Unit) {
    val ripples = remember { mutableStateListOf<Ripple>() }
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(ripples.size) {
        while (ripples.isNotEmpty()) {
            withFrameNanos { now = it / 1_000_000L }
            ripples.removeAll { now - it.t0 > 900L }
        }
    }
    Box(
        Modifier.fillMaxSize().pointerObserver(enabled) { pos ->
            ripples.add(Ripple(pos.x, pos.y, System.nanoTime() / 1_000_000L))
        }
    ) {
        content()
        Canvas(Modifier.fillMaxSize()) {
            ripples.forEach { r ->
                val f = ((now - r.t0) / 900f).coerceIn(0f, 1f)
                drawCircle(
                    color = Color.White.copy(alpha = 0.38f * (1f - f)),
                    radius = 22.dp.toPx() + f * 120.dp.toPx(),
                    center = Offset(r.x, r.y),
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }
    }
}

private fun Modifier.pointerObserver(enabled: Boolean, onDown: (Offset) -> Unit): Modifier =
    this.pointerInput(enabled) {
        if (enabled) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                onDown(down.position)
                do {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                } while (e.changes.any { it.pressed })
            }
        }
    }
