package com.glassagent.android.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.agent.local.Choice
import com.glassagent.android.agent.local.LocalAsk
import com.glassagent.android.agent.local.Question

/**
 * Lumi chờ trả lời trước khi làm một việc tại máy: việc Tầng Cam thì xin phép và luôn ghi đủ việc sắp làm;
 * câu dễ nhầm thì hỏi lại, các lệnh gần nghĩa nằm sau nút Ý khác.
 */
@Composable
fun LocalAskCard(modifier: Modifier = Modifier, q: Question? = LocalAsk.now) {
    if (q == null) return
    val view = LocalView.current
    var more by remember(q) { mutableStateOf(false) }
    fun answer(choice: Choice) {
        Touch.buzz(view)
        LocalAsk.reply(choice)
    }
    Column(modifier.askSurface().tap { }) {
        val others = q.others
        if (others == null) GText("Lumi xin phép", Modifier.padding(bottom = 3.dp), size = 12.5f, sub = true)
        GText(q.text, Modifier.padding(bottom = 14.dp), size = 16f, weight = FontWeight.SemiBold, lineHeight = 22.5f)
        MainBtn(if (others == null) "Cho phép" else "Chạy ngay", { answer(Choice.RUN) })
        if (more && others != null) {
            others.zip(listOf(Choice.OTHER_1, Choice.OTHER_2)).forEach { (name, choice) ->
                QuietBtn(name.replaceFirstChar { it.uppercase() }, { answer(choice) }, Modifier.fillMaxWidth())
            }
            QuietBtn("Để AI xử lý", { answer(Choice.AI) }, Modifier.fillMaxWidth())
        }
        Row(Modifier.padding(top = 4.dp)) {
            if (others != null && !more) QuietBtn("Ý khác", { more = true }, Modifier.weight(1f))
            QuietBtn(if (others == null) "Từ chối" else "Hủy", { answer(Choice.NO) }, Modifier.weight(1f))
        }
    }
}
