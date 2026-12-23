package com.glassagent.android.ui.lumi

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import com.glassagent.android.R
import com.glassagent.android.data.AppState
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.ui.components.glassPanel
import com.glassagent.android.ui.components.tap
import com.glassagent.android.ui.theme.LocalGlass
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

private const val SHOW_MS = 9_000L

/** Tắt chuyển động thì vẽ luôn cảnh cuối, các Lumi đã nối và cùng cười. */
private const val STILL_AT = 4.0

/** Các PC đã chào nhau trong lần mở app này. Mạng chập chờn nối lại nhiều lần cũng chỉ hiện một lần. */
private val met = HashSet<String>()

/** Máy này đứng đầu, rồi tới PC và các máy khác. */
fun lanNames(): List<String> = listOf("Máy này") + PcBridge.peers.map { it.name }.ifEmpty { listOf(PcBridge.pcName) }

/** Thẻ trượt xuống khi vừa nối PC: các Lumi nhảy lại gần nhau. Chạm để đóng sớm. */
@Composable
fun LanMeet(modifier: Modifier = Modifier) {
    val online = PcBridge.connected
    val pc = PcBridge.pcName
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(online, pc) {
        if (!online) {
            open = false
            return@LaunchedEffect
        }
        if (pc.isBlank() || !met.add(pc)) return@LaunchedEffect
        delay(600) // chờ danh sách máy khác tới, để vẽ đúng số Lumi ngay từ đầu
        open = true
        delay(SHOW_MS)
        open = false
    }
    AnimatedVisibility(open, modifier, enter = fadeIn() + slideInVertically { -it / 3 }, exit = fadeOut() + slideOutVertically { -it / 3 }) {
        LanMeetCard(lanNames(), PcBridge.latencyMs) { open = false }
    }
}

@Composable
fun LanMeetCard(names: List<String>, latencyMs: Int, startAt: Double = 0.0, onClose: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    LanSceneView(names, latencyMs, Modifier.padding(horizontal = 14.dp, vertical = 8.dp).glassPanel(shape).clip(shape).tap(onClose), startAt)
}

/** Cảnh ghép máy, đặt được trong thẻ khác. Rời màn hình thì vòng vẽ dừng theo. */
@Composable
fun LanSceneView(names: List<String>, latencyMs: Int, modifier: Modifier = Modifier, startAt: Double = 0.0) {
    val ctx = LocalContext.current
    val light = LocalGlass.current.light
    val still = remember { motionOff(ctx) }
    val painter = remember { LanPainter(ResourcesCompat.getFont(ctx, R.font.inter_semibold)) }
    var e by remember { mutableDoubleStateOf(if (still) STILL_AT else startAt) }
    LaunchedEffect(Unit) {
        if (still) return@LaunchedEffect
        val began = withFrameNanos { it }
        while (true) withFrameNanos { e = startAt + (it - began) / 1e9 }
    }
    androidx.compose.foundation.Canvas(
        modifier.fillMaxWidth().aspectRatio((LanPainter.WIDTH / LanPainter.heightOf(names.size)).toFloat()).semantics { contentDescription = "Đã kết nối: ${names.joinToString()}" },
    ) {
        drawIntoCanvas { painter.draw(it.nativeCanvas, size.width, names, latencyMs, e, light) }
    }
}

/** Vẽ [LanScene], cắt bớt phần trống quanh khung maket để chữ trên điện thoại vẫn đọc được. */
private class LanPainter(font: android.graphics.Typeface?) {
    private val lumi = LumiRenderer()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = font }
    private val path = Path()

    fun draw(c: Canvas, width: Float, names: List<String>, latencyMs: Int, e: Double, light: Boolean) {
        val scene = LanScene.at(names.size, e)
        val t = e.toFloat()
        c.save()
        c.scale((width / WIDTH).toFloat(), (width / WIDTH).toFloat())
        c.translate(-X, if (names.size > 2) -50f else -80f)
        val lan = if (latencyMs > 0) "LAN · $latencyMs ms" else "LAN đã nối"
        val mid = (LanScene.W / 2).toFloat()
        val beamY = scene.beamY.toFloat()
        if (scene.beam > 0.01) {
            beam(c, t, scene.lumis[0].x.toFloat(), scene.lumis[1].x.toFloat(), beamY, scene.beam.toFloat())
            label(c, mid, beamY - 76, if (scene.linked) lan else "Đang nối LAN", light, true)
        } else if (names.size > 2) {
            label(c, mid, beamY, "${names.size} Thiết bị · LAN Đồng bộ", light, true, 21f)
        }
        // Lumi ở phía sau vẽ trước để Lumi phía trước che lên.
        scene.lumis.withIndex().sortedBy { it.value.y }.forEach { (i, l) ->
            val f = LumiFrame().apply { face = l.face; flow = e + i * 0.7 }
            val size = l.size.toFloat()
            c.save()
            c.translate(l.x.toFloat(), l.y.toFloat())
            c.rotate(Math.toDegrees(l.rot).toFloat())
            c.scale(l.sx.toFloat(), l.sy.toFloat())
            c.translate(-size / 2, -size / 2)
            lumi.draw(c, size, t + i * 0.7f, f, light, symbols = false)
            c.restore()
            label(c, l.x.toFloat(), l.labelY.toFloat(), names[i], light, false)
        }
        c.restore()
    }

    private fun label(c: Canvas, x: Float, y: Float, text: String, light: Boolean, strong: Boolean, textSize: Float = if (strong) 29f else 27f) {
        words.textSize = textSize
        var shown = text
        while (shown.length > 4 && words.measureText(shown) > (if (strong) 270 else 232)) shown = shown.dropLast(2).trimEnd() + "…"
        val half = words.measureText(shown) / 2 + 15
        val h = if (strong) 23f else 21f
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = if (light) 0xF0FFFFFF.toInt() else 0xEB161B28.toInt()
        c.drawRoundRect(x - half, y - h, x + half, y + h, h, h, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f
        paint.color = if (strong) 0x8CF97316.toInt() else if (light) 0x240F172A else 0x33FFFFFF
        c.drawRoundRect(x - half, y - h, x + half, y + h, h, h, paint)
        words.color = if (light) 0xFF0F172A.toInt() else 0xFFF8FAFC.toInt()
        c.drawText(shown, x, y - (words.descent() + words.ascent()) / 2, words)
    }

    /** Tia nối giữa hai Lumi: dải sáng, hai sóng dữ liệu và các hạt chạy qua lại. */
    private fun beam(c: Canvas, t: Float, x1: Float, x2: Float, y: Float, alpha: Float) {
        val mid = (x1 + x2) / 2
        val half = max(0f, x2 - x1 - 172) * alpha / 2
        val a = mid - half
        val b = mid + half
        c.saveLayerAlpha(a - 60, y - 60, b + 60, y + 60, (alpha * 255).toInt())
        paint.style = Paint.Style.STROKE
        paint.color = 0xFF000000.toInt()
        paint.shader = LinearGradient(a, y, b, y, intArrayOf(0x26F97316, 0xD938BDF8.toInt(), 0x26F97316), null, Shader.TileMode.CLAMP)
        paint.strokeWidth = 6f
        c.drawLine(a, y, b, y, paint)
        paint.shader = null
        paint.strokeWidth = 2.2f
        for (w in 0..1) {
            path.rewind()
            for (i in 0..40) {
                val f = i / 40f
                val py = y + sin(f * PI.toFloat() * 3 - t * 6.5f + w * PI.toFloat()) * 14 * sin(PI.toFloat() * f)
                if (i == 0) path.moveTo(a, py) else path.lineTo(a + (b - a) * f, py)
            }
            paint.color = if (w == 0) 0xD9F97316.toInt() else 0xD938BDF8.toInt()
            c.drawPath(path, paint)
        }
        paint.style = Paint.Style.FILL
        val r = (16 + sin(t * 5.2f) * 4) * 2.2f
        paint.color = 0xFF000000.toInt()
        paint.shader = RadialGradient(mid, y, r, intArrayOf(0xF2FFFFFF.toInt(), 0xB8F97316.toInt(), 0x0038BDF8), floatArrayOf(0.05f, 0.42f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(mid, y, r, paint)
        paint.shader = null
        for (k in 0 until 4) {
            val p = (t * 0.85f + k * 0.25f) % 1f
            paint.color = if (k % 2 == 1) 0xFF38BDF8.toInt() else 0xFFF97316.toInt()
            c.drawCircle(if (k % 2 == 1) b - (b - a) * p else a + (b - a) * p, y + sin(p * 2 * PI.toFloat() + k) * 9, 3.2f, paint)
        }
        c.restore()
    }

    companion object {
        private const val X = 85f
        const val WIDTH = LanScene.W - 170

        /** Vòng tròn ba máy trở lên cao hơn cảnh hai máy. */
        fun heightOf(count: Int) = if (count > 2) 475.0 else 370.0
    }
}
