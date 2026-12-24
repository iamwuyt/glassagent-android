package com.glassagent.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.glassagent.android.data.AppState
import com.glassagent.android.data.IntPref
import com.glassagent.android.sound.Sounds

/** Mục Âm thanh: bật tắt, chất âm, âm lượng và nghe thử từng tiếng. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SoundCard() {
    var browsing by remember { mutableStateOf(false) }
    SCard("Âm thanh của Lumi", Modifier.spot("sound")) {
        ToggleRow("Phát âm thanh khi thao tác", AppState.soundOn.value) {
            AppState.soundOn.set(it)
            if (it) Sounds.sfx("boot") else Sounds.stop()
        }
        if (!AppState.soundOn.value) return@SCard
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Sounds.TIMBRES.forEach { (k, l) ->
                OptionBtn(l, AppState.soundTimbre.value == k, { AppState.soundTimbre.set(k); Sounds.sfx("done") }, Modifier.weight(1f), v = 8.dp)
            }
        }
        VolumeRow("Âm lượng hiệu ứng", AppState.soundVolume) { Sounds.sfx("done") }
        VolumeRow("Âm lượng nhạc theo tác vụ", AppState.musicVolume) { Sounds.track("sunset") }
        GText("Máy đang để im lặng hoặc rung thì Lumi cũng im.", size = 10f, alpha = 0.65f)
        GBtn(
            if (browsing) "Ẩn danh sách" else "Nghe thử ${Sounds.sfxList.size} hiệu ứng và ${Sounds.trackList.size} bản nhạc",
            { browsing = !browsing; Sounds.stop() }, Modifier.fillMaxWidth(), size = 10.5f, v = 7.dp,
        )
        if (!browsing) return@SCard
        SectionLabel("Nhạc theo tác vụ, phát một lần")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Sounds.trackList.forEach { t -> Chip("${t.name}, ${t.sec} giây", false, { Sounds.track(t.id) }) }
        }
        Sounds.GROUPS.forEach { (group, title) ->
            SectionLabel(title)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Sounds.sfxList.filter { it.group == group }.forEach { s -> Chip(s.name, false, { Sounds.stopMusic(); Sounds.sfx(s.id) }) }
            }
        }
    }
}

@Composable
private fun VolumeRow(label: String, pref: IntPref, preview: () -> Unit) {
    fun change(by: Int) {
        pref.set((pref.value + by).coerceIn(0, 100))
        preview()
    }
    Stepper(label, "${pref.value}%", { change(-10) }, { change(10) })
}
