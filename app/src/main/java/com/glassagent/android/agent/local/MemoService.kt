package com.glassagent.android.agent.local

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.glassagent.android.MainActivity
import com.glassagent.android.R
import com.glassagent.android.data.AppState
import com.glassagent.android.ui.components.Perms
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Ghi âm bằng lời. Là dịch vụ có thông báo nên vẫn ghi khi tắt màn hình hoặc sang app khác, và luôn thấy được là đang ghi. */
class MemoService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            val app = applicationContext
            CoroutineScope(Dispatchers.Main).launch { runCatching { finish(app) }.onSuccess { AppState.log("Hệ thống", it.text) } }
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Đang ghi âm", NotificationManager.IMPORTANCE_LOW))
        val home = PendingIntent.getActivity(this, 11, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 12, Intent(this, MemoService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val note = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_assist).setContentTitle("Lumi đang ghi âm")
            .setOngoing(true).setUsesChronometer(true).setWhen(System.currentTimeMillis()).setContentIntent(home).addAction(0, "Dừng và lưu", stop).build()
        try {
            ServiceCompat.startForeground(this, NOTE, note, if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        } catch (e: Exception) {
            AppState.log("Hệ thống", "Ghi âm không có dịch vụ nền: ${e.javaClass.simpleName}")
        }
        if (memo == null) stopSelf()
        return START_NOT_STICKY
    }

    private class Memo(val file: File, val recorder: MediaRecorder, val from: Long)

    companion object {
        private const val CHANNEL = "glass_memo"
        private const val NOTE = 4405
        private const val STOP = "stop"
        private var memo: Memo? = null

        fun begin(ctx: Context): LocalReply {
            if (memo != null) return LocalReply("Mình đang ghi âm rồi. Nói \"dừng ghi âm\" để lưu.")
            if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Perms.ask?.invoke(Manifest.permission.RECORD_AUDIO) {}
                throw LocalError("Bạn cho phép GlassAgent dùng micro rồi nói lại nhé.")
            }
            val file = File(ctx.cacheDir, "ghi-am.m4a")
            @Suppress("DEPRECATION") val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()
            try {
                // Mở dịch vụ trước khi thu: Android tắt tiếng micro của ứng dụng chạy nền.
                memo = Memo(file, r, SystemClock.elapsedRealtime())
                ContextCompat.startForegroundService(ctx, Intent(ctx, MemoService::class.java))
                r.setAudioSource(MediaRecorder.AudioSource.MIC)
                r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioEncodingBitRate(96_000)
                r.setAudioSamplingRate(44_100)
                r.setOutputFile(file.path)
                r.prepare()
                r.start()
            } catch (e: Exception) {
                memo = null
                r.release()
                ctx.stopService(Intent(ctx, MemoService::class.java))
                AppState.log("Hệ thống", "Không ghi âm được: ${e.message}")
                throw LocalError("Micro đang bận hoặc GlassAgent chưa mở trên màn hình. Bạn mở GlassAgent rồi thử lại nhé.")
            }
            return LocalReply("Đang ghi âm. Nói hoặc gõ \"dừng ghi âm\" để lưu.")
        }

        suspend fun finish(ctx: Context): LocalReply {
            val m = memo ?: throw LocalError("Hiện không có bản ghi âm nào đang chạy.")
            memo = null
            val seconds = ((SystemClock.elapsedRealtime() - m.from) / 1000).toInt().coerceAtLeast(1)
            val kept = runCatching { m.recorder.stop() }.isSuccess
            m.recorder.release()
            ctx.stopService(Intent(ctx, MemoService::class.java))
            if (!kept) {
                m.file.delete()
                throw LocalError("Bản ghi quá ngắn nên không có gì để lưu.")
            }
            val name = "Ghi âm ${Storage.stamp()}.m4a"
            val saved = withContext(Dispatchers.IO) { Storage.save(ctx, name, "audio/mp4") { out -> m.file.inputStream().use { it.copyTo(out) } } }
            m.file.delete()
            Undo.push("Ghi âm") { saved.delete() }
            return LocalReply("Đã lưu bản ghi âm ${LocalClock.spokenLength(seconds)} vào ${Storage.SHOWN}/$name")
        }
    }
}
