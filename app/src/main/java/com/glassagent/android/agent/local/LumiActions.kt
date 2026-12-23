package com.glassagent.android.agent.local

import android.Manifest
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract.CommonDataKinds.Phone
import com.glassagent.android.MainActivity
import com.glassagent.android.R
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.assist.AssistActivity
import com.glassagent.android.assist.AssistTileService
import com.glassagent.android.data.AppState
import com.glassagent.android.data.ScheduleRepository
import com.glassagent.android.data.StrPref
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.ui.components.Perms
import com.glassagent.android.ui.lumi.LumiEyes
import com.glassagent.android.ui.lumi.LumiFrame
import com.glassagent.android.ui.lumi.LumiMood
import com.glassagent.android.ui.lumi.LumiRenderer
import com.glassagent.android.ui.lumi.Welcome
import com.glassagent.android.widget.LumiTallWidget
import com.glassagent.android.widget.LumiWidgets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Normalizer

private const val PORTRAIT = 1000
private const val LOOK_TAB = 3
private val RUN_MODES = mapOf("hybrid" to "kết hợp kịch bản và AI", "script" to "thuần kịch bản, không gọi AI", "ai" to "thuần AI")
private val EYES = mapOf("auto" to "tự đổi theo màu nền", "white" to "màu trắng", "black" to "màu đen")
private val GLASSES = mapOf("light" to ("light" to "sáng"), "glass" to ("liquid" to "kính lỏng"), "dark" to ("dark" to "tối"))
private val STOPS by lazy {
    mapOf(
        "battery" to (AppState.lowBattery to "pin yếu"), "wifi" to (AppState.wifiLost to "đổi hoặc mất Wi-Fi"),
        "captcha" to (AppState.captcha to "gặp mã xác minh"), "quota" to (AppState.targetLimitOn to "đủ số lượt đã đặt"),
    )
}

/** Đưa GlassAgent ra trước mặt nếu người dùng đang ở ứng dụng khác. Trả về true khi vừa chuyển màn hình. */
private fun toGlass(ctx: Context): Boolean {
    if (AppForeground.inApp.value) return false
    if (!open(ctx, Intent(ctx, MainActivity::class.java))) throw LocalError("Bạn mở GlassAgent rồi ra lệnh lại nhé.")
    return true
}

private fun choose(label: String, pref: StrPref, value: String, said: String): LocalReply {
    val before = pref.value
    pref.set(value)
    if (before != value) Undo.push(label) { pref.set(before) }
    return LocalReply(said)
}

// ---------- danh bạ ----------
internal class Contact(val name: String, val phone: String)

internal fun plainName(text: String) = LocalText.noTone(text).lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

private fun toned(text: String) = Normalizer.normalize(text, Normalizer.Form.NFC).lowercase().replace(Regex("[^\\p{L}\\p{Nd}]+"), " ").trim()

/** Người khớp nhất với [said]: đúng cả tên trước, rồi mới tới tên có chứa đủ các chữ đã nói. Nói có dấu thì tìm người khớp cả dấu trước, để "Tuấn" không thành "Tuân". */
internal fun matching(all: List<Contact>, said: String): List<Contact> {
    fun find(form: (String) -> String): List<Contact> {
        val want = form(said)
        if (want.isEmpty()) return emptyList()
        return all.filter { form(it.name) == want }.ifEmpty { all.filter { " ${form(it.name)} ".contains(" $want ") } }
    }
    val exact = if (toned(said) == plainName(said)) emptyList() else find(::toned)
    return exact.ifEmpty { find(::plainName) }.distinctBy { plainName(it.name) to it.phone.filter(Char::isDigit) }
}

private suspend fun contacts(ctx: Context): List<Contact> = withContext(Dispatchers.IO) {
    ctx.contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, "${Phone.IS_SUPER_PRIMARY} DESC, ${Phone.IS_PRIMARY} DESC")
        ?.use { c -> buildList { while (c.moveToNext()) add(Contact(c.getString(0).orEmpty(), c.getString(1).orEmpty())) } }.orEmpty().filter { it.phone.isNotBlank() }
}

private suspend fun call(m: LocalMatch, ctx: Context): Plan {
    if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
        if (AppForeground.inApp.value) Perms.ask?.invoke(Manifest.permission.READ_CONTACTS) {}
        throw LocalError("Mình cần quyền xem danh bạ để tìm số. Bạn mở GlassAgent, cho phép rồi nói lại nhé. Danh bạ chỉ đọc trên máy, không gửi đi đâu.")
    }
    val found = matching(contacts(ctx), m.args.getValue("text"))
    if (found.isEmpty()) throw HandOver()
    val people = found.map { plainName(it.name) }.distinct()
    if (people.size > 1) return Plan("") {
        LocalReply("Danh bạ có ${people.size} người khớp: ${found.distinctBy { plainName(it.name) }.take(6).joinToString(", ") { it.name }}. Bạn nói rõ tên hơn nhé.")
    }
    val who = found[0]
    return Plan("Mở màn hình gọi cho ${who.name}, số ${who.phone}." + if (found.size > 1) " Người này còn ${found.size - 1} số khác trong danh bạ." else "") {
        if (!open(ctx, Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", who.phone, null)))) throw LocalError("Máy này không gọi điện được.")
        LocalReply("Đã điền số của ${who.name}, bạn bấm nút gọi nhé.", opened = true)
    }
}

// ---------- lịch, Agent ----------
private fun schedules(m: LocalMatch, ctx: Context): LocalReply {
    val all = AppState.schedules.toList()
    if (all.isEmpty()) return LocalReply("Bạn chưa đặt lịch tự động nào. Tạo ở Cài đặt, mục Kĩ Năng nhé.")
    fun line(name: String, h: Int, min: Int, freq: String) = "%02d:%02d".format(h, min) + " $name, ${ScheduleRepository.freqLabel(freq).lowercase()}"
    if (m.op == "view") return LocalReply(all.joinToString("\n") { "${line(it.sourceName, it.hour, it.minute, it.freq)}: ${if (it.enabled) "đang bật" else "đang tắt"}" })
    val want = plainName(m.args.getValue("text"))
    val found = all.filter { " ${plainName(it.sourceName)} ".contains(" $want ") }
    if (found.isEmpty()) throw LocalError("Không có lịch nào tên \"${m.args["text"]}\". Bạn đang có: ${all.joinToString(", ") { it.sourceName }}.")
    val on = m.op == "on"
    val change = found.filter { it.enabled != on }
    if (change.isEmpty()) return LocalReply("Lịch \"${found[0].sourceName}\" ${if (on) "đang bật" else "đang tắt"} rồi.")
    val app = ctx.applicationContext
    change.forEach { LumiWidgets.toggleSchedule(app, it.id) }
    Undo.push(m.name) { change.forEach { LumiWidgets.toggleSchedule(app, it.id) } }
    return LocalReply("Đã ${if (on) "bật" else "tắt"} lịch \"${change.joinToString("\", \"") { it.sourceName }}\".")
}

private fun hold(m: LocalMatch): LocalReply {
    val s = AgentRuntime.ui.value
    if (!s.running) throw LocalError("Agent đang không chạy việc nào trên điện thoại này.")
    val pause = m.op == "pause"
    if (s.paused == pause) return LocalReply(if (pause) "Agent đang tạm dừng rồi." else "Agent đang chạy rồi.")
    AgentRuntime.togglePause()
    return LocalReply(if (pause) "Đã tạm dừng Agent. Nói \"tiếp tục trên điện thoại này\" để chạy tiếp." else "Agent chạy tiếp rồi.")
}

private fun runMode(m: LocalMatch): LocalReply {
    val mode = m.args.getValue("q")
    return choose(m.name, AppState.runMode, mode, "Agent trên điện thoại này chuyển sang ${RUN_MODES.getValue(mode)}.")
}

private fun smartStop(m: LocalMatch): LocalReply {
    if (m.op == "view") return LocalReply("Agent tự dừng khi:\n" + STOPS.values.joinToString("\n") { (pref, name) -> "$name: ${if (pref.value) "đang bật" else "đang tắt"}" })
    val (pref, name) = STOPS.getValue(m.args.getValue("q"))
    val on = m.op == "on"
    return flip(m.name, pref, on, if (on) "Agent sẽ tự dừng khi $name." else "Agent không tự dừng khi $name nữa. Các chốt an toàn khác vẫn giữ nguyên.")
}

// ---------- widget, phím tắt ----------
private fun widgetGlass(m: LocalMatch, ctx: Context): LocalReply {
    val (key, name) = GLASSES.getValue(m.args.getValue("q"))
    val done = choose(m.name, AppState.widgetGlass, key, "Mọi widget của GlassAgent đã chuyển sang kiểu $name. Màu trong app giữ nguyên.")
    LumiWidgets.refresh(ctx)
    return done
}

private fun greetOnWidget(ctx: Context): LocalReply {
    val (on, seed) = AppState.widgetGreet.value to AppState.greetSeed.value
    AppState.widgetGreet.set(true)
    if (on) AppState.greetSeed.set((seed + 1) % 1000) // đang hiện rồi thì đổi sang câu khác
    Undo.push("Lời chào trên widget") {
        AppState.widgetGreet.set(on)
        AppState.greetSeed.set(seed)
        LumiWidgets.refresh(ctx)
    }
    LumiWidgets.refresh(ctx)
    val placed = AppWidgetManager.getInstance(ctx)?.getAppWidgetIds(ComponentName(ctx, LumiTallWidget::class.java))?.isNotEmpty() == true
    return LocalReply("\"${LumiWidgets.greeting()}\"\n" + if (placed) "Câu này đang hiện trên widget Lumi cao, tự đổi theo buổi trong ngày." else "Lời chào hiện trên widget Lumi cao. Bạn nhấn giữ màn hình chính, chọn Tiện ích để đặt widget đó nhé.")
}

private fun shortcut(ctx: Context): LocalReply {
    if (Build.VERSION.SDK_INT >= 33) {
        val bar = ctx.getSystemService(StatusBarManager::class.java)
        // Hệ thống chỉ hiện câu hỏi khi ứng dụng đang mở trên màn hình.
        if (bar != null && AppForeground.inApp.value) {
            bar.requestAddTileService(ComponentName(ctx, AssistTileService::class.java), "Trợ lý GlassAgent", Icon.createWithResource(ctx, R.drawable.ic_assist), ctx.mainExecutor) {}
            return LocalReply("Bạn bấm Thêm ở câu hỏi vừa hiện. Sau đó vuốt từ trên xuống và chạm ô \"Trợ lý GlassAgent\" là Lumi nghe ngay.")
        }
    }
    val pins = ctx.getSystemService(ShortcutManager::class.java)
    if (pins?.isRequestPinShortcutSupported != true) throw LocalError("Màn hình chính này không cho ứng dụng tự thêm phím tắt. Bạn vuốt từ trên xuống, bấm nút sửa rồi kéo ô \"Trợ lý GlassAgent\" vào nhé.")
    pins.requestPinShortcut(
        ShortcutInfo.Builder(ctx, "lumi_talk").setShortLabel("Gọi Lumi").setIcon(Icon.createWithResource(ctx, R.mipmap.ic_launcher))
            .setIntent(Intent(ctx, AssistActivity::class.java).setAction(Intent.ACTION_ASSIST)).build(),
        null,
    )
    return LocalReply("Bạn đồng ý ở câu hỏi vừa hiện, phím tắt \"Gọi Lumi\" sẽ nằm ở màn hình chính.")
}

// ---------- Lumi ----------
private suspend fun portrait(ctx: Context): LocalReply = withContext(Dispatchers.Default) {
    val bmp = Bitmap.createBitmap(PORTRAIT, PORTRAIT, Bitmap.Config.ARGB_8888)
    LumiRenderer().draw(Canvas(bmp), PORTRAIT.toFloat(), 0.4f, LumiFrame(LumiMood.HAPPY).apply { flow = 0.4 }, AppState.isLightGlass())
    LocalReply("Đã lưu Lumi cỡ $PORTRAIT x $PORTRAIT, nền trong suốt: ${keepPicture(ctx, "Xuất ảnh Lumi", bmp, "Lumi ${Storage.stamp()}.png")}")
}

/** Màu, hình nền, mắt Lumi và kiểu widget cùng giá trị sẵn có của chúng. */
private fun lookPrefs() = listOf(AppState.glassMode to "light", AppState.theme to "white", AppState.wallpaperAuto to "off", AppState.lumiEyes to "auto", AppState.widgetGlass to "")
private fun lookSwitches() = listOf(AppState.lumiGaze to true, AppState.lumiSaver to false, AppState.lumiEase to false, AppState.widgetGreet to false, AppState.oneHand to false)

private fun freshLook(ctx: Context): Plan {
    val words = lookPrefs().map { (pref, _) -> pref to pref.value }
    val switches = lookSwitches().map { (pref, _) -> pref to pref.value }
    fun settle() {
        AppState.pickEyes(LumiEyes.fromKey(AppState.lumiEyes.value))
        LumiWidgets.refresh(ctx)
    }
    if (words.map { it.second } == lookPrefs().map { it.second } && switches.map { it.second } == lookSwitches().map { it.second }) {
        return Plan("") { LocalReply("Giao diện đang đúng mặc định rồi.") }
    }
    return Plan("Đưa màu, hình nền, mắt Lumi và kiểu widget về mặc định: màu Sáng, nền trắng #FFFFFF. Khóa API, cuộc trò chuyện và cài đặt khác giữ nguyên.") {
        lookPrefs().forEach { (pref, fresh) -> pref.set(fresh) }
        lookSwitches().forEach { (pref, fresh) -> pref.set(fresh) }
        settle()
        Undo.push("Đưa giao diện về mặc định") {
            words.forEach { (pref, old) -> pref.set(old) }
            switches.forEach { (pref, old) -> pref.set(old) }
            settle()
        }
        LocalReply("Giao diện đã về mặc định: màu Sáng, nền trắng. Nói \"hoàn tác\" nếu bạn muốn lấy lại như cũ.")
    }
}

/** Nhóm 48 đến 50: gọi Lumi, widget và cách Lumi hiện ra. */
internal val lumiActions: Map<String, LocalHandler> = mapOf(
    "482" to { _, ctx ->
        if (!open(ctx, Intent(ctx, AssistActivity::class.java))) throw LocalError("Bạn mở GlassAgent rồi giữ nút ↑ để nói nhé.")
        LocalReply("Lumi đang nghe.", opened = true)
    },
    "483" to { m, ctx -> schedules(m, ctx) },
    "485" to { m, _ -> hold(m) },
    "487" to { m, ctx -> widgetGlass(m, ctx) },
    "489" to { _, ctx -> shortcut(ctx) },
    "490" to { _, ctx -> greetOnWidget(ctx) },
    "491" to { _, ctx ->
        if (Welcome.still(ctx)) throw LocalError("Máy đang tắt hiệu ứng chuyển động nên mình không phát đoạn mở app.")
        val opened = toGlass(ctx)
        Welcome.replayIntro(ctx)
        LocalReply("Lumi chào lại từ đầu đây.", opened)
    },
    "492" to { _, ctx ->
        val opened = toGlass(ctx)
        Welcome.replayTour()
        LocalReply("Đã mở lại hướng dẫn 8 bước.", opened)
    },
    "493" to { _, ctx ->
        val opened = toGlass(ctx)
        AppState.settingsTab = LOOK_TAB
        AppState.settingsOpen = true
        LocalReply("Đã mở phần nghe thử tiếng và nhạc của Lumi trong Cài đặt, mục Giao diện.", opened)
    },
    "494" to { m, _ -> (m.op == "on").let { on -> flip(m.name, AppState.lumiGaze, on, if (on) "Mắt Lumi sẽ nhìn theo ngón tay bạn." else "Mắt Lumi thôi nhìn theo ngón tay.") } },
    "495" to { m, _ ->
        val before = LumiEyes.fromKey(AppState.lumiEyes.value)
        AppState.pickEyes(LumiEyes.fromKey(m.args["q"]))
        Undo.push(m.name) { AppState.pickEyes(before) }
        LocalReply("Mắt Lumi giờ ${EYES.getValue(m.args.getValue("q"))}.")
    },
    "496" to { _, ctx -> portrait(ctx) },
    "498" to { m, _ -> runMode(m) },
    "499" to { m, _ -> smartStop(m) },
)

internal val lumiPlans: Map<String, LocalPlanner> = mapOf(
    "471" to { m, ctx -> call(m, ctx) },
    "500" to { _, ctx -> freshLook(ctx) },
)
