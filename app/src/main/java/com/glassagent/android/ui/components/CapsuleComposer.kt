package com.glassagent.android.ui.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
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
                if (voice.locked) "Đang nghe, chạm ↑ để gửi" else "Đang nghe, thả tay để gửi, vuốt lên để khóa",
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp), size = 11f, color = p.sub, align = TextAlign.Center, maxLines = 1,
            )
        }
        if (chips != null) {
            Row(Modifier.padding(bottom = 6.dp, start = 4.dp)) { chips() }
        }
        if (!voice.holding && AppState.composerDraft.isEmpty()) HoldRow()
        Row(
            Modifier.tourSpot("input").fillMaxWidth().height(54.dp).then(lift).then(panel).then(ring).clip(pill).padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onPlus != null) {
                Box(
                    Modifier.size(width = 29.dp, height = 54.dp).semantics { contentDescription = "Thêm công cụ" }.tap(onPlus).padding(start = 16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) { GText("+", size = 13f, weight = FontWeight.Normal, color = p.text.copy(alpha = 0.8f), maxLines = 1) }
            }
            Box(Modifier.weight(1f).padding(start = if (onPlus == null) 16.dp else 0.dp, end = 6.dp), contentAlignment = Alignment.CenterStart) {
                if (AppState.composerDraft.isEmpty()) GText(hint, size = 12.5f, color = p.text.copy(alpha = 0.8f), maxLines = 1)
                BasicTextField(
                    value = AppState.composerDraft,
                    onValueChange = { AppState.composerDraft = it },
                    maxLines = 2,
                    textStyle = TextStyle(color = p.text, fontSize = 12.5.sp, fontFamily = Inter),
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
            SendButton(voice, sendCb)
        }
    }
}

/** Dòng nhắc ngay trên ô nhập: cách nói, và độ trễ khi đang nối PC. Bắt đầu gõ thì ẩn đi. */
@Composable
private fun HoldRow() {
    val sub = LocalGlass.current.onWpSub
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        GText("Nhấn giữ ↑ để nói · Vuốt lên khóa", modifier = Modifier.weight(1f), size = 10.5f, color = sub, maxLines = 1)
        if (PcBridge.connected) {
            val ms = PcBridge.latencyMs
            GText(
                if (ms > 0) "LAN $ms ms" else "LAN", size = 10.5f, color = sub, maxLines = 1,
                modifier = Modifier.semantics { contentDescription = "Đang nối ${PcBridge.pcName}" },
            )
        }
    }
}

private fun DrawScope.arrowUp(ink: Color) {
    val x = size.width / 2
    val wing = size.width * 0.36f
    val top = size.height * 0.08f
    val w = 1.7.dp.toPx()
    drawLine(ink, Offset(x, size.height * 0.94f), Offset(x, top), w, StrokeCap.Round)
    drawLine(ink, Offset(x - wing, top + wing), Offset(x, top), w, StrokeCap.Round)
    drawLine(ink, Offset(x + wing, top + wing), Offset(x, top), w, StrokeCap.Round)
}

/** Vuốt lên quá chừng này khi đang giữ nút thì khóa micro. */
private val LOCK_SLIDE = 56.dp

/** Nút gửi: mũi tên nằm giữa vòng Lumi, như Tab 5 của maket. Đang nghe thì vòng chuyển sang màu cam. */
@Composable
private fun SendButton(voice: VoiceController, onTapSend: () -> Unit) {
    val tapCb by rememberUpdatedState(onTapSend)
    val p = LocalGlass.current
    val view = LocalView.current
    Box(Modifier.tourSpot("send").size(44.dp), contentAlignment = Alignment.Center) {
        Lumi(44.dp, p.light, Modifier.lumiSeat(AppState.currentMessages().isNotEmpty()), mood = rememberLumiMood(voice.holding), eyes = false)
        Box(
            Modifier.size(44.dp).scale(if (voice.holding) 1.1f else 1f)
                .clip(CircleShape).semantics { contentDescription = "Gửi, giữ để nói" }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (voice.locked) {
                            waitForUpOrCancellation()
                            voice.release()
                            return@awaitEachGesture
                        }
                        val up = withTimeoutOrNull(350L) { waitForUpOrCancellation() }
                        Touch.buzz(view)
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
        ) { Canvas(Modifier.size(11.dp)) { arrowUp(p.text) } }
    }
}
