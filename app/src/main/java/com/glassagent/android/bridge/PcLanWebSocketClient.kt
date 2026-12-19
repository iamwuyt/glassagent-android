package com.glassagent.android.bridge

import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.ai.Http
import com.glassagent.android.data.AppState
import com.glassagent.android.data.PcPlaybook
import com.glassagent.android.data.SkillRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class Pairing(val host: String, val port: Int, val token: String, val pcName: String)

/** Cầu nối WebSocket LAN với GlassAgent Desktop (ws://IP:3777/mobile-bridge). */
object PcBridge {
    var connected by mutableStateOf(false)
    var connecting by mutableStateOf(false)
    var pcName by mutableStateOf("")
    var address by mutableStateOf("")
    var latencyMs by mutableIntStateOf(-1)

    private var socket: WebSocket? = null
    private var pingJob: Job? = null
    private var appCtx: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = Http.client.newBuilder().pingInterval(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build()

    /** Đọc JSON trong mã QR: {"host","port","token","pcName"}. */
    fun parsePairing(json: String): Pairing? {
        return try {
            val o = JSONObject(json.trim())
            val host = o.optString("host", "").trim()
            val port = o.optInt("port", 3777)
            val token = o.optString("token", "")
            if (host.isEmpty() || port !in 1..65535) null
            else Pairing(host, port, token, o.optString("pcName", host))
        } catch (e: Exception) {
            null
        }
    }

    fun frame(type: String, payload: JSONObject): String =
        JSONObject().put("type", type).put("payload", payload).toString()

    fun connect(ctx: Context, qrJson: String) {
        val p = parsePairing(qrJson)
        if (p == null) {
            AppState.log("PC", "Mã QR không hợp lệ")
            return
        }
        appCtx = ctx.applicationContext
        disconnect()
        AppState.onMain {
            connecting = true
            pcName = p.pcName
            address = "${p.host}:${p.port}"
        }
        AppState.lastPairing.set(qrJson.trim())
        AppState.log("PC", "Đang kết nối ${p.pcName} (${p.host}:${p.port})")
        val req = Request.Builder().url("ws://${p.host}:${p.port}/mobile-bridge").build()
        socket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val m = ctx.resources.displayMetrics
                val hello = JSONObject()
                    .put("token", p.token)
                    .put("deviceName", Build.MODEL)
                    .put("androidVersion", Build.VERSION.RELEASE)
                    .put("screenRatio", m.widthPixels.toDouble() / m.heightPixels.toDouble())
                webSocket.send(frame("auth_hello", hello))
                AppState.onMain {
                    connected = true
                    connecting = false
                }
                AppState.log("PC", "Đã kết nối ${p.pcName}")
                startPing()
                ClipboardSyncManager.start(ctx.applicationContext)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handle(text)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                markDown("Đã ngắt kết nối")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                markDown("Mất kết nối: ${t.message?.take(80)}")
            }
        })
    }

    fun disconnect() {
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
                        // Giữ bật/tắt và thống kê chạy nếu đã có Kĩ Năng cùng id.
                        val old = AppState.skills.firstOrNull { it.id == incoming.id }
                        val s = if (old == null) incoming else incoming.copy(enabled = old.enabled, successRate = old.successRate, runs = old.runs)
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
                    AgentRuntime.startFromPc(ctx, p.optString("prompt", ""), p.optString("skillId", "").ifEmpty { null })
                }
                "file_push" -> AppState.log("PC", "Nhận tệp ${p.optString("name", "")} từ PC")
                else -> {}
            }
        } catch (e: Exception) {
            AppState.log("PC", "Gói tin lỗi: ${e.message?.take(60)}")
        }
    }
}
