package com.glassagent.android.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.glassagent.android.agent.local.LocalActionRegistry
import com.glassagent.android.agent.local.PersonalHabits
import com.glassagent.android.agent.skills.SkillPhrase
import com.glassagent.android.sound.Sounds
import com.glassagent.android.ui.lumi.LumiEyes
import com.glassagent.android.ui.lumi.LumiRenderer
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

class BoolPref(private val sp: SharedPreferences, private val key: String, def: Boolean) {
    var value: Boolean by mutableStateOf(sp.getBoolean(key, def))
        private set

    fun set(v: Boolean) {
        value = v
        sp.edit().putBoolean(key, v).apply()
    }

    fun toggle() = set(!value)
}

class StrPref(private val sp: SharedPreferences, private val key: String, def: String) {
    var value: String by mutableStateOf(sp.getString(key, def) ?: def)
        private set

    fun set(v: String) {
        value = v
        sp.edit().putString(key, v).apply()
    }
}

class IntPref(private val sp: SharedPreferences, private val key: String, def: Int) {
    var value: Int by mutableStateOf(sp.getInt(key, def))
        private set

    fun set(v: Int) {
        value = v
        sp.edit().putInt(key, v).apply()
    }
}

class FloatPref(private val sp: SharedPreferences, private val key: String, def: Float) {
    var value: Float by mutableStateOf(sp.getFloat(key, def))
        private set

    fun set(v: Float) {
        value = v
        sp.edit().putFloat(key, v).apply()
    }
}

object AppState {
    private const val HOLD_HINT_OPENS = 3

    lateinit var app: Context
    private lateinit var sp: SharedPreferences
    lateinit var keys: EncryptedKeyStore
    private val main = Handler(Looper.getMainLooper())

    // ----- Giao diện -----
    lateinit var userName: StrPref
    lateinit var glassMode: StrPref
    lateinit var theme: StrPref
    /** "off", "time" (theo khung giờ) hoặc "mode" (theo chế độ làm việc). */
    lateinit var wallpaperAuto: StrPref
    lateinit var lumiEyes: StrPref

    /** Khung giờ theo đồng hồ máy, MainActivity cập nhật mỗi phút. */
    var clockSlot by mutableStateOf(slotNow())
        private set
    lateinit var ripple: BoolPref
    lateinit var soundOn: BoolPref
    lateinit var soundTimbre: StrPref
    lateinit var soundVolume: IntPref // hiệu ứng, 0..100
    lateinit var musicVolume: IntPref // nhạc theo tác vụ, 0..100
    lateinit var introOnOpen: BoolPref
    lateinit var tourDone: BoolPref
    lateinit var lastIntro: StrPref
    lateinit var greetSlot: StrPref
    lateinit var greetSeed: IntPref

    /** Lời nhắc "Giữ ↑ để nói": hiện ở ba lần mở app đầu tiên, hoặc tới khi đã nói thử một lần. */
    var holdHint by mutableStateOf(false)
        private set
    private lateinit var holdHintOpens: IntPref

    fun appOpened() {
        holdHint = holdHintOpens.value < HOLD_HINT_OPENS
        if (holdHint) holdHintOpens.set(holdHintOpens.value + 1)
    }

    fun holdHintDone() {
        holdHint = false
        holdHintOpens.set(HOLD_HINT_OPENS)
    }

    // ----- Model AI -----
    lateinit var provider: StrPref
    lateinit var onlyFree: BoolPref
    lateinit var roleChat: StrPref
    lateinit var roleCode: StrPref
    lateinit var roleAgent: StrPref
    lateinit var roleImage: StrPref

    // ----- Chế độ Key API -----
    lateinit var keyRolesEnabled: BoolPref
    lateinit var coordinatorKey: StrPref
    lateinit var autoRotate: BoolPref
    lateinit var coordinatorRpm: IntPref // số lần gọi mỗi phút, 0 = không giới hạn
    lateinit var reserveRpm: IntPref
    lateinit var subAgents: StrPref // JSON 5 ô, xem KeySlots
    var keyHealthTick by mutableIntStateOf(0)

    // ----- Độ bền khi chạy Kĩ Năng -----
    lateinit var waitSmart: BoolPref
    lateinit var verifyStep: BoolPref
    lateinit var imageAnchor: BoolPref
    lateinit var stuckDetect: BoolPref
    lateinit var volumeStop: BoolPref
    lateinit var shakeStop: BoolPref
    lateinit var keepScreenOn: BoolPref
    lateinit var dryRun: BoolPref
    lateinit var runLogOn: BoolPref

    // ----- Kĩ Năng: điều khiển -----
    lateinit var runMode: StrPref // hybrid, script, ai
    lateinit var humanize: BoolPref
    lateinit var autoLearn: BoolPref
    lateinit var autoRecover: BoolPref
    lateinit var uiTreeVision: BoolPref
    lateinit var crossApp: BoolPref
    lateinit var screenAware: BoolPref
    lateinit var loopInfinite: BoolPref
    lateinit var durationSec: IntPref
    lateinit var tapRandom: BoolPref
    lateinit var tapFixed: FloatPref
    lateinit var tapMin: FloatPref
    lateinit var tapMax: FloatPref

    // ----- Trợ lý giọng nói -----
    lateinit var assistVolume: BoolPref
    lateinit var assistSpeak: BoolPref

    // ----- Tác vụ tại máy -----
    lateinit var homeAddress: StrPref
    lateinit var workAddress: StrPref
    lateinit var favoritePhone: StrPref
    lateinit var workApp: StrPref
    lateinit var clipHistory: BoolPref // nhớ các đoạn vừa copy, người dùng tự bật
    lateinit var lumiSaver: BoolPref // Lumi chuyển động 24 hình mỗi giây cho đỡ tốn pin
    lateinit var lumiEase: BoolPref // tự chuyển sang 24 hình khi pin dưới 30%
    lateinit var lumiGaze: BoolPref // mắt Lumi nhìn theo ngón tay
    lateinit var miniNote: StrPref // một dòng ghim trên Mini-Bar
    lateinit var oneHand: BoolPref // hạ cả giao diện xuống nửa dưới màn hình
    lateinit var softTouch: BoolPref // rung nhẹ hơn khi bấm
    lateinit var appLock: BoolPref // hỏi vân tay, khuôn mặt hoặc mã khóa máy khi mở app
    lateinit var noticeToPc: BoolPref // gửi thông báo của điện thoại lên góc màn hình máy tính
    lateinit var widgetGlass: StrPref // light, liquid, dark; rỗng là theo app
    lateinit var widgetGreet: BoolPref // lời chào đổi theo giờ trên widget Lumi
    lateinit var pcMac: StrPref // địa chỉ card mạng của máy tính, để đánh thức từ xa

    /** Pin dưới 30% và không cắm sạc; MainActivity cập nhật mỗi phút. */
    var weakBattery by mutableStateOf(false)

    // ----- An toàn -----
    lateinit var riskGreen: BoolPref
    lateinit var riskOrange: BoolPref
    lateinit var localConfirm: StrPref // auto, always, off: xem LocalGuess
    lateinit var habits: PersonalHabits
    lateinit var lowBattery: BoolPref
    lateinit var wifiLost: BoolPref
    lateinit var captcha: BoolPref
    lateinit var targetLimitOn: BoolPref
    lateinit var targetLimit: IntPref

    // ----- Kết nối PC -----
    lateinit var syncKeys: BoolPref
    lateinit var syncHistory: BoolPref
    lateinit var syncFiles: BoolPref
    lateinit var lanControl: BoolPref
    lateinit var acceptAgent: BoolPref
    lateinit var syncClipboard: BoolPref
    lateinit var micCam: BoolPref
    lateinit var lastPairing: StrPref
    lateinit var pcAuto: BoolPref // tự nối lại PC; tắt khi người dùng bấm Ngắt

    // ----- Quyền -----
    lateinit var naturalTap: BoolPref
    lateinit var askBeforePost: BoolPref

    // ----- Chat -----
    lateinit var webSearch: BoolPref
    lateinit var thinking: BoolPref
    lateinit var imgRatio: StrPref
    lateinit var imgStyle: StrPref

    // ----- Trạng thái chạy -----
    var mode: Mode by mutableStateOf(Mode.CHAT)
    var currentSessionId: String by mutableStateOf(newId())
    var sessions: List<Session> by mutableStateOf(emptyList())
    /** Các phiên đang chờ AI trả lời; nhiều phiên chạy cùng lúc được. */
    var busySessions: Set<String> by mutableStateOf(emptySet())

    /** Phiên đang mở có đang chờ AI trả lời không. */
    val busy: Boolean get() = currentSessionId in busySessions

    /** Lỗi nguồn AI đang chờ người dùng xử lý, theo phiên. Không lưu xuống máy. */
    val problems = mutableStateMapOf<String, PendingProblem>()

    /** Việc AI vừa làm xong, đang hỏi người dùng có lưu thành Kĩ Năng không, theo phiên. Không lưu xuống máy. */
    val skillOffers = mutableStateMapOf<String, Skill>()

    /** Phiên vừa xong mà người dùng chưa mở xem. */
    var unseen: Set<String> by mutableStateOf(emptySet())

    /** Phiên tạm: không ghi xuống máy, đóng app là mất. */
    var tempSession: String? by mutableStateOf(null)

    /** Phiên vừa bấm xóa, còn hoàn tác được trong [UNDO_MS]. */
    var trash: Session? by mutableStateOf(null)
    private val gone = HashSet<String>()
    private var trashJob: Runnable? = null
    private const val UNDO_MS = 5_000L

    /** Lần chạy đang mở trong màn hình nhật ký; null = đóng. */
    var logRunId: String? by mutableStateOf(null)
    /** Lượt trả lời vừa rồi bị lỗi hoặc bị dừng, để Lumi không cười khi việc chưa xong. */
    var lastRunFailed: Boolean by mutableStateOf(false)
    val logs = mutableStateListOf<LogEntry>()
    val skills = mutableStateListOf<Skill>()
    val memories = mutableStateListOf<MemoryItem>()
    val schedules = mutableStateListOf<ScheduleItem>()
    /** Danh sách playbook PC nhận qua gói playbook_list (không lưu xuống máy). */
    val pcPlaybooks = mutableStateListOf<PcPlaybook>()
    /** Kịch bản Auto Click: lần "Chấm thao tác" mới nhất, còn nguyên sau khi mở lại app. */
    val currentScript: Skill? get() = skills.filter { it.id.startsWith(RECORDED) }.maxByOrNull { it.id }
    const val RECORDED = "sk_rec_"
    var permTick by mutableIntStateOf(0)
    var keysTick by mutableIntStateOf(0)
    var pcClipboard: String by mutableStateOf("")
    var micToPc: Boolean by mutableStateOf(false)
    /** Widget nhờ bật hoặc tắt micro cho PC; app mở lên mới xin quyền được. */
    var micAsked: Boolean by mutableStateOf(false)
    var camToPc: Boolean by mutableStateOf(false)
    /** Lệnh "làm webcam cho máy tính" lúc app đang đóng; app mở lên mới bật được máy ảnh. */
    var camAsked: Boolean by mutableStateOf(false)

    // ----- Điều hướng giao diện -----
    var drawerOpen by mutableStateOf(false)
    var settingsOpen by mutableStateOf(false)
    var settingsPage by mutableStateOf(SettingsPage.LIST)
    /** Thẻ cần cuộn tới khi trang Cài đặt vừa mở ra, xem Modifier.spot. */
    var settingsSpot: String? = null
    var settingsScroll: Int? by mutableStateOf(null)

    fun openSettings(page: SettingsPage = SettingsPage.LIST) {
        settingsPage = page
        settingsOpen = true
    }
    var modeMenuOpen by mutableStateOf(false)
    var plusMenuOpen by mutableStateOf(false)
    var composerDraft: String by mutableStateOf("")

    fun init(ctx: Context) {
        app = ctx.applicationContext
        sp = app.getSharedPreferences("glass_settings", Context.MODE_PRIVATE)
        keys = EncryptedKeyStore(app)

        userName = StrPref(sp, "userName", "Quýt")
        glassMode = StrPref(sp, "glassMode", "light")
        theme = StrPref(sp, "theme", "white")
        wallpaperAuto = StrPref(sp, "wallpaperAuto", if (sp.getBoolean("autoTheme", false)) "mode" else "off")
        lumiEyes = StrPref(sp, "lumiEyes", "auto")
        LumiRenderer.eyeColor = LumiEyes.fromKey(lumiEyes.value)
        switchToLumiOnce()
        ripple = BoolPref(sp, "ripple", true)
        soundOn = BoolPref(sp, "soundOn", true)
        soundTimbre = StrPref(sp, "soundTimbre", "glass")
        soundVolume = IntPref(sp, "soundVolume", 75)
        musicVolume = IntPref(sp, "musicVolume", 62)
        introOnOpen = BoolPref(sp, "introOnOpen", true)
        tourDone = BoolPref(sp, "tourDone", false)
        lastIntro = StrPref(sp, "lastIntro", "")
        greetSlot = StrPref(sp, "greetSlot", "auto")
        greetSeed = IntPref(sp, "greetSeed", (System.currentTimeMillis() % 1000).toInt())
        holdHintOpens = IntPref(sp, "holdHint", 0)

        provider = StrPref(sp, "provider", "gemini")
        onlyFree = BoolPref(sp, "onlyFree", false)
        roleChat = StrPref(sp, "roleChat", com.glassagent.android.ai.ModelQuota.GEMINI_AUTO)
        roleCode = StrPref(sp, "roleCode", com.glassagent.android.ai.ModelQuota.GEMINI_AUTO)
        roleAgent = StrPref(sp, "roleAgent", com.glassagent.android.ai.ModelQuota.GEMINI_AUTO)
        roleImage = StrPref(sp, "roleImage", "pollinations-flux")
        // Model cũ đã bị hãng khai tử (gemini-2.5, deepseek-chat, claude-sonnet-4, llama-3.3...) → đổi sang model còn dùng.
        listOf(roleChat, roleCode, roleAgent, roleImage).forEach { pref ->
            val m = com.glassagent.android.ai.ProviderRouter.migrate(pref.value)
            if (m != pref.value) pref.set(m)
        }
        // Trước 24/12/2026 app tự đặt gemini-4-hydrogen cho mọi vai, nên đổi một lần sang tự xoay model.
        if (!sp.getBoolean("geminiAuto", false)) {
            listOf(roleChat, roleCode, roleAgent).filter { it.value == "gemini-4-hydrogen" }.forEach { it.set(com.glassagent.android.ai.ModelQuota.GEMINI_AUTO) }
            sp.edit().putBoolean("geminiAuto", true).apply()
        }

        keyRolesEnabled = BoolPref(sp, "keyRolesEnabled", false)
        coordinatorKey = StrPref(sp, "coordinatorKey", "")
        autoRotate = BoolPref(sp, "autoRotate", true)
        coordinatorRpm = IntPref(sp, "coordinatorRpm", 0)
        reserveRpm = IntPref(sp, "reserveRpm", 0)
        subAgents = StrPref(sp, "subAgents", "[]")
        AppKeySource.install(app)

        waitSmart = BoolPref(sp, "waitSmart", true)
        verifyStep = BoolPref(sp, "verifyStep", true)
        imageAnchor = BoolPref(sp, "imageAnchor", true)
        stuckDetect = BoolPref(sp, "stuckDetect", true)
        volumeStop = BoolPref(sp, "volumeStop", true)
        shakeStop = BoolPref(sp, "shakeStop", false)
        keepScreenOn = BoolPref(sp, "keepScreenOn", true)
        dryRun = BoolPref(sp, "dryRun", false)
        runLogOn = BoolPref(sp, "runLogOn", true)

        runMode = StrPref(sp, "runMode", "hybrid")
        humanize = BoolPref(sp, "humanize", true)
        autoLearn = BoolPref(sp, "autoLearn", true)
        autoRecover = BoolPref(sp, "autoRecover", true)
        uiTreeVision = BoolPref(sp, "uiTreeVision", true)
        crossApp = BoolPref(sp, "crossApp", true)
        screenAware = BoolPref(sp, "screenAware", true)
        loopInfinite = BoolPref(sp, "loopInfinite", false)
        durationSec = IntPref(sp, "durationSec", 180)
        tapRandom = BoolPref(sp, "tapRandom", true)
        tapFixed = FloatPref(sp, "tapFixed", 1.2f)
        tapMin = FloatPref(sp, "tapMin", 0.8f)
        tapMax = FloatPref(sp, "tapMax", 2.4f)

        assistVolume = BoolPref(sp, "assistVolume", true)
        assistSpeak = BoolPref(sp, "assistSpeak", false)
        homeAddress = StrPref(sp, "homeAddress", "")
        workAddress = StrPref(sp, "workAddress", "")
        favoritePhone = StrPref(sp, "favoritePhone", "")
        workApp = StrPref(sp, "workApp", "")
        clipHistory = BoolPref(sp, "clipHistory", false)
        lumiSaver = BoolPref(sp, "lumiSaver", false)
        lumiEase = BoolPref(sp, "lumiEase", false)
        lumiGaze = BoolPref(sp, "lumiGaze", true)
        miniNote = StrPref(sp, "miniNote", "")
        oneHand = BoolPref(sp, "oneHand", false)
        softTouch = BoolPref(sp, "softTouch", false)
        appLock = BoolPref(sp, "appLock", false)
        noticeToPc = BoolPref(sp, "noticeToPc", false)
        widgetGlass = StrPref(sp, "widgetGlass", "")
        widgetGreet = BoolPref(sp, "widgetGreet", false)
        pcMac = StrPref(sp, "pcMac", "")

        riskGreen = BoolPref(sp, "riskGreen", true)
        riskOrange = BoolPref(sp, "riskOrange", true)
        localConfirm = StrPref(sp, "localConfirm", "auto")
        habits = PersonalHabits(File(app.filesDir, "habits.json")) { LocalActionRegistry.router }
        lowBattery = BoolPref(sp, "lowBattery", true)
        wifiLost = BoolPref(sp, "wifiLost", true)
        captcha = BoolPref(sp, "captcha", true)
        targetLimitOn = BoolPref(sp, "targetLimitOn", true)
        targetLimit = IntPref(sp, "targetLimit", 15)

        syncKeys = BoolPref(sp, "syncKeys", true)
        syncHistory = BoolPref(sp, "syncHistory", true)
        syncFiles = BoolPref(sp, "syncFiles", true)
        lanControl = BoolPref(sp, "lanControl", true)
        acceptAgent = BoolPref(sp, "acceptAgent", true)
        syncClipboard = BoolPref(sp, "syncClipboard", true)
        micCam = BoolPref(sp, "micCam", false)
        lastPairing = StrPref(sp, "lastPairing", "")
        pcAuto = BoolPref(sp, "pcAuto", true)

        naturalTap = BoolPref(sp, "naturalTap", true)
        askBeforePost = BoolPref(sp, "askBeforePost", true)

        webSearch = BoolPref(sp, "webSearch", false)
        thinking = BoolPref(sp, "thinking", false)
        imgRatio = StrPref(sp, "imgRatio", "9:16")
        imgStyle = StrPref(sp, "imgStyle", "Điện ảnh")

        skills.clear(); skills.addAll(SkillRepository.loadAll(app))
        memories.clear(); memories.addAll(loadMemories())
        schedules.clear(); schedules.addAll(ScheduleRepository.load(app))
        sessions = loadSessions()
        log("Hệ thống", "GlassAgent Android khởi động")
    }

    /** Lần đầu mở bản có Lumi thì đổi sang màu Sáng, nền trắng; sau đó giữ nguyên lựa chọn của người dùng. */
    private fun switchToLumiOnce() {
        if (sp.getBoolean("lumiLook", false)) return
        glassMode.set("light")
        theme.set("white")
        wallpaperAuto.set("off")
        sp.edit().putBoolean("lumiLook", true).apply()
    }

    // ---------------- Tiện ích ----------------
    fun newId(): String = "s" + System.currentTimeMillis() + (Math.random() * 1000).toInt()

    fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post { block() }
    }

    fun log(tag: String, msg: String) {
        val t = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        onMain {
            logs.add(LogEntry(t, tag, msg))
            while (logs.size > 300) logs.removeAt(0)
        }
    }

    fun logCategory(tag: String): String = when (tag) {
        "Agent", "Auto Click", "Ghi" -> "Agent"
        "PC", "LAN" -> "PC"
        "Kĩ Năng", "Lịch" -> "Kĩ Năng"
        else -> "Hệ thống"
    }

    fun effectiveTheme(): ThemeInfo = Themes.byKey(
        when (wallpaperAuto.value) {
            "time" -> Themes.keyForSlot(clockSlot)
            "mode" -> Themes.keyForMode(mode)
            else -> theme.value
        },
    )

    fun pickWallpaper(key: String) {
        wallpaperAuto.set("off")
        theme.set(key)
    }

    fun pickEyes(eyes: LumiEyes) {
        lumiEyes.set(eyes.key)
        LumiRenderer.eyeColor = eyes
    }

    private fun slotNow() = Greetings.slotOf(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))

    fun tickClock() {
        clockSlot = slotNow()
    }

    fun glass(): GlassMode = GlassMode.fromKey(glassMode.value)

    /** Nền trơn cùng tông với màu giao diện: câu trả lời đặt thẳng lên nền, không cần khung để đọc được chữ. */
    fun plainBackdrop(): Boolean = effectiveTheme().key == when (glass()) {
        GlassMode.LIGHT -> "white"
        GlassMode.DARK -> "black"
        else -> null
    }

    fun isLightGlass(): Boolean =
        glass() == GlassMode.LIGHT || (glass() == GlassMode.LIQUID && effectiveTheme().light)

    fun hasKey(provider: String): Boolean = keys.activeKey(provider) != null

    fun currentSlot(): String {
        val s = greetSlot.value
        if (s != "auto") return s
        return clockSlot
    }

    // ---------------- Phiên trò chuyện ----------------
    fun session(id: String): Session? = sessions.firstOrNull { it.id == id }

    fun currentMessages(): List<Msg> = session(currentSessionId)?.messages ?: emptyList()

    fun currentCodeHtml(): String = session(currentSessionId)?.codeHtml ?: ""

    private fun upsert(id: String, modeKey: String, block: (Session) -> Session) {
        if (id in gone) return // kết quả về muộn của một phiên đã xóa
        val existing = session(id)
        val base = existing ?: Session(id, modeKey, "Phiên mới", false, System.currentTimeMillis(), emptyList())
        val updated = block(base).copy(updatedAt = System.currentTimeMillis())
        sessions = if (existing == null) sessions + updated else sessions.map { if (it.id == id) updated else it }
        saveSessions()
    }

    fun addMsg(msg: Msg, sessionId: String = currentSessionId, modeKey: String = mode.key) {
        onMain {
            upsert(sessionId, modeKey) { s ->
                val title = if (s.messages.isEmpty() && msg.role == "user") msg.text.take(30) else s.title
                s.copy(messages = s.messages + msg, title = title)
            }
        }
    }

    /** Tóm tắt [upTo] tin đầu của phiên, để lần sau không phải gửi lại nguyên văn. */
    fun setMemo(memo: String, upTo: Int, sessionId: String) {
        onMain { session(sessionId)?.let { s -> upsert(sessionId, s.mode) { it.copy(memo = memo, memoAt = upTo) } } }
    }

    fun setCodeHtml(html: String, sessionId: String = currentSessionId) {
        onMain { upsert(sessionId, Mode.CODE.key) { it.copy(codeHtml = html) } }
    }

    fun newSession() {
        Sounds.sfx("wake_tap")
        currentSessionId = newId()
        plusMenuOpen = false
        drawerOpen = false
    }

    fun startTemp() {
        dropTemp()
        newSession()
        tempSession = currentSessionId
    }

    /** Xóa hẳn phiên tạm, không qua bước hoàn tác. Trả về false nếu không có phiên nào. */
    fun dropTemp(): Boolean {
        val id = tempSession ?: return false
        gone.add(id)
        onSessionDeleted(id)
        sessions = sessions.filter { it.id != id }
        problems.remove(id)
        unseen = unseen - id
        tempSession = null
        if (currentSessionId == id) currentSessionId = newId()
        return true
    }

    fun openSession(id: String) {
        val s = session(id) ?: return
        mode = Mode.fromKey(s.mode)
        currentSessionId = id
        unseen = unseen - id
        drawerOpen = false
    }

    fun switchMode(m: Mode) {
        Sounds.sfx("blink")
        mode = m
        modeMenuOpen = false
        plusMenuOpen = false
        val latest = sessions.filter { it.mode == m.key && it.id != trash?.id }.maxByOrNull { it.updatedAt }
        currentSessionId = latest?.id ?: newId()
    }

    fun togglePin(id: String) {
        sessions = sessions.map { if (it.id == id) it.copy(pinned = !it.pinned) else it }
        saveSessions()
    }

    fun rename(id: String, title: String) {
        val t = title.trim()
        if (t.isEmpty()) return
        sessions = sessions.map { if (it.id == id) it.copy(title = t) else it }
        saveSessions()
    }

    fun duplicate(id: String) {
        val s = session(id) ?: return
        val copy = s.copy(id = newId(), title = s.title + " (bản sao)", pinned = false, updatedAt = System.currentTimeMillis())
        sessions = sessions + copy
        saveSessions()
    }

    fun delete(id: String) {
        val s = session(id) ?: return
        emptyTrash()
        trash = s
        if (currentSessionId == id) currentSessionId = newId()
        trashJob = Runnable { emptyTrash() }.also { main.postDelayed(it, UNDO_MS) }
    }

    fun undoDelete() {
        trashJob?.let { main.removeCallbacks(it) }
        trash = null
    }

    /** Xóa hẳn phiên đang chờ hoàn tác. */
    private fun emptyTrash() {
        val s = trash ?: return
        undoDelete()
        gone.add(s.id)
        onSessionDeleted(s.id)
        sessions = sessions.filter { it.id != s.id }
        problems.remove(s.id)
        unseen = unseen - s.id
        saveSessions()
    }

    /** Dừng việc còn chạy của phiên bị xóa; gán khi app khởi động. */
    var onSessionDeleted: (String) -> Unit = {}

    // ---------------- Lưu và đọc ----------------
    private fun sessionsFile() = File(app.filesDir, "sessions.json")

    private fun saveSessions() {
        try {
            val arr = JSONArray()
            sessions.filter { it.id != tempSession }.forEach { s ->
                val o = JSONObject()
                o.put("id", s.id).put("mode", s.mode).put("title", s.title)
                o.put("pinned", s.pinned).put("updatedAt", s.updatedAt).put("codeHtml", s.codeHtml)
                val ms = JSONArray()
                s.messages.forEach { m ->
                    val mo = JSONObject()
                    mo.put("role", m.role).put("text", m.text)
                    if (m.thinking != null) mo.put("thinking", m.thinking)
                    if (m.imagePath != null) mo.put("imagePath", m.imagePath)
                    mo.put("sources", JSONArray(m.sources))
                    mo.put("attachments", JSONArray(m.attachments))
                    if (m.fileText.isNotEmpty()) mo.put("fileText", m.fileText)
                    if (m.card.isNotEmpty()) mo.put("card", m.card)
                    ms.put(mo)
                }
                o.put("messages", ms)
                if (s.memo.isNotEmpty()) o.put("memo", s.memo).put("memoAt", s.memoAt)
                arr.put(o)
            }
            sessionsFile().writeSafely(arr.toString())
        } catch (_: Exception) {
        }
    }

    private fun loadSessions(): List<Session> {
        return try {
            val f = sessionsFile()
            if (!f.exists()) return emptyList()
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val ma = o.optJSONArray("messages") ?: JSONArray()
                val msgs = (0 until ma.length()).map { j ->
                    val mo = ma.getJSONObject(j)
                    val src = mo.optJSONArray("sources")
                    val att = mo.optJSONArray("attachments")
                    Msg(
                        role = mo.optString("role", "ai"),
                        text = mo.optString("text", ""),
                        thinking = if (mo.has("thinking")) mo.optString("thinking") else null,
                        sources = if (src != null) (0 until src.length()).map { src.getString(it) } else emptyList(),
                        imagePath = if (mo.has("imagePath")) mo.optString("imagePath") else null,
                        attachments = if (att != null) (0 until att.length()).map { att.getString(it) } else emptyList(),
                        fileText = mo.optString("fileText"),
                        card = mo.optString("card"),
                    )
                }
                Session(
                    id = o.getString("id"),
                    mode = o.optString("mode", "chat"),
                    title = o.optString("title", "Phiên"),
                    pinned = o.optBoolean("pinned", false),
                    updatedAt = o.optLong("updatedAt", 0L),
                    messages = msgs,
                    codeHtml = o.optString("codeHtml", ""),
                    memo = o.optString("memo"),
                    memoAt = o.optInt("memoAt"),
                )
            }
        } catch (e: Exception) {
            sessionsFile().setAside()
            emptyList()
        }
    }

    // ---------------- Kĩ Năng và Bộ nhớ ----------------
    fun saveSkills() = SkillRepository.saveAll(app, skills.toList())

    /** Kĩ Năng của người dùng trước, rồi tới quy trình có sẵn. */
    fun findSkill(id: String): Skill? = skills.firstOrNull { it.id == id } ?: DailySkills.find(id)

    fun upsertSkill(s: Skill) {
        onMain {
            val i = skills.indexOfFirst { it.id == s.id }
            if (i >= 0) skills[i] = s else skills.add(s)
            saveSkills()
        }
    }

    /** Đồng ý lưu: học lại đúng câu gọi cũ thì bản mới thay bản cũ. */
    fun keepSkill(s: Skill) = onMain {
        val same = SkillPhrase.skeleton(s.phrase)
        skills.removeAll { it.phrase.isNotEmpty() && SkillPhrase.skeleton(it.phrase) == same }
        skills.add(s)
        saveSkills()
    }

    fun removeSkill(id: String) {
        skills.removeAll { it.id == id }
        saveSkills()
    }

    private fun memFile() = File(app.filesDir, "memories.json")

    private fun loadMemories(): List<MemoryItem> {
        return try {
            val f = memFile()
            if (!f.exists()) {
                return listOf(
                    MemoryItem("Tự học", "Khi hiện popup cập nhật, bấm Để sau rồi tiếp tục."),
                    MemoryItem("Thói quen", "Nhịp chạm tự nhiên khoảng 1 đến 2 giây giữa các bước."),
                )
            }
            val a = JSONArray(f.readText())
            (0 until a.length()).map { MemoryItem(a.getJSONObject(it).optString("tag"), a.getJSONObject(it).optString("text")) }
        } catch (e: Exception) {
            memFile().setAside()
            emptyList()
        }
    }

    fun saveMemories() {
        try {
            val a = JSONArray()
            memories.forEach { a.put(JSONObject().put("tag", it.tag).put("text", it.text)) }
            memFile().writeSafely(a.toString())
        } catch (_: Exception) {
        }
    }

    fun addMemory(tag: String, text: String) {
        onMain {
            memories.add(MemoryItem(tag, text))
            saveMemories()
        }
    }

    fun saveSchedules() = ScheduleRepository.save(app, schedules.toList())
}
