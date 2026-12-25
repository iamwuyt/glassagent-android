package com.glassagent.android.ui.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.SpeechRecognizer
import android.view.MotionEvent
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.glassagent.android.data.AppState
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.sound.Sounds

/**
 * Nhập giọng nói tiếng Việt: giữ nút gửi để nói, thả tay để gửi. Dùng cho thanh nhập trong app và ô chat Mini-Bar.
 * Dịch vụ nhận diện tự kết thúc câu mỗi khi người nói ngừng một nhịp; còn giữ nút thì nghe tiếp và ghép các đoạn lại.
 */
class VoiceController(
    private val ctx: Context,
    private val onFinal: (String) -> Unit,
    private val onPartial: (String) -> Unit,
    /** Đang ở trong app nên hỏi được quyền, và rời app thì thôi nghe. Mini-Bar thì không. */
    private val inApp: Boolean = true,
    private val onChange: () -> Unit = {},
) {
    var holding by mutableStateOf(false)
        private set
    /** Đã vuốt lên để khóa: thả tay vẫn nghe tiếp, chạm nút lần nữa mới gửi. */
    var locked by mutableStateOf(false)
        private set
    /** Vì sao chưa nghe được, hiện ngay cạnh nút. */
    var problem by mutableStateOf("")
    private var needsMic = false

    private val main = Handler(Looper.getMainLooper())
    private val ear = Ear(ctx)
    private var pressed = false
    private var heard = ""
    private var part = ""
    private var silent = 0
    /** Đang nghỉ giữa hai đoạn nói. */
    private var waiting = false

    fun start() {
        problem = ""
        needsMic = false
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return askMic()
        if (!Ear.available(ctx)) return say("Máy chưa có dịch vụ nhận diện giọng nói, cần ứng dụng Google")
        // Vừa thả tay đã giữ lại ngay, câu trước chưa kịp về: nói tiếp vào cùng câu đó.
        heard = if (holding) all() else ""
        part = ""
        silent = 0
        pressed = true
        holding = true
        onChange()
        if (inApp) AppState.holdHintDone()
        Sounds.stopMusic()
        Sounds.sfx("voice")
        listen()
    }

    fun lock() {
        if (!holding || locked) return
        locked = true
        onChange()
    }

    /** Thả tay, hoặc chạm nút khi đã khóa: lấy nốt chữ rồi gửi. */
    fun release() {
        locked = false
        if (!holding || !pressed) return
        pressed = false
        Sounds.sfx("voice_stop")
        onChange()
        // Đang nghỉ giữa hai đoạn thì không còn gì để chờ.
        if (waiting) finish() else ear.finish()
    }

    /** Thôi nghe, không gửi. */
    fun destroy() {
        reset()
        ear.close()
    }

    fun onProblemTap() {
        if (needsMic) runCatching {
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        problem = ""
    }

    private val again = Runnable { listen() }

    private fun listen() {
        waiting = false
        ear.listen(hears)
    }

    private val hears = object : Ear.Hears {
        override fun partial(text: String) {
            part = text
            onPartial(all())
        }

        override fun result(text: String) {
            part = text
            next()
        }

        override fun fail(error: Int) {
            val quiet = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            if (pressed && !quiet && part.isEmpty()) {
                // Chữ đã nghe được vẫn nằm trong ô nhập, không tự gửi câu dở.
                reset()
                say(why(error))
            } else next(error)
        }
    }

    private fun next(error: Int = SpeechRecognizer.ERROR_NO_MATCH) {
        silent = if (part.isEmpty()) silent + 1 else 0
        heard = all()
        part = ""
        // Khóa rồi để quên, hoặc đã rời app: không giữ micro mãi.
        if (pressed && silent < MAX_SILENT && (!inApp || AppForeground.inApp.value)) {
            waiting = true
            main.postDelayed(again, GAP_MS)
        } else finish(error)
    }

    private fun finish(error: Int = SpeechRecognizer.ERROR_NO_MATCH) {
        val text = all()
        reset()
        if (text.isEmpty()) say(why(error)) else onFinal(text)
    }

    private fun reset() {
        main.removeCallbacks(again)
        waiting = false
        ear.quiet()
        val was = holding
        pressed = false
        holding = false
        locked = false
        if (was) onChange()
    }

    private fun all() = "$heard $part".trim()

    private fun say(text: String) {
        problem = text
        onChange()
    }

    private fun askMic() {
        needsMic = true
        if (!inApp) return say("Mở GlassAgent rồi giữ nút gửi để cho phép micro")
        // Nằm dưới hộp hỏi quyền; bị từ chối (kể cả khi Android không hỏi nữa) thì vẫn còn đây.
        say("Chưa có quyền micro, chạm vào đây để mở Cài đặt")
        Perms.ask?.invoke(Manifest.permission.RECORD_AUDIO) {
            needsMic = false
            say("Đã có quyền micro, giữ ↑ để nói")
        }
    }

    companion object {
        private const val GAP_MS = 150L
        private const val MAX_SILENT = 5

        internal fun why(error: Int): String = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Mình chưa nghe rõ, giữ ↑ để nói lại"
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Mất mạng nên chưa nhận diện được giọng nói"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Dịch vụ giọng nói chưa có quyền micro, kiểm tra quyền của GlassAgent và ứng dụng Google"
            SpeechRecognizer.ERROR_AUDIO -> "Micro đang bị ứng dụng khác dùng"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Bộ nhận diện giọng nói đang bận, đợi vài giây rồi giữ lại"
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Dịch vụ giọng nói của máy chưa hỗ trợ tiếng Việt, hãy cập nhật ứng dụng Google"
            else -> "Chưa nghe được giọng nói (mã $error), giữ ↑ để thử lại"
        }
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

/** Cùng một cách chạm với nút gửi của thanh nhập: chạm để gửi, giữ để nói, vuốt lên để khóa. Dành cho View trên Mini-Bar. */
class HoldToTalkTouch(private val voice: VoiceController) : View.OnTouchListener {
    private var downY = 0f
    private var talking = false
    private var wasLocked = false
    private var hold: Runnable? = null

    override fun onTouch(v: View, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = e.rawY
                talking = false
                wasLocked = voice.locked
                if (!wasLocked) hold = Runnable {
                    talking = true
                    Touch.buzz(v)
                    voice.start()
                }.also { v.postDelayed(it, HOLD_MS) }
            }
            MotionEvent.ACTION_MOVE -> if (talking && downY - e.rawY > LOCK_SLIDE.value * v.resources.displayMetrics.density) voice.lock()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                v.removeCallbacks(hold)
                when {
                    wasLocked -> voice.release()
                    talking -> if (!voice.locked) voice.release()
                    e.actionMasked == MotionEvent.ACTION_UP -> v.performClick()
                }
            }
        }
        return true
    }
}
