package com.glassagent.android.sound

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.glassagent.android.MainActivity
import com.glassagent.android.R
import com.glassagent.android.data.AppState
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** Tiếng nền và chuông tạo ngay trên máy, không cần tệp âm thanh. Cùng công thức với soundEngine.mjs. */
object Tones {
    const val RATE = 44_100
    private const val LOOP_SEC = 6

    /** Một vòng lặp liền mạch: 250 ms cuối hòa dần vào đầu vòng. */
    fun noise(kind: String, dice: Random = Random.Default): ShortArray {
        val n = RATE * LOOP_SEC
        val out = FloatArray(n)
        var low = 0f
        var drop = 0f
        var soft = 0f
        val pass = if (kind == "white") 0.57f else 0.42f
        for (i in 0 until n) {
            val w = dice.nextFloat() * 2 - 1
            val v = if (kind == "white") w * 0.3f else {
                low += (w - low) * 0.08f
                drop = if (dice.nextFloat() < 0.0009f) 0.5f * dice.nextFloat() else drop * 0.994f
                low * 0.9f + w * (0.05f + drop * 0.35f)
            }
            soft += (v - soft) * pass
            out[i] = soft
        }
        val join = RATE / 4
        for (i in 0 until join) {
            val k = i.toFloat() / join
            out[n - join + i] = out[n - join + i] * (1 - k) + out[join - 1 - i] * k
        }
        return ShortArray(n) { (out[it].coerceIn(-1f, 1f) * 32_000).toInt().toShort() }
    }

    /** Chuông pha lê: bốn nốt ngân dài. */
    fun chime(): ShortArray {
        val notes = listOf(listOf(1046.5, 0.0, 3.4, 0.30), listOf(1568.0, 0.05, 2.8, 0.17), listOf(2093.0, 0.1, 2.2, 0.09), listOf(2637.0, 0.16, 1.6, 0.05))
        return ShortArray((RATE * 3.5).toInt()) { i ->
            val t = i.toDouble() / RATE
            val v = notes.sumOf { (freq, at, dur, gain) ->
                val u = t - at
                if (u < 0 || u > dur) 0.0 else sin(2 * PI * freq * u) * gain * minOf(1.0, u / 0.014) * exp(-6.9 * u / dur)
            }
            (v.coerceIn(-1.0, 1.0) * 32_000).toInt().toShort()
        }
    }

    private fun track(data: ShortArray, loop: Boolean): AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(data.size * 2).build().apply {
            write(data, 0, data.size)
            if (loop) setLoopPoints(0, data.size, -1)
        }

    internal fun loop(kind: String): AudioTrack = track(noise(kind), loop = true)

    fun ring() {
        val data = chime()
        val t = track(data, loop = false)
        t.notificationMarkerPosition = data.size - 1
        t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(track: AudioTrack) = track.release()
            override fun onPeriodicNotification(track: AudioTrack) {}
        }, android.os.Handler(android.os.Looper.getMainLooper()))
        t.play()
    }
}

/** Tiếng mưa hoặc tiếng ồn trắng. Là dịch vụ có thông báo nên vẫn kêu khi tắt màn hình để ngủ. */
class AmbientService : Service() {
    private var player: AudioTrack? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val kind = intent?.getStringExtra(KIND)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Tiếng nền", NotificationManager.IMPORTANCE_LOW))
        val home = PendingIntent.getActivity(this, 13, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 14, Intent(this, AmbientService::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val note = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_assist).setContentTitle("Lumi đang phát ${NAMES[kind] ?: "tiếng nền"}")
            .setOngoing(true).setContentIntent(home).addAction(0, "Tắt", stop).build()
        try {
            ServiceCompat.startForeground(this, NOTE, note, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
        } catch (e: Exception) {
            AppState.log("Hệ thống", "Tiếng nền không có dịch vụ nền: ${e.javaClass.simpleName}")
        }
        silence()
        if (kind == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        player = runCatching { Tones.loop(kind).apply { setVolume((AppState.musicVolume.value / 100f).coerceAtLeast(0.15f)); play() } }.getOrNull()
        playing = kind
        return START_NOT_STICKY
    }

    private fun silence() {
        player?.runCatching { stop(); release() }
        player = null
        playing = null
    }

    override fun onDestroy() {
        silence()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "glass_ambient"
        private const val NOTE = 4406
        private const val KIND = "kind"
        val NAMES = mapOf("rain" to "tiếng mưa", "white" to "tiếng ồn trắng")

        @Volatile
        var playing: String? = null
            private set

        fun play(ctx: Context, kind: String) = ContextCompat.startForegroundService(ctx, Intent(ctx, AmbientService::class.java).putExtra(KIND, kind))

        fun stop(ctx: Context) = ctx.stopService(Intent(ctx, AmbientService::class.java))
    }
}
