package com.glassagent.android

import com.glassagent.android.bridge.FileTransferHttp
import com.glassagent.android.bridge.LanLink
import com.glassagent.android.bridge.LinkState
import com.glassagent.android.bridge.Pairing
import com.glassagent.android.bridge.PairingCodec
import com.glassagent.android.bridge.PcEndpoint
import com.glassagent.android.bridge.PcFound
import com.glassagent.android.bridge.Peer
import com.glassagent.android.bridge.PinnedTls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

// Nối với PC thật thì app ghi lại card mạng của PC vào AppState, nên cần app đã khởi tạo.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LanLinkTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).build()
    private val cert = HeldCertificate.Builder().commonName("GlassAgent").build()
    private val fp = PinnedTls.fingerprint(cert.certificate.encoded)
    private val servers = ArrayList<FakePc>()
    private val phones = ArrayList<Phone>()

    @After fun tearDown() {
        phones.forEach { it.link.stop() }
        scope.cancel()
        servers.forEach { runCatching { it.server.shutdown() } }
    }

    /** PC giả: [reply] nhận auth_hello và trả lời. */
    private inner class FakePc(tls: Boolean, private val reply: (WebSocket, Int) -> Unit) {
        val hellos = CopyOnWriteArrayList<JSONObject>()
        val sockets = CopyOnWriteArrayList<WebSocket>()
        val server = MockWebServer().apply {
            if (tls) useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false)
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        sockets.add(webSocket)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val o = JSONObject(text)
                        if (o.getString("type") != "auth_hello") return
                        hellos.add(o.getJSONObject("payload"))
                        reply(webSocket, hellos.size)
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(1000, null)
                    }
                })
            }
            start()
        }

        init {
            servers.add(this)
        }
    }

    private inner class Phone(name: String, platform: String = "android", key: String = "khoa-may-$name", found: List<PcFound> = emptyList(), real: Boolean = false) : LanLink.Listener {
        val states = LinkedBlockingQueue<Pair<LinkState, String>>()
        val frames = LinkedBlockingQueue<JSONObject>()
        val stopped = LinkedBlockingQueue<String>()
        val pairings = LinkedBlockingQueue<String>()

        @Volatile
        var ep: PcEndpoint? = null
        val link = LanLink(
            client, scope,
            {
                JSONObject().put("proto", 2).put("deviceKey", key).put("platform", platform).put("deviceName", name)
                    .put("osVersion", "16").put("caps", org.json.JSONArray(listOf("agent", "skills", "files", "keys", "clipboard")))
            },
            this, if (real) listOf(200) else listOf(50), { found },
        )

        init {
            phones.add(this)
        }

        override fun onState(state: LinkState, message: String) {
            states.add(state to message)
        }

        override fun onConnected(ep: PcEndpoint, pcName: String) {
            this.ep = ep
        }

        override fun onPairing(json: String) {
            pairings.add(json)
        }

        override fun onFrame(text: String) {
            frames.add(JSONObject(text))
        }

        override fun onStopped(message: String) {
            stopped.add(message)
        }

        fun waitFor(state: LinkState): String {
            while (true) {
                val s = states.poll(12, TimeUnit.SECONDS) ?: throw AssertionError("Không thấy trạng thái $state")
                if (s.first == state) return s.second
            }
        }

        fun frame(type: String, ok: (JSONObject) -> Boolean = { true }): JSONObject {
            while (true) {
                val f = frames.poll(8, TimeUnit.SECONDS) ?: throw AssertionError("Không nhận được gói $type")
                if (f.getString("type") == type && ok(f)) return f
            }
        }

        fun send(type: String, payload: JSONObject, to: String? = null) =
            assertTrue(link.send(JSONObject().put("type", type).put("payload", payload).apply { if (to != null) put("to", to) }.toString()))
    }

    private fun authOk(ws: WebSocket, extra: String = "") {
        ws.send("""{"type":"auth_ok","payload":{"pcName":"PC thử","deviceId":"d1","proto":2$extra}}""")
    }

    private fun secure(pc: FakePc, hosts: List<String> = listOf("127.0.0.1")) =
        Pairing(hosts.first(), 1, "ma", "PC", hosts, pc.server.port, fp)

    @Test fun encryptedConnectionDeliversFramesRightAfterAuth() {
        val pc = FakePc(tls = true) { ws, _ ->
            authOk(ws)
            ws.send("""{"type":"peer_list","payload":{"peers":[]}}""")
        }
        val a = Phone("A")
        a.link.start(secure(pc))
        a.waitFor(LinkState.CONNECTED)
        assertNotNull(a.frame("peer_list"))
        assertEquals(PcEndpoint("127.0.0.1", pc.server.port, "ma", "d1", fp), a.ep)
        assertEquals("ma", pc.hellos.single().getString("token"))
    }

    @Test fun wrongCertificateNeverGetsTheToken() {
        val pc = FakePc(tls = true) { ws, _ -> authOk(ws) }
        val plain = FakePc(tls = false) { ws, _ -> authOk(ws) }
        val a = Phone("A")
        a.link.start(secure(pc).copy(port = plain.server.port, fp = "Mxl0t6PBS2HtyDw2T9Ma0KhFbGJseEpVQuB54JrZcuY"))
        a.waitFor(LinkState.RETRYING)
        assertEquals(0, pc.hellos.size)
        assertEquals("không được lùi về kết nối không mã hóa", 0, plain.server.requestCount)
    }

    @Test fun oldQrUpgradesToEncryption() {
        val tls = FakePc(tls = true) { ws, _ -> authOk(ws) }
        val plain = FakePc(tls = false) { ws, _ -> authOk(ws, ""","tlsPort":${tls.server.port},"fp":"$fp"""") }
        val a = Phone("A")
        a.link.start(Pairing("127.0.0.1", plain.server.port, "ma", "PC"))
        a.waitFor(LinkState.CONNECTED)
        assertTrue(a.ep!!.secure)
        assertEquals(1, plain.hellos.size)
        assertEquals(fp, PairingCodec.parse(a.pairings.poll(5, TimeUnit.SECONDS)!!)!!.fp)
    }

    @Test fun reconnectsAfterDropAndFindsNewAddress() {
        val pc = FakePc(tls = true) { ws, n -> if (n == 1) ws.close(1001, "restart") else authOk(ws) }
        // IP trong mã đã cũ, chỉ tìm được PC qua UDP.
        val a = Phone("A", found = listOf(PcFound(3777, listOf("127.0.0.1"), pc.server.port)))
        a.link.start(Pairing("127.0.0.1", 1, "ma", "PC", listOf("127.0.0.1"), 1, fp))
        a.waitFor(LinkState.RETRYING)
        a.waitFor(LinkState.CONNECTED)
        assertEquals(pc.server.port, PairingCodec.parse(a.pairings.poll(5, TimeUnit.SECONDS)!!)!!.tlsPort)
        pc.sockets.last().close(1001, "restart")
        a.waitFor(LinkState.RETRYING)
        a.waitFor(LinkState.CONNECTED)
        assertEquals(3, pc.hellos.size)
    }

    @Test fun stopsForGoodWhenReplacedOrRefusedOrTurnedOff() {
        val replaced = FakePc(tls = true) { ws, _ -> authOk(ws); ws.close(4409, "replaced") }
        val refused = FakePc(tls = true) { ws, _ ->
            ws.send("""{"type":"auth_error","payload":{"message":"Sai mã"}}""")
            ws.close(4401, "auth")
        }
        val good = FakePc(tls = true) { ws, _ -> authOk(ws) }
        val a = Phone("A")
        val b = Phone("B")
        val c = Phone("C")
        a.link.start(secure(replaced))
        b.link.start(secure(refused))
        c.link.start(secure(good))
        assertNotNull(a.stopped.poll(8, TimeUnit.SECONDS))
        assertEquals("Sai mã", b.stopped.poll(8, TimeUnit.SECONDS))
        c.waitFor(LinkState.CONNECTED)
        c.link.stop()
        c.waitFor(LinkState.OFF)
        Thread.sleep(400)
        assertEquals(listOf(1, 1, 1), listOf(replaced, refused, good).map { it.hellos.size })
        assertTrue(c.states.isEmpty())
    }

    /**
     * Nối chéo với backend PC thật: đặt GLASS_REAL_LINK bằng nội dung mã QR của PC đang chạy.
     * Không đặt biến thì bỏ qua (CI của repo này không có mã nguồn PC).
     */
    @Test fun crossDeviceWithRealPc() {
        val qr = System.getenv("GLASS_REAL_LINK")
        assumeTrue(!qr.isNullOrBlank())
        val full = PairingCodec.parse(qr!!)!!.first("127.0.0.1")
        val a = Phone("Android A", real = true)
        val b = Phone("Android B", real = true)
        val i = Phone("iPhone", platform = "ios", real = true)
        a.link.start(full)
        b.link.start(full.copy(fp = "", tlsPort = 0)) // mã QR cũ, phải tự nâng lên mã hóa
        i.link.start(full)
        listOf(a, b, i).forEach { it.waitFor(LinkState.CONNECTED) }
        assertTrue(listOf(a, b, i).all { it.ep!!.secure })
        // Mỗi máy thấy PC và hai máy còn lại.
        listOf(a, b, i).forEach { p -> p.frame("peer_list") { Peer.parse(it.getJSONObject("payload")).size == 3 } }
        val idA = a.ep!!.deviceId
        val idB = b.ep!!.deviceId
        val idI = i.ep!!.deviceId

        // iPhone ra lệnh cho Android, nhận kết quả.
        i.send("agent_dispatch", JSONObject().put("cmdId", "c1").put("prompt", "mở YouTube"), idA)
        val got = a.frame("agent_dispatch")
        assertEquals(idI, got.getString("from"))
        assertEquals("mở YouTube", got.getJSONObject("payload").getString("prompt"))
        a.send("cmd_status", JSONObject().put("cmdId", "c1").put("state", "done").put("message", "Đã mở"), idI)
        assertEquals(idA, i.frame("cmd_status").getString("from"))

        // Android ra lệnh cho PC bằng gói cũ có cmdId: PC tự chạy Agent và báo xong.
        a.send("remote_voice_cmd", JSONObject().put("cmdId", "c2").put("transcript", "xin chào").put("target", "agent"))
        a.frame("cmd_status") { it.getJSONObject("payload").let { p -> p.getString("cmdId") == "c2" && p.getString("state") in setOf("done", "error") } }

        // Lấy key giữa hai điện thoại.
        b.send("key_sync_request", JSONObject(), idA)
        assertEquals(idB, a.frame("key_sync_request").getString("from"))
        a.send("key_sync", JSONObject().put("keys", org.json.JSONArray()), idB)
        assertEquals(idA, b.frame("key_sync").getString("from"))

        // Một ảnh gửi cho mọi máy, tải lên đúng một lần, qua đường mã hóa.
        val http = FileTransferHttp(client)
        val data = ByteArray(300_000) { (it * 7).toByte() }
        val fileId = "anh" + System.currentTimeMillis()
        http.upload(a.ep!!, fileId, "a.jpg", "image/jpeg", data.size.toLong(), { data.inputStream() }, to = "$idB,$idI")
        for (p in listOf(b, i)) {
            val push = p.frame("file_push")
            assertEquals("Android A", push.getString("fromName"))
            val out = ByteArrayOutputStream()
            val id = push.getJSONObject("payload").getString("id")
            http.download(p.ep!!, id, data.size.toLong(), out)
            assertArrayEquals(data, out.toByteArray())
            http.report(p.ep!!, id, "done")
        }
        val names = List(2) { a.frame("file_status").getJSONObject("payload").also { assertEquals("done", it.getString("state")) }.getString("toName") }
        assertEquals(setOf("Android B", "iPhone"), names.toSet())

        // iPhone ra nền: lệnh gửi tới báo ngoại tuyến; kết quả đến lúc vắng mặt được gửi lại khi nối lại.
        i.send("agent_dispatch", JSONObject().put("cmdId", "c3").put("prompt", "việc dài"), idB)
        b.frame("agent_dispatch")
        i.link.stop()
        b.frame("peer_list") { Peer.parse(it.getJSONObject("payload")).none { p -> p.id == idI } }
        b.send("agent_dispatch", JSONObject().put("cmdId", "c4").put("prompt", "x"), idI)
        assertEquals("offline", b.frame("route_error").getJSONObject("payload").getString("code"))
        b.send("cmd_status", JSONObject().put("cmdId", "c3").put("state", "done").put("message", "xong"), idI)
        i.frames.clear()
        i.link.start(full)
        assertEquals("xong", i.frame("cmd_status") { it.getJSONObject("payload").getString("cmdId") == "c3" }.getJSONObject("payload").getString("message"))
        assertEquals("deviceId giữ nguyên khi nối lại", idI, i.ep!!.deviceId)
    }
}
