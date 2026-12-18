package com.glassagent.android.ui.screens

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Greetings
import com.glassagent.android.data.Mode
import com.glassagent.android.data.Msg
import com.glassagent.android.ui.ChatController
import com.glassagent.android.ui.ImageUtil
import com.glassagent.android.ui.Pickers
import com.glassagent.android.ui.components.CapsuleComposer
import com.glassagent.android.ui.components.Chip
import com.glassagent.android.ui.components.Dot
import com.glassagent.android.ui.components.GText
import com.glassagent.android.ui.components.GlassButton
import com.glassagent.android.ui.components.MenuItem
import com.glassagent.android.ui.components.PopMenu
import com.glassagent.android.ui.components.rememberVoice
import com.glassagent.android.ui.components.tap
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.glass

@Composable
private fun Hero() {
    val slot = AppState.currentSlot()
    val text = remember(slot, AppState.userName.value, AppState.greetSeed.value, AppState.currentSessionId) {
        Greetings.pick(AppState.userName.value, slot, AppState.greetSeed.value + AppState.currentSessionId.hashCode())
    }
    Box(Modifier.fillMaxSize().padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
        GText(text, size = 24f, weight = FontWeight.SemiBold, align = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 32f)
    }
}

@Composable
private fun Bubble(m: Msg) {
    val p = LocalGlass.current
    val isUser = m.role == "user"
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
        val shape = RoundedCornerShape(
            topStart = 20.dp, topEnd = 20.dp,
            bottomStart = if (isUser) 20.dp else 6.dp, bottomEnd = if (isUser) 6.dp else 20.dp,
        )
        Column(
            Modifier.widthIn(max = 300.dp).clip(shape)
                .background(if (isUser) p.userFill else p.fill, shape)
                .border(1.dp, if (isUser) p.userBorder else p.border, shape)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            if (!m.thinking.isNullOrBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot(Color(0xFF8B5CF6), 6)
                    GText("Suy nghĩ", modifier = Modifier.padding(start = 6.dp), size = 10.5f, sub = true, maxLines = 1)
                }
                GText(m.thinking.take(400), modifier = Modifier.padding(top = 3.dp, bottom = 6.dp), size = 11f, sub = true)
            }
            if (m.imagePath != null) {
                val bmp = remember(m.imagePath) { runCatching { BitmapFactory.decodeFile(m.imagePath) }.getOrNull() }
                if (bmp != null) {
                    Image(
                        bmp.asImageBitmap(), null,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).tap {
                            Pickers.exportText("image:" + m.imagePath, "", "image/png")
                        },
                        contentScale = ContentScale.FillWidth,
                    )
                }
            }
            if (m.attachments.isNotEmpty()) {
                GText("Đính kèm " + m.attachments.size + " ảnh", size = 10.5f, sub = true, maxLines = 1)
            }
            if (m.text.isNotBlank()) {
                GText(m.text, size = 13.5f, color = if (isUser) p.userText else null, lineHeight = 19f)
            }
            if (m.sources.isNotEmpty()) {
                GText("Nguồn", modifier = Modifier.padding(top = 8.dp), size = 10f, sub = true, weight = FontWeight.SemiBold, maxLines = 1)
                m.sources.take(5).forEach { GText(it, size = 10.5f, color = com.glassagent.android.ui.theme.Orange, maxLines = 1) }
            }
        }
    }
}

@Composable
private fun ThinkingRow() {
    Row(Modifier.padding(vertical = 8.dp, horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        var n by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) {
            while (true) {
                kotlinx.coroutines.delay(350)
                n = (n + 1) % 4
            }
        }
        for (i in 0 until 3) {
            Dot(if (i < n || n == 3) com.glassagent.android.ui.theme.Orange else LocalGlass.current.sub, 7)
            androidx.compose.foundation.layout.Spacer(Modifier.padding(3.dp))
        }
        GText("Đang xử lý", size = 11.5f, sub = true, maxLines = 1)
    }
}

@Composable
private fun MessageList(modifier: Modifier = Modifier) {
    val msgs = AppState.currentMessages()
    val state = rememberLazyListState()
    LaunchedEffect(msgs.size, AppState.busy) {
        val n = msgs.size + if (AppState.busy) 1 else 0
        if (n > 0) state.animateScrollToItem(n - 1)
    }
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 16.dp), state = state) {
        items(msgs) { Bubble(it) }
        if (AppState.busy) item { ThinkingRow() }
    }
}

@Composable
private fun PlusMenuHost(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    PopMenu(
        visible = AppState.plusMenuOpen,
        origin = TransformOrigin(0f, 1f),
        modifier = Modifier.padding(start = 12.dp, bottom = 70.dp),
        width = 250.dp, durationMs = 340, content = content,
    )
}

@Composable
private fun ImageThumbRow() {
    if (ChatController.pendingImages.isNotEmpty()) {
        Row(Modifier.padding(start = 16.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Dot(com.glassagent.android.ui.theme.Orange, 7)
            GText(" " + ChatController.pendingImages.size + " ảnh đính kèm", size = 11f, sub = true, maxLines = 1)
            GText("  ✕", modifier = Modifier.tap { ChatController.pendingImages.clear() }, size = 12f, weight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
fun ChatWorkspace() {
    val ctx = LocalContext.current
    val voice = rememberVoice { AppState.composerDraft = it; ChatController.send(ctx) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                if (AppState.currentMessages().isEmpty()) Hero() else MessageList()
            }
            ImageThumbRow()
            CapsuleComposer(
                hint = "Hỏi hoặc giao việc...",
                onSend = { ChatController.send(ctx) },
                voice = voice,
                onPlus = { AppState.modeMenuOpen = false; AppState.plusMenuOpen = !AppState.plusMenuOpen },
                statusDots = buildList {
                    if (AppState.webSearch.value) add(Color(0xFF3B82F6))
                    if (AppState.thinking.value) add(Color(0xFF8B5CF6))
                },
            )
        }
        Box(Modifier.align(Alignment.BottomStart)) {
            PlusMenuHost {
                MenuItem("Đính kèm ảnh", "Gửi kèm ảnh cho AI xem") {
                    AppState.plusMenuOpen = false
                    Pickers.pickImage { uri ->
                        if (uri != null) ImageUtil.uriToBase64(ctx, uri)?.let { ChatController.pendingImages.add(it) }
                    }
                }
                MenuItem("Tìm kiếm Web", "Tra cứu thông tin mới", selected = AppState.webSearch.value) { AppState.webSearch.toggle() }
                MenuItem("Suy nghĩ", "Cho AI nghĩ kĩ trước khi trả lời", selected = AppState.thinking.value) { AppState.thinking.toggle() }
            }
        }
    }
}

private val RATIOS = listOf("9:16", "1:1", "16:9", "4:5")
private val STYLES = listOf("Điện ảnh", "3D Kính", "Anime", "Tối giản")

@Composable
fun ImageWorkspace() {
    val ctx = LocalContext.current
    val voice = rememberVoice { AppState.composerDraft = it; ChatController.send(ctx) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                if (AppState.currentMessages().isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            GText("Studio ConSentinel", size = 22f, weight = FontWeight.SemiBold)
                            GText("Mô tả bức ảnh bạn muốn tạo", modifier = Modifier.padding(top = 6.dp), size = 12.5f, sub = true)
                        }
                    }
                } else MessageList()
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RATIOS.forEach { r -> Chip(r, AppState.imgRatio.value == r, { AppState.imgRatio.set(r) }) }
                STYLES.forEach { st -> Chip(st, AppState.imgStyle.value == st, { AppState.imgStyle.set(st) }) }
            }
            ImageThumbRow()
            CapsuleComposer(
                hint = "Mô tả bức ảnh...",
                onSend = { ChatController.send(ctx) },
                voice = voice,
                onPlus = { AppState.modeMenuOpen = false; AppState.plusMenuOpen = !AppState.plusMenuOpen },
            )
        }
        Box(Modifier.align(Alignment.BottomStart)) {
            PlusMenuHost {
                MenuItem("Ảnh tham chiếu", "Tạo ảnh dựa trên một ảnh mẫu") {
                    AppState.plusMenuOpen = false
                    Pickers.pickImage { uri ->
                        if (uri != null) ImageUtil.uriToBase64(ctx, uri)?.let {
                            ChatController.pendingImages.clear()
                            ChatController.pendingImages.add(it)
                        }
                    }
                }
                MenuItem("Xóa ảnh tham chiếu", null) { ChatController.pendingImages.clear(); AppState.plusMenuOpen = false }
            }
        }
    }
}

@Composable
fun AgentWorkspace() {
    val ctx = LocalContext.current
    val voice = rememberVoice { AppState.composerDraft = it; ChatController.send(ctx) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                if (AppState.currentMessages().isEmpty()) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 70.dp))
                        GText("Agent điều khiển điện thoại", size = 21f, weight = FontWeight.SemiBold, align = androidx.compose.ui.text.style.TextAlign.Center)
                        GText("Giao việc bằng lời hoặc chạy một Kĩ Năng đã lưu", modifier = Modifier.padding(top = 6.dp, bottom = 22.dp), size = 12.5f, sub = true, align = androidx.compose.ui.text.style.TextAlign.Center)
                        AppState.skills.filter { it.enabled }.take(4).forEach { s ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp).glass(RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GText(s.name, modifier = Modifier.weight(1f), size = 12.5f, maxLines = 1)
                                GText("▶", modifier = Modifier.tap { runSkill(ctx, s) }.padding(start = 12.dp), size = 13f, color = com.glassagent.android.ui.theme.Orange, maxLines = 1)
                            }
                        }
                    }
                } else MessageList()
            }
            CapsuleComposer(
                hint = "Giao việc cho Agent...",
                onSend = { ChatController.send(ctx) },
                voice = voice,
                onPlus = { AppState.modeMenuOpen = false; AppState.plusMenuOpen = !AppState.plusMenuOpen },
            )
        }
        Box(Modifier.align(Alignment.BottomStart)) {
            PlusMenuHost {
                MenuItem("Chấm thao tác", "Ghi kịch bản bằng CHẤM và VUỐT") {
                    AppState.plusMenuOpen = false
                    if (!AgentRuntime.overlayOk(ctx)) Pickers.requestOverlay() else AgentRuntime.startRecording(ctx)
                }
                MenuItem("Chạy kịch bản vừa ghi", if (AppState.currentScript != null) AppState.currentScript!!.name else "Chưa có kịch bản") {
                    AppState.plusMenuOpen = false
                    AgentRuntime.startCurrentScript(ctx, AppState.currentSessionId)
                }
                MenuItem("Đọc màn hình", "Tóm tắt nội dung đang hiển thị") {
                    AppState.plusMenuOpen = false
                    AgentRuntime.readScreen(ctx)
                }
                MenuItem("Thư viện Kĩ Năng", null) {
                    AppState.plusMenuOpen = false
                    AppState.settingsTab = 1
                    AppState.skillsSub = 1
                    AppState.settingsOpen = true
                }
            }
        }
    }
}

private fun runSkill(ctx: android.content.Context, s: com.glassagent.android.data.Skill) {
    val err = AgentRuntime.ready(ctx)
    if (err != null) {
        AppState.addMsg(Msg("ai", err), AppState.currentSessionId, "agent")
        return
    }
    if (!AgentRuntime.overlayOk(ctx)) {
        Pickers.requestOverlay()
        return
    }
    AgentRuntime.startSkill(ctx, s, sessionId = AppState.currentSessionId)
}

private var codeTab by mutableIntStateOf(0)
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
    val tagC = Color(0xFFFB923C)
    val strC = Color(0xFF86EFAC)
    val cmtC = Color(0xFF94A3B8)
    return androidx.compose.ui.text.buildAnnotatedString {
        append(code)
        Regex("<!--[\\s\\S]*?-->|/\\*[\\s\\S]*?\\*/").findAll(code).forEach {
            addStyle(androidx.compose.ui.text.SpanStyle(color = cmtC), it.range.first, it.range.last + 1)
        }
        Regex("\"[^\"\\n]*\"|'[^'\\n]*'").findAll(code).forEach {
            addStyle(androidx.compose.ui.text.SpanStyle(color = strC), it.range.first, it.range.last + 1)
        }
        Regex("</?[a-zA-Z][a-zA-Z0-9-]*").findAll(code).forEach {
            addStyle(androidx.compose.ui.text.SpanStyle(color = tagC), it.range.first, it.range.last + 1)
        }
    }
}

@Composable
fun CodeWorkspace() {
    val ctx = LocalContext.current
    val voice = rememberVoice { AppState.composerDraft = it; ChatController.send(ctx) }
    val html = AppState.currentCodeHtml()
    if (codeFull && html.isNotBlank()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.End) {
                GlassButton("Thu nhỏ", { codeFull = false })
            }
            Preview(html, Modifier.fillMaxSize())
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            if (html.isBlank()) {
                if (AppState.currentMessages().isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            GText("Code Web", size = 22f, weight = FontWeight.SemiBold)
                            GText("Mô tả trang web, AI viết mã và hiển thị ngay", modifier = Modifier.padding(top = 6.dp), size = 12.5f, sub = true, align = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                } else MessageList()
            } else {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Chip("Xem trước", codeTab == 0, { codeTab = 0 })
                        Chip("Mã nguồn", codeTab == 1, { codeTab = 1 })
                        Chip("Trò chuyện", codeTab == 2, { codeTab = 2 })
                        Chip("Toàn màn hình", false, { codeFull = true })
                        Chip("Xuất .html", false, { Pickers.exportText("page.html", html, "text/html") })
                    }
                    Box(Modifier.weight(1f).padding(horizontal = 12.dp).clip(RoundedCornerShape(18.dp))) {
                        when (codeTab) {
                            0 -> Preview(html, Modifier.fillMaxSize())
                            1 -> Box(Modifier.fillMaxSize().background(Color(0xE60B1020)).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(12.dp)) {
                                androidx.compose.foundation.text.BasicText(
                                    colorize(html),
                                    style = androidx.compose.ui.text.TextStyle(color = Color(0xFFE2E8F0), fontSize = androidx.compose.ui.unit.TextUnit(11f, androidx.compose.ui.unit.TextUnitType.Sp), fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                                )
                            }
                            else -> MessageList()
                        }
                    }
                }
            }
        }
        CapsuleComposer(
            hint = "Mô tả trang web cần tạo...",
            onSend = { ChatController.send(ctx) },
            voice = voice,
            onPlus = null,
            statusDots = if (AppState.thinking.value) listOf(Color(0xFF8B5CF6)) else emptyList(),
        )
    }
}
