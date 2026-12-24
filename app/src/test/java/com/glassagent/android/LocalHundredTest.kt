package com.glassagent.android

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Looper
import android.os.PersistableBundle
import androidx.test.core.app.ApplicationProvider
import com.glassagent.android.agent.local.Clips
import com.glassagent.android.agent.local.LocalActionExecutor
import com.glassagent.android.agent.local.LocalActionRegistry
import com.glassagent.android.agent.local.Choice
import com.glassagent.android.agent.local.LocalAsk
import com.glassagent.android.agent.local.LocalTimers
import com.glassagent.android.agent.local.PickActivity
import com.glassagent.android.agent.local.Undo
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.data.AppState
import com.glassagent.android.overlay.AppForeground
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Các tác vụ của Đợt 5 trên Android giả lập: clipboard, ảnh, hoàn tác, xin phép và lệnh cho máy khác với một PC giả. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LocalHundredTest {
    private val ctx: Application get() = ApplicationProvider.getApplicationContext()
    private val picker = PickActivity.source
    private var pc: MockWebServer? = null

    /** Các gói điện thoại gửi cho PC giả. */
    private val got = CopyOnWriteArrayList<JSONObject>()

    @Before
    fun setUp() {
        LocalTimers.cancel(ctx) { true }
        Undo.clear()
        Clips.forget()
        AppState.clipHistory.set(false)
        AppState.riskOrange.set(true)
        AppState.glassMode.set("light")
        AppForeground.inApp.value = true
        shadowOf(ctx).checkActivities(false)
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).let { shadowOf(it).setNotificationPolicyAccessGranted(true) }
    }

    @After
    fun tearDown() {
        PickActivity.source = picker
        AppForeground.inApp.value = false
        PcBridge.disconnect()
        idle()
        runCatching { pc?.shutdown() } // máy giả đóng chậm không phải lỗi của app
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!ok()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Chờ mãi không thấy: $what")
            idle()
            Thread.sleep(5)
        }
    }

    /** Chạy câu lệnh; [answer] là câu trả lời khi được hỏi, null nghĩa là không được phép hỏi. */
    private fun run(said: String, answer: Boolean? = null): LocalActionExecutor.Outcome {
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

    private fun ok(said: String, answer: Boolean? = null) = run(said, answer).let {
        assertTrue("$said: ${it.text}", it.ok)
        it.text
    }

    private fun copy(text: String) = Clips.manager(ctx).setPrimaryClip(ClipData.newPlainText("web", text))
    private fun copied() = Clips.manager(ctx).primaryClip!!.getItemAt(0).text.toString()

    @Test
    fun clipboardToolsAndUndo() {
        copy("  Xe  A & B \n\n mới ")
        assertTrue(ok("đổi & thành và").contains("Đã đổi & thành và"))
        ok("xóa dòng trống")
        assertEquals("Xe A và B\nmới", copied())
        ok("chuyển thành chữ hoa")
        assertEquals("XE A VÀ B\nMỚI", copied())
        assertTrue(ok("đếm từ").contains("5 từ"))
        // Đếm từ không đổi gì nên không trả lại được, câu sau trả lại việc trước đó.
        assertTrue(ok("hoàn tác").contains("không hoàn tác được"))
        assertEquals("Đã hoàn tác: Đổi chữ hoa, chữ thường.", ok("hoàn tác"))
        assertEquals("Xe A và B\nmới", copied())
        copy("https://a.vn/x?id=1&utm_source=fb")
        ok("xóa mã theo dõi khỏi link")
        assertEquals("https://a.vn/x?id=1", copied())
        ok("mở link vừa copy")
        assertEquals("https://a.vn/x?id=1", shadowOf(ctx).nextStartedActivity.dataString)
    }

    @Test
    fun clipboardIsOnlyReadInFrontOfTheUser() {
        copy("bí mật")
        AppForeground.inApp.value = false
        run("bỏ định dạng").let {
            assertFalse(it.ok)
            assertTrue(it.text.contains("khi GlassAgent đang mở"))
        }
    }

    @Test
    fun historyIsOptInAndSkipsSecrets() {
        copy("một")
        Clips.remember(ctx)
        assertEquals(emptyList<String>(), Clips.items())
        assertTrue(ok("xem lịch sử clipboard").startsWith("Mình bắt đầu nhớ"))
        copy("hai")
        Clips.remember(ctx)
        Clips.manager(ctx).setPrimaryClip(ClipData.newPlainText("app", "mat-khau").apply { description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) } })
        Clips.remember(ctx)
        assertEquals(listOf("hai", "một"), Clips.items())
        assertEquals(emptyList<Pair<String, String>>(), Clips.chips(ctx))
        ok("ghép các đoạn vừa copy")
        assertEquals("một\nhai", copied())
        ok("chép lại mục 3")
        assertEquals("một", copied())
    }

    @Test
    fun copiedChipsDoNotReadTheText() {
        copy("chữ thường")
        val at = Clips.manager(ctx).primaryClipDescription!!.timestamp
        assertEquals("Bỏ định dạng", Clips.chips(ctx, at + 1_000).first().first)
        assertEquals(emptyList<Pair<String, String>>(), Clips.chips(ctx, at + 130_000))
        Clips.chips(ctx, at).forEach { assertNotNull(LocalActionRegistry.router.match(it.second)) }
    }

    @Test
    fun qrCodeCanBeScannedBack() {
        copy("https://vi.dụ/đường?x=1")
        val r = run("tạo mã qr")
        val bmp = BitmapFactory.decodeFile(r.msg.imagePath)
        val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
        val found = com.google.zxing.qrcode.QRCodeReader().decode(
            com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(com.google.zxing.RGBLuminanceSource(bmp.width, bmp.height, px))),
        )
        assertEquals("https://vi.dụ/đường?x=1", found.text)
    }

    private fun photo(name: String, w: Int, h: Int, kind: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG): Uri {
        val f = File(ctx.cacheDir, name)
        f.outputStream().use { out -> Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }.compress(kind, 90, out) }
        return Uri.fromFile(f)
    }

    @Test
    fun photosAreResizedAndBadOnesSkipped() {
        val bad = File(ctx.cacheDir, "hong.jpg").apply { writeText("không phải ảnh") }
        PickActivity.source = { _, _ -> listOf(photo("a.jpg", 2400, 1200), Uri.fromFile(bad)) }
        val t = ok("thu nhỏ ảnh")
        assertTrue(t, t.contains("Đã thu nhỏ 1 ảnh về cạnh dài 1080px") && t.contains("Có 1 ảnh bị hỏng"))
        PickActivity.source = { _, _ -> listOf(photo("b.png", 300, 200, Bitmap.CompressFormat.PNG)) }
        assertTrue(ok("đổi ảnh sang jpg").contains("Đã đổi 1 ảnh sang JPG"))
        PickActivity.source = { _, _ -> listOf(photo("c.jpg", 300, 200), photo("d.jpg", 100, 400)) }
        assertTrue(ok("ghép ảnh thành pdf").contains("Đã ghép 2 ảnh"))
        assertEquals("Đã hoàn tác: Ghép ảnh thành PDF.", ok("hoàn tác"))
        PickActivity.source = { _, _ -> emptyList() }
        assertEquals("Bạn chưa chọn ảnh nào.", run("ghép ảnh thành pdf").text)
    }

    @Test
    fun orangeAsksFirst() {
        assertEquals("Bạn không cho phép nên mình chưa làm gì cả.", run("gọi 0912345678", false).text)
        assertEquals(null, shadowOf(ctx).nextStartedActivity)
        ok("gọi 0912345678", true)
        assertEquals(Intent.ACTION_DIAL, shadowOf(ctx).nextStartedActivity.action)
        // Lưu số không phải là gọi nên không hỏi.
        ok("số ưu tiên là 0987654321")
    }

    /** App đang đóng: câu hỏi hiện thành thông báo có hai nút. */
    @Test
    fun orangeAsksThroughNotificationWhenAppIsClosed() {
        AppForeground.inApp.value = false
        val m = LocalActionRegistry.router.match("gọi 0912345678")!!
        val job = CoroutineScope(Dispatchers.IO).async { LocalActionExecutor.run(ctx, m, "gọi 0912345678", "") }
        val nm = shadowOf(ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
        until("thông báo xin phép") { nm.allNotifications.any { it.actions?.size == 2 } }
        nm.allNotifications.first { it.actions?.size == 2 }.actions.first { it.title == "Không" }.actionIntent.send()
        until("trả lời") { job.isCompleted }
        assertFalse(job.getCompleted()!!.ok)
        assertTrue(nm.allNotifications.none { it.actions?.size == 2 })
    }

    @Test
    fun macroIsUndoneInOneGo() {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val text = ok("nghỉ trưa 20 phút")
        assertTrue(text, text.startsWith("1. Mình gọi bạn dậy sau 20 phút"))
        assertEquals(1, LocalTimers.all(ctx).size)
        assertTrue(am.isStreamMute(AudioManager.STREAM_MUSIC))
        assertEquals("Đã hoàn tác: Nghỉ trưa.", ok("hoàn tác"))
        assertEquals(0, LocalTimers.all(ctx).size)
        assertFalse(am.isStreamMute(AudioManager.STREAM_MUSIC))
        ok("bật chế độ đêm")
        assertEquals("dark", AppState.glassMode.value)
        ok("hoàn tác")
        assertEquals("light", AppState.glassMode.value)
    }

    @Test
    fun cancelledTimerComesBack() {
        ok("nhắc mình uống nước mỗi 45 phút")
        val at = LocalTimers.all(ctx).single().at
        ok("tắt nhắc uống nước")
        ok("hoàn tác")
        assertEquals(at to 2700, LocalTimers.all(ctx).single().let { it.at to it.every })
        assertEquals("Đã hoàn tác: Nhắc uống nước.", ok("hoàn tác"))
        assertEquals(0, LocalTimers.all(ctx).size)
    }

    private fun connect(peers: String) {
        val server = MockWebServer()
        pc = server
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) = Unit
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val o = JSONObject(text)
                    got.add(o)
                    val p = o.getJSONObject("payload")
                    when (o.getString("type")) {
                        "auth_hello" -> {
                            webSocket.send("""{"type":"auth_ok","payload":{"pcName":"PC phòng khách","deviceId":"d1","proto":2}}""")
                            webSocket.send("""{"type":"peer_list","payload":{"self":"d1","peers":[$peers]}}""")
                        }
                        "ping" -> webSocket.send("""{"type":"pong","payload":{"ts":${p.getLong("ts")}}}""")
                        "agent_dispatch" -> if (!o.has("to")) webSocket.send(
                            """{"type":"cmd_status","payload":{"cmdId":"${p.getString("cmdId")}","state":"done","message":"xong"}}""",
                        )
                        "nho" -> webSocket.send(p.toString())
                    }
                }
            })
        }
        server.start()
        AppState.pcAuto.set(true)
        PcBridge.connect(ctx, """{"host":"127.0.0.1","port":${server.port},"token":"ma","pcName":"PC"}""")
        until("nối PC") { PcBridge.connected && PcBridge.peers.isNotEmpty() }
    }

    private val PC = """{"id":"pc","name":"PC phòng khách","platform":"pc","proto":2,"secure":true,"caps":["agent","clipboard","local"]}"""
    private fun phone(id: String, caps: String) = """{"id":"$id","name":"Máy $id","platform":"android","proto":2,"secure":true,"caps":[$caps]}"""

    private fun sent() = got.filter { it.getString("type") == "agent_dispatch" }.map { it.optString("to", "pc") to it.getJSONObject("payload").getString("prompt") }

    @Test
    fun otherDevicesRunShortLocalPhrases() {
        connect(PC + "," + phone("b", "\"agent\",\"clipboard\",\"local\"") + "," + phone("cu", "\"agent\",\"clipboard\""))
        assertTrue(got.first { it.getString("type") == "auth_hello" }.getJSONObject("payload").getJSONArray("caps").toString().contains("\"local\""))
        assertTrue(run("khóa máy tính", false).text.startsWith("Bạn không cho phép"))
        assertEquals(emptyList<Any>(), sent())
        assertEquals("Đã khóa máy tính.", ok("khóa máy tính", true))
        assertEquals("Máy tính đang đổ chuông. Bấm Tắt chuông trên máy tính khi đã tìm thấy.", ok("đổ chuông máy tính"))
        // Máy dùng bản cũ không hiểu cờ local nên không bao giờ được gửi.
        assertTrue(ok("đổ chuông máy kia").contains("trên 1 điện thoại"))
        assertTrue(ok("bật giao diện tối trên mọi máy").contains("Đã nhờ 2 máy khác"))
        until("gói tới PC") { sent().size == 5 }
        assertEquals(
            listOf("pc" to "khóa màn hình", "pc" to "đổ chuông máy này", "b" to "đổ chuông máy này", "pc" to "chuyển giao diện tối", "b" to "chuyển giao diện tối"), sent(),
        )
        assertTrue(got.filter { it.getString("type") == "agent_dispatch" }.all { it.getJSONObject("payload").getBoolean("local") })
        sent().forEach { assertNotNull(it.second, LocalActionRegistry.router.match(it.second)) }
        copy("Xem https://a.vn/b nhé")
        ok("mở trang này trên máy tính")
        ok("gửi clipboard sang máy tính")
        ok("gửi clipboard sang điện thoại")
        until("clipboard") { got.count { it.getString("type") == "clipboard_sync" } >= 2 }
        assertEquals("pc" to "mở https://a.vn/b", sent().last())
        assertTrue(ok("đo độ trễ mạng lan").contains("PC phòng khách"))
    }

    /** Máy khác nhờ: câu có sẵn thì làm, câu lạ thì từ chối chứ không đưa cho AI. */
    @Test
    fun localDispatchNeverReachesAi() {
        connect(PC)
        AppState.lanControl.set(true)
        AppState.acceptAgent.set(true)
        fun ask(id: String, prompt: String) = PcBridge.send("nho", JSONObject().put("type", "agent_dispatch").put("payload", JSONObject().put("cmdId", id).put("prompt", prompt).put("local", true)))
        fun state(id: String) = got.lastOrNull { it.getString("type") == "cmd_status" && it.getJSONObject("payload").getString("cmdId") == id }?.getJSONObject("payload")
        ask("c1", "chuyển giao diện tối")
        until("làm xong") { state("c1")?.getString("state") == "done" }
        assertEquals("dark", AppState.glassMode.value)
        ask("c2", "viết giúp tôi một bài thơ")
        until("từ chối") { state("c2")?.getString("state") == "rejected" }
        ask("c3", "gọi 0912345678")
        until("chờ duyệt") { state("c3")?.getString("state") == "approval" }
        LocalAsk.reply(Choice.NO)
        until("đã từ chối") { state("c3")?.getString("state") == "error" }
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ask("c4", "đổ chuông máy này")
        until("đổ chuông") { state("c4")?.getString("state") == "done" }
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertTrue(nm.activeNotifications.any { it.notification.extras.getString("android.title") == "Máy đang ở đây" })
    }

    @Test
    fun withoutPcItSaysSo() {
        for (s in listOf("khóa máy tính", "mở trang này trên máy tính", "gửi clipboard sang máy tính", "đo độ trễ mạng lan", "bật mic cho máy tính", "gửi ảnh vừa chụp sang máy tính")) {
            copy("https://a.vn")
            run(s).let { assertTrue("$s: ${it.text}", !it.ok && it.text.startsWith("Chưa kết nối với máy tính")) }
        }
        assertTrue(ok("khám sức khỏe máy").contains("RAM đang dùng"))
    }
}
