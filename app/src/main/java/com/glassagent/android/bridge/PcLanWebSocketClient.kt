package com.glassagent.android.bridge

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.Rounds
import com.glassagent.android.ai.Http
import com.glassagent.android.ai.ProviderRouter
import com.glassagent.android.bug.BugReports
import com.glassagent.android.data.AppState
import com.glassagent.android.mcp.McpHub
import com.glassagent.android.data.PcPlaybook
import com.glassagent.android.data.SkillRepository
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.sound.Sounds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Cầu nối LAN với GlassAgent trên PC, và qua PC tới các điện thoại khác (docs/giao-thuc-mobile-bridge.md).
 * [LanLink] lo việc kết nối, mã hóa và tự nối lại; ở đây xử lý nội dung các gói tin.
 */
object PcBridge {
    var connected by mutableStateOf(false)
        private set
    var connecting by mutableStateOf(false)
        private set

    /** Đang nối hoặc đang chờ nối lại: nút Ngắt phải bấm được. */
    var wanted by mutableStateOf(false)
        private set

    /** Lý do chưa kết nối được, để hiện cho người dùng. */
    var statusMsg by mutableStateOf("")
        private set
    var secure by mutableStateOf(false)
        private set
    var pcName by mutableStateOf("")
        private set
    var address by mutableStateOf("")
        private set
    var latencyMs by mutableIntStateOf(-1)
        private set

    /** Dòng cuối của màn chào; để trống khi chưa từng ghép với PC. */
    fun splashLine(): String = when {
        connected -> if (latencyMs > 0) "Đã nối $pcName, LAN $latencyMs ms" else "Đã nối $pcName"
        AppState.pcAuto.value -> PairingCodec.parse(AppState.lastPairing.value)?.let { "Đang nối lại với ${it.pcName}" }.orEmpty()
        else -> ""
    }

    /** Các máy đang nối chéo, gồm PC; rỗng khi PC là bản cũ. */
    var peers by mutableStateOf<List<Peer>>(emptyList())
        private set

    /** Lệnh đã gửi cho máy khác, mới nhất trước. */
    var commands by mutableStateOf<List<RemoteCommand>>(emptyList())
        private set

    /** Kĩ Năng của từng điện thoại khác, theo id máy. */
    var remoteSkills by mutableStateOf<Map<String, List<RemoteSkill>>>(emptyMap())
        private set

    /** Kết quả lần bấm lấy key gần nhất. */
    var keySyncMsg by mutableStateOf("")
        private set
    var keySyncBusy by mutableStateOf(false)
        private set

    /** PC đang (hoặc vừa) ghép nối, để [PcFiles] gọi HTTP chuyển tệp. */
    @Volatile
    var endpoint: PcEndpoint? = null
        private set

    private const val PING_MS = 4000L
    private const val KEY_SYNC_TIMEOUT_MS = 15000L
    private const val MAX_COMMANDS = 8
    private const val SPEED_BYTES = 256 * 1024
    private const val SPEED_ROUNDS = 16
    private const val SPEED_WAIT_MS = 8000L

    @Volatile
    private var online = false
    private var appCtx: Context? = null
    private var pingJob: Job? = null
    private var keyWaitJob: Job? = null

    /** Máy vừa được hỏi key; chỉ nhận gói key_sync của đúng máy này. */
    private val keyAsked = AtomicReference<String?>(null)
    private val outbox = StatusOutbox()
    private val onResult = ConcurrentHashMap<String, (RemoteCommand) -> Unit>()

    /** Các lệnh Tầng Cam người dùng vừa cho phép ngay trên máy này, xem [updateCommand]. */
    private val preApproved: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val listener = object : LanLink.Listener {
        override fun onConnected(ep: PcEndpoint, pcName: String) {
            endpoint = ep
            online = true
            AppState.onMain {
                PcBridge.pcName = pcName
                if (AppForeground.inApp.value) Sounds.sfx("lan_sync")
                address = "${ep.host}:${ep.port}"
                secure = ep.secure
                peers = emptyList()
            }
            AppState.log("PC", "Đã kết nối $pcName (${ep.host}${if (ep.secure) ", mã hóa" else ""})")
            startPing()
            appCtx?.let { ctx -> AppState.onMain { ClipboardSyncManager.start(ctx) } }
            outbox.waiting().forEach { sendStatus(it) }
        }

        override fun onState(state: LinkState, message: String) {
            val up = state == LinkState.CONNECTED
            if (!up) down()
            AppState.onMain {
                val changed = message.isNotEmpty() && message != statusMsg
                connected = up
                connecting = state == LinkState.CONNECTING
                wanted = state != LinkState.OFF
                if (state != LinkState.CONNECTING) statusMsg = message
                if (changed) AppState.log("PC", message)
            }
        }

        override fun onStopped(message: String) {
            AppState.onMain { AppState.pcAuto.set(false) }
            onState(LinkState.OFF, message)
        }

        override fun onPairing(json: String) = AppState.onMain { AppState.lastPairing.set(json) }

        override fun onFrame(text: String) = handle(text)
    }

    private val link = LanLink(
        Http.client.newBuilder()
            .pingInterval(20, TimeUnit.SECONDS)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build(),
        scope, ::hello, listener,
    )

    /** Dữ liệu mẫu cho màn hình xem trước (ui/preview), không kết nối thật. */
    internal fun preview(devices: List<Peer>, sent: List<RemoteCommand>, latency: Int = -1) {
        latencyMs = latency
        connected = devices.isNotEmpty()
        wanted = connected
        secure = connected
        pcName = devices.firstOrNull()?.name.orEmpty()
        address = if (connected) "192.168.1.42:3779" else ""
        peers = devices
        commands = sent
    }

    // ---------------- Kết nối ----------------
    /** Gọi một lần khi app khởi động: nối lại PC đã ghép, trừ khi người dùng đã bấm Ngắt. */
    fun autoStart(ctx: Context) {
        appCtx = ctx.applicationContext
        try {
            ctx.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = link.wake()
            })
        } catch (e: Exception) {
            AppState.log("PC", "Không theo dõi được mạng: ${e.javaClass.simpleName}")
        }
        scope.launch { AppForeground.inApp.collect { if (it) link.wake() } }
        if (AppState.pcAuto.value) PairingCodec.parse(AppState.lastPairing.value)?.let { begin(it) }
    }

    /** Người dùng quét QR hoặc bấm Kết nối. */
    fun connect(ctx: Context, qrJson: String) {
        appCtx = ctx.applicationContext
        val p = PairingCodec.parse(qrJson)
        if (p == null) {
            AppState.onMain { statusMsg = "Mã QR không hợp lệ" }
            AppState.log("PC", "Mã QR không hợp lệ")
            return
        }
        AppState.lastPairing.set(qrJson.trim())
        AppState.pcAuto.set(true)
        begin(p)
    }

    private fun begin(p: Pairing) {
        AppState.log("PC", "Đang kết nối ${p.pcName} (${p.hosts.joinToString()})")
        link.start(p)
        AppState.onMain { pcName = p.pcName }
    }

    /** Người dùng bấm Ngắt: không tự nối lại cho tới khi bấm Kết nối. */
    fun disconnect() {
        AppState.pcAuto.set(false)
        link.stop()
    }

    private fun hello(): JSONObject {
        val o = JSONObject()
            .put("proto", 2)
            .put("platform", "android")
            .put("deviceName", Build.MODEL)
            .put("osVersion", Build.VERSION.RELEASE)
            .put("androidVersion", Build.VERSION.RELEASE)
            .put("caps", JSONArray(listOf("agent", "skills", "files", "keys", "clipboard", "local")))
        appCtx?.let { ctx ->
            o.put("deviceKey", deviceKey(ctx))
            val m = ctx.resources.displayMetrics
            o.put("screenRatio", m.widthPixels.toDouble() / m.heightPixels.toDouble())
        }
        return o
    }

    /** Mã cố định của máy này đối với app; băm lại để không gửi ANDROID_ID ra ngoài. */
    private fun deviceKey(ctx: Context): String {
        val id = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
        return MessageDigest.getInstance("SHA-256").digest("glassagent:$id".toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun down() {
        online = false
        pingJob?.cancel()
        AppState.onMain {
            ClipboardSyncManager.stop()
            latencyMs = -1
            peers = emptyList()
        }
        finishKeySync("Mất kết nối PC giữa chừng")
        McpHub.onPcGone()
    }

    private fun startPing() {
        pingJob?.cancel()
        pingJob = scope.launch {
            while (isActive) {
                send("ping", JSONObject().put("ts", System.currentTimeMillis()))
                delay(PING_MS)
            }
        }
    }

    /** Gói đo tốc độ đang chờ PC trả lời; gói này nặng nên không tính vào độ trễ. */
    @Volatile
    private var measuring: Echo? = null

    private class Echo(private val ts: Long) {
        val end = CompletableDeferred<Unit>()
        fun complete(got: Long) = got == ts && end.complete(Unit)
    }

    /** Số byte mỗi giây truyền được tới PC, đo bằng [SPEED_ROUNDS] gói lớn nối tiếp nhau; null nếu PC không trả lời. */
    suspend fun speed(): Double? {
        val pad = "0".repeat(SPEED_BYTES)
        val from = SystemClock.elapsedRealtimeNanos()
        val stamp = System.currentTimeMillis()
        try {
            for (i in 0 until SPEED_ROUNDS) {
                val echo = Echo(stamp + i)
                measuring = echo
                if (!send("ping", JSONObject().put("ts", stamp + i).put("pad", pad))) return null
                withTimeoutOrNull(SPEED_WAIT_MS) { echo.end.await() } ?: return null
            }
        } finally {
            measuring = null
        }
        return SPEED_BYTES.toDouble() * SPEED_ROUNDS / ((SystemClock.elapsedRealtimeNanos() - from) / 1e9)
    }

    // ---------------- Gửi ----------------
    /** Gửi cho PC, hoặc cho máy [to] (id trong [peers], "all") nhờ PC chuyển. */
    fun send(type: String, payload: JSONObject, to: String = Peer.PC): Boolean {
        if (!online) return false
        val o = JSONObject().put("type", type).put("payload", payload)
        if (to != Peer.PC) o.put("to", to)
        return link.send(o.toString())
    }

    /** Gửi một Kĩ Năng lên PC; PC lưu thành playbook (xem backend/skill_sync.py). */
    fun pushSkill(s: com.glassagent.android.data.Skill): Boolean {
        val ok = send("skill_sync", JSONObject().put("source", "android").put("skill", SkillRepository.skillToJson(s)))
        AppState.log("Kĩ Năng", if (ok) "Đã gửi lên PC: ${s.name}" else "Chưa kết nối PC, không gửi được ${s.name}")
        return ok
    }

    /** Ra lệnh PC chạy thẳng một playbook của PC (Agent PC dùng computer use/Chrome). */
    fun runPlaybookOnPc(pb: PcPlaybook): Boolean = command(Peer.PC, SkillRepository.playbookRunCommand(pb.title), label = pb.title)

    /**
     * Ra lệnh cho máy khác: bằng lời ([prompt]) hoặc chạy Kĩ Năng [skillId] của máy đó.
     * [local]: câu có trong bộ lệnh tại máy của bên nhận, không bao giờ chuyển cho AI.
     * [done] nhận kết quả cuối cùng trên luồng chính.
     */
    fun command(to: String, prompt: String, skillId: String = "", label: String = prompt, local: Boolean = false, allowed: Boolean = false, done: ((RemoteCommand) -> Unit)? = null): Boolean {
        val cmdId = UUID.randomUUID().toString()
        val targets = when (to) {
            Peer.ALL -> peers.filter { it.can("agent") }.map { it.id to it.name }
            Peer.PC -> listOf(Peer.PC to pcName.ifBlank { "PC" })
            else -> listOf(to to (peers.firstOrNull { it.id == to }?.name ?: "điện thoại"))
        }
        // Ghi vào danh sách trước khi gửi để kết quả về nhanh không bị rơi.
        val before = commands
        AppState.onMain { commands = (targets.map { (id, name) -> RemoteCommand(cmdId, id, name, label) } + commands).take(MAX_COMMANDS) }
        if (done != null) onResult[cmdId] = done
        if (allowed) preApproved.add(cmdId)
        val payload = JSONObject().put("cmdId", cmdId)
        // PC bản cũ chỉ hiểu remote_voice_cmd; bản mới hiểu cả hai và đều trả cmd_status.
        val ok = if (local) send("agent_dispatch", payload.put("prompt", prompt).put("local", true), to)
        else if (to == Peer.PC) send("remote_voice_cmd", payload.put("transcript", prompt).put("target", "agent"))
        else send("agent_dispatch", payload.put("prompt", prompt).apply { if (skillId.isNotEmpty()) put("skillId", skillId) }, to)
        if (!ok) {
            onResult.remove(cmdId)
            preApproved.remove(cmdId)
            AppState.onMain { commands = before }
        }
        val names = targets.joinToString { it.second }
        AppState.log("PC", if (ok) "Đã nhờ $names: ${label.take(80)}" else "Chưa kết nối PC")
        return ok
    }

    /** Nhờ các máy [who] chạy một lệnh tại chỗ của chúng, không chờ kết quả. Trả về số máy đã nhận lệnh. */
    fun tell(phrase: String, who: List<Peer> = peers): Int {
        if (!connected) return 0
        val n = who.count { it.can("local") && send("agent_dispatch", JSONObject().put("cmdId", UUID.randomUUID().toString()).put("prompt", phrase).put("local", true), it.id) }
        if (n > 0) AppState.log("PC", "Đã nhờ $n máy: $phrase")
        return n
    }

    /** Lệnh điện thoại này đã gửi cho PC mà PC chưa làm xong. */
    fun running(): List<RemoteCommand> = commands.filter { it.peerId == Peer.PC && !it.final }

    fun stopCommands() = running().forEach { send("cmd_control", JSONObject().put("cmdId", it.cmdId).put("action", "stop")) }

    fun clearCommands() = AppState.onMain { commands = commands.filter { !it.final && it.state != RemoteCommand.SENT } }

    private fun updateCommand(cmdId: String, peerId: String, state: String, message: String, ask: String = "", image: String = "") = AppState.onMain {
        // Mỗi lệnh chỉ được trả lời thay một lần, và chỉ khi người dùng vừa cho phép trên máy này.
        if (state == "approval" && ask.isNotEmpty() && preApproved.remove(cmdId)) {
            send("cmd_control", JSONObject().put("cmdId", cmdId).put("action", "allow").put("ask", ask), peerId)
            return@onMain
        }
        val next = RemoteCommand.update(commands, cmdId, peerId, state, message)
        if (next == commands) return@onMain
        commands = next
        val c = next.firstOrNull { it.cmdId == cmdId && it.peerId == peerId } ?: return@onMain
        AppState.log("PC", "${c.peerName}: ${c.label.take(160)}")
        if (c.final) {
            preApproved.remove(cmdId)
            onResult.remove(cmdId)?.invoke(c.copy(image = image))
        }
    }

    fun askSkills(peerId: String) {
        send("skill_list_request", JSONObject(), peerId)
    }

    // ---------------- API key ----------------
    /**
     * Điện thoại bấm đồng bộ: lấy API key của máy [from], chỉ thêm key chưa có,
     * key trùng bỏ qua, key đã có (và key đang dùng) giữ nguyên.
     */
    fun requestKeys(from: String = Peer.PC): Boolean {
        val problem = when {
            !online -> "Chưa kết nối PC"
            endpoint?.secure != true -> "Kết nối với PC chưa mã hóa nên không gửi API key. Hãy cập nhật GlassAgent trên PC rồi kết nối lại."
            else -> null
        }
        if (problem != null) {
            AppState.onMain { keySyncMsg = problem }
            return false
        }
        val name = peers.firstOrNull { it.id == from }?.name ?: "PC"
        AppState.onMain {
            keySyncBusy = true
            keySyncMsg = "Đang lấy API key từ $name..."
        }
        keyAsked.set(from)
        if (!send("key_sync_request", JSONObject().put("from", "android"), from)) {
            finishKeySync("Không gửi được yêu cầu tới $name")
            return false
        }
        keyWaitJob?.cancel()
        keyWaitJob = scope.launch {
            delay(KEY_SYNC_TIMEOUT_MS)
            finishKeySync("$name không trả lời. Hãy cập nhật GlassAgent trên máy đó lên bản mới nhất.", self = true)
        }
        return true
    }

    /** Kết thúc lần hỏi key đang chờ (nếu còn) và hiện [msg]. [self]: gọi từ chính bộ hẹn giờ. */
    private fun finishKeySync(msg: String, self: Boolean = false): Boolean {
        keyAsked.getAndSet(null) ?: return false
        if (!self) keyWaitJob?.cancel()
        AppState.onMain {
            keySyncBusy = false
            keySyncMsg = msg
            AppState.keysTick++
        }
        return true
    }

    private fun onKeys(p: JSONObject, from: String, name: String) {
        // Chỉ nhận khi chính điện thoại vừa hỏi đúng máy này; gói tự gửi đến bị bỏ qua.
        if (keyAsked.get() != from || endpoint?.secure != true) return
        val text = if (p.optBoolean("refused", false)) {
            p.optString("message", "").ifBlank { "$name từ chối đồng bộ key" }
        } else {
            val plan = KeySync.plan(p.optJSONArray("keys"), ProviderRouter.providers) { AppState.keys.keys(it) }
            var added = 0
            for ((prov, key) in plan.toAdd) if (AppState.keys.addIfMissing(prov, key)) added++
            val bug = appCtx?.let { BugReports.adopt(it, p.optJSONObject("bugReport")) } == true
            KeySync.summary(added, plan.skipped + (plan.toAdd.size - added), plan.unsupported) + if (bug) " Đã nối luôn kho góp ý." else ""
        }
        if (finishKeySync(text)) AppState.log("PC", "Lấy key từ $name: $text")
    }

    /** Máy khác bấm đồng bộ: gửi key của điện thoại này, máy đó tự thêm key chưa có. */
    private fun answerKeyRequest(from: String, name: String) {
        val out = JSONObject().put("source", "android")
        val refuse = when {
            endpoint?.secure != true -> "Kết nối chưa mã hóa nên điện thoại không gửi API key. Hãy cập nhật GlassAgent trên PC rồi kết nối lại."
            !AppState.syncKeys.value -> "Điện thoại đang tắt đồng bộ \"API Key và Model\" (mục Thiết bị > Tùy chọn đồng bộ LAN)."
            else -> null
        }
        if (refuse != null) {
            send("key_sync", out.put("refused", true).put("message", refuse), from)
            AppState.log("PC", "$name muốn lấy key nhưng bị từ chối: $refuse")
            return
        }
        val keys = KeySync.exportKeys(ProviderRouter.providers) { AppState.keys.keys(it) }
        send("key_sync", out.put("keys", keys).put("bugReport", BugReports.share()), from)
        AppState.log("PC", "$name đã lấy ${keys.length()} API key từ điện thoại")
    }

    // ---------------- Nhận lệnh ----------------
    private fun sendStatus(e: StatusOutbox.Entry) {
        val now = System.currentTimeMillis()
        if (send("cmd_status", e.payload, e.to)) outbox.sent(e, now)
    }

    private fun onDispatch(p: JSONObject, from: String, name: String) {
        val cmdId = p.optString("cmdId", "")
        val ended = AtomicBoolean(false)
        val report: ((String, String) -> Unit)? = if (cmdId.isEmpty()) null else { state, message ->
            // Bấm Dừng đúng lúc đang chờ duyệt: trạng thái đến muộn không được đè lên kết quả cuối.
            val last = state in RemoteCommand.FINAL
            if (if (last) ended.compareAndSet(false, true) else !ended.get()) sendStatus(outbox.put(from, cmdId, state, message))
        }
        if (!AppState.lanControl.value || !AppState.acceptAgent.value) {
            AppState.log("PC", "Bỏ qua lệnh Agent từ $name vì đang tắt Nhận lệnh Agent")
            report?.invoke("rejected", "Điện thoại đang tắt Nhận lệnh Agent (mục Thiết bị).")
            return
        }
        if (p.optBoolean("local", false)) {
            val ctx = appCtx ?: return
            AppState.log("PC", "$name nhờ làm tại máy: ${p.optString("prompt", "").take(80)}")
            AgentRuntime.startLocal(ctx, p.optString("prompt", ""), report)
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
        AppState.log("PC", "Nhận lệnh Agent từ $name")
        // Bên gửi kèm cấu hình lặp hoặc số lượt thì theo bên gửi; không thì theo số lượt của Kĩ Năng.
        val limit = stop?.optInt("targetLimit", 0) ?: 0
        val rounds = if (loop != null) Rounds.LOOP else if (limit > 0) limit else null
        AgentRuntime.startFromPc(ctx, p.optString("prompt", ""), p.optString("skillId", "").ifEmpty { null }, rounds, report)
    }

    private fun handle(text: String) {
        try {
            val o = JSONObject(text)
            val p = o.optJSONObject("payload") ?: JSONObject()
            // PC tự điền from/fromName; không có nghĩa là gói của chính PC.
            val from = o.optString("from", "").ifEmpty { Peer.PC }
            val name = o.optString("fromName", "").ifBlank { "PC" }
            when (o.optString("type", "")) {
                "pong" -> {
                    val ts = p.optLong("ts", 0L)
                    outbox.onPong(ts)
                    if (measuring?.complete(ts) == true) return
                    if (ts > 0) AppState.onMain { latencyMs = (System.currentTimeMillis() - ts).toInt().coerceAtLeast(1) }
                }
                "ping" -> send("pong", JSONObject().put("ts", p.optLong("ts", System.currentTimeMillis())))
                "peer_list" -> {
                    val list = Peer.parse(p)
                    AppState.onMain { if (online) { peers = list; McpHub.onPeers() } }
                }
                "cmd_status" -> updateCommand(p.optString("cmdId", ""), from, p.optString("state", ""), p.optString("message", ""), p.optString("ask", ""), p.optString("image", ""))
                "route_error" -> onRouteError(p)
                "clipboard_sync" -> {
                    if (AppState.syncClipboard.value && p.optString("source", "pc") == "pc") {
                        val t = p.optString("text", "")
                        ClipboardSyncManager.lastFromPc = t
                        AppState.onMain { AppState.pcClipboard = t }
                        AppState.log("PC", "Nhận clipboard từ $name (${t.length} ký tự)")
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
                "skill_list_request" -> {
                    val a = JSONArray()
                    AppState.skills.toList().filter { it.enabled }.forEach { s ->
                        a.put(JSONObject().put("id", s.id).put("name", s.name).put("trigger", s.trigger))
                    }
                    send("skill_list", JSONObject().put("skills", a), from)
                }
                "skill_list" -> {
                    val list = RemoteSkill.parse(p)
                    AppState.onMain { remoteSkills = remoteSkills + (from to list) }
                }
                "mcp_list" -> McpHub.onPcList(p)
                "mcp_result" -> McpHub.onPcResult(p)
                "playbook_list" -> {
                    val list = SkillRepository.parsePlaybookList(p)
                    AppState.onMain {
                        AppState.pcPlaybooks.clear()
                        AppState.pcPlaybooks.addAll(list)
                    }
                    AppState.log("PC", "Nhận ${list.size} quy trình PC")
                }
                "agent_dispatch" -> onDispatch(p, from, name)
                "key_sync_request" -> answerKeyRequest(from, name)
                "key_sync" -> onKeys(p, from, name)
                "file_push" -> appCtx?.let { PcFiles.onPush(it, p, name) }
                "file_cancel" -> PcFiles.onCancel(p)
                "file_status" -> PcFiles.onRelayStatus(p)
                else -> {}
            }
        } catch (e: Exception) {
            AppState.log("PC", "Gói tin lỗi: ${e.message?.take(60)}")
        }
    }

    /** PC không chuyển được gói vừa gửi. */
    private fun onRouteError(p: JSONObject) {
        val to = p.optString("to", "")
        val msg = p.optString("message", "").ifBlank { "Không gửi được tới máy nhận." }
        when (p.optString("type", "")) {
            "agent_dispatch" -> updateCommand(p.optString("cmdId", ""), to, "error", msg)
            "key_sync_request" -> if (keyAsked.get() == to) finishKeySync(msg)
            else -> AppState.log("PC", msg)
        }
    }
}
