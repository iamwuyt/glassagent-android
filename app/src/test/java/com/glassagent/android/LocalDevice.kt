package com.glassagent.android

import android.app.Application
import android.content.ClipData
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.glassagent.android.agent.local.Clips
import com.glassagent.android.agent.local.LocalActionExecutor
import com.glassagent.android.agent.local.LocalActionRegistry
import com.glassagent.android.agent.local.Choice
import com.glassagent.android.agent.local.LocalAsk
import com.glassagent.android.agent.local.LocalTimers
import com.glassagent.android.agent.local.PickActivity
import com.glassagent.android.agent.local.Undo
import com.glassagent.android.agent.local.siteUrl
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.data.AppState
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.ui.lumi.Calm
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Android giả lập cho các bài kiểm tác vụ tại máy: nói một câu, trả lời câu xin phép, chọn tệp, và một máy tính giả. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class LocalDevice {
    protected val ctx: Application get() = ApplicationProvider.getApplicationContext()
    private val picker = PickActivity.source
    private val web = siteUrl
    private var pc: MockWebServer? = null
    protected val got = CopyOnWriteArrayList<JSONObject>()

    @Before
    fun setUp() {
        LocalTimers.cancel(ctx) { true }
        Undo.clear()
        Clips.forget()
        AppState.habits.clear()
        Calm.view = null
        File(ctx.filesDir, "so-tay.json").delete()
        AppState.riskOrange.set(true)
        AppState.soundOn.set(true)
        AppForeground.inApp.value = true
        shadowOf(ctx).checkActivities(false)
    }

    @After
    fun tearDown() {
        PickActivity.source = picker
        siteUrl = web
        AppForeground.inApp.value = false
        PcBridge.disconnect()
        idle()
        runCatching { pc?.shutdown() }
    }

    protected fun idle() = shadowOf(Looper.getMainLooper()).idle()

    protected fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!ok()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Chờ mãi không thấy: $what")
            idle()
            Thread.sleep(5)
        }
    }

    protected fun run(said: String, answer: Boolean? = null): LocalActionExecutor.Outcome {
        val m = LocalActionRegistry.router.match(said)
        assertNotNull(said, m)
        val job = CoroutineScope(Dispatchers.IO).async { LocalActionExecutor.run(ctx, m!!, said, "s1") }
        until(said) {
            LocalAsk.now?.text?.let {
                if (answer == null) throw AssertionError("$said: hỏi ngoài ý muốn: $it")
                LocalAsk.reply(if (answer) Choice.RUN else Choice.NO)
            }
            job.isCompleted
        }
        return job.getCompleted()!!
    }

    protected fun ok(said: String, answer: Boolean? = null) = run(said, answer).let {
        assertTrue("$said: ${it.text}", it.ok)
        it.text
    }

    protected fun no(said: String) = run(said).let {
        assertFalse("$said: ${it.text}", it.ok)
        it.text
    }

    protected fun has(text: String, vararg parts: String) = parts.forEach { assertTrue("$text | thiếu: $it", it in text) }
    protected fun copy(text: String) = Clips.manager(ctx).setPrimaryClip(ClipData.newPlainText("web", text))
    protected fun copied() = Clips.manager(ctx).primaryClip!!.getItemAt(0).text.toString()

    /** Trình chọn trả về bản chép mới mỗi lần, vì tệp tạm được xóa ngay khi dùng xong. */
    protected fun pick(vararg files: File) {
        val kept = files.map { it.name to it.readBytes() }
        PickActivity.source = { _, _ ->
            kept.mapIndexed { i, (name, raw) -> Uri.fromFile(File(File(ctx.cacheDir, "chon$i").apply { mkdirs() }, name).apply { writeBytes(raw) }) }
        }
    }

    protected fun picture(w: Int, h: Int, draw: (Canvas) -> Unit) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { draw(Canvas(it).apply { drawColor(Color.WHITE) }) }

    protected fun jpeg() = ByteArrayOutputStream().also { picture(60, 40) { }.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()

    protected fun connect() {
        val server = MockWebServer()
        pc = server
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) = Unit
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val o = JSONObject(text)
                    got.add(o)
                    val p = o.getJSONObject("payload")
                    fun status(state: String, more: String = "") = webSocket.send("""{"type":"cmd_status","payload":{"cmdId":"${p.getString("cmdId")}","state":"$state","message":"xong"$more}}""")
                    when (o.getString("type")) {
                        "auth_hello" -> {
                            webSocket.send("""{"type":"auth_ok","payload":{"pcName":"PC phòng khách","deviceId":"d1","proto":2}}""")
                            webSocket.send("""{"type":"peer_list","payload":{"self":"d1","peers":[{"id":"pc","name":"PC phòng khách","platform":"pc","proto":2,"secure":true,"caps":["agent","local"]}]}}""")
                        }
                        "ping" -> webSocket.send("""{"type":"pong","payload":{"ts":${p.getLong("ts")}}}""")
                        "agent_dispatch" -> when {
                            p.getString("prompt").startsWith("tắt máy") -> status("approval", ""","ask":"a1"""")
                            "chụp" in p.getString("prompt") -> status("done", ""","image":"${Base64.encodeToString(jpeg(), Base64.NO_WRAP)}"""")
                            else -> status("done")
                        }
                        "cmd_control" -> status("done")
                    }
                }
            })
        }
        server.start()
        AppState.pcAuto.set(true)
        PcBridge.connect(ctx, """{"host":"127.0.0.1","port":${server.port},"token":"ma","pcName":"PC"}""")
        until("nối PC") { PcBridge.connected && PcBridge.peers.isNotEmpty() }
    }

    protected fun sent() = got.filter { it.getString("type") == "agent_dispatch" }.map { it.getJSONObject("payload").getString("prompt") }
}
