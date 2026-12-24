package com.glassagent.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Skill

/** Lumi vừa làm xong một việc nhiều bước: hỏi có muốn lưu thành Kĩ Năng để lần sau tự chạy không. */
@Composable
fun SkillOfferCard(sid: String, skill: Skill) {
    Column(Modifier.padding(vertical = 6.dp).askSurface(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GText("Lưu ${skill.steps.size} bước này thành Kĩ Năng?", size = 16f, weight = FontWeight.SemiBold, lineHeight = 22f)
        Column {
            MainBtn("Lưu", { AppState.keepSkill(skill); AppState.skillOffers.remove(sid) })
            QuietBtn("Thôi", { AppState.skillOffers.remove(sid) }, Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally))
        }
    }
}
