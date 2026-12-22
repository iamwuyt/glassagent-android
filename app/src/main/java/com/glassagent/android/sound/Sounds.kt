package com.glassagent.android.sound

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.glassagent.android.data.AppState
import org.json.JSONObject

/**
 * Âm thanh của Lumi. Tệp nằm ở thư mục sounds/ của repo, dùng chung với app iPhone.
 * Phát theo kênh âm báo của hệ thống nên máy để im lặng hoặc rung thì Lumi cũng im.
 * Máy không phát được thì bỏ qua, app vẫn chạy bình thường.
 */
object Sounds {
    data class Sfx(val id: String, val name: String, val group: String)
    data class Track(val id: String, val name: String, val sec: String)

    val TIMBRES = listOf("glass" to "Thủy tinh", "water" to "Giọt nước", "minimal" to "Tối giản")
    val GROUPS = listOf("task" to "Công việc", "safety" to "An toàn", "mood" to "Biểu cảm", "ui" to "Thao tác", "intro" to "Mở và đóng app")

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private var pool: SoundPool? = null
    private var poolTimbre = ""
    private val loaded = HashMap<String, Int>()
    private val ready = HashSet<Int>()
    /** Tiếng được gọi khi tệp chưa nạp xong: phát ngay khi nạp xong nếu chưa quá muộn. */
    private val waiting = HashMap<Int, Long>()
    private val lastAt = HashMap<String, Long>()
    private var player: MediaPlayer? = null

    private val catalog: JSONObject by lazy {
        JSONObject(app.assets.open("catalog.json").bufferedReader().use { it.readText() })
    }
    val sfxList: List<Sfx> by lazy {
        val a = catalog.getJSONArray("sfx")
        List(a.length()) { a.getJSONObject(it).run { Sfx(getString("id"), getString("name"), getString("group")) } }
    }
    val trackList: List<Track> by lazy {
        val a = catalog.getJSONArray("tracks")
        List(a.length()) { a.getJSONObject(it).run { Track(getString("id"), getString("name"), get("sec").toString().replace('.', ',')) } }
    }

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    private fun usable() = ::app.isInitialized && AppState.soundOn.value

    fun play(cue: Cue) = if (cue.music) track(cue.id) else sfx(cue.id)

    /** Hiệu ứng ngắn. Cùng một tiếng gọi dồn dập trong 80 ms chỉ phát một lần. */
    fun sfx(id: String) = onMain {
        if (!usable() || AppState.soundVolume.value <= 0) return@onMain
        val now = SystemClock.uptimeMillis()
        lastAt[id]?.let { if (now - it < 80) return@onMain }
        lastAt[id] = now
        val p = poolFor(AppState.soundTimbre.value)
        val known = loaded[id]
        if (known != null && known in ready) {
            start(p, known)
        } else {
            val s = known ?: app.assets.openFd("${poolTimbre}_$id.m4a").use { p.load(it, 1) }.also { loaded[id] = it }
            waiting[s] = now
        }
    }

    /** Nhạc theo tác vụ, phát đúng một lần. Bản mới thay bản đang phát. */
    fun track(id: String) = onMain {
        stopMusicNow()
        if (!usable() || AppState.musicVolume.value <= 0) return@onMain
        val v = AppState.musicVolume.value / 100f
        player = MediaPlayer().apply {
            setAudioAttributes(attrs)
            app.assets.openFd("track_$id.m4a").use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            setVolume(v, v)
            setOnPreparedListener { if (player === it) it.start() }
            setOnCompletionListener { if (player === it) stopMusicNow() }
            setOnErrorListener { mp, _, _ -> if (player === mp) stopMusicNow(); true }
            prepareAsync()
        }
    }

    fun stopMusic() = onMain { stopMusicNow() }

    /** Im ngay: khi tắt công tắc hoặc khi bắt đầu nghe micro. */
    fun stop() = onMain {
        stopMusicNow()
        waiting.clear()
        pool?.autoPause()
    }

    private fun stopMusicNow() {
        val p = player
        player = null
        p?.release()
    }

    private fun poolFor(timbre: String): SoundPool {
        pool?.let { if (poolTimbre == timbre) return it }
        pool?.release()
        loaded.clear()
        ready.clear()
        waiting.clear()
        poolTimbre = timbre
        return SoundPool.Builder().setMaxStreams(4).setAudioAttributes(attrs).build().also { p ->
            pool = p
            p.setOnLoadCompleteListener { from, id, status ->
                if (from !== pool || status != 0) return@setOnLoadCompleteListener
                ready.add(id)
                val asked = waiting.remove(id)
                if (asked != null && SystemClock.uptimeMillis() - asked < 600) start(from, id)
            }
        }
    }

    private fun start(p: SoundPool, id: Int) {
        val v = AppState.soundVolume.value / 100f
        p.play(id, v, v, 1, 0, 1f)
    }

    private fun onMain(block: () -> Unit) {
        val safe = Runnable {
            try {
                block()
            } catch (_: Exception) {
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) safe.run() else main.post(safe)
    }
}
