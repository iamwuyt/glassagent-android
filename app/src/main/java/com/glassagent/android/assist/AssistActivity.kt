package com.glassagent.android.assist

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.glassagent.android.MainActivity
import com.glassagent.android.data.AppState
import com.glassagent.android.data.SettingsPage
import com.glassagent.android.data.GlassMode
import com.glassagent.android.overlay.MiniBarView
import com.glassagent.android.sound.Sounds
import com.glassagent.android.ui.theme.GlassTheme

/**
 * Khung trợ lý trong suốt nổi trên ứng dụng đang mở. Mở được bằng phím nguồn (trợ lý mặc định), giữ phím tăng âm lượng,
 * ô cài đặt nhanh hoặc biểu tượng. Là Activity nên Android luôn cho dùng micro.
 *
 * Activity này mở được từ bên ngoài (ACTION_ASSIST), vì vậy KHÔNG đọc câu lệnh từ Intent: ứng dụng khác chỉ có thể
 * bật khung nghe, không thể ra lệnh thay người dùng.
 */
class AssistActivity : ComponentActivity() {
    private lateinit var listener: Listener
    private var askingMic = false

    private val mic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        askingMic = false
        AppState.permTick++
        if (ok) listen() else Assistant.problem("Cần quyền micro để nghe bạn nói. Bạn vẫn có thể gõ yêu cầu bên dưới.", Assistant.Fix.MIC)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        frost()
        listener = Listener(
            this,
            onPartial = { Assistant.heard = it },
            onLevel = { Assistant.level = it },
            onFinal = { submit(it, spoken = true) },
            onFail = { Assistant.problem(it) },
        )
        setContent {
            GlassTheme {
                AssistPanel(onOrb = { onOrb() }, onSubmit = { submit(it) }, onFix = { openFix(it) }, onClose = { finish() })
            }
        }
        Assistant.listen = { if (!isFinishing) listen() }
        begin()
    }

    /** Kính lỏng: làm mờ app đang mở phía sau khung trợ lý. Máy cũ, hoặc đang Tiết kiệm pin thì Android tự bỏ qua. */
    private fun frost() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || AppState.glass() != GlassMode.LIQUID) return
        window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        window.attributes = window.attributes.apply { blurBehindRadius = MiniBarView.BLUR_PX }
    }

    /** Bấm phím tắt lần nữa khi khung đang mở: nghe lại từ đầu. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (Assistant.phase != Assistant.Phase.THINKING) begin()
    }

    private fun begin() {
        listener.stop()
        val question = Assistant.onOpen()
        Assistant.listening()
        if (question != null) Speaker.speak(this, question) { if (!isFinishing) listen() } else listen()
    }

    private fun listen() {
        Speaker.stop()
        Assistant.listening()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            if (!askingMic) {
                askingMic = true
                mic.launch(Manifest.permission.RECORD_AUDIO)
            }
            return
        }
        if (!Listener.available(this)) {
            Assistant.problem("Máy chưa có dịch vụ nhận diện giọng nói (cần ứng dụng Google). Bạn có thể gõ yêu cầu bên dưới.")
            return
        }
        Sounds.sfx("voice")
        listener.start()
    }

    private fun onOrb() {
        when (Assistant.phase) {
            Assistant.Phase.THINKING -> finish()
            else -> listen()
        }
    }

    private fun submit(text: String, spoken: Boolean = false) {
        listener.stop()
        Speaker.stop()
        Assistant.handle(this, text, spoken) { finish() }
    }

    private fun openFix(f: Assistant.Fix) {
        val pkg = Uri.parse("package:$packageName")
        val i = when (f) {
            Assistant.Fix.MIC -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
            Assistant.Fix.ACCESSIBILITY -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            Assistant.Fix.OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)
            Assistant.Fix.KEY -> {
                AppState.openSettings(SettingsPage.KEYS)
                Intent(this, MainActivity::class.java)
            }
        }
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
        finish()
    }

    override fun onStop() {
        super.onStop()
        if (!askingMic && !isChangingConfigurations) finish()
    }

    override fun finish() {
        if (!isFinishing) {
            listener.stop()
            Assistant.onClose()
        }
        super.finish()
    }

    override fun onDestroy() {
        listener.stop()
        Assistant.listen = null
        // Hệ thống tự đóng khung (không qua finish): vẫn phải cho Agent đang tạm dừng chạy tiếp.
        if (!isFinishing) Assistant.onClose()
        super.onDestroy()
    }
}
