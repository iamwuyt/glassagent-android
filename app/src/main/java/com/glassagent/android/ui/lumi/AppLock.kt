package com.glassagent.android.ui.lumi

import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.glassagent.android.data.AppState
import com.glassagent.android.ui.components.GBtn
import com.glassagent.android.ui.components.GText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

/** Khóa giao diện bằng vân tay, khuôn mặt hoặc mã khóa máy. Chỉ che màn hình, không mã hóa dữ liệu; Agent đang chạy vẫn chạy tiếp. */
object AppLock {
    /** Rời app chưa quá chừng này thì không hỏi lại, để chuyển qua chọn ảnh rồi quay về không bị khóa. */
    const val GRACE_MS = 60_000L

    var locked by mutableStateOf(false)
        private set
    private var leftAt = -1L

    /** MainActivity đặt: hiện hộp xác nhận của hệ thống rồi trả kết quả. */
    var asker: ((title: String, done: (Boolean) -> Unit) -> Unit)? = null

    fun ready(ctx: Context) = ctx.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    fun left(now: Long = SystemClock.elapsedRealtime()) {
        leftAt = now
    }

    /** App vừa hiện lên. Lần mở đầu tiên của tiến trình luôn phải hỏi. Máy đã gỡ khóa màn hình thì không còn gì để hỏi. */
    fun entered(ctx: Context, now: Long = SystemClock.elapsedRealtime()) {
        if (!AppState.appLock.value || !ready(ctx)) locked = false
        else if (leftAt < 0 || now - leftAt > GRACE_MS) locked = true
    }

    suspend fun prove(title: String): Boolean {
        val ask = asker ?: return false
        val end = CompletableDeferred<Boolean>()
        ask(title) { end.complete(it) }
        return end.await()
    }

    suspend fun open() {
        if (prove("Mở GlassAgent")) locked = false
    }

    internal fun reset() {
        locked = false
        leftAt = -1
    }
}

@Composable
fun LockScreen(light: Boolean) {
    val scope = rememberCoroutineScope()
    val ink = if (light) Color(0xFF0F172A) else Color(0xFFF8FAFC)
    LaunchedEffect(Unit) { AppLock.open() }
    Column(
        Modifier.fillMaxSize().background(if (light) Color.White else Color(0xFF07090E)).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Lumi(132.dp, light, mood = LumiMood.ZEN)
        GText("GlassAgent đang khóa", Modifier.padding(top = 22.dp, bottom = 6.dp), size = 19f, weight = FontWeight.SemiBold, color = ink)
        GText("Dùng vân tay, khuôn mặt hoặc mã khóa máy để mở.", Modifier.padding(bottom = 20.dp), size = 13f, color = ink, alpha = 0.7f, align = TextAlign.Center)
        GBtn("Mở khóa", { scope.launch { AppLock.open() } }, warm = true, size = 13f, h = 26.dp, v = 11.dp)
    }
}
