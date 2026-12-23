package com.glassagent.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.agent.local.LocalActionRegistry
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.ui.ChatController
import com.glassagent.android.ui.theme.LocalGlass
import kotlinx.coroutines.delay
import java.util.Calendar

/** Gợi ý theo giờ và theo việc có đang nối máy tính hay không. Bấm là làm luôn, không gọi AI. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocalChips(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val p = LocalGlass.current
    var hour by remember { mutableIntStateOf(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        }
    }
    val linked = PcBridge.connected
    val chips = remember(hour, linked) { LocalActionRegistry.router.chips(hour, linked) }
    val shape = RoundedCornerShape(50)
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        chips.forEachIndexed { i, (label, say) ->
            val remote = linked && i == chips.lastIndex
            Row(
                Modifier.border(1.dp, p.border, shape).clip(shape).background(p.fill)
                    .semantics { contentDescription = "$label, làm ngay không tốn token AI" }
                    .tap { ChatController.runChip(ctx, say, remote) }.padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Bolt()
                GText(label, size = 11f, weight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

private val BOLT = listOf(13f to 2f, 3f to 14f, 12f to 14f, 11f to 22f, 21f to 10f, 12f to 10f)

/** Tia sét: việc chạy ngay tại máy. */
@Composable
private fun Bolt() {
    Canvas(Modifier.size(11.dp)) {
        val k = size.width / 24f
        val path = Path().apply {
            BOLT.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * k, y * k) else lineTo(x * k, y * k) }
            close()
        }
        drawPath(path, Color(0xFFF97316))
    }
}
