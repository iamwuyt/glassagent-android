package com.glassagent.android.widget

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.glassagent.android.MainActivity
import com.glassagent.android.data.AppState
import com.glassagent.android.data.SettingsPage

/**
 * Bước đệm từ widget vào app. Không mở được từ bên ngoài, nên ứng dụng khác không thể mượn đường này để bật micro
 * hay chèn chữ vào ô nhập.
 */
class WidgetActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (intent.action) {
            SCHEDULES -> AppState.openSettings(SettingsPage.SCHEDULES)
            PC -> AppState.openSettings(SettingsPage.DEVICES)
            PASTE -> if (AppState.pcClipboard.isBlank()) AppState.openSettings(SettingsPage.DEVICES) else {
                AppState.composerDraft += AppState.pcClipboard
                AppState.settingsOpen = false
            }
            MIC -> AppState.micAsked = true
        }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }

    companion object {
        const val SCHEDULES = "schedules"
        const val PC = "pc"
        const val PASTE = "paste"
        const val MIC = "mic"
    }
}
