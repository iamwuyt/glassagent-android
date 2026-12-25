package com.glassagent.android.ui.components

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.glassagent.android.data.AppState

/**
 * Tai của nút giữ để nói: nghe từng câu tiếng Việt bằng dịch vụ nhận diện của máy. Mọi hàm gọi trên luồng chính.
 *
 * Dùng lại một kết nối cho nhiều câu: hủy rồi nối lại ngay thì Android hay ngắt nhầm kết nối mới (lỗi 11), nên cứ nói
 * một lần lại hỏng một lần. Lỗi thoáng qua thì tự thử lại, dịch vụ mặc định không nghe được thì đổi sang của Google.
 */
class Ear(context: Context) {
    interface Hears {
        fun partial(text: String) {}
        fun level(value: Float) {}
        fun result(text: String)
        fun fail(error: Int)
    }

    private val ctx = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var rec: SpeechRecognizer? = null
    private var hears: Hears? = null
    private var engines: List<ComponentName?> = listOf(null)
    private var enginesTried = 0
    private var retries = 0
    /** Đang nối tới dịch vụ, chưa phải đang chờ thử lại. */
    private var open = false
    private var ending = false
    private var gotWords = false
    /** Mỗi lần mở là một số mới, để câu trả lời muộn của lần trước không lẫn vào lần này. */
    private var turn = 0

    fun listen(h: Hears) {
        quiet()
        hears = h
        engines = engines(ctx)
        enginesTried = 1
        retries = 0
        ending = false
        begin()
    }

    /** Nói xong: lấy kết quả ngay, không chờ người nói im lặng. */
    fun finish() {
        if (hears == null || ending) return
        ending = true
        if (!open) return fail(SpeechRecognizer.ERROR_NO_MATCH)
        val mine = turn
        runCatching { rec?.stopListening() }
        // Có máy không bao giờ báo lại sau khi dừng.
        main.postDelayed({ if (mine == turn && hears != null) { drop(); fail(SpeechRecognizer.ERROR_NO_MATCH) } }, ANSWER_MS)
    }

    /** Bỏ câu đang nghe, không báo gì. */
    fun quiet() {
        if (hears == null) return
        if (open) runCatching { rec?.cancel() }
        rest()
    }

    fun close() {
        quiet()
        drop()
    }

    private fun begin() {
        val mine = ++turn
        gotWords = false
        open = true
        try {
            val r = rec ?: engines[best % engines.size].let {
                if (it == null) SpeechRecognizer.createSpeechRecognizer(ctx) else SpeechRecognizer.createSpeechRecognizer(ctx, it)
            }.also { rec = it }
            r.setRecognitionListener(Ears(mine))
            r.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true),
            )
        } catch (e: Exception) {
            AppState.log("Hệ thống", "Không mở được bộ nhận diện giọng nói: ${e.message?.take(120)}")
            onError(SpeechRecognizer.ERROR_CLIENT)
        }
    }

    private fun onError(error: Int) {
        open = false
        if (error in BROKEN) drop()
        if (ending || gotWords || error !in BROKEN && error !in WRONG_ENGINE) return fail(error)
        if (error in BROKEN && retries < RETRIES) retries++
        else if (enginesTried < engines.size) {
            enginesTried++
            retries = 0
            drop()
            best = (best + 1) % engines.size
        } else return fail(error)
        val mine = turn
        main.postDelayed({ if (mine == turn && hears != null) begin() }, RETRY_MS * (retries + 1))
    }

    private fun fail(error: Int) {
        val h = hears
        rest()
        if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) AppState.log("Hệ thống", "Không nghe được giọng nói, mã $error")
        h?.fail(error)
    }

    private fun rest() {
        turn++
        hears = null
        open = false
        // Lâu không nói thì trả dịch vụ lại cho máy.
        val mine = turn
        main.postDelayed({ if (mine == turn) drop() }, IDLE_MS)
    }

    private fun drop() {
        val r = rec
        rec = null
        runCatching { r?.destroy() }
    }

    private inner class Ears(private val mine: Int) : RecognitionListener {
        private var last = ""
        private fun live() = mine == turn
        private fun words(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()

        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onRmsChanged(rmsdB: Float) {
            if (live()) hears?.level(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
        }

        override fun onPartialResults(results: Bundle?) {
            val t = words(results)
            if (!live() || t.isEmpty()) return
            last = t
            gotWords = true
            hears?.partial(t)
        }

        override fun onResults(results: Bundle?) {
            if (!live()) return
            // Một số máy trả kết quả cuối rỗng dù đã nhận được chữ khi đang nói.
            val t = words(results).ifEmpty { last }
            if (t.isEmpty()) return fail(SpeechRecognizer.ERROR_NO_MATCH)
            val h = hears
            rest()
            h?.result(t)
        }

        override fun onError(error: Int) {
            if (live()) this@Ear.onError(error)
        }
    }

    companion object {
        private const val RETRIES = 2
        private const val RETRY_MS = 250L
        private const val ANSWER_MS = 4000L
        private const val IDLE_MS = 30_000L

        /** Kết nối hỏng: nối lại từ đầu là được. */
        private val BROKEN = setOf(SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_SERVER_DISCONNECTED)

        /** Dịch vụ này không nghe được, nên thử dịch vụ khác. */
        private val WRONG_ENGINE = setOf(
            SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
        )

        /** Vị trí của dịch vụ nghe được gần nhất, để lần sau dùng ngay. */
        private var best = 0

        fun available(ctx: Context) = SpeechRecognizer.isRecognitionAvailable(ctx)

        /** null là dịch vụ mặc định của máy, luôn được dùng trước; của Google chỉ để thay khi mặc định báo lỗi. */
        internal fun engines(ctx: Context): List<ComponentName?> {
            val google = ctx.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
                .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
                .filter { it.packageName in GOOGLE }.sortedBy { GOOGLE.indexOf(it.packageName) }
            val chosen = runCatching { Settings.Secure.getString(ctx.contentResolver, "voice_recognition_service") }.getOrNull()
                ?.let(ComponentName::unflattenFromString)
            return listOf(null) + (google - setOfNotNull(chosen))
        }

        private val GOOGLE = listOf("com.google.android.googlequicksearchbox", "com.google.android.tts")
    }
}
