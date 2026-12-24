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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.semantics.stateDescription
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
import com.glassagent.android.data.SettingsPage
import com.glassagent.android.data.Greetings
import com.glassagent.android.data.Mode
import com.glassagent.android.data.Msg
import com.glassagent.android.sound.Cues
import com.glassagent.android.sound.Sounds
import com.glassagent.android.ui.ChatController
import com.glassagent.android.ui.ImageUtil
import com.glassagent.android.ui.Pickers
import com.glassagent.android.ui.components.CapsuleComposer
import com.glassagent.android.ui.components.CloseGlyph
import com.glassagent.android.ui.components.Divider
import com.glassagent.android.ui.components.FoldGlyph
import com.glassagent.android.ui.components.GBtn
import com.glassagent.android.ui.components.GSwitch
import com.glassagent.android.ui.components.GText
import com.glassagent.android.ui.components.HaltedCard
import com.glassagent.android.ui.components.LocalChips
import com.glassagent.android.ui.components.OptionBtn
import com.glassagent.android.ui.components.ProblemCard
import com.glassagent.android.ui.components.RunLogPill
import com.glassagent.android.ui.components.SkillOfferCard
import com.glassagent.android.ui.components.SpringCurve
import com.glassagent.android.ui.components.SuggestChip
import com.glassagent.android.ui.components.glassPanel
import com.glassagent.android.ui.components.markdown
import com.glassagent.android.ui.components.rememberVoice
import com.glassagent.android.ui.components.tap
import com.glassagent.android.ui.lumi.Lumi
import com.glassagent.android.ui.lumi.LumiMood
import com.glassagent.android.ui.lumi.lumiHome
import com.glassagent.android.ui.lumi.rememberLumiMood
import com.glassagent.android.ui.lumi.tourSpot
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.backdropBlur
import kotlinx.coroutines.delay

// ---------- Thành phần dùng chung ----------

/** Gợi ý một hàng trên ô nhập. Chạm gợi ý chỉ điền ô nhập, chưa gửi, để còn sửa trước; [local] thêm các việc chạy ngay tại máy. */
@Composable
private fun Suggest(vararg fill: Pair<String, String>, local: Boolean = false) {
    fill.forEach { (label, prompt) -> SuggestChip(label) { AppState.composerDraft = prompt } }
    if (local) LocalChips()
}

/** Gợi ý chỉ dành cho phiên còn trống. */
private fun ifEmpty(content: @Composable () -> Unit): (@Composable () -> Unit)? = content.takeIf { AppState.currentMessages().isEmpty() }

/** Màn hình trống: chỉ có Lumi và một câu chào. */
@Composable
private fun LumiHome() {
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
            136.dp, p.wpLight,
            Modifier.tourSpot("lumi").lumiHome().graphicsLayer { translationY = dy.dp.toPx() }.semantics { contentDescription = "Chạm vào Lumi" }
                .tap { Sounds.sfx(Cues.poke(pokes)); pokes++ },
            mood = rememberLumiMood() ?: if (wink) LumiMood.WINK else null, follow = true, pokes = pokes,
        )
        GText(
            greeting, modifier = Modifier.padding(top = 18.dp), size = 19f, weight = FontWeight.Medium,
            color = p.onWp, align = TextAlign.Center, lineHeight = 26f,
        )
    }
}

/** Câu hỏi nằm trong bong bóng xám. Câu trả lời đặt thẳng trên nền trơn, có hình nền thì mới cần khung. */
@Composable
private fun Bubble(m: Msg) {
    val p = LocalGlass.current
    val isUser = m.role == "user"
    val bare = !isUser && AppState.plainBackdrop()
    val shape = RoundedCornerShape(18.dp)
    val frame = when {
        bare -> Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)
        isUser -> Modifier.widthIn(max = 270.dp).backdropBlur(shape).background(p.userFill, shape).clip(shape).padding(horizontal = 14.dp, vertical = 9.dp)
        else -> Modifier.widthIn(max = 302.dp).backdropBlur(shape).background(p.fill, shape).border(1.dp, p.border, shape).clip(shape).padding(horizontal = 14.dp, vertical = 9.dp)
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
        Column(frame, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!m.thinking.isNullOrBlank()) Fold("Suy nghĩ") { GText(m.thinking, size = 12f, sub = true, lineHeight = 18f) }
            if (m.imagePath != null) {
                val bmp = remember(m.imagePath) { runCatching { BitmapFactory.decodeFile(m.imagePath) }.getOrNull() }
                if (bmp != null) {
                    Image(bmp.asImageBitmap(), null, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.FillWidth)
                }
            }
            if (m.attachments.isNotEmpty()) {
                val photos = m.attachments.count { it == Msg.PHOTO || it == "ảnh tham chiếu" }
                val names = listOfNotNull(if (photos > 0) "$photos ảnh" else null) + (m.attachments - setOf(Msg.PHOTO, "ảnh tham chiếu"))
                names.forEach { GText(it, size = 12f, sub = true, maxLines = 1) }
            }
            if (m.text.isNotBlank()) {
                // Chỉ câu trả lời của AI có Markdown; chữ người dùng gõ thì giữ nguyên.
                val text = remember(m.text, isUser, p.light) { if (isUser) AnnotatedString(m.text) else markdown(m.text, p.text.copy(alpha = 0.08f)) }
                GText(text, size = 13.5f, color = if (isUser) p.userText else null, lineHeight = 21f)
            }
            if (m.sources.isNotEmpty()) Fold("${m.sources.size} nguồn") { m.sources.forEach { GText(it, size = 12f, sub = true, maxLines = 1) } }
        }
    }
}

/** Phần phụ của câu trả lời, gập sẵn, chạm vào tên để mở. */
@Composable
private fun Fold(title: String, content: @Composable () -> Unit) {
    val p = LocalGlass.current
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.tap { open = !open }.semantics { stateDescription = if (open) "Đang mở" else "Đang gập" }.padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            GText(title, size = 12f, sub = true, maxLines = 1)
            FoldGlyph(open, color = p.sub)
        }
        if (open) content()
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
            (if (AppState.plainBackdrop()) Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
            else Modifier.backdropBlur(shape).background(p.fill, shape).border(1.dp, p.border, shape).padding(horizontal = 14.dp, vertical = 12.dp)).alpha(a),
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
    val offer = AppState.skillOffers[sid]
    LaunchedEffect(msgs.size, AppState.busy, problem, halted, offer) {
        val n = msgs.size + listOf(AppState.busy, problem != null, halted != null).count { it }
        if (n > 0) state.animateScrollToItem(n - 1)
    }
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 14.dp), state = state) {
        itemsIndexed(msgs) { i, m -> itemContent(i, m) }
        if (AppState.busy) item { TypingRow() }
        if (problem != null) item { ProblemCard(sid, problem) }
        if (halted != null) item { HaltedCard(halted) }
        if (offer != null) item { SkillOfferCard(sid, offer) }
    }
}

/** Bảng nổi của dấu +: một danh sách, nằm ngay trên ô nhập. Chạm ra ngoài để đóng. */
@Composable
private fun PlusPanel(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        if (AppState.plusMenuOpen) Box(Modifier.fillMaxSize().semantics { contentDescription = "Đóng" }.tap { AppState.plusMenuOpen = false })
        AnimatedVisibility(
            visible = AppState.plusMenuOpen,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 14.dp, bottom = 74.dp),
            enter = fadeIn(tween(200)) + scaleIn(tween(340, easing = SpringCurve), initialScale = 0.9f, transformOrigin = TransformOrigin(0f, 1f)),
            exit = fadeOut(tween(110)) + scaleOut(tween(120), targetScale = 0.94f, transformOrigin = TransformOrigin(0f, 1f)),
        ) {
            Column(Modifier.width(250.dp).glassPanel(RoundedCornerShape(20.dp)).padding(vertical = 6.dp), content = content)
        }
    }
}

/** Một dòng của bảng dấu +. [checked] khác null thì dòng là công tắc, [stay] thì bấm xong bảng vẫn mở. */
@Composable
private fun PlusRow(label: String, value: String = "", checked: Boolean? = null, stay: Boolean = checked != null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().tap { if (!stay) AppState.plusMenuOpen = false; onClick() }.height(42.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GText(label, modifier = Modifier.weight(1f), size = 13f, maxLines = 1)
        if (value.isNotEmpty()) GText(value, size = 12f, sub = true, maxLines = 1)
        if (checked != null) GSwitch(checked) { onClick() }
    }
}

/** Hàng lựa chọn nằm trong bảng dấu +. */
@Composable
private fun PlusChoices(title: String, content: @Composable RowScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GText(title, size = 12f, sub = true, maxLines = 1)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
private fun PendingImages() {
    if (ChatController.pendingImages.isNotEmpty()) {
        Row(Modifier.padding(start = 20.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            GText(ChatController.pendingImages.size.toString() + " ảnh đính kèm", size = 10.5f, sub = true, maxLines = 1)
            CloseGlyph(Modifier.tap { ChatController.pendingImages.clear() }.padding(6.dp), size = 9.dp, name = "Bỏ ảnh đính kèm")
        }
    }
}

@Composable
private fun PendingFiles() {
    ChatController.pendingFiles.toList().forEach { f ->
        Row(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            GText(f.name + if (f.text.isEmpty()) ", ${f.images.size} trang đầu" else "", Modifier.weight(1f, fill = false), size = 10.5f, sub = true, maxLines = 1)
            CloseGlyph(Modifier.tap { ChatController.pendingFiles.remove(f) }.padding(6.dp), size = 9.dp, name = "Bỏ ${f.name}")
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
                    LumiHome()
                } else MessageList()
            }
            PendingImages()
            PendingFiles()
            CapsuleComposer(
                hint = "Hỏi hoặc giao việc",
                onSend = { ChatController.send(ctx) },
                voice = voice,
                onPlus = { AppState.modeMenuOpen = false; AppState.plusMenuOpen = !AppState.plusMenuOpen },
                statusDots = buildList {
                    if (AppState.webSearch.value) add(Color(0xFF0EA5E9))
                    if (AppState.thinking.value) add(Color(0xFFA855F7))
                },
                suggest = ifEmpty { Suggest("Lên kế hoạch hôm nay" to "Giúp mình lên kế hoạch cho hôm nay. Các việc cần làm: ", "Soạn email" to "Soạn giúp mình một email về việc ", local = true) },
            )
        }
        PlusPanel {
            PlusRow("Ảnh") { pickAttachImage(ctx, false) }
            PlusRow("Tệp") { Pickers.pickFile { uri -> if (uri != null) ChatController.attach(ctx, uri) } }
            PlusRow("Tìm kiếm", checked = AppState.webSearch.value) { AppState.webSearch.set(!AppState.webSearch.value) }
            PlusRow("Suy nghĩ", checked = AppState.thinking.value) {
                if (!AppState.thinking.value) Sounds.sfx("ambient_zen_bg")
                AppState.thinking.set(!AppState.thinking.value)
            }
        }
    }
}

// ---------- Tạo ảnh ----------

private val RATIOS = listOf("9:16", "1:1", "16:9", "4:5")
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
                    LumiHome()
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
                hint = "Hỏi hoặc giao việc",
                onSend = { ChatController.send(ctx) },
                voice = voice,
                onPlus = { AppState.modeMenuOpen = false; AppState.plusMenuOpen = !AppState.plusMenuOpen },
                trailingText = AppState.imgRatio.value.takeIf { it != "9:16" },
                suggest = ifEmpty { Suggest("Hình nền điện thoại" to "Hình nền điện thoại tối giản, tông màu ", "Ảnh sản phẩm" to "Ảnh chụp sản phẩm trên nền trắng: ") },
            )
        }
        PlusPanel {
            PlusRow("Ảnh mẫu", value = if (ChatController.pendingImages.isNotEmpty()) "Đã chọn" else "") { pickAttachImage(ctx, true) }
            PlusChoices("Khung ảnh") {
                RATIOS.forEach { r -> OptionBtn(r, AppState.imgRatio.value == r, { AppState.imgRatio.set(r) }, Modifier.weight(1f), size = 11f, v = 7.dp) }
            }
            PlusChoices("Phong cách") {
                STYLES.take(2).forEach { st -> OptionBtn(st, AppState.imgStyle.value == st, { AppState.imgStyle.set(st) }, Modifier.weight(1f), size = 11f, v = 7.dp) }
            }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                STYLES.drop(2).forEach { st -> OptionBtn(st, AppState.imgStyle.value == st, { AppState.imgStyle.set(st) }, Modifier.weight(1f), size = 11f, v = 7.dp) }
            }
        }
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
                    LumiHome()
                } else MessageList()
            }
            CapsuleComposer(
                hint = "Hỏi hoặc giao việc",
                onSend = { ChatController.send(ctx) },
                voice = voice,
                onPlus = { AppState.modeMenuOpen = false; AppState.plusMenuOpen = !AppState.plusMenuOpen },
                statusDots = buildList {
                    if (mode != "ai" && AppState.loopInfinite.value) add(Color(0xFFC084FC))
                },
                suggest = ifEmpty { Suggest("Mở ứng dụng" to "Mở ứng dụng ", "Nhắn tin" to "Mở Zalo và nhắn cho ", local = true) },
            )
        }
        PlusPanel {
            PlusRow("Chấm thao tác") { if (!AgentRuntime.overlayOk(ctx)) Pickers.requestOverlay() else AgentRuntime.startRecording(ctx) }
            PlusRow("Auto Click") { AgentRuntime.startCurrentScript(ctx, AppState.currentSessionId) }
            PlusRow("Quy trình có sẵn") { AppState.openSettings(SettingsPage.DAILY) }
            PlusRow("Kĩ Năng") { AppState.openSettings(SettingsPage.SKILLS) }
            var more by remember { mutableStateOf(false) }
            if (!more) PlusRow("Tùy chọn", stay = true) { more = true } else {
                Divider()
                PlusRow("Cách chạy", value = RUN_MODES[runModeAt()].first, stay = true) {
                    val next = RUN_MODES[(runModeAt() + 1) % RUN_MODES.size]
                    AppState.runMode.set(next.second)
                    if (next.second == "hybrid") AppState.humanize.set(next.third)
                }
                PlusRow("Làm xuyên app", checked = AppState.crossApp.value) { AppState.crossApp.set(!AppState.crossApp.value) }
                if (mode != "ai") {
                    PlusRow("Lặp vô hạn", checked = AppState.loopInfinite.value) { AppState.loopInfinite.set(!AppState.loopInfinite.value) }
                    if (!AppState.loopInfinite.value) PlusRow("Thời gian chạy", value = "${AppState.durationSec.value / 60} phút") { AppState.openSettings(SettingsPage.RUN) }
                }
            }
        }
    }
}

/** Tên, runMode, và có bật thao tác giống người hay không. */
private val RUN_MODES = listOf(
    Triple("Kết hợp", "hybrid", false), Triple("Kết hợp nâng cao", "hybrid", true), Triple("Thuần kịch bản", "script", false), Triple("Thuần AI", "ai", false),
)

private fun runModeAt(): Int = RUN_MODES.indexOfFirst { (_, mode, human) -> mode == AppState.runMode.value && (mode != "hybrid" || human == AppState.humanize.value) }.coerceAtLeast(0)

// ---------- Code Web ----------

private var codeView by mutableIntStateOf(0)
private var codeFull by mutableStateOf(false)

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

/** Nút chữ trên khung xem trang; [on] là đang chọn. */
@Composable
private fun CapPill(text: String, on: Boolean, onClick: () -> Unit) {
    val p = LocalGlass.current
    val shape = RoundedCornerShape(50)
    Box(
        Modifier.clip(shape).background(if (on) p.onWp.copy(alpha = 0.09f) else Color.Transparent).tap(onClick).padding(horizontal = 11.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) { GText(text, size = 12f, weight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = p.onWp, maxLines = 1) }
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
                Spacer(Modifier.weight(1f))
                CapPill("Thu nhỏ", false) { codeFull = false }
            }
            Preview(html, Modifier.fillMaxSize())
        }
        return
    }
    val card = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxSize()) {
        if (html.isBlank()) {
            Box(Modifier.weight(1f)) { if (AppState.currentMessages().isEmpty()) LumiHome() else MessageList() }
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                CapPill("Web", codeView == 0) { codeView = 0 }
                CapPill("Code", codeView == 1) { codeView = 1 }
                Spacer(Modifier.weight(1f))
                CapPill("Xuất", false) { Pickers.exportText("page.html", html, "text/html") }
                CapPill("Phóng to", false) { codeFull = true }
            }
            Box(Modifier.weight(1f).padding(horizontal = 14.dp).fillMaxWidth().clip(card).border(1.dp, p.border, card)) {
                if (codeView == 0) {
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
            hint = "Mô tả trang cần tạo",
            onSend = { ChatController.send(ctx) },
            voice = voice,
            onPlus = null,
            suggest = ifEmpty { Suggest("Landing Page" to "Viết trang giới thiệu cho ", "Tính lãi" to "Viết trang tính lãi tiết kiệm: nhập số tiền, lãi suất, kỳ hạn rồi hiện số tiền nhận được") },
        )
    }
}
