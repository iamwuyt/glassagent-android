package com.glassagent.android.bridge

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.glassagent.android.MainActivity
import com.glassagent.android.data.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Giữ app và Wi-Fi hoạt động khi tắt màn hình hoặc chuyển app giữa lúc đang chuyển video dài. */
class FileTransferService : Service() {
    companion object {
        private const val CHANNEL = "glass_files"
        private const val NOTE_RUNNING = 4402
        private const val NOTE_DONE = 4403
        private const val MAX_WAKE_MS = 60 * 60 * 1000L

        fun start(ctx: Context) {
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, FileTransferService::class.java))
            } catch (e: Exception) {
                // Android 12+ cấm mở dịch vụ khi app chạy nền: vẫn chuyển được, chỉ dễ bị hệ thống dừng hơn.
                AppState.log("PC", "Chuyển tệp không có dịch vụ nền: ${e.javaClass.simpleName}")
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watch: Job? = null
    private var lastStartId = 0
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Chuyển ảnh, video với PC", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, NOTE_RUNNING, note(runningText(), ongoing = true), type)
        if (watch == null) {
            acquireLocks()
            watch = scope.launch {
                do {
                    delay(1000)
                    if (PcFiles.pending.get() > 0) notify(NOTE_RUNNING, note(runningText(), ongoing = true))
                } while (PcFiles.pending.get() > 0 || !stopSelfResult(lastStartId))
            }
        }
        return START_NOT_STICKY
    }

    /** Android 15+ giới hạn 6 giờ/ngày cho dịch vụ loại này; phải tự dừng khi được báo. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        scope.cancel()
        runCatching { wake?.release() }
        runCatching { wifi?.release() }
        val n = PcFiles.received.getAndSet(0)
        if (n > 0) notify(NOTE_DONE, note("Đã nhận $n ảnh/video từ PC, lưu trong Thư viện (thư mục GlassAgent)", ongoing = false))
        super.onDestroy()
    }

    private fun runningText() = "Đang chuyển, còn ${PcFiles.pending.get()} tệp"

    private fun acquireLocks() {
        val pm = getSystemService(PowerManager::class.java)
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GlassAgent:files").apply {
            setReferenceCounted(false)
            acquire(MAX_WAKE_MS)
        }
        val wm = applicationContext.getSystemService(WifiManager::class.java)
        @Suppress("DEPRECATION")
        wifi = wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "GlassAgent:files")?.apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun notify(id: Int, n: android.app.Notification) {
        try {
            getSystemService(NotificationManager::class.java).notify(id, n)
        } catch (_: SecurityException) {
        }
    }

    private fun note(text: String, ongoing: Boolean) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(if (ongoing) android.R.drawable.stat_sys_download else android.R.drawable.stat_sys_download_done)
        .setContentTitle("GlassAgent · Ảnh và video")
        .setContentText(text)
        .setContentIntent(
            PendingIntent.getActivity(this, 8, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
        )
        .setOngoing(ongoing)
        .setAutoCancel(!ongoing)
        .setOnlyAlertOnce(true)
        .build()
}
