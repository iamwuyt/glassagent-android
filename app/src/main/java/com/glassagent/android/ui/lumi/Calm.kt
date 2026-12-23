package com.glassagent.android.ui.lumi

import android.content.Context
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.glassagent.android.agent.local.LocalClock
import com.glassagent.android.sound.Sounds
import com.glassagent.android.ui.components.GText
import com.glassagent.android.ui.components.tap
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import kotlin.math.ceil

/** Màn hình yên tĩnh đang mở: đồng hồ, nhịp thở hoặc bài tập. */
sealed interface CalmView {
    data object Clock : CalmView
    data object Breathe : CalmView
    data class Workout(val work: Int, val rest: Int, val rounds: Int) : CalmView
    data class Stretch(val moves: List<String>, val sec: Int) : CalmView
}

/** Đang ở đâu trong nhịp thở hoặc bài tập. [fill] đi từ 0 đến 1. */
data class CalmStep(val label: String, val left: Int, val round: Int, val fill: Double, val kind: String = "breath")

/** Chỉ tính xem ở mốc này đang làm gì. Cùng công thức với calm.mjs (PC) và Calm.swift (iPhone). */
object Calm {
    var view: CalmView? by mutableStateOf(null)

    const val BREATH_ROUNDS = 3
    const val READY_SEC = 5
    private val BREATHS = listOf("Hít vào" to 4, "Giữ hơi" to 7, "Thở ra" to 8)

    private fun ease(u: Double) = u * u * (3 - 2 * u)

    fun breathAt(sec: Double): CalmStep? {
        val cycle = BREATHS.sumOf { it.second }
        val round = (sec / cycle).toInt()
        if (round >= BREATH_ROUNDS) return null
        var at = sec - round * cycle
        for ((i, step) in BREATHS.withIndex()) {
            if (at < step.second) {
                val u = ease(at / step.second)
                return CalmStep(step.first, ceil(step.second - at).toInt(), round + 1, if (i == 0) u else if (i == 1) 1.0 else 1 - u)
            }
            at -= step.second
        }
        return null
    }

    /** Hiệp cuối không có quãng nghỉ theo sau. */
    fun workoutAt(sec: Double, w: CalmView.Workout): CalmStep? {
        if (sec < READY_SEC) return CalmStep("Chuẩn bị", ceil(READY_SEC - sec).toInt(), 1, sec / READY_SEC, "ready")
        val at = sec - READY_SEC
        val round = (at / (w.work + w.rest)).toInt()
        if (at >= w.rounds * (w.work + w.rest) - w.rest) return null
        val inside = at - round * (w.work + w.rest)
        return if (inside < w.work) CalmStep("Tập", ceil(w.work - inside).toInt(), round + 1, inside / w.work, "work")
        else CalmStep("Nghỉ", ceil(w.work + w.rest - inside).toInt(), round + 1, (inside - w.work) / w.rest, "rest")
    }

    /** Giãn cổ, vai: mỗi động tác [CalmView.Stretch.sec] giây, nối liền nhau. */
    fun stretchAt(sec: Double, s: CalmView.Stretch): CalmStep? {
        if (sec < READY_SEC) return CalmStep("Chuẩn bị", ceil(READY_SEC - sec).toInt(), 1, sec / READY_SEC, "ready")
        val at = sec - READY_SEC
        val round = (at / s.sec).toInt()
        if (round >= s.moves.size) return null
        val inside = at - round * s.sec
        return CalmStep(s.moves[round], ceil(s.sec - inside).toInt(), round + 1, inside / s.sec, "work")
    }
}

internal fun motionOff(ctx: Context) = Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

@Composable
fun CalmLayer(light: Boolean) {
    val view = Calm.view ?: return
    val screen = LocalView.current
    BackHandler { Calm.view = null }
    DisposableEffect(Unit) {
        screen.keepScreenOn = true
        onDispose { screen.keepScreenOn = false }
    }
    CalmScreen(view, light) { Calm.view = null }
}

@Composable
fun CalmScreen(view: CalmView, light: Boolean, startAt: Double = 0.0, onClose: () -> Unit) {
    val ink = if (light) Color(0xFF0F172A) else Color(0xFFF8FAFC)
    Box(
        Modifier.fillMaxSize().background(if (light) Color.White else Color(0xFF05070C)).tap { if (view == CalmView.Clock) onClose() }.statusBarsPadding().navigationBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        when (view) {
            CalmView.Clock -> ClockFace(ink, light)
            CalmView.Breathe -> Paced(ink, "Vòng", Calm.BREATH_ROUNDS, startAt, Calm::breathAt, onClose)
            is CalmView.Workout -> Paced(ink, "Hiệp", view.rounds, startAt, { Calm.workoutAt(it, view) }, onClose)
            is CalmView.Stretch -> Paced(ink, "Động tác", view.moves.size, startAt, { Calm.stretchAt(it, view) }, onClose)
        }
        Canvas(Modifier.align(Alignment.TopEnd).padding(14.dp).size(44.dp).tap(onClose).semantics { contentDescription = "Đóng" }) {
            val a = size.width * 0.36f
            val b = size.width * 0.64f
            val c = ink.copy(alpha = 0.6f)
            drawLine(c, Offset(a, a), Offset(b, b), 1.8.dp.toPx(), StrokeCap.Round)
            drawLine(c, Offset(b, a), Offset(a, b), 1.8.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
private fun ClockFace(ink: Color, light: Boolean) {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            delay(1_000L - now.nano / 1_000_000)
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GText("%02d:%02d".format(now.hour, now.minute), size = 92f, weight = FontWeight.Light, color = ink, spacing = -0.03f)
            GText("%02d".format(now.second), Modifier.padding(bottom = 16.dp), size = 22f, color = if (light) Color(0xFFD4470C) else Color(0xFFFB923C))
        }
        GText("${LocalClock.weekday(now.toLocalDate())}, ${now.dayOfMonth}/${now.monthValue}/${now.year}", size = 16f, color = ink, alpha = 0.68f)
    }
}

/** Vòng tròn theo nhịp. Máy tắt hiệu ứng chuyển động thì vòng đứng yên, chỉ còn chữ và số đếm. */
@Composable
private fun Paced(ink: Color, unit: String, total: Int, startAt: Double, at: (Double) -> CalmStep?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val still = remember { motionOff(ctx) }
    var step by remember { mutableStateOf(at(startAt) ?: CalmStep("", 0, total, 0.0)) }
    var fill by remember { mutableDoubleStateOf(step.fill) }
    LaunchedEffect(Unit) {
        val from = withFrameNanos { it }
        var end = false
        while (!end) withFrameNanos { ns ->
            val next = at(startAt + (ns - from) / 1e9)
            if (next == null) {
                end = true
                return@withFrameNanos
            }
            if (!still) fill = next.fill
            if (next.label != step.label || next.round != step.round || next.left != step.left) {
                if (next.kind != "breath" && (next.label != step.label || next.round != step.round)) {
                    val work = next.kind == "work"
                    Sounds.sfx(if (work) "resume" else "pause")
                }
                step = next.copy(fill = 0.0)
            }
        }
        Sounds.sfx("done")
        onClose()
    }
    val tint = if (step.kind == "work") Color(0xFFF97316) else Color(0xFF0EA5E9)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(280.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val f = fill.toFloat()
                if (step.kind == "breath") {
                    val r = size.width / 2 * (0.42f + 0.56f * if (still) 0.6f else f)
                    drawCircle(tint.copy(alpha = 0.16f), r)
                    drawCircle(tint, r, style = Stroke(2.dp.toPx()))
                } else {
                    val w = 9.dp.toPx()
                    val box = Size(size.width - w, size.height - w)
                    drawArc(tint.copy(alpha = 0.16f), 0f, 360f, false, Offset(w / 2, w / 2), box, style = Stroke(w))
                    drawArc(tint, -90f, 360f * f, false, Offset(w / 2, w / 2), box, style = Stroke(w, cap = StrokeCap.Round))
                }
            }
            GText("${step.left}", size = 76f, weight = FontWeight.Light, color = ink)
        }
        GText(step.label, Modifier.padding(start = 24.dp, end = 24.dp, top = 30.dp, bottom = 5.dp), size = if (step.label.length > 24) 20f else 27f, weight = FontWeight.Medium, color = ink, align = TextAlign.Center)
        GText("$unit ${step.round} trên $total", size = 14f, color = ink, alpha = 0.68f)
    }
}
