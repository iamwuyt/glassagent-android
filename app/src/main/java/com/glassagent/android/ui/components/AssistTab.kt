package com.glassagent.android.ui.components

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.glassagent.android.R
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.agent.local.LocalGuess
import com.glassagent.android.assist.AssistActivity
import com.glassagent.android.assist.Assistant
import com.glassagent.android.assist.QuickTile
import com.glassagent.android.data.AppState
import com.glassagent.android.data.DailySkills
import com.glassagent.android.data.SettingsPage
import com.glassagent.android.ui.Pickers

/** Máy đang đặt GlassAgent làm trợ lý mặc định (giữ phím nguồn hoặc vuốt góc màn hình). */
private fun isDefaultAssistant(ctx: Context): Boolean = try {
    if (Build.VERSION.SDK_INT >= 29) {
        (ctx.getSystemService(Context.ROLE_SERVICE) as RoleManager).isRoleHeld(RoleManager.ROLE_ASSISTANT)
    } else Settings.Secure.getString(ctx.contentResolver, "assistant").orEmpty().startsWith(ctx.packageName + "/")
} catch (_: Exception) {
    false
}

private fun openFirst(ctx: Context, vararg actions: String) {
    for (a in actions) {
        try {
            ctx.startActivity(Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: Exception) {
        }
    }
}

private fun pinShortcut(ctx: Context) {
    val s = ShortcutInfoCompat.Builder(ctx, "assist-pin")
        .setShortLabel(ctx.getString(R.string.assist_short))
        .setLongLabel(ctx.getString(R.string.assist_long))
        .setIcon(IconCompat.createWithResource(ctx, R.drawable.ic_assist))
        .setIntent(Intent(ctx, AssistActivity::class.java).setAction(Intent.ACTION_ASSIST))
        .build()
    ShortcutManagerCompat.requestPinShortcut(ctx, s, null)
}

@Composable
private fun ConfirmPick(mode: String, name: String) {
    Row(Modifier.fillMaxWidth().tap { AppState.localConfirm.set(mode) }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PickGlyph(AppState.localConfirm.value == mode)
        GText(name, Modifier.weight(1f), size = 13.5f, maxLines = 1)
    }
}

@RequiresApi(33)
@Composable
private fun TileRow(tile: QuickTile) {
    val ctx = LocalContext.current
    var added by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        GText(tile.title, Modifier.weight(1f), size = 13.5f, maxLines = 1)
        if (added) GText("Đã có", size = 13f, sub = true, maxLines = 1)
        else GBtn("Thêm", { tile.add(ctx) { added = it } }, size = 12f, h = 12.dp, v = 6.dp)
    }
}

@Composable
fun AssistTab() {
    val ctx = LocalContext.current
    AppState.permTick
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MainBtn("Thử ngay", { AppState.settingsOpen = false; Assistant.open(ctx) })
        GBtn("Thêm biểu tượng ra màn hình chính", { pinShortcut(ctx) }, Modifier.fillMaxWidth(), size = 14f, shape = RoundedCornerShape(50), v = 11.dp)
    }
    SCard("Gọi trợ lý") {
        ToggleRow("Giữ phím tăng âm lượng", AppState.assistVolume.value) { AppState.assistVolume.set(it) }
        PermRow("Trợ lý mặc định của máy", isDefaultAssistant(ctx)) {
            openFirst(ctx, Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS)
        }
        ToggleRow("Đọc câu trả lời thành tiếng", AppState.assistSpeak.value) { AppState.assistSpeak.set(it) }
    }
    if (QuickTile.canAdd) SCard("Ô trong bảng cài đặt nhanh") { QuickTile.entries.forEach { TileRow(it) } }
    SCard("Lumi hỏi lại trước lệnh nhanh") {
        ConfirmPick(LocalGuess.AUTO, "Khi dễ nhầm")
        ConfirmPick(LocalGuess.ALWAYS, "Luôn hỏi")
        ConfirmPick(LocalGuess.OFF, "Chỉ hỏi việc Tầng Cam")
    }
    Column {
        PageRow(SettingsPage.DAILY, "${DailySkills.all.size}")
        val need = rights(ctx).count { !it.ok }
        PageRow(SettingsPage.ACCESS, if (need == 0) "" else "Thiếu $need")
    }
}
