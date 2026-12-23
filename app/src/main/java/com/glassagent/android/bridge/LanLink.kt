package com.glassagent.android.bridge

import com.glassagent.android.data.AppState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

/** Thời gian chờ giữa các lần tự nối lại; nối được thì đếm lại từ đầu. */
class Backoff(private val stepsMs: List<Long> = listOf(1000, 2000, 4000, 8000, 15000, 30000)) {
    private var n = 0
    fun next(): Long = stepsMs[minOf(n++, stepsMs.size - 1)]
    fun reset() {
        n = 0
    }
}

enum class LinkState { OFF, CONNECTING, CONNECTED, RETRYING }

/**
 * Một kết nối tới cầu nối PC, tự nối lại khi rớt (docs/giao-thuc-mobile-bridge.md 7.1, 7.9).
 * Không phụ thuộc Android nên kiểm thử được trên JVM với PC thật.
 */
class LanLink(
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
    /** Nội dung auth_hello, chưa có token. */
    private val hello: () -> JSONObject,
    private val listener: Listener,
    private val backoffMs: List<Long> = listOf(1000, 2000, 4000, 8000, 15000, 30000),
    private val discover: (Pairing) -> List<PcFound> = LanDiscovery::find,
) {
    interface Listener {
        /** [message] là lý do dễ đọc khi đang chờ nối lại hoặc đã dừng hẳn. */
        fun onState(state: LinkState, message: String)
        fun onConnected(ep: PcEndpoint, pcName: String)

        /** Mã ghép nối cần lưu lại: IP mới hoặc vừa có thêm khóa mã hóa. */
        fun onPairing(json: String)
        fun onFrame(text: String)

        /** Dừng hẳn, không tự nối lại nữa (sai mã ghép nối, máy này đã kết nối ở chỗ khác). */
        fun onStopped(message: String)
    }

    private sealed class Result {
        class Open(val session: Session, val pairing: Pairing) : Result()
        class Upgrade(val pairing: Pairing) : Result()
        class Refused(val message: String) : Result()
        object Failed : Result()
    }

    private sealed class Auth {
        class Ok(val payload: JSONObject) : Auth()
        class Refused(val message: String) : Auth()
        object Lost : Auth()
    }

    private class Closed(val message: String, val stop: Boolean)

    private val lock = Any()
    private val wakeUp = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null

    /** Tăng mỗi lần bắt đầu hoặc ngắt; việc của lần cũ thấy số khác thì tự bỏ. */
    @Volatile
    private var gen = 0

    @Volatile
    private var current: Session? = null

    fun start(p: Pairing) {
        stop()
        synchronized(lock) {
            val g = gen
            job = scope.launch { run(p, g) }
        }
    }

    /** Người dùng bấm Ngắt. */
    fun stop() {
        val s: Session?
        synchronized(lock) {
            gen++
            job?.cancel()
            job = null
            s = current
            current = null
        }
        s?.quit()
        listener.onState(LinkState.OFF, "")
    }

    private fun tell(g: Int, state: LinkState, message: String) = synchronized(lock) {
        if (g == gen) listener.onState(state, message)
    }

    private fun halt(g: Int, message: String) = synchronized(lock) {
        if (g == gen) listener.onStopped(message)
    }

    /** Có mạng trở lại hoặc app vừa mở lên: thử nối ngay thay vì chờ hết giờ. */
    fun wake() {
        wakeUp.trySend(Unit)
    }

    fun send(text: String): Boolean = current?.takeIf { it.live }?.ws?.send(text) ?: false

    private suspend fun run(first: Pairing, g: Int) {
        var p = first
        val backoff = Backoff(backoffMs)
        while (true) {
            tell(g, LinkState.CONNECTING, "")
            val why = when (val r = openAny(p, g)) {
                is Result.Upgrade -> {
                    p = r.pairing
                    listener.onPairing(PairingCodec.withHost(p, p.host))
                    continue
                }
                is Result.Refused -> return halt(g, r.message)
                is Result.Open -> {
                    backoff.reset()
                    if (r.pairing != p) {
                        p = r.pairing
                        listener.onPairing(PairingCodec.withHost(p, p.host))
                    }
                    val c = r.session.closed.await()
                    synchronized(lock) { if (current === r.session) current = null }
                    if (c.stop) return halt(g, c.message)
                    c.message
                }
                Result.Failed -> "Không tìm thấy ${p.pcName}. Kiểm tra PC đang mở, cùng mạng Wi-Fi và tường lửa PC không chặn cổng ${p.linkPort}, hoặc quét lại mã QR."
            }
            tell(g, LinkState.RETRYING, why)
            withTimeoutOrNull(backoff.next()) { wakeUp.receive() }
        }
    }

    /**
     * Giống Xender: thử lần lượt mọi IP đã biết; không IP nào mở được (PC đổi mạng, chuyển sang hotspot...)
     * thì tìm PC qua UDP rồi thử IP mới, vẫn dùng mã ghép nối cũ.
     */
    private suspend fun openAny(p: Pairing, g: Int): Result {
        val tried = HashSet<String>()
        for (h in p.hosts) {
            val r = open(p, h, g)
            tried.add("$h:${p.linkPort}")
            if (r !is Result.Failed) return r
        }
        for (f in discover(p)) {
            val q = p.copy(port = f.port, tlsPort = if (f.tlsPort > 0) f.tlsPort else p.tlsPort)
            for (h in f.hosts) {
                if (!tried.add("$h:${q.linkPort}")) continue
                val r = open(q, h, g)
                if (r !is Result.Failed) return r
            }
        }
        return Result.Failed
    }

    private suspend fun open(p: Pairing, host: String, g: Int): Result {
        // Có khóa trong mã ghép nối thì chỉ đi đường mã hóa, không bao giờ lùi về đường cũ.
        val tls = p.fp.isNotEmpty()
        val s = Session(p, host, g)
        var result: Result = Result.Failed
        try {
            s.ws = (if (tls) PinnedTls.client(client, p.fp) else client).newWebSocket(
                Request.Builder().url("${if (tls) "wss" else "ws"}://$host:${p.linkPort}/mobile-bridge").build(), s,
            )
            if (withTimeoutOrNull(OPEN_TIMEOUT_MS) { s.opened.await() } != true) return result
            val auth = withTimeoutOrNull(if (tls) OPEN_TIMEOUT_MS else AUTH_GRACE_MS) { s.auth.await() }
            result = when (auth) {
                is Auth.Ok -> {
                    val next = p.first(host)
                    val fp = auth.payload.optString("fp", "")
                    if (!tls && PinnedTls.isFingerprint(fp)) {
                        Result.Upgrade(next.copy(fp = fp, tlsPort = auth.payload.optInt("tlsPort", p.port + 2)))
                    } else Result.Open(s, next)
                }
                is Auth.Refused -> Result.Refused(auth.message)
                // PC bản rất cũ không trả auth_ok: sau một lúc vẫn coi là đã kết nối.
                null -> if (!tls && s.announce(null)) Result.Open(s, p.first(host)) else Result.Failed
                Auth.Lost -> Result.Failed
            }
            return result
        } finally {
            if (result !is Result.Open) s.quit()
        }
    }

    private inner class Session(val p: Pairing, val host: String, val g: Int) : WebSocketListener() {
        val opened = CompletableDeferred<Boolean>()
        val auth = CompletableDeferred<Auth>()
        val closed = CompletableDeferred<Closed>()
        lateinit var ws: WebSocket

        @Volatile
        var live = false
        private var done = false

        /** Báo đã kết nối, đúng một lần, trước khi xử lý bất kỳ gói nào khác. */
        fun announce(payload: JSONObject?): Boolean = synchronized(lock) {
            if (done || g != gen) return false
            done = true
            current = this
            live = true
            val name = payload?.optString("pcName", "").orEmpty().ifBlank { p.pcName }
            listener.onConnected(PcEndpoint(host, p.linkPort, p.token, payload?.optString("deviceId", "").orEmpty(), p.fp), name)
            listener.onState(LinkState.CONNECTED, "")
            true
        }

        fun quit() {
            synchronized(lock) {
                done = true
                live = false
            }
            if (::ws.isInitialized && !(opened.isCompleted && ws.close(1000, "bye"))) ws.cancel()
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            ws = webSocket
            webSocket.send(JSONObject().put("type", "auth_hello").put("payload", hello().put("token", p.token)).toString())
            opened.complete(true)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (live) {
                if (current === this) listener.onFrame(text)
                return
            }
            val o = try {
                JSONObject(text)
            } catch (_: Exception) {
                return
            }
            val payload = o.optJSONObject("payload") ?: JSONObject()
            when (o.optString("type", "")) {
                "auth_ok" -> {
                    val upgrade = p.fp.isEmpty() && PinnedTls.isFingerprint(payload.optString("fp", ""))
                    if (!upgrade) announce(payload)
                    payload.optString("mac", "").takeIf { it.isNotEmpty() }?.let { AppState.onMain { AppState.pcMac.set(it) } }
                    auth.complete(Auth.Ok(payload))
                }
                "auth_error" -> auth.complete(Auth.Refused(payload.optString("message", "").ifBlank { WRONG_CODE }))
            }
        }

        // PC chủ động đóng: phải đóng theo thì kết nối mới kết thúc hẳn.
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            end(code, "Mất kết nối với PC")
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = end(code, "Mất kết nối với PC")

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = end(0, "Mất kết nối với PC")

        private fun end(code: Int, message: String) {
            live = false
            opened.complete(false)
            auth.complete(if (code == 4401) Auth.Refused(WRONG_CODE) else Auth.Lost)
            closed.complete(
                when (code) {
                    4401 -> Closed(WRONG_CODE, true)
                    4409 -> Closed("Điện thoại này vừa kết nối tới PC ở một phiên khác.", true)
                    else -> Closed(message, false)
                },
            )
        }
    }

    companion object {
        private const val OPEN_TIMEOUT_MS = 4500L
        private const val AUTH_GRACE_MS = 3000L
        const val WRONG_CODE = "Sai mã ghép nối. Hãy quét lại mã QR trên PC."
    }
}
