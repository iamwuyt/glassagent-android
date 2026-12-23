package com.glassagent.android.agent.local

import android.accessibilityservice.AccessibilityService
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.data.AppState
import com.glassagent.android.data.GlassMode
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private const val STEP = 10

private fun audio(ctx: Context) = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

private fun amount(m: LocalMatch) = m.args["n"]?.toDouble()?.roundToInt() ?: STEP

private fun level(m: LocalMatch, current: Int): Int = when (m.op) {
    "set" -> amount(m)
    "up" -> current + amount(m)
    else -> current - amount(m)
}.coerceIn(0, 100)

private fun appPage(ctx: Context, action: String) = Intent(action, Uri.parse("package:" + ctx.packageName))

private fun volume(m: LocalMatch, ctx: Context): LocalReply {
    val am = audio(ctx)
    val stream = AudioManager.STREAM_MUSIC
    val max = am.getStreamMaxVolume(stream)
    val before = am.getStreamVolume(stream)
    val want = level(m, before * 100 / max)
    var index = (want * max / 100.0).roundToInt()
    // Thanh âm lượng chỉ có khoảng 15 nấc, nên "to lên" phải nhích ít nhất một nấc.
    if (m.op == "up" && index <= before) index = before + 1
    if (m.op == "down" && index >= before) index = before - 1
    index = index.coerceIn(0, max)
    if (index > 0 && m.op != "down") am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0)
    am.setStreamVolume(stream, index, AudioManager.FLAG_SHOW_UI)
    Undo.push(m.name) { am.setStreamVolume(stream, before, AudioManager.FLAG_SHOW_UI) }
    return LocalReply("Âm lượng đang ở ${(index * 100.0 / max).roundToInt()}%.")
}

private fun mute(m: LocalMatch, ctx: Context): LocalReply {
    val off = m.op == "on"
    fun set(quiet: Boolean) = audio(ctx).adjustStreamVolume(AudioManager.STREAM_MUSIC, if (quiet) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
    set(off)
    Undo.push(m.name) { set(!off) }
    return LocalReply(if (off) "Đã tắt tiếng nhạc và video. Chuông gọi đến vẫn kêu." else "Đã bật tiếng lại.")
}

private fun brightness(m: LocalMatch, ctx: Context): LocalReply {
    if (!Settings.System.canWrite(ctx)) {
        open(ctx, appPage(ctx, Settings.ACTION_MANAGE_WRITE_SETTINGS))
        throw NeedsGrant("Bạn bật quyền \"Sửa đổi cài đặt hệ thống\" cho GlassAgent một lần, rồi nói lại nhé.")
    }
    val cr = ctx.contentResolver
    val before = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
    val auto = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
    val want = level(m, before * 100 / 255)
    Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
    // Mức 0 làm màn hình đen hẳn trên vài máy, không còn thấy đường để chỉnh lại.
    Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, (want * 255 / 100).coerceAtLeast(3))
    Undo.push(m.name) {
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, before)
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, auto)
    }
    return LocalReply("Độ sáng màn hình đang ở $want%.")
}

/** Bật tắt Không làm phiền. Chưa có quyền thì mở trang cấp quyền. */
private fun setQuiet(m: LocalMatch, ctx: Context) {
    val on = m.op == "on"
    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (!nm.isNotificationPolicyAccessGranted) {
        open(ctx, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        throw NeedsGrant(NEED_QUIET)
    }
    val before = nm.currentInterruptionFilter
    nm.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
    if (before != NotificationManager.INTERRUPTION_FILTER_UNKNOWN) Undo.push(m.name) { nm.setInterruptionFilter(before) }
}

private const val NEED_QUIET = "Bạn bật quyền Không làm phiền cho GlassAgent một lần, rồi nói lại nhé."

private fun quiet(m: LocalMatch, ctx: Context): LocalReply {
    setQuiet(m, ctx)
    return LocalReply(if (m.op == "on") "Đã bật Không làm phiền." else "Đã tắt Không làm phiền.")
}

private fun driving(m: LocalMatch, ctx: Context): LocalReply {
    setQuiet(m, ctx)
    return LocalReply(if (m.op == "on") "Đã bật chế độ lái xe: thông báo không còn nổi lên. Bạn đi an toàn nhé." else "Đã tắt chế độ lái xe, thông báo hiện lại như thường.")
}

private fun ringer(m: LocalMatch, ctx: Context): LocalReply {
    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val before = audio(ctx).ringerMode
    // Android chỉ đòi quyền khi chuyển vào hoặc ra khỏi im lặng.
    try {
        audio(ctx).ringerMode = when (m.op) {
            "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
            "silent" -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
    } catch (e: SecurityException) {
        if (nm.isNotificationPolicyAccessGranted) throw e
        open(ctx, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        throw NeedsGrant(NEED_QUIET)
    }
    Undo.push(m.name) { audio(ctx).ringerMode = before }
    return LocalReply(mapOf("vibrate" to "Đã chuyển sang chế độ rung.", "silent" to "Đã chuyển sang im lặng.").getOrDefault(m.op, "Đã bật chuông."))
}

private fun radio(m: LocalMatch, ctx: Context): LocalReply {
    val wifi = m.args["what"] == "wifi"
    val name = if (wifi) "Wi-Fi" else "Bluetooth"
    val page = Intent(if (wifi) Settings.ACTION_WIFI_SETTINGS else Settings.ACTION_BLUETOOTH_SETTINGS)
    val opened = if (wifi && Build.VERSION.SDK_INT >= 29 && m.op != "open") open(ctx, Intent(Settings.Panel.ACTION_WIFI), page) else open(ctx, page)
    if (!opened) throw LocalError("Máy này không cho mở cài đặt $name.")
    if (m.op == "open") return LocalReply("Đã mở cài đặt $name.", opened = true)
    return LocalReply("Android không cho ứng dụng tự gạt công tắc $name. Mình đã mở sẵn, bạn chạm để ${if (m.op == "on") "bật" else "tắt"} nhé.", opened = true)
}

private fun global(action: Int): Boolean {
    if (Build.VERSION.SDK_INT < 28) throw LocalError("Việc này cần Android 9 trở lên.")
    val service = GlassAccessibilityService.instance ?: throw LocalError("Bạn bật Dịch vụ Trợ năng của GlassAgent trước nhé, trong Cài đặt, mục Quyền.")
    return service.performGlobalAction(action)
}

private suspend fun torch(m: LocalMatch, ctx: Context): LocalReply {
    val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        ?: throw LocalError("Máy này không có đèn flash.")
    try {
        cm.setTorchMode(id, m.op == "on")
        Undo.push(m.name) { cm.setTorchMode(id, m.op != "on") }
    } catch (_: Exception) {
        throw LocalError("Máy ảnh đang được ứng dụng khác dùng nên chưa bật được đèn pin.")
    }
    return LocalReply(if (m.op == "on") "Đã bật đèn pin." else "Đã tắt đèn pin.")
}

private suspend fun screenshot(): LocalReply {
    delay(400) // chờ bàn phím và hiệu ứng bấm nút tan hết
    if (!global(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)) throw LocalError("Máy không cho chụp màn hình lúc này.")
    delay(1_200) // Android bỏ qua ảnh nếu có gì che lên ngay lúc chụp
    return LocalReply("Đã chụp màn hình, ảnh nằm trong thư viện ảnh.")
}

/** Nhóm 1 (01 đến 10), chế độ lái xe và chuông rung. */
internal val systemActions: Map<String, LocalHandler> = mapOf(
    "01" to { m, ctx -> volume(m, ctx) },
    "02" to { m, ctx -> mute(m, ctx) },
    "03" to { m, ctx -> brightness(m, ctx) },
    "04" to { m, ctx -> quiet(m, ctx) },
    "05" to { m, ctx -> radio(m, ctx) },
    "06" to { _, _ ->
        if (!global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)) throw LocalError("Máy không cho khóa màn hình lúc này.")
        LocalReply("Đã khóa màn hình.", opened = true)
    },
    "07" to { m, ctx -> torch(m, ctx) },
    "08" to { m, _ ->
        val before = AppState.glassMode.value
        AppState.glassMode.set(m.op)
        Undo.push(m.name) { AppState.glassMode.set(before) }
        LocalReply("Đã chuyển sang giao diện ${GlassMode.fromKey(m.op).label}.")
    },
    "09" to { _, _ -> screenshot() },
    "10" to { m, ctx ->
        val on = m.op == "on"
        val before = AppState.lumiSaver.value
        AppState.lumiSaver.set(on)
        Undo.push(m.name) { AppState.lumiSaver.set(before) }
        val page = open(ctx, Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
        LocalReply(
            (if (on) "Lumi đã giảm chuyển động xuống 24 khung hình mỗi giây." else "Lumi đã chuyển động bình thường lại.") +
                if (page) " Mình mở sẵn trang Tiết kiệm pin để bạn ${if (on) "bật" else "tắt"} cho cả máy." else "",
            opened = page,
        )
    },
    "87" to { m, ctx -> driving(m, ctx) },
    "180" to { m, ctx -> ringer(m, ctx) },
)
