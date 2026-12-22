package com.glassagent.android.assist

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import com.glassagent.android.data.AppState
import java.util.Locale

/** Đọc tiếng Việt bằng giọng có sẵn trên máy. Mọi hàm gọi trên luồng chính. */
object Speaker {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var queued: Pair<String, () -> Unit>? = null
    private var onDone: (() -> Unit)? = null
    private var seq = 0

    /** [done] luôn được gọi đúng 1 lần khi đọc xong hoặc khi không đọc được; bị [stop] thì không gọi. */
    fun speak(ctx: Context, text: String, done: () -> Unit = {}) {
        stop()
        val t = VoiceRouter.forSpeech(text).take(600)
        if (t.isEmpty()) return done()
        if (!AppState.assistSpeak.value) {
            // Tắt đọc thành tiếng: khung trợ lý đã đóng thì hiện chữ để người dùng vẫn biết kết quả.
            if (!Assistant.shown) Toast.makeText(ctx.applicationContext, t.take(160), Toast.LENGTH_LONG).show()
            return done()
        }
        if (tts == null) {
            queued = t to done
            tts = TextToSpeech(ctx.applicationContext) { status -> AppState.onMain { onInit(status) } }
        } else if (!ready) queued = t to done
        else say(t, done)
    }

    private fun onInit(status: Int) {
        val engine = tts
        val lang = if (status == TextToSpeech.SUCCESS && engine != null) engine.setLanguage(Locale("vi", "VN")) else TextToSpeech.ERROR
        if (engine == null || lang < TextToSpeech.LANG_AVAILABLE) {
            // Không giữ trạng thái hỏng mãi: lần sau thử lại, phòng khi người dùng vừa cài giọng đọc.
            AppState.log("Hệ thống", "Máy chưa có giọng đọc tiếng Việt, trợ lý chỉ hiện chữ")
            engine?.shutdown()
            tts = null
            val q = queued
            queued = null
            q?.second?.invoke()
            return
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) = ended(id)

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) = ended(id)
            override fun onError(id: String?, errorCode: Int) = ended(id)
        })
        ready = true
        queued?.let { say(it.first, it.second) }
        queued = null
    }

    private fun say(text: String, done: () -> Unit) {
        val id = "glass" + (++seq)
        onDone = done
        if (tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) ended(id)
    }

    private fun ended(id: String?) = AppState.onMain {
        if (id == "glass$seq") {
            val d = onDone
            onDone = null
            d?.invoke()
        }
    }

    fun stop() {
        queued = null
        onDone = null
        seq++
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
    }
}
