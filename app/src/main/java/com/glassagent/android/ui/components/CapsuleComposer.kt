package com.glassagent.android.ui.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.data.AppState
import com.glassagent.android.sound.Sounds
import com.glassagent.android.ui.lumi.Lumi
import com.glassagent.android.ui.lumi.lumiSeat
import com.glassagent.android.ui.lumi.rememberLumiMood
import com.glassagent.android.ui.lumi.tourSpot
import com.glassagent.android.ui.theme.Inter
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.Orange
import com.glassagent.android.ui.theme.OrangeDark
import com.glassagent.android.ui.theme.OrangeLight
import kotlinx.coroutines.withTimeoutOrNull

/** Cầu nối xin quyền runtime do MainActivity gán. */
object Perms {
    var ask: ((String, () -> Unit) -> Unit)? = null
}

/** Nhập giọng nói tiếng Việt: giữ nút gửi để nói, thả tay để gửi. */
class VoiceController(
    private val ctx: Context,
    private val onFinal: (String) -> Unit,
    private val onPartial: (String) -> Unit,
) {
    var holding by mutableStateOf(false)
    /** Đã vuốt lên để khóa: thả tay vẫn nghe tiếp, chạm nút lần nữa mới gửi. */
    var locked by mutableStateOf(false)
    private var rec: SpeechRecognizer? = null

    fun start() {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Perms.ask?.invoke(Manifest.permission.RECORD_AUDIO) {}
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            AppState.log("Hệ thống", "Máy không có dịch vụ nhận diện giọng nói")
            return
        }
        holding = true
        Sounds.stopMusic()
        Sounds.sfx("voice")
        rec?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(ctx)
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onError(error: Int) {
                holding = false
                locked = false
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val t = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!t.isNullOrBlank()) onPartial(t)
            }

            override fun onResults(results: Bundle?) {
                holding = false
                locked = false
                val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!t.isNullOrBlank()) onFinal(t)
            }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        r.startListening(i)
    }

    fun release() {
        locked = false
        if (holding) Sounds.sfx("voice_stop")
        rec?.stopListening()
    }

    fun destroy() {
        holding = false
        locked = false
        rec?.destroy()
        rec = null
    }
}

@Composable
fun rememberVoice(onFinal: (String) -> Unit): VoiceController {
    val ctx = LocalContext.current
    val cb by rememberUpdatedState(onFinal)
    val v = remember { VoiceController(ctx, { cb(it) }, { AppState.composerDraft = it }) }
    DisposableEffect(v) { onDispose { v.destroy() } }
    return v
}

@Composable
fun CapsuleComposer(
    hint: String,
    onSend: () -> Unit,
    voice: VoiceController,
    onPlus: (() -> Unit)?,
    statusDots: List<Color> = emptyList(),
    chips: (@Composable () -> Unit)? = null,
    trailingText: String? = null,
    sendLabel: String? = null,
) {
    val p = LocalGlass.current
    val sendCb by rememberUpdatedState(onSend)
    val pill = RoundedCornerShape(50)
    var focused by remember { mutableStateOf(false) }
    val lift = if (p.light && !p.liquid) Modifier.shadow(10.dp, pill, ambientColor = Color(0x1F0F172A), spotColor = Color(0x330F172A)) else Modifier
    // Màu Tối: viên thuốc xám trung tính như maket, không ánh xanh như các bảng khác.
    val panel = if (!p.light && !p.liquid) Modifier.background(Color(0xF219191B), pill).border(1.dp, p.border, pill) else Modifier.glassPanel(pill)
    val ring = if (focused) Modifier.border(1.5.dp, Color(0xB8FB923C), pill) else Modifier
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 12.dp)) {
        if (voice.holding) {
            GText(
                if (voice.locked) "Đang nghe, chạm nút cam để gửi" else "Đang nghe, thả tay để gửi, vuốt lên để khóa",
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp), size = 11f, color = p.sub, align = TextAlign.Center, maxLines = 1,
            )
        }
        if (!voice.holding && AppState.composerDraft.isEmpty()) LanRow()
        if (chips != null) {
            Row(Modifier.padding(bottom = 6.dp, start = 4.dp)) { chips() }
        }
        Row(
            Modifier.tourSpot("input").fillMaxWidth().height(47.dp).then(lift).then(panel).then(ring).clip(pill).padding(start = 9.dp, end = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (AppState.currentMessages().isNotEmpty()) {
                Lumi(31.dp, p.light, Modifier.lumiSeat(), mood = rememberLumiMood(voice.holding))
            }
            if (onPlus != null) {
                Box(
                    Modifier.padding(horizontal = 2.dp).size(26.dp).clip(CircleShape).background(p.text.copy(alpha = 0.06f)).semantics { contentDescription = "Thêm công cụ" }.tap(onPlus),
                    contentAlignment = Alignment.Center,
                ) { GText("+", size = 16f, weight = FontWeight.Normal, color = p.sub, maxLines = 1) }
            }
            Box(Modifier.weight(1f).padding(horizontal = 6.dp), contentAlignment = Alignment.CenterStart) {
                if (AppState.composerDraft.isEmpty()) GText(hint, size = 13f, color = Color(0xFF94A3B8), maxLines = 1)
                BasicTextField(
                    value = AppState.composerDraft,
                    onValueChange = { AppState.composerDraft = it },
                    maxLines = 2,
                    textStyle = TextStyle(color = p.text, fontSize = 13.sp, fontFamily = Inter),
                    cursorBrush = SolidColor(Orange),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
                )
            }
            if (trailingText != null) {
                GText(trailingText, size = 10f, weight = FontWeight.SemiBold, alpha = 0.7f, maxLines = 1, modifier = Modifier.padding(end = 6.dp))
            }
            if (statusDots.isNotEmpty()) {
                Row(Modifier.padding(end = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    statusDots.forEach { Dot(it, 8) }
                }
            }
            if (sendLabel != null) {
                GBtn(sendLabel, sendCb, warm = true, size = 12f, weight = FontWeight.Bold, shape = pill, h = 14.dp, v = 6.dp)
            } else {
                SendButton(voice, sendCb)
            }
        }
    }
}

/** Dòng nhắc phía trên ô nhập: cách nói và độ trễ tới PC đang nối. Bắt đầu gõ thì ẩn đi. */
@Composable
private fun LanRow() {
    if (!PcBridge.connected) return
    val ms = PcBridge.latencyMs
    Row(
        Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 6.dp).semantics(mergeDescendants = true) { contentDescription = "Đang nối ${PcBridge.pcName}" },
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        GText("Nhấn giữ ↑ để nói, vuốt lên để khóa", modifier = Modifier.weight(1f), size = 10f, color = LocalGlass.current.onWpSub, maxLines = 1)
        Dot(Color(0xFF10B981), 6)
        GText(if (ms > 0) "LAN $ms ms" else "LAN", size = 10f, weight = FontWeight.SemiBold, color = if (LocalGlass.current.wpLight) Color(0xFF047857) else Color(0xFF6EE7B7), maxLines = 1)
    }
}

private fun DrawScope.arrowUp() {
    val x = size.width / 2
    val wing = size.width * 0.36f
    val top = size.height * 0.08f
    val w = 2.dp.toPx()
    drawLine(Color.White, Offset(x, size.height * 0.94f), Offset(x, top), w, StrokeCap.Round)
    drawLine(Color.White, Offset(x - wing, top + wing), Offset(x, top), w, StrokeCap.Round)
    drawLine(Color.White, Offset(x + wing, top + wing), Offset(x, top), w, StrokeCap.Round)
}

/** Vuốt lên quá chừng này khi đang giữ nút thì khóa micro. */
private val LOCK_SLIDE = 56.dp

@Composable
private fun SendButton(voice: VoiceController, onTapSend: () -> Unit) {
    val tapCb by rememberUpdatedState(onTapSend)
    val transition = rememberInfiniteTransition(label = "pulse")
    val ringScale by transition.animateFloat(
        initialValue = 1f, targetValue = 1.5f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart), label = "ringScale",
    )
    val ringAlpha by transition.animateFloat(
        initialValue = 0.5f, targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart), label = "ringAlpha",
    )
    Box(Modifier.tourSpot("send").size(32.dp), contentAlignment = Alignment.Center) {
        if (voice.holding) {
            Box(
                Modifier.size(32.dp).graphicsLayer {
                    scaleX = ringScale
                    scaleY = ringScale
                    alpha = ringAlpha
                }.clip(CircleShape).background(Orange)
            )
        }
        Box(
            Modifier.size(32.dp).scale(if (voice.holding) 1.06f else 1f)
                .background(Orange, CircleShape).clip(CircleShape).semantics { contentDescription = "Gửi, giữ để nói" }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (voice.locked) {
                            waitForUpOrCancellation()
                            voice.release()
                            return@awaitEachGesture
                        }
                        val up = withTimeoutOrNull(350L) { waitForUpOrCancellation() }
                        if (up != null) {
                            tapCb()
                        } else {
                            voice.start()
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                if (voice.holding && down.position.y - c.position.y > LOCK_SLIDE.toPx()) voice.locked = true
                                c.consume()
                            }
                            if (!voice.locked) voice.release()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) { Canvas(Modifier.size(13.dp)) { if (voice.locked) drawRoundRect(Color.White, cornerRadius = CornerRadius(2.dp.toPx())) else arrowUp() } }
    }
}
