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
import androidx.compose.runtime.Composable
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
import com.glassagent.android.data.AppState
import com.glassagent.android.data.DailySkills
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
private fun ConfirmPick(mode: String, name: String, desc: String) {
    val on = AppState.localConfirm.value == mode
    Row(Modifier.fillMaxWidth().tap { AppState.localConfirm.set(mode) }.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PickGlyph(on, Modifier.padding(top = 1.dp))
        Column(Modifier.weight(1f)) {
            GText(name, size = 11.5f, weight = if (on) FontWeight.SemiBold else FontWeight.Medium)
            GText(desc, size = 10f, alpha = 0.7f, lineHeight = 14f)
        }
    }
}

@Composable
fun AssistTab() {
    val ctx = LocalContext.current
    AppState.permTick
    val micOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    SCard("Trợ lý giọng nói") {
        GText("Gọi trợ lý ở bất kỳ ứng dụng nào rồi nói yêu cầu. Trợ lý trả lời bằng giọng nói hoặc tự bấm trên màn hình để làm giúp bạn. Mỗi yêu cầu chỉ chạy 1 lần.", size = 10.5f, alpha = 0.8f)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GBtn("Thử ngay", { AppState.settingsOpen = false; Assistant.open(ctx) }, Modifier.weight(1f), warm = true, size = 10.5f, v = 7.dp)
            GBtn("Thêm biểu tượng", { pinShortcut(ctx) }, Modifier.weight(1f), size = 10.5f, v = 7.dp)
        }
    }
    SCard("Nói được gì") {
        GText("Có sẵn ${DailySkills.all.size} quy trình hằng ngày, ví dụ \"Đặt báo thức 6 giờ sáng\", \"Bật đèn pin\", \"Chỉ đường đến chợ Bến Thành\". Nói thiếu thông tin thì trợ lý sẽ hỏi lại.", size = 10.5f, alpha = 0.8f)
        GBtn("Xem cả ${DailySkills.all.size} quy trình", { AppState.settingsTab = 1; AppState.skillsSub = DAILY_SUB }, Modifier.fillMaxWidth(), size = 10.5f, v = 7.dp)
    }
    SCard("Lumi xác nhận trước khi chạy lệnh nhanh") {
        ConfirmPick(LocalGuess.AUTO, "Chỉ hỏi khi dễ nhầm", "Câu không dấu, thiếu thông tin, có lệnh gần nghĩa, hoặc lệnh đổi trạng thái máy, dọn xóa và điều khiển máy khác.")
        ConfirmPick(LocalGuess.ALWAYS, "Luôn xác nhận mọi lệnh nhanh", "Lệnh nào làm ngay tại máy cũng hỏi trước.")
        ConfirmPick(LocalGuess.OFF, "Chạy ngay lệnh an toàn", "Chỉ hỏi việc Tầng Cam.")
        GText("Khi đang nói với trợ lý, bạn trả lời bằng lời cũng được: \"đúng rồi\", \"hủy\" hoặc \"hỏi AI\".", size = 10f, alpha = 0.65f)
    }
    HabitsCard()
    SCard("Phím tắt gọi trợ lý") {
        ToggleRow("Giữ phím tăng âm lượng khoảng 1 giây", AppState.assistVolume.value) { AppState.assistVolume.set(it) }
        PermRow("Trợ lý mặc định của máy (giữ phím nguồn, vuốt góc)", isDefaultAssistant(ctx)) {
            openFirst(ctx, Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS)
        }
        GText("Cũng có thể kéo ô \"Trợ lý GlassAgent\" vào bảng cài đặt nhanh, hoặc nhấn giữ biểu tượng ứng dụng rồi chọn Trợ lý. Phím âm lượng cần bật Trợ năng và mở khóa màn hình.", size = 10f, alpha = 0.65f)
    }
    SCard("Quyền cần có") {
        PermRow("Micro", micOk) { Perms.ask?.invoke(Manifest.permission.RECORD_AUDIO) {} }
        PermRow("Dịch vụ Trợ năng (tự bấm)", GlassAccessibilityService.isEnabled(ctx)) { Pickers.openAccessibility() }
        PermRow("Hiển thị trên ứng dụng khác", Settings.canDrawOverlays(ctx)) { Pickers.requestOverlay() }
        if ((Build.MANUFACTURER ?: "").lowercase() in setOf("xiaomi", "poco", "redmi")) {
            GText("Máy Xiaomi, POCO, Redmi: mở Thông tin ứng dụng > Quyền khác, bật \"Hiển thị cửa sổ bật lên khi chạy trong nền\" để phím âm lượng gọi được trợ lý.", size = 10f, alpha = 0.75f)
        }
    }
    SCard("Trả lời") {
        ToggleRow("Đọc câu trả lời thành tiếng", AppState.assistSpeak.value) { AppState.assistSpeak.set(it) }
        GText("Gửi, đăng, xóa vẫn hỏi duyệt trên Mini-Bar. Tiền, OTP, mật khẩu luôn bị khóa. Hội thoại lưu trong Lịch sử theo ngày.", size = 10f, alpha = 0.65f)
    }
}
