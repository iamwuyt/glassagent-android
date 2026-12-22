package com.glassagent.android.bridge

import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.Rounds
import com.glassagent.android.ai.Http
import com.glassagent.android.data.AppState
import com.glassagent.android.data.PcPlaybook
import com.glassagent.android.data.SkillRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Cầu nối WebSocket LAN với GlassAgent Desktop (ws://IP:3777/mobile-bridge). */
object PcBridge {
    var connected by mutableStateOf(false)
    var connecting by mutableStateOf(false)
    var pcName by mutableStateOf("")
    var address by mutableStateOf("")
    var latencyMs by mutableIntStateOf(-1)
    /** Kết quả lần bấm "Lấy key từ PC" gần nhất. */
    var keySyncMsg by mutableStateOf("")
    var keySyncBusy by mutableStateOf(false)

    /** PC đang (hoặc vừa) ghép nối, để [PcFiles] gọi HTTP chuyển tệp. */
    @Volatile
    var endpoint: PcEndpoint? = null
        private set

    private const val OPEN_TIMEOUT_MS = 4000L
    private const val AUTH_GRACE_MS = 3000L
    private const val DISCOVERY_WAIT_MS = 1500
    private const val KEY_SYNC_TIMEOUT_MS = 15000L

    private var socket: WebSocket? = null
    private var pingJob: Job? = null
    private var connectJob: Job? = null
    private var keyWaitJob: Job? = null
    private val keyRequestPending = java.util.concurrent.atomic.AtomicBoolean(false)
    private var appCtx: Context? = null
    private val generation = AtomicInteger(0)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = Http.client.newBuilder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(OPEN_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    /** Đọc JSON trong mã QR: {"host","port","token","pcName","hosts"}. */
    fun parsePairing(json: String): Pairing? = PairingCodec.parse(json)

    fun frame(type: String, payload: JSONObject): String =
        JSONObject().put("type", type).put("payload", payload).toString()

    /**
     * Giống Xender: thử lần lượt mọi IP của PC trong mã QR; nếu không IP nào mở được
     * (PC đổi mạng, chuyển sang hotspot...) thì phát UDP broadcast tìm PC rồi thử IP mới,
     * vẫn dùng mã ghép nối cũ.
     */
    fun connect(ctx: Context, qrJson: String) {
        val p = parsePairing(qrJson)
        if (p == null) {
            AppState.log("PC", "Mã QR không hợp lệ")
            return
        }
        appCtx = ctx.applicationContext
        disconnect()
        val gen = generation.incrementAndGet()
        AppState.onMain {
            connecting = true
            pcName = p.pcName
            address = "${p.host}:${p.port}"
        }
        AppState.lastPairing.set(qrJson.trim())
        AppState.log("PC", "Đang kết nối ${p.pcName} (${p.hosts.joinToString()})")
        connectJob = scope.launch {
            val tried = HashSet<String>()
            for (h in p.hosts) {
                if (generation.get() != gen) return@launch
                tried.add("$h:${p.port}")
                when (tryOpen(ctx, p, h, p.port, gen)) {
                    OpenResult.OK -> return@launch
                    OpenResult.AUTH_FAILED -> return@launch
                    OpenResult.FAILED -> {}
                }
            }
            if (generation.get() != gen) return@launch
            AppState.log("PC", "Không kết nối được IP trong mã QR, đang tìm PC trong mạng...")
            val found = discover(p)
            for ((port, hosts) in found) {
                for (h in hosts) {
                    if (generation.get() != gen || !tried.add("$h:$port")) continue
                    when (tryOpen(ctx, p, h, port, gen)) {
                        OpenResult.OK -> {
                            AppState.lastPairing.set(PairingCodec.withHost(p.copy(port = port), h, hosts))
                            return@launch
                        }
                        OpenResult.AUTH_FAILED -> return@launch
                        OpenResult.FAILED -> {}
                    }
                }
            }
            if (generation.get() == gen) markDown("Không tìm thấy ${p.pcName}. Kiểm tra PC và điện thoại cùng mạng Wi-Fi, hoặc quét lại mã QR.")
        }
    }

    private enum class OpenResult { OK, FAILED, AUTH_FAILED }

    /** Mở WebSocket tới một IP; chờ tới khi mở được hoặc lỗi. */
    private suspend fun tryOpen(ctx: Context, p: Pairing, host: String, port: Int, gen: Int): OpenResult {
        val opened = CompletableDeferred<OpenResult>()
        val req = Request.Builder().url("ws://$host:$port/mobile-bridge").build()
        AppState.onMain { address = "$host:$port" }
        val ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (generation.get() != gen) {
                    webSocket.close(1000, "stale")
                    opened.complete(OpenResult.FAILED)
                    return
                }
                socket = webSocket
                endpoint = PcEndpoint(host, port, p.token)
                val m = ctx.resources.displayMetrics
                val hello = JSONObject()
                    .put("token", p.token)
                    .put("deviceName", Build.MODEL)
                    .put("androidVersion", Build.VERSION.RELEASE)
                    .put("screenRatio", m.widthPixels.toDouble() / m.heightPixels.toDouble())
                webSocket.send(frame("auth_hello", hello))
                // PC bản mới trả auth_ok; nếu PC cũ không trả thì sau một lúc vẫn coi là đã kết nối.
                scope.launch {
                    delay(AUTH_GRACE_MS)
                    if (socket === webSocket && !connected && generation.get() == gen) onAuthenticated(ctx, p, null)
                }
                opened.complete(OpenResult.OK)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (socket !== webSocket) return
                when (peekType(text)) {
                    "auth_ok" -> {
                        val hello = payloadOf(text)
                        endpoint = PcEndpoint(host, port, p.token, hello?.optString("deviceId", "").orEmpty())
                        if (!connected) onAuthenticated(ctx, p, hello)
                    }
                    "auth_error" -> {
                        val msg = payloadOf(text)?.optString("message", "").orEmpty()
                        socket = null
                        webSocket.close(1000, "auth")
                        markDown(msg.ifBlank { "Sai mã ghép nối. Hãy quét lại mã QR trên PC." })
                    }
                    else -> handle(text)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (socket !== webSocket) return
                socket = null
                markDown(if (code == 4401) "Sai mã ghép nối. Hãy quét lại mã QR trên PC." else "Đã ngắt kết nối")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!opened.isCompleted) {
                    opened.complete(OpenResult.FAILED)
                    return
                }
                if (socket !== webSocket) return
                socket = null
                markDown("Mất kết nối: ${t.message?.take(80)}")
            }
        })
        val r = withTimeoutOrNull(OPEN_TIMEOUT_MS + 500) { opened.await() } ?: OpenResult.FAILED
        if (r != OpenResult.OK) ws.cancel()
        return r
    }

    private fun onAuthenticated(ctx: Context, p: Pairing, payload: JSONObject?) {
        val name = payload?.optString("pcName", "").orEmpty().ifBlank { p.pcName }
        AppState.onMain {
            connected = true
            connecting = false
            pcName = name
        }
        AppState.log("PC", "Đã kết nối $name ($address)")
        startPing()
        ClipboardSyncManager.start(ctx.applicationContext)
    }

    /** Phát gói tìm PC tới mọi địa chỉ broadcast của điện thoại (Wi-Fi, hotspot) và các /24 trong QR. */
    private fun discover(p: Pairing): List<Pair<Int, List<String>>> {
        val targets = LinkedHashSet<String>()
        targets.add("255.255.255.255")
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) ia.broadcast?.hostAddress?.let { targets.add(it) }
            }
        } catch (_: Exception) {
        }
        targets.addAll(PairingCodec.guessBroadcasts(p.hosts))
        val results = ArrayList<Pair<Int, List<String>>>()
        var sock: DatagramSocket? = null
        try {
            sock = DatagramSocket()
            sock.broadcast = true
            sock.soTimeout = 300
            val msg = PairingCodec.DISCOVERY_MAGIC.toByteArray()
            for (t in targets) {
                try {
                    sock.send(DatagramPacket(msg, msg.size, InetAddress.getByName(t), p.port + 1))
                } catch (_: Exception) {
                }
            }
            val buf = ByteArray(4096)
            val deadline = System.currentTimeMillis() + DISCOVERY_WAIT_MS
            while (System.currentTimeMillis() < deadline) {
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    sock.receive(pkt)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                PairingCodec.parseDiscoverReply(text, pkt.address?.hostAddress)?.let { if (it !in results) results.add(it) }
            }
        } catch (e: Exception) {
            AppState.log("PC", "Không tìm được PC qua mạng: ${e.message?.take(60)}")
        } finally {
            sock?.close()
        }
        return results
    }

    private fun peekType(text: String): String = try {
        JSONObject(text).optString("type", "")
    } catch (_: Exception) {
        ""
    }

    private fun payloadOf(text: String): JSONObject? = try {
        JSONObject(text).optJSONObject("payload")
    } catch (_: Exception) {
        null
    }

    fun disconnect() {
        generation.incrementAndGet()
        connectJob?.cancel()
        connectJob = null
        try {
            socket?.close(1000, "bye")
        } catch (_: Exception) {
        }
        socket = null
        pingJob?.cancel()
        ClipboardSyncManager.stop()
        AppState.onMain {
            connected = false
            connecting = false
            latencyMs = -1
        }
    }

    private fun markDown(msg: String) {
        pingJob?.cancel()
        if (keyRequestPending.getAndSet(false)) {
            keyWaitJob?.cancel()
            AppState.onMain { keySyncBusy = false; keySyncMsg = "Mất kết nối PC giữa chừng" }
        }
        ClipboardSyncManager.stop()
        AppState.onMain {
            connected = false
            connecting = false
            latencyMs = -1
        }
        AppState.log("PC", msg)
    }

    fun send(type: String, payload: JSONObject): Boolean {
        val s = socket ?: return false
        if (!connected) return false
        return s.send(frame(type, payload))
    }

    /** Gửi một Kĩ Năng lên PC; PC lưu thành playbook (xem backend/skill_sync.py). */
    fun pushSkill(s: com.glassagent.android.data.Skill): Boolean {
        val ok = send("skill_sync", JSONObject().put("source", "android").put("skill", SkillRepository.skillToJson(s)))
        AppState.log("Kĩ Năng", if (ok) "Đã gửi lên PC: ${s.name}" else "Chưa kết nối PC, không gửi được ${s.name}")
        return ok
    }

    /** Ra lệnh PC chạy thẳng một playbook của PC (Agent PC dùng computer use/Chrome). */
    fun runPlaybookOnPc(pb: PcPlaybook): Boolean {
        val ok = send("remote_voice_cmd", JSONObject().put("transcript", SkillRepository.playbookRunCommand(pb.title)).put("target", "agent"))
        AppState.log("PC", if (ok) "Đã nhờ PC chạy: ${pb.title}" else "Chưa kết nối PC")
        return ok
    }

    /**
     * Điện thoại bấm đồng bộ: lấy API key của PC, chỉ thêm key chưa có,
     * key trùng bỏ qua, key đã có (và key đang dùng) giữ nguyên.
     */
    fun requestKeysFromPc(): Boolean {
        if (!connected) {
            AppState.onMain { keySyncMsg = "Chưa kết nối PC" }
            return false
        }
        keyRequestPending.set(true)
        val ok = send("key_sync_request", JSONObject().put("from", "android"))
        if (!ok) {
            keyRequestPending.set(false)
            AppState.onMain { keySyncMsg = "Không gửi được yêu cầu tới PC" }
            return false
        }
        AppState.onMain {
            keySyncBusy = true
            keySyncMsg = "Đang lấy API key từ PC..."
        }
        keyWaitJob?.cancel()
        keyWaitJob = scope.launch {
            delay(KEY_SYNC_TIMEOUT_MS)
            if (keyRequestPending.getAndSet(false)) {
                AppState.onMain {
                    keySyncBusy = false
                    keySyncMsg = "PC không trả lời. Hãy cập nhật GlassAgent trên PC lên bản mới nhất."
                }
            }
        }
        return true
    }

    private fun onKeysFromPc(p: JSONObject) {
        // Chỉ nhận khi chính điện thoại vừa hỏi; gói tự gửi đến bị bỏ qua.
        if (!keyRequestPending.getAndSet(false)) return
        keyWaitJob?.cancel()
        val text = if (p.optBoolean("refused", false)) {
            p.optString("message", "").ifBlank { "PC từ chối đồng bộ key" }
        } else {
            val providers = com.glassagent.android.ai.ProviderRouter.providers
            val plan = KeySync.plan(p.optJSONArray("keys"), providers) { AppState.keys.keys(it) }
            var added = 0
            for ((prov, key) in plan.toAdd) if (AppState.keys.addIfMissing(prov, key)) added++
            KeySync.summary(added, plan.skipped + (plan.toAdd.size - added), plan.unsupported)
        }
        AppState.log("PC", "Lấy key từ PC: $text")
        AppState.onMain {
            keySyncBusy = false
            keySyncMsg = text
            AppState.keysTick++
        }
    }

    /** PC bấm đồng bộ: gửi key của điện thoại lên, PC tự thêm key chưa có. */
    private fun answerKeyRequest() {
        if (!AppState.syncKeys.value) {
            send("key_sync", JSONObject().put("source", "android").put("refused", true)
                .put("message", "Điện thoại đang tắt đồng bộ \"API Key và Model\" (tab Kết nối PC > Tùy chọn đồng bộ LAN)."))
            AppState.log("PC", "PC muốn lấy key nhưng đang tắt đồng bộ API Key")
            return
        }
        val keys = KeySync.exportKeys(com.glassagent.android.ai.ProviderRouter.providers) { AppState.keys.keys(it) }
        send("key_sync", JSONObject().put("source", "android").put("keys", keys))
        AppState.log("PC", "PC đã lấy ${keys.length()} API key từ điện thoại")
    }

    private fun startPing() {
        pingJob?.cancel()
        pingJob = scope.launch {
            while (isActive) {
                send("ping", JSONObject().put("ts", System.currentTimeMillis()))
                delay(4000)
            }
        }
    }

    private fun handle(text: String) {
        try {
            val o = JSONObject(text)
            val type = o.optString("type", "")
            val p = o.optJSONObject("payload") ?: JSONObject()
            when (type) {
                "pong" -> {
                    val ts = p.optLong("ts", 0L)
                    if (ts > 0) AppState.onMain { latencyMs = (System.currentTimeMillis() - ts).toInt().coerceAtLeast(1) }
                }
                "ping" -> send("pong", JSONObject().put("ts", p.optLong("ts", System.currentTimeMillis())))
                "clipboard_sync" -> {
                    if (AppState.syncClipboard.value && p.optString("source", "pc") == "pc") {
                        val t = p.optString("text", "")
                        ClipboardSyncManager.lastFromPc = t
                        AppState.onMain { AppState.pcClipboard = t }
                        AppState.log("PC", "Nhận clipboard từ PC (${t.length} ký tự)")
                    }
                }
                "skill_sync" -> {
                    val skillObj = p.optJSONObject("skill") ?: p
                    if (p.optString("source", "pc") == "pc" && skillObj.has("steps")) {
                        val incoming = SkillRepository.skillFromJson(skillObj)
                        // Giữ bật/tắt, số lượt và thống kê chạy nếu đã có Kĩ Năng cùng id.
                        val old = AppState.skills.firstOrNull { it.id == incoming.id }
                        val s = if (old == null) incoming else incoming.copy(enabled = old.enabled, successRate = old.successRate, runs = old.runs, rounds = old.rounds)
                        AppState.upsertSkill(s)
                        AppState.log("Kĩ Năng", "Nhận Kĩ Năng từ PC: ${s.name}")
                    }
                }
                "playbook_list" -> {
                    val list = SkillRepository.parsePlaybookList(p)
                    AppState.onMain {
                        AppState.pcPlaybooks.clear()
                        AppState.pcPlaybooks.addAll(list)
                    }
                    AppState.log("PC", "Nhận ${list.size} quy trình PC")
                }
                "agent_dispatch" -> {
                    if (!AppState.lanControl.value || !AppState.acceptAgent.value) {
                        AppState.log("PC", "Bỏ qua lệnh Agent từ PC vì đang tắt Nhận lệnh Agent")
                        return
                    }
                    val loop = p.optJSONObject("loopConfig")
                    if (loop != null) {
                        AppState.loopInfinite.set(loop.optBoolean("infinite", AppState.loopInfinite.value))
                        val d = loop.optInt("durationSec", AppState.durationSec.value)
                        if (d > 0) AppState.durationSec.set(d)
                    }
                    val stop = p.optJSONObject("smartStop")
                    if (stop != null) {
                        AppState.lowBattery.set(stop.optBoolean("lowBattery", AppState.lowBattery.value))
                        AppState.wifiLost.set(stop.optBoolean("wifiLost", AppState.wifiLost.value))
                        AppState.captcha.set(stop.optBoolean("captchaDetect", AppState.captcha.value))
                        val lim = stop.optInt("targetLimit", 0)
                        if (lim > 0) AppState.targetLimit.set(lim)
                    }
                    val ctx = appCtx ?: return
                    AppState.log("PC", "Nhận lệnh Agent từ PC")
                    // PC gửi kèm cấu hình lặp hoặc số lượt thì theo PC; không thì theo số lượt của Kĩ Năng.
                    val limit = stop?.optInt("targetLimit", 0) ?: 0
                    val rounds = if (loop != null) Rounds.LOOP else if (limit > 0) limit else null
                    AgentRuntime.startFromPc(ctx, p.optString("prompt", ""), p.optString("skillId", "").ifEmpty { null }, rounds)
                }
                "key_sync_request" -> answerKeyRequest()
                "key_sync" -> onKeysFromPc(p)
                "file_push" -> appCtx?.let { PcFiles.onPush(it, p) }
                "file_cancel" -> PcFiles.onCancel(p)
                else -> {}
            }
        } catch (e: Exception) {
            AppState.log("PC", "Gói tin lỗi: ${e.message?.take(60)}")
        }
    }
}
