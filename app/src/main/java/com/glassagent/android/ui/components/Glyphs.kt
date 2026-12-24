package com.glassagent.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.glassagent.android.ui.theme.LocalGlass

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
