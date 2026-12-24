package com.glassagent.android.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.agent.RunLog
import com.glassagent.android.agent.local.Pick
import com.glassagent.android.agent.local.PickActivity
import com.glassagent.android.agent.local.open
import com.glassagent.android.agent.local.web
import com.glassagent.android.bug.BugError
import com.glassagent.android.bug.BugReports
import com.glassagent.android.data.AppState
import com.glassagent.android.ui.theme.LocalGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class Note(val text: String, val ok: Boolean = false)

/** Tab Cài đặt > Báo lỗi: viết mô tả, thêm ảnh, gửi thẳng lên kho góp ý riêng tư trên GitHub. */
@Composable
fun BugTab() {
    val ctx = LocalContext.current
    val state by BugReports.state.collectAsState()
    var note by remember { mutableStateOf<Note?>(null) }
    WriteCard(note) { note = it }
    if (!state.connected) ConnectCard { note = Note("Đã nối kho ${BugReports.state.value.repo}.", true) }
    if (state.connected || state.waiting.isNotEmpty() || state.sent.isNotEmpty()) {
        SCard("Đã gửi và đang chờ") {
            for (w in state.waiting) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        GText("Chờ gửi: ${w.title}", size = 11.5f, weight = FontWeight.Medium, maxLines = 2)
                        if (w.error.isNotEmpty()) GText(w.error, size = 10f, sub = true)
                    }
                    GBtn("Bỏ", { BugReports.discard(ctx, w.id) }, size = 10f, h = 9.dp, v = 4.dp)
                }
            }
            if (state.connected && state.waiting.isNotEmpty()) Retry()
            for (s in state.sent) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GText("Đã gửi: ${s.title}", Modifier.weight(1f), size = 11.5f, maxLines = 2)
                    GBtn("Xem", { open(ctx, web(s.url)) }, size = 10f, h = 9.dp, v = 4.dp)
                }
            }
            if (state.connected) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GText("Đang gửi vào kho riêng tư ${state.repo}.", Modifier.weight(1f), size = 10f, sub = true)
                    GBtn("Ngắt kho", { BugReports.disconnect(ctx) }, size = 10f, h = 9.dp, v = 4.dp)
                }
            }
        }
    }
}

@Composable
private fun WriteCard(note: Note?, setNote: (Note?) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val d = BugReports.draft
    var busy by remember { mutableStateOf(false) }
    val session = AppState.currentSessionId
    val logged by produceState<String?>(null, session) {
        value = withContext(Dispatchers.IO) { RunLog.latestOf(ctx, session)?.let { RunLog.load(ctx, it)?.label } }
    }
    SCard("Báo lỗi hoặc góp ý") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OptionBtn("Lỗi", !d.idea, { BugReports.draft = d.copy(idea = false) }, Modifier.weight(1f))
            OptionBtn("Góp ý", d.idea, { BugReports.draft = d.copy(idea = true) }, Modifier.weight(1f))
        }
        GlassField(
            d.text, { BugReports.draft = BugReports.draft.copy(text = it.take(BugReports.MAX_TEXT)) },
            if (d.idea) "Bạn muốn thêm hay đổi điều gì?" else "Bạn đang làm gì, thấy gì sai, và mong nó chạy thế nào?",
            Modifier.fillMaxWidth().heightIn(min = 92.dp), singleLine = false,
        )
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            for (f in d.images) Shot(f)
            if (d.images.size < BugReports.MAX_IMAGES) {
                GBtn("Thêm ảnh", {
                    scope.launch {
                        val uris = PickActivity.source(ctx, Pick.IMAGES)
                        if (uris.isNotEmpty()) setNote(BugReports.addImages(ctx, uris)?.let { Note(it) })
                    }
                }, enabled = !busy, size = 11f, h = 14.dp, v = 9.dp)
            }
        }
        GText("Che số tài khoản và mật khẩu trong ảnh trước khi gửi nhé.", size = 10f, sub = true)
        logged?.let { label -> ToggleRow("Kèm nhật ký của việc gần nhất: $label", d.withLog) { BugReports.draft = d.copy(withLog = it) } }
        note?.let { Tell(it) }
        GBtn(
            if (busy) "Đang gửi..." else "Gửi",
            {
                busy = true
                scope.launch {
                    setNote(
                        try {
                            BugReports.send(ctx, session)?.let { Note("Đã cất trên máy, chưa gửi được. $it") }
                                ?: Note("Đã gửi. Khi nào muốn sửa, bạn nhắn Claude xử lý phần góp ý nhé.", true)
                        } catch (e: BugError) {
                            Note(e.message.orEmpty())
                        },
                    )
                    busy = false
                }
            },
            Modifier.fillMaxWidth(), warm = true, enabled = !busy && d.text.isNotBlank(), size = 12f, weight = FontWeight.Bold, v = 9.dp,
        )
    }
}

/** Nối kho góp ý: tạo kho riêng tư, tạo mã truy cập chỉ cho kho đó, dán một lần. */
@Composable
private fun ConnectCard(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var repo by remember { mutableStateOf(BugReports.REPO) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    SCard("Nối kho góp ý trên GitHub (làm một lần)") {
        GText("Đã nối trên PC rồi thì chỉ cần bấm Đồng bộ API key ở trang Kết nối PC LAN, không phải làm lại các bước dưới đây.", size = 10.5f, sub = true)
        Step("1. Tạo kho ${BugReports.REPO}, nhớ chọn Private để không ai khác xem được ảnh.", "Tạo kho") {
            open(ctx, web("https://github.com/new?name=${BugReports.REPO}&visibility=private"))
        }
        Step("2. Tạo mã truy cập: chọn Only select repositories và đúng kho vừa tạo, rồi thêm quyền Contents: Read and write.", "Tạo mã") {
            open(ctx, web("https://github.com/settings/personal-access-tokens/new"))
        }
        GText("3. Dán mã vào đây. Mã chỉ nằm trên các máy của bạn.", size = 11f)
        GlassField(token, { token = it; error = "" }, "github_pat_...", Modifier.fillMaxWidth(), password = true, mono = true)
        GlassField(repo, { repo = it; error = "" }, "Tên kho", Modifier.fillMaxWidth())
        if (error.isNotEmpty()) Tell(Note(error))
        GBtn(
            if (busy) "Đang kiểm tra kho..." else "Kiểm tra và lưu",
            {
                busy = true
                scope.launch {
                    try {
                        BugReports.connect(ctx, token, repo)
                        onDone()
                    } catch (e: BugError) {
                        error = e.message.orEmpty()
                    }
                    busy = false
                }
            },
            Modifier.fillMaxWidth(), warm = true, enabled = !busy && token.isNotBlank(), size = 11.5f, weight = FontWeight.Bold, v = 8.dp,
        )
    }
}

@Composable
private fun Step(text: String, button: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GText(text, Modifier.weight(1f), size = 11f)
        GBtn(button, onClick, size = 10f, h = 9.dp, v = 5.dp)
    }
}

@Composable
private fun Retry() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    GBtn(if (busy) "Đang gửi..." else "Gửi lại ngay", {
        busy = true
        scope.launch {
            BugReports.flush(ctx)
            busy = false
        }
    }, Modifier.fillMaxWidth(), enabled = !busy, size = 11f, v = 7.dp)
}

@Composable
private fun Tell(note: Note) {
    val light = LocalGlass.current.light
    val color = if (note.ok) (if (light) Color(0xFF047857) else Color(0xFF6EE7B7)) else (if (light) Color(0xFFBE123C) else Color(0xFFFDA4AF))
    GText(note.text, size = 11f, color = color, lineHeight = 16f)
}

@Composable
private fun Shot(file: File) {
    val shape = RoundedCornerShape(10.dp)
    val image by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 8 })?.asImageBitmap() }
    }
    Box(Modifier.size(56.dp).clip(shape).border(1.dp, LocalGlass.current.cardBorder, shape)) {
        image?.let { Image(it, "Ảnh đính kèm", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Box(
            Modifier.align(Alignment.TopEnd).padding(2.dp).size(20.dp).background(Color(0xB30F172A), CircleShape).clip(CircleShape).tap { BugReports.removeImage(file) },
            contentAlignment = Alignment.Center,
        ) { CloseGlyph(size = 8.dp, color = Color.White, name = "Bỏ ảnh này") }
    }
}
