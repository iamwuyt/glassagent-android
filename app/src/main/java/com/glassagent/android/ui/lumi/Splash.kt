package com.glassagent.android.ui.lumi

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.glassagent.android.ui.components.GText
import com.glassagent.android.ui.theme.Orange

/** Bốn nhịp của màn chào: chấm cam, sóng nở, Lumi mở mắt, lời chào. Không dùng gì của Android nên kiểm thử được. */
object SplashPose {
    const val BLOOM = 140f
    const val LUMI = 300f
    const val TITLE = 420f
    const val READY = 600f
    const val END = 1_050f

    fun ramp(ms: Float, from: Float, to: Float): Float = ((ms - from) / (to - from)).coerceIn(0f, 1f)

    /** Thanh tiến độ dừng ở 8, 42, 78 rồi 100 phần trăm theo bốn nhịp. */
    fun bar(ms: Float): Float = 0.08f + 0.34f * ramp(ms, BLOOM, LUMI) + 0.36f * ramp(ms, LUMI, TITLE) + 0.22f * ramp(ms, TITLE, READY)

    fun fade(ms: Float): Float = 1f - ramp(ms, END - 200f, END)
}

/** Màn chào mỗi lần mở app từ đầu (lần có đoạn mở đầu của Lumi thì không hiện). */
@Composable
fun Splash(name: String, lan: String, light: Boolean, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val still = remember { Welcome.still(ctx) }
    var ms by remember { mutableFloatStateOf(if (still) SplashPose.READY else 0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        val skip = if (still) SplashPose.READY else 0f
        while (ms < SplashPose.END) withFrameNanos { ms = skip + (it - start) / 1_000_000f }
        onDone()
    }
    SplashFrame(ms, name, lan, light)
}

@Composable
fun SplashFrame(ms: Float, name: String, lan: String, light: Boolean) {
    val renderer = remember { LumiRenderer() }
    val text = SplashPose.ramp(ms, SplashPose.TITLE, SplashPose.READY)
    val ink = if (light) Color(0xFF0B0F19) else Color(0xFFF8FAFC)
    // Nền phẳng, trùng màu với màn chờ của hệ thống nên hai màn nối liền nhau.
    Box(Modifier.fillMaxSize().alpha(SplashPose.fade(ms)).background(if (light) Color.White else Color(0xFF07090E)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Canvas(Modifier.size(150.dp)) {
                val bloom = SplashPose.ramp(ms, SplashPose.BLOOM, SplashPose.READY)
                if (bloom > 0f && bloom < 1f) {
                    val r = size.width * (0.12f + 0.62f * bloom)
                    val tint = Orange.copy(alpha = 0.34f * (1f - bloom))
                    drawCircle(Brush.radialGradient(0.62f to Color.Transparent, 0.82f to tint, 1f to Color.Transparent, center = center, radius = r), r)
                }
                val open = SplashPose.ramp(ms, SplashPose.LUMI, SplashPose.TITLE)
                if (open < 1f) drawCircle(Orange.copy(alpha = 1f - open), 8.dp.toPx() * (1f + open * 1.5f))
                if (open > 0f) drawIntoCanvas {
                    val c = it.nativeCanvas
                    val layer = c.saveLayerAlpha(0f, 0f, size.width, size.height, (open * 255).toInt())
                    val blink = 1f - SplashPose.ramp(ms, SplashPose.TITLE - 60f, SplashPose.READY - 40f)
                    renderer.draw(c, size.width, ms / 1000f, LumiFrame().apply { lidY = 1 - 0.92 * blink; flow = ms / 1000.0 }, light)
                    c.restoreToCount(layer)
                }
            }
            GText("GlassAgent", Modifier.alpha(text), size = 18f, weight = FontWeight.SemiBold, color = ink, maxLines = 1)
            GText((if (name.isBlank()) "Chào bạn" else "Chào $name") + (if (lan.isEmpty()) "" else " · $lan"), Modifier.alpha(text).padding(horizontal = 24.dp), size = 12.5f, color = ink.copy(alpha = 0.75f), align = TextAlign.Center, maxLines = 2)
            Box(Modifier.padding(top = 14.dp).width(128.dp).height(3.dp).clip(RoundedCornerShape(50)).background(Color(0x2E7F7F7F))) {
                Box(
                    Modifier.fillMaxWidth(SplashPose.bar(ms)).fillMaxHeight().clip(RoundedCornerShape(50))
                        .background(Brush.horizontalGradient(listOf(Orange, Color(0xFFFCD34D), Color(0xFF38BDF8)))),
                )
            }
        }
    }
}
