package com.glassagent.android.ui.lumi

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.glassagent.android.data.AppState
import java.util.Calendar

/** Lumi trong app. [mood] để trống thì Lumi tự đổi nét mặt khi rảnh. */
@Composable
fun Lumi(size: Dp, light: Boolean, modifier: Modifier = Modifier, mood: LumiMood? = null) {
    val ctx = LocalContext.current
    // Người dùng tắt hiệu ứng chuyển động trong cài đặt của máy thì chỉ vẽ hình tĩnh.
    val still = remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    val renderer = remember { LumiRenderer() }
    val small = size < 48.dp
    var now by remember { mutableLongStateOf(0L) }
    var brain by remember { mutableStateOf<LumiBrain?>(null) }
    val wanted by rememberUpdatedState(mood)
    // Người dùng đang gõ thì Lumi thức.
    LaunchedEffect(AppState.composerDraft) { brain?.wake(now) }
    if (!still) {
        LaunchedEffect(Unit) {
            while (true) withFrameNanos { ns ->
                val ms = ns / 1_000_000
                val b = brain ?: LumiBrain(ms).also { brain = it }
                // Lumi nhỏ trên đầu trang và trong ô nhập chỉ cần 30 hình mỗi giây, lúc tiết kiệm pin là 24.
                if (ms - now >= if (AppState.lumiSaver.value) 41 else if (small) 32 else 0) {
                    b.step(ms, wanted)
                    now = ms
                }
            }
        }
    }
    Canvas(modifier.size(size)) {
        val ms = now
        val face = if (still) mood ?: LumiMood.HAPPY else brain?.shown ?: LumiMood.HAPPY
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        // Lấy phần dư để số thực 32 bit không mất độ chính xác khi máy đã bật nhiều ngày.
        val t = (ms % 3_600_000L) / 1000f
        drawIntoCanvas {
            renderer.draw(it.nativeCanvas, this.size.width, t, face, light, LumiBrain.speedOf(face, hour), brain?.blink ?: 0f, !small)
        }
    }
}

/** Nét mặt theo việc app đang làm; null khi rảnh. */
@Composable
fun rememberLumiMood(listening: Boolean = false): LumiMood? {
    val busy = AppState.busy
    // Đổi sang phiên khác không phải là vừa xong việc.
    val sid = AppState.currentSessionId
    var wasBusy by remember(sid) { mutableStateOf(busy) }
    var flash by remember(sid) { mutableStateOf<LumiMood?>(null) }
    LaunchedEffect(busy, sid) {
        if (wasBusy && !busy) {
            wasBusy = false
            if (AppState.lastRunFailed) return@LaunchedEffect
            flash = LumiMood.DONE
            kotlinx.coroutines.delay(3_000)
            flash = null
        } else {
            wasBusy = busy
            flash = null
        }
    }
    return when {
        listening -> LumiMood.VOICE
        busy -> LumiMood.THINK
        else -> flash
    }
}
