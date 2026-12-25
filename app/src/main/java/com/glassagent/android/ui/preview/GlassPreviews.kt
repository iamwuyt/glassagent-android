package com.glassagent.android.ui.preview

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.glassagent.android.agent.local.Question
import androidx.compose.ui.viewinterop.AndroidView
import android.widget.FrameLayout
import com.glassagent.android.data.GlassMode
import com.glassagent.android.data.ScheduleItem
import com.glassagent.android.overlay.MiniBarView
import com.glassagent.android.sound.RunEnd
import com.glassagent.android.ui.lumi.SplashFrame
import com.glassagent.android.widget.LumiWidgets
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import com.glassagent.android.bridge.FileItem
import com.glassagent.android.bridge.FileState
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.bridge.PcFiles
import com.glassagent.android.bridge.Peer
import com.glassagent.android.bridge.PinPairing
import com.glassagent.android.bridge.RemoteCommand
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.Halted
import com.glassagent.android.agent.RunLog
import com.glassagent.android.agent.RunUi
import com.glassagent.android.ai.AiProblem
import com.glassagent.android.ai.AllProvidersFailedException
import com.glassagent.android.ai.ApiException
import com.glassagent.android.ai.KeyRef
import com.glassagent.android.ai.KeySlots
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.SubAgentSlot
import com.glassagent.android.assist.AssistPanel
import com.glassagent.android.assist.Assistant
import com.glassagent.android.data.AppState
import com.glassagent.android.data.SettingsPage
import com.glassagent.android.data.Attached
import com.glassagent.android.data.Mode
import com.glassagent.android.data.Msg
import com.glassagent.android.data.PendingProblem
import com.glassagent.android.data.Session
import com.glassagent.android.data.Skill
import com.glassagent.android.data.SkillStep
import com.glassagent.android.ui.ChatController
import com.glassagent.android.ui.components.HistoryDrawer
import com.glassagent.android.ui.components.ModeMenu
import com.glassagent.android.ui.components.RunLogContent
import com.glassagent.android.mcp.McpHub
import com.glassagent.android.mcp.McpSafety
import com.glassagent.android.mcp.McpServer
import com.glassagent.android.mcp.McpTool
import com.glassagent.android.ui.components.SettingsSheet
import com.glassagent.android.ui.components.SkillOfferCard
import org.json.JSONObject
import com.glassagent.android.ui.components.TopBar
import com.glassagent.android.ui.lumi.IntroScreen
import com.glassagent.android.ui.lumi.LanMeetCard
import com.glassagent.android.ui.lumi.LumiFaces
import com.glassagent.android.ui.lumi.LumiFrame
import com.glassagent.android.ui.lumi.LumiMood
import com.glassagent.android.ui.lumi.LumiRenderer
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import com.glassagent.android.ui.lumi.Tour
import com.glassagent.android.ui.lumi.Welcome
import com.glassagent.android.ui.screens.AgentWorkspace
import com.glassagent.android.ui.screens.ChatWorkspace
import com.glassagent.android.ui.screens.CodeWorkspace
import com.glassagent.android.ui.screens.ImageWorkspace
import com.glassagent.android.ui.theme.GlassTheme
import com.glassagent.android.ui.theme.StaticBackground
import com.glassagent.android.bug.BugReports
import com.glassagent.android.agent.local.Habit
import com.glassagent.android.agent.local.PersonalHabits
import com.glassagent.android.ui.components.ApartCard
import com.glassagent.android.ui.components.LocalAskCard

/**
 * XEM TRƯỚC giao diện (chỉ để xem, không chạy trong app thật).
 * - Android Studio: mở file này → tab Split/Design để thấy các màn hình; sửa code giao diện là khung xem trước cập nhật.
 * - CI: ScreenshotTest chụp đúng các màn hình này thành ảnh PNG.
 * Bố cục giống Root() trong MainActivity, chỉ thay video nền bằng nền tĩnh và nạp dữ liệu mẫu.
 */
object PreviewData {
    fun ensureInit(ctx: Context) {
        val ready = try {
            AppState.userName
            true
        } catch (e: UninitializedPropertyAccessException) {
            false
        }
        if (!ready) {
            AppState.init(ctx.applicationContext ?: ctx)
            com.glassagent.android.sound.Sounds.init(ctx.applicationContext ?: ctx)
        }
    }

    /** Key giả để xem 5 ô Sub-Agent (chỉ chạy trong ảnh xem trước). */
    private fun demoKeyMode() {
        val demo = listOf("gsk_demo_dieu_phoi_0001") + (1..6).map { "gsk_demo_sub_agent_000$it" }
        demo.filter { it !in AppState.keys.keys("groq") }.forEach { AppState.keys.add("groq", it) }
        AppState.keyRolesEnabled.set(true)
        AppState.coordinatorKey.set(KeyRef("groq", demo[0]).ref)
        AppState.coordinatorRpm.set(30)
        AppState.subAgents.set(KeySlots.encode(listOf(SubAgentSlot(KeyRef("groq", demo[3]).ref, "openai/gpt-oss-20b", 10))))
    }

    /** Đặt trạng thái giao diện + một phiên chat mẫu cho mỗi chế độ. */
    fun apply(mode: Mode, settingsPage: SettingsPage? = null, drawer: Boolean = false, modeMenu: Boolean = false, keyMode: Boolean = false, home: Boolean = false, look: Pair<String, String> = "light" to "white") {
        AppState.glassMode.set(look.first)
        AppState.theme.set(look.second)
        AppState.greetSeed.set(0)
        AppState.composerDraft = ""
        AppState.mode = mode
        AppState.settingsOpen = settingsPage != null
        AppState.settingsPage = settingsPage ?: SettingsPage.LIST
        AppState.drawerOpen = drawer
        AppState.modeMenuOpen = modeMenu
        AppState.plusMenuOpen = false
        if (keyMode) demoKeyMode()
        AppState.problems.clear()
        AppState.busySessions = emptySet()
        AppState.unseen = emptySet()
        AppState.trash = null
        AppState.logRunId = null
        AgentRuntime.halted.value = null
        AgentRuntime.ui.value = RunUi()
        val now = System.currentTimeMillis()
        val demo = listOf(
            Session(
                "preview-chat", Mode.CHAT.key, "Ý tưởng bài đăng", false, now,
                listOf(
                    Msg("user", "Gợi ý 3 ý tưởng bài đăng cho fanpage"),
                    Msg(
                        "ai",
                        "**3 ý tưởng:**\n1. Hậu trường một ngày làm việc\n2. Hỏi đáp nhanh với khách hàng\n3. Mẹo nhỏ dùng sản phẩm",
                        thinking = "Người dùng cần nội dung ngắn, dễ làm.",
                        sources = listOf("vnexpress.net", "wikipedia.org"),
                    ),
                ),
            ),
            Session("preview-agent", Mode.AGENT.key, "Mở Zalo gửi lời chào", true, now - 60_000, listOf(Msg("user", "Mở Zalo và gửi lời chào tới nhóm Gia đình"), Msg("ai", "Đã lập kịch bản 4 bước. Bấm Chạy để bắt đầu."))),
            Session("preview-img", Mode.IMAGE.key, "Ảnh xe điện", false, now - 3_600_000, listOf(Msg("user", "Vẽ xe điện chở hàng dưới nắng sớm"))),
            Session("preview-code", Mode.CODE.key, "Trang giới thiệu", false, now - 7_200_000, listOf(Msg("user", "Làm trang giới thiệu 1 trang")), codeHtml = "<h1>Xin chào</h1>"),
        )
        AppState.sessions = demo
        PcFiles.items.clear()
        PcBridge.preview(emptyList(), emptyList())
        if (settingsPage == SettingsPage.DEVICES) {
            val caps = setOf("agent", "files", "keys", "clipboard")
            PcBridge.preview(
                listOf(
                    Peer("pc", "MAY-TINH-NHA", "pc", caps, 2, true),
                    Peer("i1", "iPhone 17", "ios", caps, 2, true),
                    Peer("a2", "Galaxy Tab", "android", emptySet(), 1, false),
                ),
                listOf(
                    RemoteCommand("c2", "i1", "iPhone 17", "Tóm tắt tin công nghệ hôm nay", "running"),
                    RemoteCommand("c1", "pc", "MAY-TINH-NHA", "Tìm giá vàng SJC", "done", "Giá vàng SJC đã được ghi vào tệp gia-vang.txt trên màn hình."),
                ),
            )
            PcFiles.items.addAll(
                listOf(
                    FileItem("preview-1", true, "Kỳ nghỉ Đà Lạt.mp4", "video/mp4", 84_000_000, 51_000_000, FileState.RUNNING),
                    FileItem("preview-4", true, "Bãi biển.jpg", "image/jpeg", 3_100_000),
                    FileItem("preview-2", false, "Bữa tiệc.jpg", "image/jpeg", 4_200_000, 4_200_000, FileState.DONE),
                    FileItem("preview-3", true, "IMG_2041.heic", "image/heic", 2_900_000, 0, FileState.ERROR, "Mất kết nối với PC"),
                ),
            )
        }
        AppState.currentSessionId = if (home) "" else demo.firstOrNull { it.mode == mode.key }?.id ?: demo.first().id
    }
}

/** Màn hình đầy đủ như trong app (thanh trên, vùng làm việc, menu chế độ, ngăn Lịch sử, tờ Cài đặt). */
@Composable
fun GlassPreviewScreen(
    mode: Mode, settingsPage: SettingsPage? = null, drawer: Boolean = false, modeMenu: Boolean = false, keyMode: Boolean = false,
    home: Boolean = false, look: Pair<String, String> = "light" to "white",
    /** Đặt thêm trạng thái riêng của màn hình cần xem, sau dữ liệu mẫu chung. */
    extra: () -> Unit = {},
) {
    val ctx = LocalContext.current
    remember(mode, settingsPage, drawer, modeMenu, keyMode, home, look) {
        PreviewData.ensureInit(ctx)
        PreviewData.apply(mode, settingsPage, drawer, modeMenu, keyMode, home, look)
        extra()
        true
    }
    GlassTheme {
        Box(Modifier.fillMaxSize()) {
            StaticBackground(AppState.effectiveTheme())
            Column(Modifier.fillMaxSize()) {
                TopBar()
                Box(Modifier.weight(1f)) {
                    when (AppState.mode) {
                        Mode.CHAT -> ChatWorkspace()
                        Mode.IMAGE -> ImageWorkspace()
                        Mode.AGENT -> AgentWorkspace()
                        Mode.CODE -> CodeWorkspace()
                    }
                }
            }
            Box(Modifier.fillMaxSize()) { ModeMenu() }
            HistoryDrawer()
            SettingsSheet()
        }
    }
}

private const val PHONE = "spec:width=393dp,height=873dp,dpi=440"

@Preview(name = "1 Chat", device = PHONE, showSystemUi = false)
@Composable
fun PreviewChat() = GlassPreviewScreen(Mode.CHAT)

@Preview(name = "2 Tạo ảnh", device = PHONE)
@Composable
fun PreviewImage() = GlassPreviewScreen(Mode.IMAGE)

@Preview(name = "3 Agent", device = PHONE)
@Composable
fun PreviewAgent() = GlassPreviewScreen(Mode.AGENT)

@Preview(name = "4 Code Web", device = PHONE)
@Composable
fun PreviewCode() = GlassPreviewScreen(Mode.CODE)

@Preview(name = "5 Menu chế độ", device = PHONE)
@Composable
fun PreviewModeMenu() = GlassPreviewScreen(Mode.CHAT, modeMenu = true)

@Preview(name = "6 Lịch sử", device = PHONE)
@Composable
fun PreviewDrawer() = GlassPreviewScreen(Mode.CHAT, drawer = true)

@Preview(name = "7 Cài đặt · Model", device = PHONE)
@Composable
fun PreviewSettingsModel() = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.MODEL)

@Preview(name = "8 Cài đặt · Kĩ Năng", device = PHONE)
@Composable
fun PreviewSettingsSkills() = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.SKILLS)

@Preview(name = "9 Cài đặt · Kết nối PC", device = PHONE)
@Composable
fun PreviewSettingsPc() = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.DEVICES)

@Preview(name = "10 Cài đặt · Giao diện", device = PHONE)
@Composable
fun PreviewSettingsLook() = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.LOOK)

@Preview(name = "11 Cài đặt · Nhật ký", device = PHONE)
@Composable
fun PreviewSettingsLog() = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.LOG)

@Preview(name = "12 Cài đặt · Quyền", device = PHONE)
@Composable
fun PreviewSettingsPerm() = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.ACCESS)

@Preview(name = "13 Cài đặt · Chế độ Key API", widthDp = 393, heightDp = 1500)
@Composable
fun PreviewSettingsKeyMode() = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.ROLES, keyMode = true)

@Preview(name = "14 Cài đặt · Trợ lý", device = PHONE)
@Composable
fun PreviewSettingsAssist() = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.ASSIST)

/** Thẻ thói quen câu lệnh, [look] là màu giao diện. */
@Composable
fun PreviewHabits(look: Pair<String, String>) = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.HABITS, look = look) {
    AppState.habits.clear()
    AppState.habits.restore(Habit("tat wifi", "05", "off", count = 6, last = 3))
    AppState.habits.restore(Habit("hẹn giờ", "41", say = "hẹn giờ 10 phút", count = 3, last = 2))
    AppState.habits.restore(Habit("khóa máy tính", PersonalHabits.AI, last = 1))
    AppState.settingsSpot = "habits"
}

/** Trung tâm Hướng dẫn. */
@Composable
fun PreviewGuide(look: Pair<String, String>) = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.GUIDE, look = look)

@Preview(name = "17 Màn hình chính", device = PHONE)
@Composable
fun PreviewHome() = GlassPreviewScreen(Mode.CHAT, home = true)

/** Lần mở đầu tiên: có thêm dòng nhắc giữ nút để nói. */
@Composable
fun PreviewHomeFirst() = GlassPreviewScreen(Mode.CHAT, home = true) { AppState.appOpened() }

/** Bảng dấu + của một chế độ. */
@Composable
fun PreviewPlus(mode: Mode) = GlassPreviewScreen(mode, home = true) { AppState.plusMenuOpen = true }

/** Đang nối với PC: chấm xanh cạnh tên chế độ. */
@Composable
fun PreviewLinked() = GlassPreviewScreen(Mode.AGENT) { PcBridge.preview(listOf(Peer("pc", "MAY-TINH-NHA", "pc", setOf("agent"), 2, true)), emptyList()) }

@Preview(name = "18 Màn hình chính · Kính lỏng", device = PHONE)
@Composable
fun PreviewHomeLiquid() = GlassPreviewScreen(Mode.AGENT, home = true, look = "liquid" to "sunset")

@Preview(name = "19 Màn hình chính · Tối", device = PHONE)
@Composable
fun PreviewHomeDark() = GlassPreviewScreen(Mode.IMAGE, home = true, look = "dark" to "black")

@Preview(name = "20 Chat · Tối", device = PHONE)
@Composable
fun PreviewChatDark() = GlassPreviewScreen(Mode.CHAT, look = "dark" to "black")

@Preview(name = "21 Chat · Kính lỏng", device = PHONE)
@Composable
fun PreviewChatLiquid() = GlassPreviewScreen(Mode.CHAT, look = "liquid" to "peach")

/** Khung trợ lý giọng nói khi đang nghe và khi trả lời. */
@Composable
private fun AssistPreview(phase: Assistant.Phase, heard: String, reply: String, fix: Assistant.Fix? = null) {
    val ctx = LocalContext.current
    remember(phase) {
        PreviewData.ensureInit(ctx)
        PreviewData.apply(Mode.CHAT)
        Assistant.phase = phase
        Assistant.heard = heard
        Assistant.reply = reply
        Assistant.fix = fix
        Assistant.level = 0.6f
        true
    }
    GlassTheme {
        Box(Modifier.fillMaxSize()) {
            StaticBackground(AppState.effectiveTheme())
            AssistPanel({}, {}, {}, {})
        }
    }
}

@Preview(name = "15 Trợ lý · Đang nghe", device = PHONE)
@Composable
fun PreviewAssistListening() = AssistPreview(Assistant.Phase.LISTENING, "Mở YouTube tìm nhạc Trịnh", "")

@Preview(name = "16 Trợ lý · Thiếu quyền", device = PHONE)
@Composable
fun PreviewAssistProblem() = AssistPreview(
    Assistant.Phase.PROBLEM, "Nhắn mẹ là con về muộn",
    "Cần bật Dịch vụ Trợ năng để trợ lý tự bấm trên màn hình.", Assistant.Fix.ACCESSIBILITY,
)

/** Đoạn mở đầu [id]; ảnh chụp cho đồng hồ chạy tới giây cần xem. */
@Composable
fun PreviewIntro(id: String) {
    val ctx = LocalContext.current
    val intro = remember(id) {
        PreviewData.ensureInit(ctx)
        Welcome.intros(ctx).first { it.id == id }
    }
    GlassTheme { IntroScreen(intro) {} }
}

@Composable
fun PreviewPin() = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.DEVICES) { PcBridge.preview(emptyList(), emptyList()) }

/** Hướng dẫn ở bước [step], tính từ 0. */
@Composable
fun PreviewTour(step: Int, look: Pair<String, String> = "light" to "white") {
    val ctx = LocalContext.current
    Box(Modifier.fillMaxSize()) {
        GlassPreviewScreen(Mode.CHAT, home = true, look = look)
        GlassTheme { Tour(remember { Welcome.steps(ctx) }, look.first != "dark", start = step) {} }
    }
}

/** Thẻ lỗi nguồn AI dưới một câu hỏi chưa được trả lời. */
@Composable
fun PreviewProblem(kind: AiProblem.Kind, look: Pair<String, String> = "light" to "white") {
    GlassPreviewScreen(Mode.CHAT, look = look) {
        val cause = when (kind) {
            AiProblem.Kind.QUOTA -> ApiException(429, "rate limit", 8_048.0)
            AiProblem.Kind.AUTH -> ApiException(401, "invalid api key")
            else -> java.net.UnknownHostException("api.groq.com")
        }
        val now = System.currentTimeMillis()
        val problem = AiProblem.of(AllProvidersFailedException("", listOf("groq" to cause)), now)
        val id = AppState.currentSessionId
        AppState.sessions = AppState.sessions.map { if (it.id == id) it.copy(messages = it.messages + Msg("user", "Viết giúp mình ý tưởng số 2")) else it }
        AppState.problems[id] = PendingProblem(problem, retry = {}, autoAt = if (kind == AiProblem.Kind.NETWORK) now + 15_000 else 0)
    }
}

@Composable
fun PreviewHalted() {
    GlassPreviewScreen(Mode.AGENT) { AgentRuntime.halted.value = Halted("Nhắn chào nhóm Gia đình", 4, resumes = true, sessionId = "preview-agent") }
}

/** Danh sách phiên khi có việc đang chạy nền, đang chờ duyệt và vừa bị xóa. */
@Composable
fun PreviewSessions() {
    GlassPreviewScreen(Mode.CHAT, drawer = true) {
        AgentRuntime.ui.value = RunUi(running = true, title = "Bước 4/12", approvalText = "Chạm Gửi", sessionId = "preview-agent")
        AppState.busySessions = setOf("preview-code")
        AppState.unseen = setOf("preview-img")
        AppState.trash = AppState.sessions.first().copy(id = "preview-trash", title = "Bản nháp cũ")
    }
}

@Composable
fun PreviewRunLog() {
    GlassPreviewScreen(Mode.AGENT)
    val start = 1_797_900_000_000L
    val rows = listOf(
        Triple("Mở ứng dụng Zalo", RunLog.Tier.GREEN, true), Triple("Chạm Gia đình", RunLog.Tier.GREEN, true),
        Triple("Nhập chữ vào Tin nhắn", RunLog.Tier.GREEN, true), Triple("Chạm Gửi", RunLog.Tier.ORANGE, true),
        Triple("Chạm Chuyển tiền", RunLog.Tier.RED, false), Triple("Tự dừng: Pin dưới 20%", RunLog.Tier.STOP, true),
    ).mapIndexed { i, (what, tier, ok) ->
        RunLog.Entry(start + i * 4_000, "Bước ${i + 1}", what, ok, if (tier == RunLog.Tier.STOP) 0 else 300L + i * 60, "Tìm theo tên nút", null, tier, i + 1, 0.82f, 0.91f)
    }
    GlassTheme {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            RunLogContent(
                RunLog.Run("preview", "Mở Zalo gửi lời chào", start, 0, "", rows.toMutableList()).copy(endedAt = start + 258_000),
                RunUi(running = true, paused = true, title = "Bước 7", desc = "Chờ bạn bấm Tiếp tục"),
            )
        }
    }
}

private object NoActions : MiniBarView.Actions {
    override fun read() = Unit
    override fun togglePause() = Unit
    override fun nextGlass() = Unit
    override fun stop() = Unit
    override fun allow() = Unit
    override fun always() = Unit
    override fun deny() = Unit
    override fun chat(open: Boolean) = Unit
    override fun send(text: String) = Unit
}

/** Mini-Bar đang chạy, đang mở ô chat, vừa xong việc, đang hỏi, đang xin duyệt và ba kiểu bong bóng. */
@Composable
fun PreviewMiniBar(mode: GlassMode, light: Boolean) {
    val run = RunUi(visible = true, running = true, title = "Bước 4/12: Chạm Gia đình", desc = "Tìm theo tên nút, nhịp 0,8 đến 2,4 giây", remainingSec = 167)
    @Composable
    fun bar(s: RunUi, small: Boolean = false, chat: Boolean = false) = AndroidView({ c ->
        MiniBarView(c, NoActions).apply { theme(mode, light); bubble = small; bind(s, canRead = true); openChat(chat) }
    }, if (small) Modifier else Modifier.width(MiniBarView.WIDTH_DP.dp))
    Column(
        Modifier.fillMaxSize().background(if (light) Color(0xFFDCE7F2) else Color(0xFF27407A)).padding(top = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        bar(run)
        bar(run.copy(paused = true, totalRounds = 5, rounds = 1))
        bar(run, chat = true)
        bar(run.copy(running = false, title = "Đã gửi lời chúc vào nhóm Gia đình", desc = "", end = RunEnd.DONE))
        bar(run.copy(running = false, title = "Cần bạn trả lời: Nhóm Gia đình có hai cuộc trò chuyện, bạn muốn gửi vào nhóm có mẹ hay nhóm cả họ?", desc = "", end = RunEnd.QUESTION))
        bar(run.copy(approvalText = "Gửi tin nhắn \"Con về muộn, cả nhà ăn trước nhé\" vào nhóm Gia đình"))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            bar(run, small = true)
            bar(run.copy(totalRounds = 5), small = true)
            bar(RunUi(visible = true, recording = true, dotCount = 3, swipeCount = 1), small = true)
            bar(run.copy(infinite = true), small = true)
        }
    }
}

/** Sáu widget màn hình chính, đúng tỉ lệ ô. */
@Composable
fun PreviewWidgets(glass: String) {
    val ctx = LocalContext.current
    remember {
        PreviewData.apply(Mode.CHAT, SettingsPage.DEVICES)
        AppState.settingsOpen = false
        AppState.glassMode.set(glass)
        AppState.schedules.clear()
        AppState.schedules.add(ScheduleItem("w1", "x", "Lướt TikTok 5 phút", 18, 0, "daily", true))
        AppState.pcClipboard = "Báo cáo tuần: doanh thu tăng 12%, cần chốt lịch họp thứ Năm"
        true
    }
    @Composable
    fun tile(k: LumiWidgets.Kind, w: Int, h: Int) = AndroidView({ c ->
        FrameLayout(c).apply { addView(LumiWidgets.build(ctx, k).apply(ctx, this)) }
    }, Modifier.size(w.dp, h.dp))
    Column(
        Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF93C5FD), Color(0xFF6D5BD0), Color(0xFFF59E6B)))).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                tile(LumiWidgets.Kind.LUMI, 176, 176)
                tile(LumiWidgets.Kind.TALK, 176, 176)
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                tile(LumiWidgets.Kind.TALL, 176, 260)
                tile(LumiWidgets.Kind.NEXT, 176, 80)
            }
        }
        tile(LumiWidgets.Kind.SCHEDULE, 176, 176)
        tile(LumiWidgets.Kind.PC, 364, 176)
    }
}

@Composable
fun PreviewSplash(ms: Float, light: Boolean) = SplashFrame(ms, "Quýt", if (light) "Đang nối lại với MAY-TINH-NHA" else "", light)

/** Hai loại tệp chờ gửi trong ô nhập, và tin nhắn đã kèm tệp. */
@Composable
fun PreviewAttach() {
    ChatController.pendingFiles.clear()
    ChatController.pendingFiles += Attached("bao-cao-tuan.docx", "Doanh thu tăng 12%")
    ChatController.pendingFiles += Attached("hop-dong-scan.pdf", images = listOf("", "", ""))
    DisposableEffect(Unit) { onDispose { ChatController.pendingFiles.clear() } }
    GlassPreviewScreen(Mode.CHAT) {
        AppState.sessions = AppState.sessions.map { s -> if (s.id == AppState.currentSessionId) s.copy(messages = listOf(Msg("user", "Tóm tắt giúp tôi tệp này", attachments = listOf(Msg.PHOTO, "bang-gia.xlsx"))) + s.messages.drop(1)) else s }
    }
}

@Composable
fun PreviewSettingsUpdate() = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.UPDATE)

/** Báo lỗi: chưa nối kho, và khi đã có báo lỗi gửi rồi lẫn đang chờ. */
@Composable
fun PreviewBugReport(connected: Boolean) = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.BUGS, look = if (connected) "dark" to "black" else "light" to "white") {
    BugReports.draft = if (connected) BugReports.Draft(text = "Nút gửi bị lệch khi xoay ngang màn hình") else BugReports.Draft()
    BugReports.state.value = if (!connected) BugReports.State() else BugReports.State(
        "quyt/glassagent-gop-y",
        listOf(BugReports.Waiting("a", "Ảnh nền không đổi theo giờ", "Chưa ra được GitHub. Mình giữ lại và tự gửi khi có mạng.")),
        listOf(BugReports.Sent("b", "Bấm Agent hai lần thì mở hai việc", "https://github.com")),
    )
}

/** Việc Tầng Cam tại máy đang chờ cho phép. */
@Composable
fun PreviewLocalAsk() = Box {
    GlassPreviewScreen(Mode.CHAT, home = true)
    GlassTheme { LocalAskCard(Modifier.align(Alignment.BottomCenter).padding(12.dp), Question("Chuyển 14 tệp ở thư mục Tải xuống vào các thư mục Ảnh, Tài liệu, Video")) }
}

/** Lumi hỏi lại một câu dễ nhầm, kèm hai lệnh gần nghĩa. */
@Composable
fun PreviewLumiAsk(look: String) = Box {
    GlassPreviewScreen(Mode.CHAT, home = true, look = look to if (look == "light") "white" else "black")
    GlassTheme { LocalAskCard(Modifier.align(Alignment.BottomCenter).padding(12.dp), Question("Ý bạn là đặt báo thức 06:00 ngày mai phải không?", listOf("đặt báo thức 18:00 hôm nay", "tắt báo thức"))) }
}

/** Đang nối PC trên nền có chi tiết: thấy độ trễ ở ô nhập và mép kính bẻ cong hình phía sau. */
@Composable
fun PreviewRefraction() = GlassPreviewScreen(Mode.CHAT, home = true, look = "liquid" to "sunset") {
    PcBridge.preview(listOf(Peer("pc", "MAY-TINH-NHA", "pc", emptySet(), 2, true)), emptyList(), latency = 6)
    AppState.modeMenuOpen = true
}

@Composable
fun PreviewLanMeet(others: List<String>, at: Double, light: Boolean) {
    PreviewData.ensureInit(LocalContext.current)
    AppState.glassMode.set(if (light) "light" else "dark")
    GlassTheme {
        Column(Modifier.fillMaxSize().background(if (light) Color.White else Color(0xFF05070C)).padding(top = 24.dp)) {
            LanMeetCard(listOf("Máy này") + others, 6, at) {}
        }
    }
}

/** Màn Kết nối PC khi ba máy đang nối chéo. */
@Composable
fun PreviewPcTab() = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.DEVICES) {
    PcBridge.preview(listOf(Peer("pc", "MAY-TINH-NHA", "pc", emptySet(), 2, true), Peer("ip", "iPhone 17", "ios", emptySet(), 2, true)), emptyList(), latency = 6)
}

/** Điện thoại đang dùng 5G, và điện thoại đang ở Wi-Fi khác. */
@Composable
fun PreviewApart() {
    PreviewData.ensureInit(LocalContext.current)
    AppState.glassMode.set("light")
    GlassTheme {
        Column(Modifier.fillMaxSize().background(Color.White).padding(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            ApartCard(PinPairing.Apart("192.168.1.100", ""), "MAY-TINH-NHA") {}
            ApartCard(PinPairing.Apart("192.168.1.100", "172.20.10.4"), "MAY-TINH-NHA") {}
        }
    }
}

/** 30 nét mặt và các nét theo tình huống, để so với maket. */
@Composable
fun PreviewFaces(light: Boolean) {
    val draw = remember { LumiRenderer() }
    val moods = listOf(LumiMood.DONE, LumiMood.ASK, LumiMood.SLEEP, LumiMood.CURIOUS, LumiMood.RED_LOCK, LumiMood.FREEZE)
    val frames = List(LumiFaces.COUNT) { LumiFrame().apply { face = it; flow = it * 0.7 } } + moods.map { m -> LumiFrame(m).apply { if (m == LumiMood.DONE) age = 1500.0; if (m == LumiMood.CURIOUS) gazeX = 0.7f } }
    Column(Modifier.fillMaxSize().background(if (light) Color.White else Color(0xFF05070C))) {
        frames.chunked(5).forEach { row ->
            Row {
                row.forEach { f -> androidx.compose.foundation.Canvas(Modifier.size(78.dp)) { drawIntoCanvas { draw.draw(it.nativeCanvas, size.width, 1.7f, f, light) } } }
            }
        }
    }
}

/** Danh sách Cài đặt, lúc đang nối với PC. */
@Composable
fun PreviewSettingsList(look: Pair<String, String> = "light" to "white") = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.LIST, look = look) {
    PcBridge.preview(listOf(Peer("pc", "MAY-TINH-NHA", "pc", setOf("agent", "files", "keys", "clipboard"), 2, true)), emptyList())
}

@Composable
fun PreviewSettingsPage(page: SettingsPage, look: Pair<String, String> = "light" to "white") = GlassPreviewScreen(Mode.CHAT, settingsPage = page, look = look)

/** Key đã chạy việc cả buổi: vài model nghỉ, vài model còn lượt. */
@Composable
fun PreviewQuota() = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.QUOTA) {
    fun used(provider: String, model: String, times: Int) = AppState.keys.keys(provider).forEach { k ->
        repeat(times) { LlmGateway.quota.succeeded(KeyRef(provider, k).ref, model) }
    }
    if (AppState.keys.keys("gemini").isEmpty()) AppState.keys.add("gemini", "gemini-xem-truoc-1")
    LlmGateway.quota.clear()
    used("gemini", "gemini-helium", 20)
    used("gemini", "gemini-3.5-flash-lite", 64)
    used("gemini", "gemma-4-31b-it", 212)
    used("gemini", "gemma-4-26b-a4b-it", 180)
    used("groq", "openai/gpt-oss-120b", 31)
    AppState.keys.keys("gemini").forEach { LlmGateway.quota.blockUntilTomorrow(KeyRef("gemini", it).ref, "gemini-helium") }
}

/** Một máy chủ nối thẳng, một máy chủ đang nối trên máy tính. */
@Composable
fun PreviewMcp() = GlassPreviewScreen(Mode.CHAT, settingsPage = SettingsPage.MCP) {
    fun tool(server: String, name: String) = McpTool(server, name, "", emptyList(), McpSafety.tierOf(JSONObject().put("name", name)))
    McpHub.preview(
        listOf(
            McpServer("Notion", false, "on", listOf(tool("Notion", "search"), tool("Notion", "create_page"))),
            McpServer("Kho mã", false, "error", error = "Máy chủ MCP từ chối mã truy cập. Hãy kiểm tra lại mã."),
            McpServer("GitHub", true, "idle", listOf(tool("GitHub", "list_issues"))),
        ),
    )
}

/** Lumi vừa làm xong một việc nhiều bước. */
@Composable
fun PreviewSkillOffer() {
    PreviewData.ensureInit(LocalContext.current)
    AppState.glassMode.set("light")
    GlassTheme {
        Box(Modifier.fillMaxSize().background(Color.White).padding(14.dp)) {
            SkillOfferCard("xem", Skill(id = "xem", name = "Tìm tai nghe trên Shopee", steps = List(5) { SkillStep(it, "tap") }))
        }
    }
}
