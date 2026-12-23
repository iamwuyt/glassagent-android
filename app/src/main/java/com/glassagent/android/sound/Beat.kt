package com.glassagent.android.sound

import android.media.AudioTrack

/** Máy đếm nhịp. Tiếng do hệ thống âm thanh tự lặp nên nhịp không trôi dù máy đang bận. */
object Beat {
    private var track: AudioTrack? = null

    @Synchronized
    fun start(pace: Int) {
        stop()
        track = Tones.ticking(pace).apply { play() }
    }

    /** Trả về false nếu đang không đếm. */
    @Synchronized
    fun stop(): Boolean {
        val old = track ?: return false
        track = null
        runCatching { old.pause() }
        old.release()
        return true
    }
}
