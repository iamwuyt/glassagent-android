package com.glassagent.android.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.data.AppState
import com.glassagent.android.sound.Sounds
import com.glassagent.android.ui.lumi.Lumi
import com.glassagent.android.ui.lumi.LumiScript
import com.glassagent.android.ui.lumi.Welcome
import com.glassagent.android.ui.theme.LocalGlass

const val REPLAY_TOUR = "Chạy lại hướng dẫn tương tác từng bước"

/** Nút đi tắt trong hướng dẫn mở trang Cài đặt nào, và cuộn tới thẻ nào. */
object GuideLinks {
    fun open(target: String) {
        AppState.settingsTab = when (target) {
            "model" -> 0.also { AppState.modelSub = 0 }
            "safety" -> 1.also { AppState.skillsSub = 2 }
            "link" -> 2
            "look", "sound" -> 3
            "log" -> 4
            "access" -> 5
            "assist", "habits" -> 7
            "bugs" -> BUG_PAGE
            else -> error("Không có trang $target")
        }
        AppState.settingsSpot = target
    }
}

/** Đánh dấu một thẻ nằm ngay trong trang Cài đặt, để nút đi tắt cuộn thẳng tới đó. */
fun Modifier.spot(name: String): Modifier = onGloballyPositioned {
    if (AppState.settingsSpot != name) return@onGloballyPositioned
    AppState.settingsSpot = null
    AppState.settingsScroll = it.positionInParent().y.toInt()
}

private val DOTS = mapOf(
    "amber" to Color(0xFFF59E0B), "crimson" to Color(0xFFEF4444), "red" to Color(0xFFEF4444), "frozen" to Color(0xFF7DD3FC),
    "green" to Color(0xFF10B981), "orange" to Color(0xFFF97316),
)
private val PRISM = Brush.sweepGradient(listOf(Color(0xFF38BDF8), Color(0xFFA78BFA), Color(0xFFF472B6), Color(0xFFFB923C), Color(0xFF38BDF8)))

/** Trung tâm Hướng dẫn: 6 chuyên mục, mở từng mục một, mục nào cũng có nút đi tắt tới đúng trang Cài đặt. */
@Composable
fun GuideTab() {
    val ctx = LocalContext.current
    val sections = remember { Welcome.guide(ctx) }
    var open by rememberSaveable { mutableStateOf(sections[0].id) }
    val back = { AppState.settingsTab = 5 }
    BackHandler(onBack = back)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GText("Trung tâm Hướng dẫn GlassAgent", Modifier.weight(1f), size = 13.5f, weight = FontWeight.Bold)
        GBtn("Quay lại", back, size = 10.5f, h = 10.dp, v = 6.dp)
    }
    sections.forEachIndexed { i, s ->
        GlassCard {
            Row(
                Modifier.fillMaxWidth().semantics { stateDescription = if (open == s.id) "Đang mở" else "Đang đóng" }
                    .tap { open = if (open == s.id) "" else s.id; Sounds.sfx("blink") }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GText("${i + 1}", size = 13f, weight = FontWeight.Bold, color = LocalGlass.current.label)
                GText(s.title, Modifier.weight(1f), size = 12.5f, weight = FontWeight.SemiBold)
            }
            if (open == s.id) SectionBody(s)
        }
    }
    GBtn(REPLAY_TOUR, Welcome::replayTour, Modifier.fillMaxWidth(), size = 11f, v = 8.dp)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SectionBody(s: LumiScript.Section) {
    val p = LocalGlass.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Lumi(56.dp, p.light, mood = s.mood)
        GText(s.lead, Modifier.weight(1f), size = 11.5f, alpha = 0.85f, lineHeight = 16f)
    }
    for (b in s.blocks) {
        Divider()
        GText(b.title, size = 11.5f, weight = FontWeight.Bold)
        if (b.text.isNotEmpty()) GText(b.text, size = 11.5f, alpha = 0.85f, lineHeight = 16f)
        for (r in b.rows) RowLine(r, b.steps)
        if (b.say.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            b.say.forEach { GText("“$it”", Modifier.background(p.text.copy(alpha = 0.07f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp), size = 11f) }
        }
    }
    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        s.links.forEach { (label, to) -> GBtn(label, { GuideLinks.open(to) }, warm = true, size = 11f, h = 12.dp, v = 8.dp) }
    }
}

@Composable
private fun RowLine(r: LumiScript.Row, step: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            step -> GText("${r.k}.", size = 11.5f, weight = FontWeight.Bold, color = LocalGlass.current.label, lineHeight = 16f)
            r.tone.isNotEmpty() -> Box(Modifier.padding(top = 4.dp).size(9.dp).background(DOTS[r.tone]?.let(::SolidColor) ?: PRISM, CircleShape))
        }
        Column(Modifier.weight(1f)) {
            if (!step) GText(r.k, size = 11.5f, weight = FontWeight.SemiBold, lineHeight = 16f)
            GText(r.text, size = 11.5f, alpha = 0.85f, lineHeight = 16f)
        }
    }
}
