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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.agent.local.Choice
import com.glassagent.android.agent.local.LocalAsk
import com.glassagent.android.agent.local.Question
import com.glassagent.android.ui.lumi.Lumi
import com.glassagent.android.ui.lumi.LumiMood
import com.glassagent.android.ui.theme.LocalGlass

/**
 * Lumi chờ trả lời trước khi làm một việc tại máy: việc Tầng Cam thì xin phép, câu dễ nhầm thì hỏi lại và đưa thêm lệnh gần nghĩa.
 * [showLumi] false khi quanh đó đã có Lumi khác (khung trợ lý).
 */
@Composable
fun LocalAskCard(modifier: Modifier = Modifier, q: Question? = LocalAsk.now, showLumi: Boolean = true) {
    if (q == null) return
    val p = LocalGlass.current
    val shape = RoundedCornerShape(22.dp)
    val view = LocalView.current
    fun answer(choice: Choice) {
        Touch.buzz(view)
        LocalAsk.reply(choice)
    }
    Column(
        modifier.fillMaxWidth().clip(shape).background(if (p.light) Color(0xFAFFFFFF) else Color(0xF50E1524))
            .border(1.dp, Color(0x99F97316), shape).tap { }.padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val others = q.others
        if (others == null) {
            GText("Lumi cần bạn cho phép", size = 13f, weight = FontWeight.SemiBold)
            GText(q.text, size = 12.5f, lineHeight = 18f)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GBtn("Không", { answer(Choice.NO) }, Modifier.weight(1f), size = 12f, v = 9.dp)
                GBtn("Cho phép", { answer(Choice.RUN) }, Modifier.weight(1f), warm = true, size = 12f, v = 9.dp)
            }
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (showLumi) Lumi(44.dp, p.light, mood = LumiMood.ASK)
            GText(q.text, Modifier.weight(1f), size = 13f, weight = FontWeight.SemiBold, lineHeight = 18.5f)
        }
        GBtn("Chạy ngay", { answer(Choice.RUN) }, Modifier.fillMaxWidth(), warm = true, size = 12.5f, v = 10.dp)
        others.zip(listOf(Choice.OTHER_1, Choice.OTHER_2)).forEach { (name, choice) ->
            GBtn(name.replaceFirstChar { it.uppercase() }, { answer(choice) }, Modifier.fillMaxWidth(), size = 12f, v = 9.dp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GBtn("Để AI xử lý", { answer(Choice.AI) }, Modifier.weight(1f), size = 12f, v = 9.dp)
            GBtn("Hủy", { answer(Choice.NO) }, Modifier.weight(1f), size = 12f, v = 9.dp)
        }
    }
}
