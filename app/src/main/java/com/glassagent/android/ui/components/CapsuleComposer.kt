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
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.glassagent.android.data.AppState
import com.glassagent.android.ui.theme.LocalGlass
import com.glassagent.android.ui.theme.Orange
import com.glassagent.android.ui.theme.OrangeDark
import com.glassagent.android.ui.theme.OrangeLight
import com.glassagent.android.ui.theme.glass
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
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val t = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!t.isNullOrBlank()) onPartial(t)
            }

            override fun onResults(results: Bundle?) {
                holding = false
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
        rec?.stopListening()
    }

    fun destroy() {
        holding = false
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
) {
    val p = LocalGlass.current
    val sendCb by rememberUpdatedState(onSend)
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        if (chips != null) {
            Row(Modifier.padding(bottom = 6.dp, start = 4.dp)) { chips() }
        }
        Row(
            Modifier.fillMaxWidth().glass(RoundedCornerShape(50)).padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onPlus != null) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(p.chip).tap(onPlus),
                    contentAlignment = Alignment.Center,
                ) { GText("+", size = 19f, weight = FontWeight.Medium, maxLines = 1) }
            } else {
                Box(Modifier.size(8.dp))
            }
            Box(Modifier.weight(1f).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                if (AppState.composerDraft.isEmpty()) GText(hint, size = 13f, sub = true, maxLines = 1)
                BasicTextField(
                    value = AppState.composerDraft,
                    onValueChange = { AppState.composerDraft = it },
                    maxLines = 4,
                    textStyle = TextStyle(color = p.text, fontSize = 13.sp),
                    cursorBrush = SolidColor(Orange),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            statusDots.forEach {
                Dot(it, 7)
                Box(Modifier.size(4.dp))
            }
            SendButton(voice, sendCb)
        }
    }
}

@Composable
private fun SendButton(voice: VoiceController, onTapSend: () -> Unit) {
    val tapCb by rememberUpdatedState(onTapSend)
    val transition = rememberInfiniteTransition(label = "pulse")
    val ringScale by transition.animateFloat(
        initialValue = 1f, targetValue = 2.1f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart), label = "ringScale",
    )
    val ringAlpha by transition.animateFloat(
        initialValue = 0.55f, targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart), label = "ringAlpha",
    )
    Box(contentAlignment = Alignment.Center) {
        if (voice.holding) {
            Box(
                Modifier.size(36.dp).graphicsLayer {
                    scaleX = ringScale
                    scaleY = ringScale
                    alpha = ringAlpha
                }.clip(CircleShape).background(Orange)
            )
        }
        Box(
            Modifier.size(36.dp).scale(if (voice.holding) 1.08f else 1f).clip(CircleShape)
                .background(Brush.linearGradient(listOf(OrangeLight, Orange, OrangeDark)))
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown()
                        val up = withTimeoutOrNull(350L) { waitForUpOrCancellation() }
                        if (up != null) {
                            tapCb()
                        } else {
                            voice.start()
                            waitForUpOrCancellation()
                            voice.release()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) { GText("↑", size = 17f, weight = FontWeight.Bold, color = Color.White, maxLines = 1) }
    }
}
