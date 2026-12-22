package com.glassagent.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.RiskGuard
import com.glassagent.android.agent.SkillGuide
import com.glassagent.android.assist.VoiceRouter
import com.glassagent.android.data.AppState
import com.glassagent.android.data.DailySkills
import com.glassagent.android.data.Msg
import com.glassagent.android.data.Skill
import com.glassagent.android.ui.Pickers
import com.glassagent.android.ui.theme.LocalGlass

/** Vị trí mục "Có sẵn" trong tab Kĩ Năng. */
const val DAILY_SUB = 3

@Composable
internal fun DailySkillsSub() {
    var find by remember { mutableStateOf("") }
    var group by remember { mutableIntStateOf(0) }
    val words = RiskGuard.normalize(find).split(" ").filter { it.isNotBlank() }
    val list = if (words.isEmpty()) DailySkills.groups[group].skills else DailySkills.all.filter { s ->
        val text = RiskGuard.normalize(s.name + " " + s.trigger)
        words.all { it in text }
    }
    SCard("Quy trình có sẵn (${DailySkills.all.size})") {
        GText("Bấm Chạy, hoặc gọi trợ lý rồi nói câu mẫu. Agent tự thao tác nên cần API Key và quyền Trợ năng.", size = 10f, alpha = 0.7f)
        GlassField(find, { find = it }, "Tìm quy trình...", Modifier.fillMaxWidth())
        if (words.isEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                DailySkills.groups.forEachIndexed { i, g -> OptionBtn(g.name, i == group, { group = i }, size = 10f) }
            }
        }
        if (list.isEmpty()) GText("Không có quy trình nào khớp.", size = 10.5f, alpha = 0.6f)
        list.forEach { s -> key(s.id) { DailyRow(s) } }
    }
}

@Composable
private fun DailyRow(s: Skill) {
    val ctx = LocalContext.current
    val p = LocalGlass.current
    val shape = RoundedCornerShape(12.dp)
    var open by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf("") }
    var warn by remember { mutableStateOf(false) }
    val say = VoiceRouter.triggers(s).firstOrNull().orEmpty() + if (s.example.isEmpty()) "" else " " + s.example

    fun run() {
        if (SkillGuide.missingDetail(s, detail)) {
            open = true
            warn = true
            return
        }
        AppState.settingsOpen = false
        val err = AgentRuntime.ready(ctx)
        if (err != null) AppState.addMsg(Msg("ai", err), AppState.currentSessionId, "agent")
        else if (!AgentRuntime.overlayOk(ctx)) Pickers.requestOverlay()
        else AgentRuntime.startSkill(ctx, s, sessionId = AppState.currentSessionId, rounds = 1, detail = detail.trim())
    }

    Column(
        Modifier.fillMaxWidth().background(p.unselFill, shape).border(1.dp, p.unselBorder, shape).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f).tap { open = !open }) {
                GText(s.name, size = 11f, weight = FontWeight.SemiBold, maxLines = 1)
                GText("Nói: \"$say\"", size = 9.5f, alpha = 0.7f, maxLines = 2)
            }
            GText(if (open) "▴" else "▾", modifier = Modifier.tap { open = !open }.padding(4.dp), size = 10f, sub = true, maxLines = 1)
            GBtn("Chạy", { run() }, warm = true, size = 10f, h = 10.dp, v = 4.dp)
        }
        if (open) {
            if (SkillGuide.takesDetail(s)) {
                if (s.ask.isNotEmpty()) GText(s.ask, size = 10f, weight = FontWeight.SemiBold, color = if (warn && detail.isBlank()) p.label else p.text)
                GlassField(detail, { detail = it }, if (s.example.isEmpty()) "Thông tin thêm (không bắt buộc)" else "VD: " + s.example, Modifier.fillMaxWidth())
            }
            s.guide.forEachIndexed { i, g -> GText("${i + 1}. $g", size = 10f, alpha = 0.8f) }
        }
    }
}
