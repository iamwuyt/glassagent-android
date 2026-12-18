package com.glassagent.android.agent

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import java.util.Locale

enum class StopReason(val label: String) {
    LOW_BATTERY("Pin dưới 20%"),
    WIFI_LOST("Mất Wi-Fi"),
    CAPTCHA("Phát hiện Captcha / Xác minh"),
    TARGET_REACHED("Đủ số lượt mục tiêu"),
}

data class StopConfig(
    val lowBattery: Boolean = true,
    val wifiLost: Boolean = true,
    val captchaDetect: Boolean = true,
    val targetLimit: Int? = 15,
)

data class DeviceSnapshot(
    val batteryPct: Int,
    val charging: Boolean,
    val wifiConnected: Boolean,
    val screenText: String,
    val completedCount: Int,
)

object SmartStopMonitor {
    private val captchaWords = listOf(
        "captcha", "recaptcha", "xác minh bảo mật", "xác minh bạn là người",
        "tôi không phải là robot", "i'm not a robot", "verify you are human",
        "kéo thanh trượt để xác minh", "security check",
    )

    fun containsCaptcha(text: String): Boolean {
        val low = text.lowercase(Locale.ROOT)
        return captchaWords.any { low.contains(it) }
    }

    fun evaluate(cfg: StopConfig, s: DeviceSnapshot): StopReason? {
        if (cfg.lowBattery && s.batteryPct in 0..19 && !s.charging) return StopReason.LOW_BATTERY
        if (cfg.wifiLost && !s.wifiConnected) return StopReason.WIFI_LOST
        if (cfg.captchaDetect && containsCaptcha(s.screenText)) return StopReason.CAPTCHA
        val limit = cfg.targetLimit
        if (limit != null && limit > 0 && s.completedCount >= limit) return StopReason.TARGET_REACHED
        return null
    }

    fun snapshot(ctx: Context, screenText: String, completed: Int): DeviceSnapshot {
        val bi: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = bi?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else 100
        val status = bi?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val wifi = caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        return DeviceSnapshot(pct, charging, wifi, screenText, completed)
    }
}
