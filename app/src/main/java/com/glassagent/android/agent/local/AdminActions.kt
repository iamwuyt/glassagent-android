package com.glassagent.android.agent.local

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import com.glassagent.android.MainActivity
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.agent.RunLog
import com.glassagent.android.agent.local.LocalMath.fold
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Skill
import com.glassagent.android.data.SkillRepository
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.overlay.MiniBarService
import com.glassagent.android.sound.Sounds
import com.glassagent.android.ui.lumi.LumiAsk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val MAX_IMPORT = 5 * 1024 * 1024
private const val MAX_NEW = 40

private fun home(ctx: Context): Boolean {
    if (AppForeground.inApp.value) return false
    if (!open(ctx, Intent(ctx, MainActivity::class.java))) throw LocalError("Bạn mở GlassAgent rồi ra lệnh lại nhé.")
    return true
}

private fun pin(ctx: Context, bubble: Boolean): LocalReply {
    if (!Settings.canDrawOverlays(ctx)) {
        open(ctx, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)))
        throw NeedsGrant("Bạn bật quyền \"Hiển thị trên ứng dụng khác\" cho GlassAgent một lần, rồi nói lại nhé.")
    }
    runCatching { MiniBarService.pin(ctx, bubble) }.onFailure { throw LocalError("Bạn mở GlassAgent rồi ra lệnh lại nhé.") }
    return LocalReply((if (bubble) "Đã chuyển sang bong bóng nổi" else "Đã thu về Mini-Bar") + ", bạn sẽ thấy khi rời GlassAgent. Bấm nút dừng trên đó để cất đi.")
}

private fun miniBar(m: LocalMatch, ctx: Context): LocalReply {
    if (m.op != "big") return pin(ctx, bubble = false)
    MiniBarService.unpin(ctx)
    return LocalReply("Đã mở lại GlassAgent đầy đủ.", opened = home(ctx))
}

/** Không kèm API key, mã ghép đôi hay nội dung trò chuyện. */
internal fun backupJson(): String {
    fun <T> all(items: List<T>, one: (T) -> JSONObject) = JSONArray().apply { items.forEach { put(one(it)) } }
    val settings = JSONObject().put("glassMode", AppState.glassMode.value).put("theme", AppState.theme.value).put("wallpaperAuto", AppState.wallpaperAuto.value)
        .put("soundOn", AppState.soundOn.value).put("soundTimbre", AppState.soundTimbre.value).put("soundVolume", AppState.soundVolume.value).put("musicVolume", AppState.musicVolume.value)
        .put("runMode", AppState.runMode.value).put("riskOrange", AppState.riskOrange.value).put("lumiEyes", AppState.lumiEyes.value).put("workApp", AppState.workApp.value)
    return JSONObject().put("app", "GlassAgent").put("schema", "glassagent-backup-1").put("exportedAt", SkillRepository.nowIso()).put("settings", settings)
        .put("skills", all(AppState.skills.toList(), SkillRepository::skillToJson))
        .put("memories", all(AppState.memories.toList()) { JSONObject().put("tag", it.tag).put("text", it.text) })
        .put("schedules", all(AppState.schedules.toList()) { JSONObject().put("sourceName", it.sourceName).put("hour", it.hour).put("minute", it.minute).put("freq", it.freq).put("enabled", it.enabled) })
        .toString(2)
}

private suspend fun keepJson(ctx: Context, label: String, name: String, text: String) = withContext(Dispatchers.IO) {
    val saved = Storage.save(ctx, name, "application/json") { it.write(text.toByteArray()) }
    Undo.push(label) { saved.delete() }
}

/** Kĩ Năng trong tệp: bản sao lưu GlassAgent, tệp của PC, một Kĩ Năng hoặc một danh sách. Luôn cấp mã mới để không đè lên cái đang có. */
internal fun readSkills(text: String): List<Skill> {
    val body = text.trim().removePrefix("\uFEFF")
    val items = if (body.startsWith("[")) JSONArray(body) else JSONObject(body).let { o ->
        o.optJSONArray("skills") ?: o.optJSONArray("playbooks") ?: JSONArray().put(o.optJSONObject("skill") ?: o)
    }
    return (0 until items.length()).mapNotNull { items.optJSONObject(it) }.mapNotNull { o ->
        val skill = o.optJSONObject("android_skill") ?: o
        val name = skill.optString("name").ifBlank { o.optString("title") }.trim().take(80)
        val steps = skill.optJSONArray("steps") ?: return@mapNotNull null
        if (name.isEmpty()) return@mapNotNull null
        // Quy trình của PC viết từng bước bằng lời: Agent trên điện thoại đọc phần hướng dẫn đó.
        val words = (0 until steps.length()).map { steps.optString(it) }.takeIf { steps.length() > 0 && steps.opt(0) is String }
        val base = if (words == null) SkillRepository.skillFromJson(skill) else Skill(id = "", name = name, trigger = "", steps = emptyList(), memories = emptyList(), guide = words.take(60).map { it.take(1000) })
        base.copy(id = "sk_nhap_${System.nanoTime()}", name = name)
    }
}

private suspend fun bringIn(ctx: Context): LocalReply = PickActivity.use(ctx, Pick.FILES) { uris ->
    val name = Storage.nameOf(ctx, uris[0])
    val raw = ctx.contentResolver.openInputStream(uris[0])?.use { from ->
        val part = ByteArray(MAX_IMPORT + 1)
        var n = 0
        while (n < part.size) n += from.read(part, n, part.size - n).takeIf { it > 0 } ?: break
        if (n > MAX_IMPORT) throw LocalError("\"$name\" nặng quá, không giống tệp quy trình.")
        String(part, 0, n)
    } ?: throw LocalError("Không đọc được \"$name\".")
    val found = try {
        readSkills(raw)
    } catch (_: JSONException) {
        throw LocalError("\"$name\" không phải tệp quy trình của GlassAgent.")
    }
    if (found.isEmpty()) throw LocalError("Không thấy quy trình nào trong \"$name\".")
    val have = AppState.skills.map { fold(it.name) }.toSet()
    val fresh = found.filter { fold(it.name) !in have }.distinctBy { fold(it.name) }.take(MAX_NEW)
    if (fresh.isEmpty()) return@use LocalReply("Các quy trình trong tệp này bạn đều có rồi.")
    val ids = fresh.map { it.id }.toSet()
    fun store(change: () -> Unit) = AppState.onMain {
        change()
        SkillRepository.saveAll(ctx, AppState.skills.toList())
    }
    store { AppState.skills.addAll(fresh) }
    Undo.push("Nhập quy trình") { store { AppState.skills.removeAll { it.id in ids } } }
    val skipped = found.size - fresh.size
    LocalReply(
        "Đã nhập ${fresh.size} quy trình: ${fresh.take(5).joinToString(", ") { it.name }}${if (fresh.size > 5) " và các quy trình khác" else ""}." +
            (if (skipped > 0) " Bỏ qua $skipped quy trình trùng tên." else "") + " Mình chỉ lấy quy trình, cài đặt trong tệp để nguyên. Bạn đọc qua các bước trước khi chạy nhé.",
    )
}

/** Lần Agent chạy gần nhất; chưa từng chạy Agent thì lấy lệnh tại máy gần nhất. */
private fun lastLog(ctx: Context): String {
    val all = RunLog.list(ctx)
    return (all.firstOrNull { !it.id.endsWith(RunLog.LOCAL) } ?: all.firstOrNull())?.id ?: throw LocalError("Chưa có nhật ký nào.")
}

private suspend fun saveLog(ctx: Context): LocalReply {
    val id = lastLog(ctx)
    val run = RunLog.load(ctx, id) ?: throw LocalError("Không đọc được nhật ký.")
    val name = "Nhật ký ${Storage.stamp()}.json"
    keepJson(ctx, "Xuất nhật ký", name, RunLog.export(run))
    return LocalReply("Đã lưu ${run.entries.size} dòng nhật ký vào ${Storage.SHOWN}/$name. Tệp có ảnh thu nhỏ màn hình, bạn xem qua trước khi gửi cho ai nhé.")
}

private fun selfCheck(ctx: Context): LocalReply {
    fun has(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    val power = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val rows = listOf(
        GlassAccessibilityService.isEnabled(ctx) to "Dịch vụ Trợ năng, để Agent bấm giúp",
        Settings.canDrawOverlays(ctx) to "Hiển thị trên ứng dụng khác, để có Mini-Bar",
        (Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()) to "Quản lý tất cả tệp",
        has(Manifest.permission.RECORD_AUDIO) to "Micro",
        has(Manifest.permission.CAMERA) to "Máy ảnh",
        nm.areNotificationsEnabled() to "Thông báo",
        LocalTimers.exact(ctx) to "Báo thức đúng giờ",
        Settings.System.canWrite(ctx) to "Sửa cài đặt hệ thống, để chỉnh độ sáng và cỡ chữ",
        nm.isNotificationPolicyAccessGranted to "Không làm phiền",
        power.isIgnoringBatteryOptimizations(ctx.packageName) to "Chạy nền không bị tối ưu pin",
    ).sortedBy { it.first }
    val bad = rows.count { !it.first }
    return LocalReply(
        (if (bad == 0) "Mọi quyền đều đã bật:" else "Có $bad quyền chưa bật, chỉ cần khi bạn dùng tới:") + "\n" + rows.joinToString("\n") { (ok, name) -> "${if (ok) "Được" else "Chưa"}: $name" } +
            if (bad == 0) "" else "\nBạn bật trong Cài đặt, mục Quyền hệ thống.",
    )
}

/** Nhóm 20: quản lý chính GlassAgent. */
internal val adminActions: Map<String, LocalHandler> = mapOf(
    "191" to { m, ctx -> miniBar(m, ctx) },
    "192" to { m, ctx -> pin(ctx, bubble = m.op == "orb") },
    "193" to { m, _ ->
        val before = AppState.soundOn.value
        AppState.soundOn.set(m.op == "on")
        if (m.op != "on") Sounds.stop()
        Undo.push("Tắt hoặc bật tiếng Lumi") { AppState.soundOn.set(before) }
        LocalReply(if (m.op == "on") "Đã bật lại tiếng của Lumi." else "Đã tắt mọi tiếng của Lumi. Chuông hẹn giờ vẫn kêu.")
    },
    "194" to { m, _ ->
        val before = AppState.soundTimbre.value
        AppState.soundTimbre.set(m.op)
        Undo.push("Đổi chất âm Lumi") { AppState.soundTimbre.set(before) }
        Sounds.sfx("done")
        LocalReply("Lumi dùng chất âm ${mapOf("glass" to "Thủy tinh", "water" to "Giọt nước", "minimal" to "Tối giản")[m.op]}.")
    },
    "195" to { m, _ ->
        withContext(Dispatchers.Main) { LumiAsk.change(rest = m.op == "rest") }
        LocalReply(if (m.op == "rest") "Lumi đã về nhịp thở bình thường." else "Lumi vừa đổi nét mặt.")
    },
    "196" to { _, ctx ->
        val name = "Sao lưu GlassAgent ${Storage.stamp()}.json"
        keepJson(ctx, "Sao lưu GlassAgent", name, backupJson())
        LocalReply("Đã lưu Kĩ Năng, trí nhớ, lịch và cài đặt vào ${Storage.SHOWN}/$name. Tệp không có API key và không có nội dung trò chuyện.")
    },
    "197" to { _, ctx -> bringIn(ctx) },
    "198" to { _, ctx ->
        val id = withContext(Dispatchers.IO) { lastLog(ctx) }
        val opened = home(ctx)
        withContext(Dispatchers.Main) { AppState.logRunId = id }
        LocalReply("Đã mở nhật ký gần nhất.", opened)
    },
    "199" to { _, ctx -> saveLog(ctx) },
    "200" to { _, ctx -> selfCheck(ctx) },
)
