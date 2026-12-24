package com.glassagent.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.glassagent.android.ui.theme.LocalGlass
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Dấu đóng vẽ bằng nét, thay cho ký tự chữ: nét đều nhau ở mọi phông và mọi cỡ. [name] để trình đọc màn hình đọc. */
@Composable
fun CloseGlyph(modifier: Modifier = Modifier, size: Dp = 10.dp, color: Color = LocalGlass.current.text, name: String = "Đóng") {
    Canvas(modifier.size(size).semantics { contentDescription = name }) {
        val w = 1.6.dp.toPx()
        val a = w / 2
        val b = this.size.width - a
        drawLine(color, Offset(a, a), Offset(b, b), w, StrokeCap.Round)
        drawLine(color, Offset(b, a), Offset(a, b), w, StrokeCap.Round)
    }
}

/** Vẽ một nét liền qua các điểm, tọa độ tính theo ô 24 như bộ icon của bản PC. */
private fun DrawScope.stroke(c: Color, vararg xy: Float, close: Boolean = false) {
    val k = size.width / 24f
    val path = Path().apply {
        moveTo(xy[0] * k, xy[1] * k)
        for (i in 2 until xy.size step 2) lineTo(xy[i] * k, xy[i + 1] * k)
        if (close) close()
    }
    drawPath(path, c, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

internal fun DrawScope.hamburger(c: Color) {
    stroke(c, 3f, 6f, 21f, 6f)
    stroke(c, 3f, 12f, 21f, 12f)
    stroke(c, 3f, 18f, 21f, 18f)
}

internal fun DrawScope.plus(c: Color) {
    stroke(c, 12f, 1f, 12f, 23f)
    stroke(c, 1f, 12f, 23f, 12f)
}

/** Bút: cuộc trò chuyện mới. */
internal fun DrawScope.pen(c: Color) {
    stroke(c, 16.5f, 3.5f, 20.5f, 7.5f, 7.5f, 20.5f, 2.5f, 21.5f, 3.5f, 16.5f, close = true)
    stroke(c, 13.5f, 21.5f, 21.5f, 21.5f)
}

internal fun DrawScope.chevronLeft(c: Color) = stroke(c, 15f, 4f, 7f, 12f, 15f, 20f)

internal fun DrawScope.chevronRight(c: Color) = stroke(c, 9f, 4f, 17f, 12f, 9f, 20f)

internal fun DrawScope.search(c: Color) {
    val k = size.width / 24f
    drawCircle(c, 7.5f * k, Offset(10.5f * k, 10.5f * k), style = Stroke(1.5.dp.toPx()))
    stroke(c, 16f, 16f, 21.5f, 21.5f)
}

internal fun DrawScope.gear(c: Color) {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val r = size.width / 2f
    val sw = 1.4.dp.toPx()
    for (i in 0 until 8) {
        val a = i * PI / 4.0
        drawLine(
            c,
            Offset(cx + (r * 0.70f * cos(a)).toFloat(), cy + (r * 0.70f * sin(a)).toFloat()),
            Offset(cx + (r * 0.98f * cos(a)).toFloat(), cy + (r * 0.98f * sin(a)).toFloat()),
            sw, StrokeCap.Round,
        )
    }
    drawCircle(c, r * 0.62f, Offset(cx, cy), style = Stroke(sw))
    drawCircle(c, r * 0.22f, Offset(cx, cy), style = Stroke(sw))
}

/** Mũi tên gập của ô xổ xuống, quay lên khi đang mở. */
@Composable
fun FoldGlyph(open: Boolean, modifier: Modifier = Modifier, size: Dp = 9.dp, color: Color = LocalGlass.current.text) {
    Canvas(modifier.size(size)) {
        val s = this.size.width
        val (edge, tip) = if (open) s * 0.7f to s * 0.3f else s * 0.3f to s * 0.7f
        val w = 1.5.dp.toPx()
        drawLine(color, Offset(s * 0.12f, edge), Offset(s / 2, tip), w, StrokeCap.Round)
        drawLine(color, Offset(s * 0.88f, edge), Offset(s / 2, tip), w, StrokeCap.Round)
    }
}

/** Ô chọn một trong nhiều: vòng tròn, có chấm cam khi đang chọn. */
@Composable
fun PickGlyph(on: Boolean, modifier: Modifier = Modifier, size: Dp = 14.dp) {
    val ring = if (on) Color(0xFFF97316) else LocalGlass.current.text.copy(alpha = 0.5f)
    Canvas(modifier.size(size)) {
        val w = 1.6.dp.toPx()
        drawCircle(ring, (this.size.width - w) / 2, style = Stroke(w))
        if (on) drawCircle(ring, this.size.width * 0.26f)
    }
}
