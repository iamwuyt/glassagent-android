package com.glassagent.android.ui.screens

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Greetings
import com.glassagent.android.data.Mode
import com.glassagent.android.data.Msg
import com.glassagent.android.sound.Cues
import com.glassagent.android.sound.Sounds
import com.glassagent.android.ui.ChatController
import com.glassagent.android.ui.ImageUtil
import com.glassagent.android.ui.Pickers
import com.glassagent.android.ui.components.CapsuleComposer
import com.glassagent.android.ui.components.Divider
import com.glassagent.android.ui.components.HaltedCard
import com.glassagent.android.ui.components.LocalChips
import com.glassagent.android.ui.components.markdown
import com.glassagent.android.ui.components.ProblemCard
import com.glassagent.android.ui.components.RunLogPill
import com.glassagent.android.ui.components.GBtn
import com.glassagent.android.ui.components.GSwitch
import com.glassagent.android.ui.components.GText
import com.glassagent.android.ui.components.GlassCard
import com.glassagent.android.ui.components.SpringCurve
import com.glassagent.android.ui.components.glassPanel
import com.glassagent.android.ui.components.rememberVoice
import com.glassagent.android.ui.components.tap
import com.glassagent.android.ui.lumi.Lumi
import com.glassagent.android.ui.lumi.LumiMood
import com.glassagent.android.ui.lumi.rememberLumiMood
import com.glassagent.android.ui.lumi.lumiHome
import com.glassagent.android.ui.lumi.tourSpot
import com.glassagent.android.ui.theme.backdropBlur
import com.glassagent.android.ui.theme.LocalGlass
import kotlinx.coroutines.delay

// ---------- Thành phần dùng chung ----------

/** Màn hình trống: Lumi, lời chào và vài gợi ý. Chạm gợi ý chỉ điền ô nhập, chưa gửi, để còn sửa trước. */
@Composable
private fun LumiHome(suggestions: List<Pair<String, String>>, local: Boolean = false) {
    val p = LocalGlass.current
    val slot = AppState.currentSlot()
    val greeting = remember(slot, AppState.userName.value, AppState.greetSeed.value, AppState.currentSessionId) {
        Greetings.pick(AppState.userName.value, slot, AppState.greetSeed.value + AppState.currentSessionId.hashCode())
    }
    val t = rememberInfiniteTransition(label = "float")
    val dy by t.animateFloat(
        initialValue = 0f, targetValue = -6f,
        animationSpec = infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "dy",
    )
    Column(
        Modifier.fillMaxSize().padding(horizontal = 28.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        var pokes by remember { mutableIntStateOf(0) }
        var wink by remember { mutableStateOf(false) }
        LaunchedEffect(pokes) {
            wink = pokes > 0
            delay(1_400)
            wink = false
        }
        Lumi(
            122.dp, p.wpLight,
            Modifier.tourSpot("lumi").lumiHome().graphicsLayer { translationY = dy.dp.toPx() }.semantics { contentDescription = "Chạm vào Lumi" }
                .tap { Sounds.sfx(Cues.poke(pokes)); pokes++ },
            mood = rememberLumiMood() ?: if (wink) LumiMood.WINK else null, follow = true, pokes = pokes,
        )
        GText(
            greeting, modifier = Modifier.padding(top = 12.dp), size = 14.5f, weight = FontWeight.Medium,
            color = p.onWp, align = TextAlign.Center, lineHeight = 21f,
        )
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            suggestions.forEach { (label, prompt) ->
                val shape = RoundedCornerShape(50)
                Box(
                    Modifier.background(p.bubbleFill, shape).border(1.dp, p.border, shape).clip(shape)
                        .tap { AppState.composerDraft = prompt }.padding(horizontal = 11.dp, vertical = 6.dp),
                ) { GText(label, size = 11.5f, weight = FontWeight.Medium, maxLines = 1) }
            }
        }
        if (local) LocalChips(Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun Bubble(m: Msg) {
    val p = LocalGlass.current
    val isUser = m.role == "user"
    val shape = RoundedCornerShape(18.dp)
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.widthIn(max = 302.dp)
                .backdropBlur(shape).background(if (isUser) p.userFill else p.bubbleFill, shape)
                .border(1.dp, if (isUser) p.userBorder else p.border, shape)
                .clip(shape)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!m.thinking.isNullOrBlank()) {
                val ps = RoundedCornerShape(12.dp)
                Column(Modifier.fillMaxWidth().background(Color(0x268B5CF6), ps).border(1.dp, Color(0x4DA855F7), ps).padding(8.dp)) {
                    GText("Suy nghĩ sâu", size = 9.5f, weight = FontWeight.Bold, color = if (p.light) Color(0xFF7E22CE) else Color(0xFFC084FC), maxLines = 1)
                    GText(m.thinking.take(400), modifier = Modifier.padding(top = 2.dp), size = 10f, color = if (p.light) Color(0xFF6B21A8) else Color(0xFFE9D5FF), lineHeight = 14f)
                }
            }
            if (m.imagePath != null) {
                val bmp = remember(m.imagePath) { runCatching { BitmapFactory.decodeFile(m.imagePath) }.getOrNull() }
                if (bmp != null) {
                    Image(bmp.asImageBitmap(), null, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.FillWidth)
                }
            }
            if (m.attachments.isNotEmpty()) {
                val photos = m.attachments.count { it == Msg.PHOTO || it == "ảnh tham chiếu" }
                if (photos > 0) Chip2("Đính kèm $photos ảnh", p.userText, p.userText)
                (m.attachments - setOf(Msg.PHOTO, "ảnh tham chiếu")).forEach { Chip2(it, p.userText, p.userText) }
            }
            if (m.text.isNotBlank()) {
                // Chỉ câu trả lời của AI có Markdown; chữ người dùng gõ thì giữ nguyên.
                val text = remember(m.text, isUser, p.light) { if (isUser) AnnotatedString(m.text) else markdown(m.text, p.text.copy(alpha = 0.08f)) }
                GText(text, size = 12.5f, color = if (isUser) p.userText else null, lineHeight = 19.5f)
            }
            if (m.sources.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    m.sources.take(5).forEach { Chip2(it, Color(0xFF38BDF8)) }
                }
            }
        }
    }
}

@Composable
private fun Chip2(text: String, tint: Color, ink: Color? = null) {
    val p = LocalGlass.current
    val s = RoundedCornerShape(50)
    Box(Modifier.background(tint.copy(alpha = 0.16f), s).border(1.dp, tint.copy(alpha = 0.34f), s).padding(horizontal = 8.dp, vertical = 2.dp)) {
        GText(text, size = 9.5f, weight = FontWeight.SemiBold, color = ink ?: if (p.light) Color(0xFF0369A1) else tint, maxLines = 1)
    }
}

@Composable
private fun TypingRow() {
    val t = rememberInfiniteTransition(label = "type")
    val a by t.animateFloat(0.3f, 1f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "a")
    val p = LocalGlass.current
    val shape = RoundedCornerShape(16.dp)
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            Modifier.backdropBlur(shape).background(p.fill, shape).border(1.dp, p.border, shape).padding(horizontal = 14.dp, vertical = 12.dp).alpha(a),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (i in 0 until 3) Box(Modifier.height(6.dp).widthIn(min = 6.dp).clip(CircleShape).background(p.text))
        }
    }
}

@Composable
private fun MessageList(modifier: Modifier = Modifier, itemContent: @Composable (Int, Msg) -> Unit = { _, m -> Bubble(m) }) {
    val msgs = AppState.currentMessages()
    val state = rememberLazyListState()
    val sid = AppState.currentSessionId
    val problem = AppState.problems[sid]
    val halted = AgentRuntime.halted.collectAsState().value?.takeIf { AppState.mode == Mode.AGENT }
    LaunchedEffect(msgs.size, AppState.busy, problem, halted) {
        val n = msgs.size + listOf(AppState.busy, problem != null, halted != null).count { it }
        if (n > 0) state.animateScrollToItem(n - 1)
    }
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 14.dp), state = state) {
        itemsIndexed(msgs) { i, m -> itemContent(i, m) }
        if (AppState.busy) item { TypingRow() }
        if (problem != null) item { ProblemCard(sid, problem) }
        if (halted != null) item { HaltedCard(halted) }
    }
}

/** Bảng nổi dấu + (glass-surface bo 20, đệm 12, các khối cách nhau 10), nằm sát đáy, hai bên cách 14. */
@Composable
private fun PlusPanel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        if (AppState.plusMenuOpen) Box(Modifier.fillMaxSize().tap { AppState.plusMenuOpen = false })
        AnimatedVisibility(
            visible = AppState.plusMenuOpen,
            modifier = Modifier.align(Alignment.BottomCenter).padding(start = 14.dp, end = 14.dp, bottom = 64.dp),
            enter = fadeIn(tween(200)) + scaleIn(tween(340, easing = SpringCurve), initialScale = 0.9f, transformOrigin = TransformOrigin(0f, 1f)),
            exit = fadeOut(tween(110)) + scaleOut(tween(120), targetScale = 0.94f, transformOrigin = TransformOrigin(0f, 1f)),
        ) {
            Column(Modifier.fillMaxWidth().glassPanel(RoundedCornerShape(20.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GText(title.uppercase(), modifier = Modifier.weight(1f), size = 10.5f, weight = FontWeight.Bold, alpha = 0.65f, maxLines = 1, spacing = 0.08f)
                    GText("Đóng", modifier = Modifier.tap { AppState.plusMenuOpen = false }, size = 11f, maxLines = 1)
                }
                content()
            }
        }
    }
}

@Composable
private fun ToolRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        GText(label, modifier = Modifier.weight(1f), size = 12f, weight = FontWeight.Medium, maxLines = 1)
        GSwitch(checked, onChange)
    }
}

@Composable
private fun PendingImages() {
    if (ChatController.pendingImages.isNotEmpty()) {
        Row(Modifier.padding(start = 20.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            GText(ChatController.pendingImages.size.toString() + " ảnh đính kèm", size = 10.5f, sub = true, maxLines = 1)
            GText("  ✕", modifier = Modifier.tap { ChatController.pendingImages.clear() }, size = 11f, weight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun PendingFiles() {
    ChatController.pendingFiles.toList().forEach { f ->
        Row(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            GText(f.name + if (f.text.isEmpty()) ", ${f.images.size} trang đầu" else "", Modifier.weight(1f, fill = false), size = 10.5f, sub = true, maxLines = 1)
            GText("  ✕", modifier = Modifier.semantics { contentDescription = "Bỏ ${f.name}" }.tap { ChatController.pendingFiles.remove(f) }, size = 11f, weight = FontWeight.Bold, maxLines = 1)
        }
    }
}

private fun pickAttachImage(ctx: android.content.Context, single: Boolean) {
    Pickers.pickImage { uri ->
        if (uri != null) ImageUtil.uriToBase64(ctx, uri)?.let {
            if (single) ChatController.pendingImages.clear()
            ChatController.pendingImages.add(it)
            Sounds.sfx("file_drop")
        }
    }
}

// ---------- Chat ----------

@Composable
fun ChatWorkspace() {
    val ctx = LocalContext.current
    val voice = rememberVoice { AppState.composerDraft = it; ChatController.send(ctx) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                if (AppState.currentMessages().isEmpty()) {
                    LumiHome(listOf("Lên kế hoạch hôm nay" to "Giúp mình lên kế hoạch cho hôm nay. Các việc cần làm: ", "Soạn email" to "Soạn giúp mình một email về việc "), local = true)
                } else MessageList()
            }
            PendingImages()
            PendingFiles()
            CapsuleComposer(
                hint = "Hỏi hoặc giao việc Android...",
                onSend = { ChatController.send(ctx) },
                voice = voice,
                onPlus = { AppState.modeMenuOpen = false; AppState.plusMenuOpen = !AppState.plusMenuOpen },
                statusDots = buildList {
                    if (AppState.webSearch.value) add(Color(0xFF0EA5E9))
                    if (AppState.thinking.value) add(Color(0xFFA855F7))
                },
            )
        }
        PlusPanel("Công cụ thông minh") {
            ToolRow("Tìm kiếm Web", AppState.webSearch.value) { AppState.webSearch.set(it) }
            ToolRow("Suy nghĩ sâu (Thinking)", AppState.thinking.value) { if (it) Sounds.sfx("ambient_zen_bg"); AppState.thinking.set(it) }
            Divider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GBtn("Tải ảnh lên", { AppState.plusMenuOpen = false; pickAttachImage(ctx, false) }, Modifier.weight(1f), warm = true, size = 11f, v = 8.dp)
                GBtn("Tải tệp lên", {
                    AppState.plusMenuOpen = false
                    Pickers.pickFile { uri -> if (uri != null) ChatController.attach(ctx, uri) }
                }, Modifier.weight(1f), size = 11f, v = 8.dp)
            }
        }
    }
}

// ---------- Tạo ảnh ----------

private val RATIOS = listOf("9:16" to "Dọc", "1:1" to "Vuông", "16:9" to "Ngang", "4:5" to "Chân dung")
private val STYLES = listOf("Điện ảnh", "3D Kính", "Anime", "Tối giản")

@Composable
private fun ImageCard(path: String, prompt: String) {
    val ctx = LocalContext.current
    val shape = RoundedCornerShape(16.dp)
    val p = LocalGlass.current
    val bmp = remember(path) { runCatching { BitmapFactory.decodeFile(path) }.getOrNull() }
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).glassPanel(shape).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (bmp != null) {
            Image(bmp.asImageBitmap(), null, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.FillWidth)
        }
        if (prompt.isNotBlank()) GText(prompt, size = 11f, weight = FontWeight.Medium, maxLines = 3)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GBtn("Lưu máy", { Pickers.exportText("image:$path", "", "image/png") }, Modifier.weight(1f), size = 11f, v = 6.dp)
            GBtn("Đăng TikTok", {
                AppState.log("TikTok", "Mở chế độ Agent để đăng ảnh lên TikTok")
                AppState.switchMode(com.glassagent.android.data.Mode.AGENT)
                AppState.composerDraft = "Đăng ảnh vừa tạo lên TikTok"
            }, Modifier.weight(1f), warm = true, size = 11f, v = 6.dp)
        }
    }
}

@Composable
private fun Shimmer(text: String) {
    val t = rememberInfiniteTransition(label = "shimmer")
    val a by t.animateFloat(0.35f, 0.85f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    val p = LocalGlass.current
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).height(150.dp).backdropBlur(shape).background(p.fill, shape).border(1.dp, p.border, shape).alpha(a),
        contentAlignment = Alignment.Center,
    ) { GText(text, size = 11f, weight = FontWeight.Medium, maxLines = 2, align = TextAlign.Center) }
}

@Composable
fun ImageWorkspace() {
    val ctx = LocalContext.current
    val voice = rememberVoice { AppState.composerDraft = it; ChatController.send(ctx) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                val msgs = AppState.currentMessages()
                if (msgs.isEmpty() && !AppState.busy) {
                    LumiHome(listOf("Hình nền điện thoại" to "Hình nền điện thoại tối giản, tông màu ", "Ảnh sản phẩm" to "Ảnh chụp sản phẩm trên nền trắng: "))
                } else {
                    MessageList { i, m ->
                        if (m.role == "user") {
                            // lời nhắc hiển thị ngay trong thẻ ảnh, không hiện bong bóng riêng
                        } else if (m.imagePath != null) {
                            val prompt = if (i > 0 && msgs[i - 1].role == "user") msgs[i - 1].text else ""
                            ImageCard(m.imagePath, prompt)
                        } else Bubble(m)
                    }
                    if (AppState.busy) {
                        Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 14.dp)) {
                            Shimmer("Đang vẽ ảnh (" + AppState.imgStyle.value + " · " + AppState.imgRatio.value + ")...")
                        }
                    }
                }
            }
            PendingImages()
            CapsuleComposer(
                hint = "Hỏi hoặc giao việc Android...",
                onSend = { ChatController.send(ctx) },
                voice = voice,
                onPlus = { AppState.modeMenuOpen = false; AppState.plusMenuOpen = !AppState.plusMenuOpen },
                trailingText = AppState.imgRatio.value.takeIf { it != "9:16" },
            )
        }
        PlusPanel("Tùy chọn tạo ảnh") {
            GlassCard {
                GText("CHỌN KÍCH THƯỚC ẢNH", size = 10f, weight = FontWeight.Bold, color = LocalGlass.current.label, maxLines = 1, spacing = 0.05f)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RATIOS.forEach { (r, l) ->
                        val on = AppState.imgRatio.value == r
                        Box(Modifier.weight(1f)) {
                            TwoLineBtn(r, l, on) { AppState.imgRatio.set(r) }
                        }
                    }
                }
            }
            GlassCard {
                GText("PHONG CÁCH", size = 10f, weight = FontWeight.Bold, color = LocalGlass.current.label, maxLines = 1, spacing = 0.05f)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    STYLES.forEach { st ->
                        Box(Modifier.weight(1f)) {
                            val on = AppState.imgStyle.value == st
                            com.glassagent.android.ui.components.OptionBtn(st, on, { AppState.imgStyle.set(st) }, Modifier.fillMaxWidth(), size = 10f, v = 7.dp)
                        }
                    }
                }
            }
            val has = ChatController.pendingImages.isNotEmpty()
            val bs = RoundedCornerShape(12.dp)
            val p = LocalGlass.current
            Row(
                Modifier.fillMaxWidth().background(p.btnFill, bs).border(1.dp, p.btnBorder, bs).clip(bs)
                    .tap { AppState.plusMenuOpen = false; pickAttachImage(ctx, true) }.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GText("Tải ảnh lên (Ảnh tham chiếu)", modifier = Modifier.weight(1f), size = 11f, weight = FontWeight.SemiBold, color = p.btnText, maxLines = 1)
                GText(if (has) "Đã chọn 1 ảnh" else "Chọn từ máy", size = 10f, color = p.btnText, alpha = 0.7f, maxLines = 1)
            }
        }
    }
}

@Composable
private fun TwoLineBtn(top: String, bottom: String, selected: Boolean, onClick: () -> Unit) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(12.dp)
    val fill = if (selected) p.warmFill else androidx.compose.ui.graphics.SolidColor(p.unselFill)
    val bd = if (selected) p.warmBorder else p.unselBorder
    val tc = if (selected) p.warmText else p.unselText
    Column(
        Modifier.fillMaxWidth().background(fill, shape).border(1.dp, bd, shape).clip(shape).tap(onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        GText(top, size = 11f, weight = FontWeight.Bold, color = tc, maxLines = 1)
        GText(bottom, size = 9f, color = tc, alpha = 0.75f, maxLines = 1)
    }
}

// ---------- Agent ----------

@Composable
fun AgentWorkspace() {
    val ctx = LocalContext.current
    val voice = rememberVoice { AppState.composerDraft = it; ChatController.send(ctx) }
    val mode = AppState.runMode.value
    Box(Modifier.fillMaxSize()) {
        val halted by AgentRuntime.halted.collectAsState()
        LaunchedEffect(Unit) { AgentRuntime.restoreHalted(ctx) }
        Column(Modifier.fillMaxSize()) {
            RunLogPill()
            Box(Modifier.weight(1f)) {
                if (AppState.currentMessages().isEmpty() && halted == null) {
                    LumiHome(listOf("Mở ứng dụng" to "Mở ứng dụng ", "Nhắn tin" to "Mở Zalo và nhắn cho "), local = true)
                } else MessageList()
            }
            CapsuleComposer(
                hint = "Hỏi hoặc giao việc Android...",
                onSend = { ChatController.send(ctx) },
                voice = voice,
                onPlus = { AppState.modeMenuOpen = false; AppState.plusMenuOpen = !AppState.plusMenuOpen },
                statusDots = buildList {
                    if (mode != "ai" && AppState.loopInfinite.value) add(Color(0xFFC084FC))
                },
            )
        }
        PlusPanel("Điều khiển Agent") {
            val p = LocalGlass.current
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GBtn("Chấm thao tác", {
                    AppState.plusMenuOpen = false
                    if (!AgentRuntime.overlayOk(ctx)) Pickers.requestOverlay() else AgentRuntime.startRecording(ctx)
                }, Modifier.weight(1f), warm = true, size = 11f, weight = FontWeight.Bold, v = 8.dp)
                GBtn("Auto Click", {
                    AppState.plusMenuOpen = false
                    AgentRuntime.startCurrentScript(ctx, AppState.currentSessionId)
                }, Modifier.weight(1f), size = 11f, v = 8.dp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GBtn("Tác vụ xuyên app", { AppState.crossApp.set(!AppState.crossApp.value) }, Modifier.weight(1f), warm = AppState.crossApp.value, size = 11f, v = 8.dp)
                GBtn("Kịch bản mẫu", {
                    AppState.plusMenuOpen = false
                    AppState.settingsTab = 1
                    AppState.skillsSub = com.glassagent.android.ui.components.DAILY_SUB
                    AppState.settingsOpen = true
                }, Modifier.weight(1f), size = 11f, v = 8.dp)
            }
            GlassCard {
                GText("CHẾ ĐỘ CHẠY KỊCH BẢN", size = 10f, weight = FontWeight.Bold, color = p.label, maxLines = 1, spacing = 0.05f)
                val hy = mode == "hybrid"
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RunBtn("Kết hợp", hy && !AppState.humanize.value, Modifier.weight(1f)) { AppState.runMode.set("hybrid"); AppState.humanize.set(false) }
                    RunBtn("Kết hợp Nâng cao", hy && AppState.humanize.value, Modifier.weight(1f)) { AppState.runMode.set("hybrid"); AppState.humanize.set(true) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RunBtn("Thuần kịch bản", mode == "script", Modifier.weight(1f)) { AppState.runMode.set("script") }
                    RunBtn("Thuần AI", mode == "ai", Modifier.weight(1f)) { AppState.runMode.set("ai") }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (mode == "ai") {
                    GText("Thuần AI tự quyết định từng bước", modifier = Modifier.weight(1f), size = 10.5f, sub = true, maxLines = 2)
                } else {
                    val interval = if (AppState.tapRandom.value) fmt(AppState.tapMin.value) + "–" + fmt(AppState.tapMax.value) + "s" else fmt(AppState.tapFixed.value) + "s"
                    val label = if (AppState.loopInfinite.value) "Vòng lặp vô hạn (∞)" else "Hẹn giờ " + (AppState.durationSec.value / 60) + "p · " + interval
                    GBtn(label, { AppState.loopInfinite.set(!AppState.loopInfinite.value) }, Modifier.weight(1f), warm = AppState.loopInfinite.value, size = 10.5f, v = 7.dp)
                }
                GBtn("Kĩ Năng", {
                    AppState.plusMenuOpen = false
                    AppState.settingsTab = 1
                    AppState.skillsSub = 0
                    AppState.settingsOpen = true
                }, size = 10.5f, v = 7.dp)
            }
        }
    }
}

private fun fmt(v: Float): String = String.format(java.util.Locale.US, "%.1f", v)

@Composable
private fun RunBtn(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    com.glassagent.android.ui.components.OptionBtn(text, selected, onClick, modifier, size = 10f, v = 7.dp)
}

// ---------- Code Web ----------

private var codeView by mutableIntStateOf(0)
private var codeFull by mutableStateOf(false)
private var codePick by mutableIntStateOf(-1)

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun Preview(html: String, modifier: Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { c ->
            WebView(c).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                webViewClient = WebViewClient()
                setBackgroundColor(android.graphics.Color.WHITE)
            }
        },
        update = { w ->
            val tag = html.hashCode()
            if (w.tag != tag) {
                w.tag = tag
                w.loadDataWithBaseURL("https://preview.local/", html, "text/html", "utf-8", null)
            }
        },
    )
}

private fun colorize(code: String): androidx.compose.ui.text.AnnotatedString {
    val tagC = Color(0xFF6EE7B7)
    val strC = Color(0xFFFDE68A)
    val cmtC = Color(0xFF94A3B8)
    return buildAnnotatedString {
        append(code)
        Regex("<!--[\\s\\S]*?-->|/\\*[\\s\\S]*?\\*/").findAll(code).forEach {
            addStyle(SpanStyle(color = cmtC), it.range.first, it.range.last + 1)
        }
        Regex("\"[^\"\\n]*\"|'[^'\\n]*'").findAll(code).forEach {
            addStyle(SpanStyle(color = strC), it.range.first, it.range.last + 1)
        }
        Regex("</?[a-zA-Z][a-zA-Z0-9-]*").findAll(code).forEach {
            addStyle(SpanStyle(color = tagC), it.range.first, it.range.last + 1)
        }
    }
}

@Composable
private fun CapPill(text: String, on: Boolean, onClick: () -> Unit) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(50)
    val fill = if (on) p.warmFill else p.btnFill
    val bd = if (on) p.warmBorder else p.btnBorder
    val tc = if (on) p.warmText else p.btnText
    Box(
        Modifier.background(fill, shape).border(1.dp, bd, shape).clip(shape).tap(onClick).padding(horizontal = 10.dp, vertical = 4.5.dp),
        contentAlignment = Alignment.Center,
    ) { GText(text, size = 10.5f, weight = FontWeight.SemiBold, color = tc, maxLines = 1) }
}

@Composable
fun CodeWorkspace() {
    val ctx = LocalContext.current
    val p = LocalGlass.current
    val voice = rememberVoice { AppState.composerDraft = it; ChatController.send(ctx) }
    val html = AppState.currentCodeHtml()
    if (codeFull && html.isNotBlank()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                GText("Xem trước toàn màn hình", modifier = Modifier.weight(1f), size = 12f, weight = FontWeight.Bold, maxLines = 1)
                CapPill("Thu nhỏ ✕", false) { codeFull = false }
            }
            Preview(html, Modifier.fillMaxSize())
        }
        return
    }
    fun ask(i: Int, prompt: String) {
        codePick = i
        AppState.composerDraft = prompt
        ChatController.send(ctx)
    }
    val card = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CapPill("Landing Page", codePick == 0) { ask(0, "Tạo Landing Page giới thiệu sản phẩm, có nút đặt hàng") }
            CapPill("Tính Lãi", codePick == 1) { ask(1, "Tạo công cụ tính lãi tiết kiệm có ô nhập số tiền, kỳ hạn và lãi suất") }
            CapPill("Xuất .html", false) { if (html.isNotBlank()) Pickers.exportText("page.html", html, "text/html") }
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp).fillMaxWidth().glassPanel(card).clip(card)) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                val seg = RoundedCornerShape(50)
                Row(Modifier.background(p.chip, seg).padding(2.dp)) {
                    SegBtn("Web", codeView == 0) { codeView = 0 }
                    SegBtn("Code", codeView == 1) { codeView = 1 }
                }
                Spacer(Modifier.weight(1f))
                CapPill("Toàn màn hình", false) { if (html.isNotBlank()) codeFull = true }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (html.isBlank()) {
                    if (AppState.currentMessages().isEmpty()) {
                        Column(
                            Modifier.fillMaxSize().padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Lumi(96.dp, p.light)
                            GText("Mô tả trang web ở ô bên dưới, Lumi viết mã và hiển thị ngay", size = 11.5f, sub = true, align = TextAlign.Center)
                        }
                    } else MessageList()
                } else if (codeView == 0) {
                    Preview(html, Modifier.fillMaxSize())
                } else {
                    Box(Modifier.fillMaxSize().background(Color(0xE60B1020)).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(10.dp)) {
                        BasicText(
                            colorize(html),
                            style = TextStyle(color = Color(0xFFA7F3D0), fontSize = 10.2.sp, fontFamily = FontFamily.Monospace),
                        )
                    }
                }
            }
        }
        // Đang xem trang thì danh sách tin nhắn bị che, thẻ lỗi phải hiện ở đây.
        AppState.problems[AppState.currentSessionId]?.takeIf { html.isNotBlank() }?.let {
            Box(Modifier.padding(horizontal = 14.dp)) { ProblemCard(AppState.currentSessionId, it) }
        }
        CapsuleComposer(
            hint = "Tạo website, form đặt hàng...",
            onSend = { ChatController.send(ctx) },
            voice = voice,
            onPlus = null,
        )
    }
}

@Composable
private fun SegBtn(text: String, on: Boolean, onClick: () -> Unit) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(50)
    if (on) {
        Box(
            Modifier.background(p.warmFill, shape).border(1.dp, p.warmBorder, shape).clip(shape).tap(onClick).padding(horizontal = 10.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) { GText(text, size = 10.5f, weight = FontWeight.SemiBold, color = p.warmText, maxLines = 1) }
    } else {
        Box(Modifier.clip(shape).tap(onClick).padding(horizontal = 10.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
            GText(text, size = 10.5f, weight = FontWeight.SemiBold, alpha = 0.75f, maxLines = 1)
        }
    }
}
