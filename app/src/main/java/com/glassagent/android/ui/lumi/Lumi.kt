package com.glassagent.android.ui.lumi

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.data.AppState
import com.glassagent.android.sound.RunEnd
import com.glassagent.android.sound.Sounds
import java.util.Calendar

/** Yêu cầu đổi nét mặt bằng lời ("đổi biểu cảm Lumi"); mọi Lumi đang hiện cùng đổi. */
object LumiAsk {
    var count by mutableIntStateOf(0)
        private set
    var rest = false
        private set

    fun change(rest: Boolean) {
        this.rest = rest
        count++
    }
}

/** Vị trí ngón tay trên màn hình chính, để Lumi nhìn theo. */
object LumiGaze {
    /** Tọa độ trong cửa sổ; Unspecified khi không chạm. */
    var finger = Offset.Unspecified
        internal set

    fun track(finger: Offset) {
        this.finger = finger
    }
}

/** Chỉ nghe ngóng ngón tay, không giành thao tác của nút hay danh sách. Đặt ở khung ngoài cùng, trùng gốc cửa sổ. */
fun Modifier.lumiGazeSource(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        LumiGaze.track(awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position)
        do {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            e.changes.firstOrNull { it.pressed }?.let { LumiGaze.track(it.position) }
        } while (e.changes.any { it.pressed })
        LumiGaze.track(Offset.Unspecified)
    }
}

/**
 * Lumi trong app. [mood] để trống thì Lumi tự đi theo các chuỗi 30 nét mặt.
 * [eyes] tắt thì chỉ còn vòng, dùng cho nút gửi.
 * [follow] cho mắt nhìn theo ngón tay và lên tiếng nhẹ khi ngủ, chỉ dùng cho Lumi lớn ở màn hình chính.
 */
@Composable
fun Lumi(size: Dp, light: Boolean, modifier: Modifier = Modifier, mood: LumiMood? = null, follow: Boolean = false, pokes: Int = 0, eyes: Boolean = true) {
    val ctx = LocalContext.current
    // Người dùng tắt hiệu ứng chuyển động trong cài đặt của máy thì chỉ vẽ hình tĩnh.
    val still = remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    val renderer = remember { LumiRenderer() }
    val small = size < 48.dp
    val dp = LocalDensity.current.density
    var now by remember { mutableLongStateOf(0L) }
    var motion by remember { mutableStateOf<LumiMotion?>(null) }
    val wanted by rememberUpdatedState(mood)
    val at = remember { arrayOf(Offset.Unspecified) }
    // Người dùng đang gõ thì Lumi thức.
    LaunchedEffect(AppState.composerDraft) { motion?.wake(now) }
    LaunchedEffect(LumiAsk.count) { if (LumiAsk.count > 0) motion?.jump(now, LumiAsk.rest) }
    LaunchedEffect(pokes) { if (pokes > 0) motion?.kick() }
    if (!still) {
        LaunchedEffect(Unit) {
            var locked = false
            while (true) withFrameNanos { ns ->
                val ms = ns / 1_000_000
                val m = motion ?: LumiMotion(ms).also { motion = it }
                // Lumi nhỏ trên đầu trang và trong ô nhập chỉ cần 30 hình mỗi giây, lúc tiết kiệm pin là 24.
                if (ms - now >= if (AppState.lumiSaver.value || (AppState.lumiEase.value && AppState.weakBattery)) 41 else if (small) 32 else 0) {
                    val to = if (follow && AppState.lumiGaze.value && LumiGaze.finger.isSpecified && at[0].isSpecified) (LumiGaze.finger - at[0]) / dp else Offset.Zero
                    val near = to != Offset.Zero && to.getDistance() <= NEAR_DP
                    val f = m.frame
                    f.gazeX += ((to.x / 90).coerceIn(-1f, 1f) - f.gazeX) * 0.14f
                    f.gazeY += ((to.y / 90).coerceIn(-1f, 1f) - f.gazeY) * 0.14f
                    // Chạm thẳng vào Lumi đã có tiếng riêng; chỉ báo khi ngón tay đang rê thì lại gần.
                    if (near && !locked && to.getDistance() > size.value / 2) Sounds.sfx("gaze_lock")
                    locked = near
                    val awake = !m.asleep
                    m.step(ms, wanted, near, Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
                    if (follow && awake && m.asleep) Sounds.sfx("yawn_idle")
                    now = ms
                }
            }
        }
    }
    val rest = remember { LumiFrame() }
    Canvas((if (follow) modifier.onGloballyPositioned { at[0] = it.boundsInRoot().center } else modifier).size(size)) {
        val ms = now
        val frame = motion?.frame ?: rest.also { it.mood = mood ?: LumiMood.HAPPY }
        // Lấy phần dư để số thực 32 bit không mất độ chính xác khi máy đã bật nhiều ngày.
        val t = (ms % 3_600_000L) / 1000f
        drawIntoCanvas { renderer.draw(it.nativeCanvas, this.size.width, t, frame, light, !small, eyes) }
    }
}

private const val NEAR_DP = 150f

/** Nét mặt theo việc app đang làm; null khi rảnh. */
@Composable
fun rememberLumiMood(listening: Boolean = false): LumiMood? {
    val busy = AppState.busy
    val run by AgentRuntime.ui.collectAsState()
    // Đổi sang phiên khác không phải là vừa xong việc.
    val sid = AppState.currentSessionId
    var wasBusy by remember(sid) { mutableStateOf(busy) }
    var flash by remember(sid) { mutableStateOf<LumiMood?>(null) }
    LaunchedEffect(busy, sid) {
        if (wasBusy && !busy) {
            wasBusy = false
            if (AppState.lastRunFailed) return@LaunchedEffect
            flash = LumiMood.DONE
            kotlinx.coroutines.delay(6_000)
            flash = null
        } else {
            wasBusy = busy
            flash = null
        }
    }
    return when {
        listening -> LumiMood.VOICE
        busy -> LumiMood.THINK
        // Agent vừa kết thúc: thẻ kết quả còn hiện vài giây thì Lumi trong app cùng nét với Mini-Bar.
        run.visible && !run.running && run.end == RunEnd.LOCKED -> LumiMood.RED_LOCK
        run.visible && !run.running && run.end == RunEnd.HALTED -> LumiMood.FREEZE
        else -> flash
    }
}
