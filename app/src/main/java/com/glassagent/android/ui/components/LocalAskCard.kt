package com.glassagent.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.agent.local.LocalAsk
import com.glassagent.android.ui.theme.LocalGlass

/** Việc Tầng Cam tại máy: nói rõ sắp làm gì, chỉ làm khi người dùng bấm Cho phép. */
@Composable
fun LocalAskCard(modifier: Modifier = Modifier, what: String? = LocalAsk.text) {
    if (what == null) return
    val p = LocalGlass.current
    val shape = RoundedCornerShape(22.dp)
    val view = LocalView.current
    fun answer(yes: Boolean) {
        Touch.buzz(view)
        LocalAsk.reply(yes)
    }
    Column(
        modifier.fillMaxWidth().clip(shape).background(if (p.light) Color(0xFAFFFFFF) else Color(0xF50E1524))
            .border(1.dp, Color(0x99F97316), shape).tap { }.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GText("Lumi cần bạn cho phép", size = 13f, weight = FontWeight.SemiBold)
        GText(what, size = 12.5f, lineHeight = 18f)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GBtn("Không", { answer(false) }, Modifier.weight(1f), size = 12f, v = 9.dp)
            GBtn("Cho phép", { answer(true) }, Modifier.weight(1f), warm = true, size = 12f, v = 9.dp)
        }
    }
}
