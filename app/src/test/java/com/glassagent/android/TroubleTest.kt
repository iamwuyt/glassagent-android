package com.glassagent.android

import com.glassagent.android.agent.Halted
import com.glassagent.android.agent.RunLog
import com.glassagent.android.agent.RunUi
import com.glassagent.android.ai.AiProblem
import com.glassagent.android.ai.AllProvidersFailedException
import com.glassagent.android.ai.ApiException
import com.glassagent.android.ai.Http
import com.glassagent.android.ai.NoKeyException
import com.glassagent.android.bridge.PinPairing
import com.glassagent.android.bridge.PinnedTls
import com.glassagent.android.data.Msg
import com.glassagent.android.data.PendingProblem
import com.glassagent.android.data.Session
import com.glassagent.android.data.SessionList
import com.glassagent.android.data.SessionStatus
import com.glassagent.android.ui.SessionStatuses
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.UnknownHostException

/** Các tình huống lỗi: nguồn AI, ghép bằng PIN, nhiều phiên, nhật ký. */
class TroubleTest {
    private fun problem(vararg causes: Pair<String, Throwable>) = AiProblem.of(AllProvidersFailedException("", causes.toList()), now = 1_000)

    @Test fun oneProviderOutOfTurns() {
        val p = problem("groq" to ApiException(429, "rate limit", 60.0), "groq" to ApiException(429, "rate limit", 20.0))
        assertEquals(AiProblem.Kind.QUOTA, p.kind)
        assertEquals("Groq đã hết lượt dùng", p.title)
        assertEquals(21_000, p.retryAt)
    }

    @Test fun mixedProblemsNameEachProvider() {
        val p = problem("gemini" to ApiException(401, "bad"), "groq" to ApiException(429, "quota"))
        assertEquals(AiProblem.Kind.QUOTA, p.kind)
        assertEquals("groq", p.provider)
        assertEquals(0, p.retryAt)
        assertTrue(p.body, p.body.endsWith("Gemini sai key."))
    }

    @Test fun networkNoKeyAndPlainErrors() {
        assertEquals(AiProblem.Kind.NETWORK, problem("groq" to UnknownHostException("x"), "gemini" to UnknownHostException("x")).kind)
        assertEquals(AiProblem.Kind.NO_KEY, AiProblem.of(NoKeyException()).kind)
        assertEquals(AiProblem.Kind.BUSY, problem("groq" to ApiException(503, "busy")).kind)
        assertEquals(AiProblem.Kind.OTHER, AiProblem.of(IllegalStateException("x")).kind)
    }

    @Test fun longWaitsAreRead() {
        assertEquals(8048.5, Http.parseRetryAfter(null, "Please try again in 2h14m8.5s. Visit")!!, 0.001)
        assertEquals(90.0, Http.parseRetryAfter(null, "try again in 1m30s")!!, 0.001)
        assertEquals(7.5, Http.parseRetryAfter(null, "try again in 7.5s")!!, 0.001)
        assertEquals(0.25, Http.parseRetryAfter(null, "try again in 250ms")!!, 0.001)
    }

    // ---------- Phiên ----------
    private fun session(id: String, mode: String, title: String, at: Long, pinned: Boolean = false, text: String = "") =
        Session(id, mode, title, pinned, at, listOf(Msg("user", text)))

    private val sessions = listOf(
        session("a", "chat", "Kế hoạch", 3), session("b", "agent", "Gửi báo giá", 1), session("c", "chat", "Đã ghim", 2, pinned = true, text = "nội dung về Đà Lạt"),
    )

    @Test fun waitingSessionComesFirst() {
        val ask = SessionStatus("Chờ bạn duyệt", SessionStatus.Tone.ASK)
        assertEquals(listOf("b", "c", "a"), SessionList.shown(sessions, "", null) { if (it == "b") ask else null }.map { it.id })
        assertEquals(listOf("c", "a", "b"), SessionList.shown(sessions, "", null) { null }.map { it.id })
    }

    @Test fun searchIgnoresAccentsAndReadsMessages() {
        assertEquals(listOf("c"), SessionList.shown(sessions, "da lat", null) { null }.map { it.id })
        assertEquals(listOf("b"), SessionList.shown(sessions, " bao  gui", null) { null }.map { it.id })
        assertEquals(listOf("b"), SessionList.shown(sessions, "", "agent") { null }.map { it.id })
    }

    @Test fun ago() {
        assertEquals("Mới đây", SessionList.ago(10_000, 0))
        assertEquals("14 phút", SessionList.ago(0, 14 * 60_000))
        assertEquals("Hôm qua", SessionList.ago(0, 30 * 3_600_000L))
        assertEquals("3 ngày", SessionList.ago(0, 3 * 86_400_000L))
    }

    @Test fun onlyStatusesThatNeedTheUserAreWritten() {
        val written = SessionStatus.Tone.entries.filter { SessionStatus("", it).needsWords }
        assertEquals(listOf(SessionStatus.Tone.ASK, SessionStatus.Tone.PAUSE, SessionStatus.Tone.BAD), written)
    }

    @Test fun statusFollowsTheRunOfThatSessionOnly() {
        val run = RunUi(running = true, title = "Bước 4/12", approvalText = "Chạm Gửi", sessionId = "b")
        assertEquals("Chờ bạn duyệt · Bước 4/12", SessionStatuses.of("b", run, null, false, null, false)?.text)
        assertNull(SessionStatuses.of("a", run, null, false, null, false))
        assertEquals("Đang trả lời", SessionStatuses.of("a", run, null, true, null, true)?.text)
        assertTrue(SessionStatuses.of("a", RunUi(), Halted("x", sessionId = "a"), false, null, false)!!.ask)
        assertEquals(SessionStatus.Tone.BAD, SessionStatuses.of("a", RunUi(), null, false, PendingProblem(AiProblem.of(NoKeyException())), false)?.tone)
    }

    // ---------- Nhật ký ----------
    @Test fun runLogSurvivesSaving() {
        val run = RunLog.Run("r1", "Gửi lời chào", 1_000, 62_000, "Hoàn tất", sessionId = "s1")
        run.entries.add(RunLog.Entry(2_000, "Bước 1", "Chạm Gửi", false, 300, "Không được duyệt", null, RunLog.Tier.ORANGE, 1, 0.5f, 0.25f))
        val back = RunLog.fromJson(JSONObject(RunLog.toJson(run).toString()))
        assertEquals(run, back)
        assertEquals("1 phút 01 giây", RunLog.duration(back))
        assertEquals("Gửi lời chào\n1 bước, 1 phút 01 giây\nTầng Cam: 1\n1 bước không thành công\nHoàn tất", RunLog.summaryText(back))
    }

    @Test fun oldRunLogStillOpens() {
        val old = JSONObject("""{"id":"r","label":"x","startedAt":1,"endedAt":2,"summary":"","entries":[{"time":1,"step":"s","action":"a","ok":true,"ms":5,"note":""}]}""")
        val e = RunLog.fromJson(old).entries.single()
        assertEquals(RunLog.Tier.GREEN, e.tier)
        assertEquals(1, e.n)
        assertTrue(e.x < 0)
        assertNull(e.thumb)
    }

    // ---------- Ghép bằng PIN ----------
    @Test fun addresses() {
        assertEquals(PinPairing.Address("192.168.1.42", 3777), PinPairing.parseAddress(" 192.168.1.42 "))
        assertEquals(4000, PinPairing.parseAddress("192.168.1.42:4000")?.port)
        assertNull(PinPairing.parseAddress("192.168.1"))
        assertNull(PinPairing.parseAddress("192.168.1.420"))
        assertEquals("192.168.31.5", PinPairing.otherNetwork("192.168.1.42", listOf("192.168.31.5")))
        assertNull(PinPairing.otherNetwork("192.168.1.42", listOf("10.0.0.2", "192.168.1.9")))
        assertNull(PinPairing.otherNetwork("192.168.1.42", emptyList()))
    }

    @Test fun phoneOnAnotherNetworkIsNoticed() {
        val pc = listOf("192.168.1.42", "10.8.0.2")
        assertEquals(PinPairing.Apart("192.168.1.42", "172.20.10.4"), PinPairing.apart(pc, listOf("172.20.10.4")))
        assertEquals("chỉ có 5G", PinPairing.Apart("192.168.1.42", ""), PinPairing.apart(pc, emptyList()))
        assertNull(PinPairing.apart(pc, listOf("192.168.1.9")))
        assertNull("PC có hai card mạng", PinPairing.apart(pc, listOf("10.8.0.9")))
        assertNull(PinPairing.apart(emptyList(), listOf("192.168.1.9")))
    }

    /** PC giả trả [reply] sau khi nhận mã PIN; trả về kết quả ghép và gói điện thoại đã gửi. */
    private fun redeem(reply: (fp: String) -> String): Pair<PinPairing.Result, JSONObject> {
        val cert = HeldCertificate.Builder().commonName("GlassAgent").build()
        var hello = JSONObject()
        val server = MockWebServer().apply {
            useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false)
            enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    hello = JSONObject(text)
                    webSocket.send(reply(PinnedTls.fingerprint(cert.certificate.encoded)))
                }
            }))
        }
        return try {
            server.start()
            runBlocking { PinPairing.redeem(OkHttpClient(), PinPairing.Address(server.hostName, server.port - 2), "482910", "Máy thử", emptyList()) } to hello
        } finally {
            runCatching { server.shutdown() }
        }
    }

    private fun ok(fp: String) = """{"type":"pin_ok","payload":{"host":"192.168.1.42","port":3777,"token":"t","pcName":"PC","tlsPort":3779,"fp":"$fp"}}"""

    @Test fun pinGivesPairing() {
        val (r, hello) = redeem(::ok)
        assertTrue(r is PinPairing.Result.Ok)
        assertEquals("pin_hello", hello.getString("type"))
        assertEquals("482910", hello.getJSONObject("payload").getString("pin"))
    }

    @Test fun pinRefusedShowsPcMessage() {
        val (r, _) = redeem { """{"type":"auth_error","payload":{"message":"Mã PIN không đúng, còn 4 lần."}}""" }
        assertEquals("Mã PIN không đúng, còn 4 lần.", (r as PinPairing.Result.Failed).message)
    }

    @Test fun otherMachineInTheMiddleIsRefused() {
        val (r, _) = redeem { ok("AAAA") }
        assertFalse(r is PinPairing.Result.Ok)
    }

    /** Ghép với backend PC thật: GLASS_REAL_PIN = "địa chỉ:cổng mã PIN". Không đặt biến thì bỏ qua. */
    @Test fun pinWithRealPc() {
        val (at, pin) = System.getenv("GLASS_REAL_PIN")?.split(" ").orEmpty().also { assumeTrue(it.size == 2) }
        fun go(p: String) = runBlocking { PinPairing.redeem(OkHttpClient(), PinPairing.parseAddress(at)!!, p, "Máy thử", emptyList()) }
        val wrong = go(if (pin == "000000") "000001" else "000000")
        assertTrue((wrong as PinPairing.Result.Failed).message, wrong.message.contains("PIN"))
        val r = go(pin)
        assertTrue((r as? PinPairing.Result.Failed)?.message ?: "", r is PinPairing.Result.Ok)
        assertTrue(go(pin) is PinPairing.Result.Failed) // mỗi mã chỉ dùng một lần
    }
}
