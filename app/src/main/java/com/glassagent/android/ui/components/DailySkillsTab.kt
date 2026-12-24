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

@Composable
internal fun DailySkillsTab() {
    var find by remember { mutableStateOf("") }
    var group by remember { mutableIntStateOf(0) }
    val words = RiskGuard.normalize(find).split(" ").filter { it.isNotBlank() }
    val list = if (words.isEmpty()) DailySkills.groups[group].skills else DailySkills.all.filter { s ->
        val text = RiskGuard.normalize(s.name + " " + s.trigger)
        words.all { it in text }
    }
    SCard("") {
        GlassField(find, { find = it }, "Tìm", Modifier.fillMaxWidth())
        if (words.isEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                DailySkills.groups.forEachIndexed { i, g -> OptionBtn(g.name, i == group, { group = i }, size = 12f) }
            }
        }
        if (list.isEmpty()) GText("Không có quy trình nào khớp.", size = 12.5f, alpha = 0.6f)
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
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GText(s.name, Modifier.weight(1f).tap { open = !open }.padding(vertical = 5.dp), size = 15f, maxLines = 1)
            FoldGlyph(open, Modifier.tap { open = !open }.padding(4.dp))
            GBtn("Chạy", { run() }, size = 12f, h = 10.dp, v = 4.dp)
        }
        if (open) {
            GText("Nói: “$say”", size = 13f, sub = true, maxLines = 2)
            if (SkillGuide.takesDetail(s)) {
                if (s.ask.isNotEmpty()) GText(s.ask, size = 12f, weight = FontWeight.SemiBold, color = if (warn && detail.isBlank()) p.label else p.text)
                GlassField(detail, { detail = it }, if (s.example.isEmpty()) "Thông tin thêm (không bắt buộc)" else "VD: " + s.example, Modifier.fillMaxWidth())
            }
            s.guide.forEachIndexed { i, g -> GText("${i + 1}. $g", size = 12f, alpha = 0.8f) }
        }
    }
}
