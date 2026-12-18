package com.glassagent.android.bridge

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Base64
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.glassagent.android.data.AppState
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/** Micro và Camera phụ: truyền lệnh giọng nói và khung hình (khoảng 5 fps, tối đa 720p) sang PC. */
class RemoteMicCamStreamer(private val activity: ComponentActivity) {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var micOn = false
    private var provider: ProcessCameraProvider? = null
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile
    private var lastFrame = 0L

    // ---------------- Micro ----------------
    fun startMic() {
        if (!SpeechRecognizer.isRecognitionAvailable(activity)) {
            AppState.log("PC", "Máy không có dịch vụ nhận diện giọng nói")
            AppState.micToPc = false
            return
        }
        micOn = true
        listenOnce()
    }

    private fun listenOnce() {
        if (!micOn) return
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(activity)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: android.os.Bundle?) {}
            override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
            override fun onError(error: Int) {
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    micOn = false
                    AppState.micToPc = false
                    return
                }
                handler.postDelayed({ listenOnce() }, 600)
            }

            override fun onResults(results: android.os.Bundle?) {
                val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!t.isNullOrBlank()) {
                    PcBridge.send("remote_voice_cmd", JSONObject().put("transcript", t).put("target", "agent"))
                    AppState.log("PC", "Gửi lệnh giọng nói sang PC: $t")
                }
                handler.postDelayed({ listenOnce() }, 300)
            }
        })
        val i = android.content.Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
        r.startListening(i)
    }

    fun stopMic() {
        micOn = false
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
    }

    // ---------------- Camera ----------------
    fun startCamera() {
        val f = ProcessCameraProvider.getInstance(activity)
        f.addListener({
            try {
                val p = f.get()
                provider = p
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(Size(1280, 720))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(exec) { proxy ->
                    try {
                        val now = System.currentTimeMillis()
                        if (now - lastFrame >= 200 && PcBridge.connected) {
                            lastFrame = now
                            val bmp = proxy.toBitmap()
                            val m = Matrix()
                            m.postRotate(proxy.imageInfo.rotationDegrees.toFloat())
                            val rot = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                            val os = ByteArrayOutputStream()
                            rot.compress(Bitmap.CompressFormat.JPEG, 55, os)
                            val b64 = Base64.encodeToString(os.toByteArray(), Base64.NO_WRAP)
                            PcBridge.send("remote_camera_frame", JSONObject().put("jpegBase64", b64))
                        }
                    } catch (_: Exception) {
                    } finally {
                        proxy.close()
                    }
                }
                p.unbindAll()
                p.bindToLifecycle(activity, CameraSelector.DEFAULT_BACK_CAMERA, analysis)
            } catch (e: Exception) {
                AppState.log("PC", "Không bật được camera: ${e.message?.take(60)}")
                AppState.camToPc = false
            }
        }, ContextCompat.getMainExecutor(activity))
    }

    fun stopCamera() {
        try {
            provider?.unbindAll()
        } catch (_: Exception) {
        }
    }

    fun stopAll() {
        stopMic()
        stopCamera()
    }
}
