package com.glassagent.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.agent.local.Habit
import com.glassagent.android.data.AppState

/** Các câu Lumi đã học từ thẻ hỏi lại: xem, xóa từng câu (hoàn tác được) hoặc xóa hết. */
@Composable
fun HabitsCard() {
    val habits = AppState.habits
    var rows by remember { mutableStateOf(habits.rows()) }
    var gone by remember { mutableStateOf<Habit?>(null) }
    var sure by remember { mutableStateOf(false) }
    fun change(work: () -> Unit) {
        work()
        rows = habits.rows()
        sure = false
    }
    SCard("") {
        if (rows.isEmpty()) GText("Chưa có câu nào", size = 13.5f, sub = true)
        rows.forEach { h ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    GText("“${h.said}”", size = 13.5f, weight = FontWeight.SemiBold)
                    GText(remember(h) { habits.name(h) }, size = 12.5f, alpha = 0.75f)
                }
                GText("${h.count} lần", size = 12f, alpha = 0.65f, maxLines = 1)
                GText(
                    "Xóa", Modifier.semantics { contentDescription = "Xóa thói quen ${h.said}" }.tap { change { habits.forget(h.said) }; gone = h }.padding(horizontal = 6.dp, vertical = 8.dp),
                    size = 12.5f, weight = FontWeight.SemiBold, color = RoseC, maxLines = 1,
                )
            }
        }
        gone?.let { h ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GText("Đã xóa “${h.said}”.", Modifier.weight(1f), size = 12.5f)
                GBtn("Hoàn tác", { change { habits.restore(h) }; gone = null }, size = 12.5f, v = 6.dp)
            }
        }
        if (rows.isEmpty()) return@SCard
        if (!sure) GBtn("Xóa tất cả", { sure = true }, Modifier.fillMaxWidth(), size = 12.5f, v = 7.dp)
        else {
            GText("Xóa cả ${rows.size} câu? Việc này không hoàn tác được.", size = 12.5f, weight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GBtn("Giữ lại", { sure = false }, Modifier.weight(1f), size = 12.5f, v = 7.dp)
                GBtn("Xóa hết", { change { habits.clear() }; gone = null }, Modifier.weight(1f), warm = true, size = 12.5f, v = 7.dp)
            }
        }
    }
}
