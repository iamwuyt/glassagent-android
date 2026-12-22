package com.glassagent.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glassagent.android.ai.AiProblem
import com.glassagent.android.ai.KeyHints
import com.glassagent.android.ai.KeyRef
import com.glassagent.android.ai.ProviderRouter
import com.glassagent.android.data.AppState
import com.glassagent.android.data.PendingProblem
import com.glassagent.android.ui.ChatController
import com.glassagent.android.ui.lumi.Lumi
import com.glassagent.android.ui.lumi.LumiMood
import com.glassagent.android.ui.theme.LocalGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Thẻ báo lỗi nguồn AI, nằm ngay dưới tin nhắn chưa được trả lời. Mỗi lỗi có đúng một nút chính; tin nhắn đang gõ và
 * cuộc trò chuyện được giữ nguyên.
 */
@Composable
fun ProblemCard(sid: String, pending: PendingProblem) {
    val p = LocalGlass.current
    val pr = pending.problem
    val needsKey = pr.kind == AiProblem.Kind.AUTH || pr.kind == AiProblem.Kind.NO_KEY
    var keyOpen by remember(pending) { mutableStateOf(needsKey) }
    Column(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).glassPanel(RoundedCornerShape(18.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Lumi(56.dp, p.light, mood = if (pr.kind == AiProblem.Kind.NETWORK || pr.kind == AiProblem.Kind.BUSY) LumiMood.CURIOUS else LumiMood.ASK)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                GText(pr.title, size = 13f, weight = FontWeight.Bold, lineHeight = 18f)
                GText(pr.body, size = 11f, sub = true, lineHeight = 16.5f)
            }
        }
        if (pr.retryAt > 0) Fact("Có lượt mới lúc", clock(pr.retryAt))
        if (pending.autoAt > 0) Countdown(pending.autoAt)
        if (keyOpen) {
            NewKey(pr.provider.ifEmpty { "groq" }, pending.again.takeIf { pending.retry != null }) { ChatController.retry(sid) }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (pr.kind == AiProblem.Kind.QUOTA) {
                    GBtn("Thêm key khác", { keyOpen = true }, Modifier.weight(1f), warm = true, size = 11.5f, weight = FontWeight.Bold, v = 9.dp)
                } else if (pending.retry != null) {
                    GBtn(if (pending.autoAt > 0) "Thử lại ngay" else pending.again, { ChatController.retry(sid) }, Modifier.weight(1f), warm = true, size = 11.5f, weight = FontWeight.Bold, v = 9.dp)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (pending.retry != null && (keyOpen || pr.kind == AiProblem.Kind.QUOTA)) {
                GBtn(pending.again, { ChatController.retry(sid) }, Modifier.weight(1f), size = 11f, v = 7.dp)
            } else if (pr.kind == AiProblem.Kind.BUSY || pr.kind == AiProblem.Kind.OTHER) {
                GBtn("Thêm key khác", { keyOpen = true }, Modifier.weight(1f), size = 11f, v = 7.dp)
            }
            GBtn("Để sau", { ChatController.dismissProblem(sid) }, Modifier.weight(1f), size = 11f, v = 7.dp)
        }
    }
}

@Composable
private fun Fact(name: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        GText(name, Modifier.weight(1f), size = 11f, sub = true, maxLines = 1)
        GText(value, size = 11f, weight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun Countdown(at: Long) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(at) {
        while (now < at) {
            delay(250)
            now = System.currentTimeMillis()
        }
    }
    Fact("Tự thử lại sau", ((at - now + 999) / 1000).coerceAtLeast(0).toString() + " giây")
}

/** Dán key mới, kiểm tra ngay tại chỗ, đạt thì lưu và làm tiếp việc đang dở. */
@Composable
private fun NewKey(provider: String, again: String?, onSaved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var pick by remember { mutableStateOf(provider) }
    var key by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf("groq", "gemini", "deepseek", "anthropic").forEach { id ->
                OptionBtn(ProviderRouter.providerLabel(id), pick == id, { pick = id; error = "" }, Modifier.weight(1f), size = 10f, v = 6.dp)
            }
        }
        GlassField(key, { key = it; error = ""; KeyHints.guess(it)?.let { g -> pick = g } }, "Dán key ${ProviderRouter.providerLabel(pick)} vào đây", Modifier.fillMaxWidth(), password = true, mono = true)
        if (error.isNotEmpty()) GText(error, size = 10.5f, color = if (LocalGlass.current.light) androidx.compose.ui.graphics.Color(0xFFBE123C) else androidx.compose.ui.graphics.Color(0xFFFDA4AF), lineHeight = 15f)
        val ready = key.isNotBlank() && !busy
        GBtn(
            if (busy) "Đang kiểm tra..." else if (again != null) "Kiểm tra key và ${again.replaceFirstChar { it.lowercase() }}" else "Kiểm tra và lưu key",
            {
                busy = true
                scope.launch {
                    val clean = com.glassagent.android.data.EncryptedKeyStore.clean(key)
                    val r = withContext(Dispatchers.IO) { runTest(KeyRef(pick, clean), null) }
                    busy = false
                    if (r.ok) {
                        AppState.keys.add(pick, clean)
                        onSaved()
                    } else error = r.error.ifBlank { "Key chưa dùng được." }
                }
            },
            Modifier.fillMaxWidth(), warm = true, enabled = ready, size = 11.5f, weight = FontWeight.Bold, v = 9.dp,
        )
    }
}

private fun clock(at: Long): String {
    val today = SimpleDateFormat("dd/MM", Locale.US)
    val day = today.format(Date(at))
    val time = SimpleDateFormat("HH:mm", Locale.US).format(Date(at))
    return if (day == today.format(Date())) time else "$time ngày $day"
}
