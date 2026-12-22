package com.glassagent.android.assist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Nghe 1 câu tiếng Việt, tự kết thúc khi người dùng ngừng nói. */
class Listener(
    private val ctx: Context,
    private val onPartial: (String) -> Unit,
    private val onLevel: (Float) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onFail: (String) -> Unit,
) {
    private var rec: SpeechRecognizer? = null

    fun start() {
        stop()
        val r = SpeechRecognizer.createSpeechRecognizer(ctx)
        rec = r
        var partial = ""
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {
                if (rec === r) onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
            }

            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onError(error: Int) {
                if (rec !== r) return
                stop()
                onFail(message(error))
            }

            override fun onPartialResults(results: Bundle?) {
                val t = first(results)
                if (rec === r && t.isNotEmpty()) {
                    partial = t
                    onPartial(t)
                }
            }

            override fun onResults(results: Bundle?) {
                if (rec !== r) return
                stop()
                // Một số máy trả kết quả cuối rỗng dù đã nhận được chữ khi đang nói.
                val t = first(results).ifEmpty { partial }
                if (t.isEmpty()) onFail(NOT_HEARD) else onFinal(t)
            }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        try {
            r.startListening(i)
        } catch (e: Exception) {
            stop()
            onFail("Không mở được micro. Bạn có thể gõ yêu cầu bên dưới.")
        }
    }

    fun stop() {
        val r = rec
        rec = null
        try {
            r?.destroy()
        } catch (_: Exception) {
        }
    }

    private fun first(b: Bundle?): String =
        b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()

    companion object {
        const val NOT_HEARD = "Mình chưa nghe rõ. Chạm vào vòng tròn để nói lại."

        fun available(ctx: Context) = SpeechRecognizer.isRecognitionAvailable(ctx)

        fun message(error: Int): String = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> NOT_HEARD
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Mất mạng nên chưa nhận diện được giọng nói."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Dịch vụ giọng nói chưa có quyền micro. Kiểm tra quyền micro của GlassAgent và ứng dụng Google."
            SpeechRecognizer.ERROR_AUDIO -> "Micro đang bị ứng dụng khác dùng."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Bộ nhận diện đang bận. Chạm vào vòng tròn để thử lại."
            else -> "Không nhận diện được giọng nói (mã $error). Bạn có thể gõ yêu cầu bên dưới."
        }
    }
}
