package com.glassagent.android

import com.glassagent.android.bridge.FileItem
import com.glassagent.android.bridge.FileState
import com.glassagent.android.bridge.FileTransferHttp
import com.glassagent.android.bridge.MediaSaver
import com.glassagent.android.bridge.PcEndpoint
import com.glassagent.android.bridge.PcRefusedException
import com.glassagent.android.bridge.SaveFailedException
import com.glassagent.android.bridge.displayOrder
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files

/** Chuyển ảnh, video với PC (PC giả bằng MockWebServer). */
class FileTransferTest {
    private lateinit var server: MockWebServer
    private lateinit var ep: PcEndpoint
    private val http = FileTransferHttp(OkHttpClient(), retryDelayMs = 1)
    private val data = ByteArray(700_000) { (it % 251).toByte() }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        ep = PcEndpoint(server.hostName, server.port, "ma-ghep-noi", "may1")
    }

    @After
    fun tearDown() = server.shutdown()

    private fun sha(f: java.io.File): ByteArray = java.security.MessageDigest.getInstance("SHA-256").also { md ->
        f.inputStream().use { ins -> java.security.DigestInputStream(ins, md).copyTo(OutputStream.nullOutputStream()) }
    }.digest()

    /** MockWebServer chỉ trả lời "100 Continue" khi được bảo; PC thật (uvicorn) tự làm việc này. */
    private fun expect() = MockResponse().setSocketPolicy(SocketPolicy.EXPECT_CONTINUE)

    private fun bytes(from: Int = 0) = Buffer().write(data, from, data.size - from)

    @Test
    fun uploadSendsBytesTokenAndName() {
        server.enqueue(expect().setBody("""{"ok":true,"name":"Kỳ nghỉ (1).mp4"}"""))
        var last = 0L
        val saved = http.upload(ep, "id-0001", "Kỳ nghỉ.mp4", "video/mp4", data.size.toLong(), { data.inputStream() }, onProgress = { last = it })
        assertEquals("Kỳ nghỉ (1).mp4", saved)
        assertEquals(data.size.toLong(), last)
        val r = server.takeRequest()
        assertEquals("Kỳ nghỉ.mp4", r.requestUrl!!.queryParameter("name"))
        assertEquals("id-0001", r.requestUrl!!.queryParameter("id"))
        assertEquals("ma-ghep-noi", r.getHeader("X-Glass-Token"))
        assertEquals("may1", r.getHeader("X-Glass-Device"))
        assertArrayEquals(data, r.body.readByteArray())
    }

    @Test
    fun uploadShowsReasonFromPc() {
        server.enqueue(expect().setResponseCode(507).setBody("""{"error":"Ổ đĩa PC không đủ chỗ trống."}"""))
        val e = assertThrows(PcRefusedException::class.java) { http.upload(ep, "id-0001", "a.jpg", "image/jpeg", 3, { "abc".byteInputStream() }) }
        assertEquals("Ổ đĩa PC không đủ chỗ trống.", e.message)
    }

    @Test
    fun oldPcAsksForUpdate() {
        server.enqueue(expect().setResponseCode(404).setBody("""{"detail":"Not Found"}"""))
        val e = assertThrows(PcRefusedException::class.java) { http.upload(ep, "id-0001", "a.jpg", "image/jpeg", 3, { "abc".byteInputStream() }) }
        assertTrue(e.message!!.contains("cập nhật"))
    }

    @Test
    fun downloadResumesAfterDrop() {
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            var n = 0
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                if (n++ == 0) return MockResponse().setBody(bytes()).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
                val from = request.getHeader("Range")!!.removePrefix("bytes=").removeSuffix("-").toInt()
                assertTrue(from > 0)
                return MockResponse().setResponseCode(206).setBody(bytes(from))
            }
        }
        val out = ByteArrayOutputStream()
        http.download(ep, "id-0001", data.size.toLong(), out)
        assertArrayEquals(data, out.toByteArray())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun downloadGivesUpWhenPcIsGone() {
        server.shutdown()
        assertThrows(IOException::class.java) { http.download(ep, "id-0001", 10, ByteArrayOutputStream()) }
    }

    @Test
    fun downloadCanceledByPcIsNotRetried() {
        server.enqueue(MockResponse().setResponseCode(410).setBody("""{"error":"PC đã hủy gửi tệp này."}"""))
        assertThrows(PcRefusedException::class.java) { http.download(ep, "id-0001", 10, ByteArrayOutputStream()) }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun fullStorageIsNotRetried() {
        server.enqueue(MockResponse().setBody(bytes()))
        val full = object : OutputStream() {
            override fun write(b: Int) = throw IOException("ENOSPC")
        }
        assertThrows(SaveFailedException::class.java) { http.download(ep, "id-0001", data.size.toLong(), full) }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun runningFileStaysOnTopOfLongQueue() {
        // Danh sách thêm tệp mới lên đầu, còn hàng đợi chạy tệp cũ nhất trước.
        fun f(id: Int, s: FileState) = FileItem("$id", true, "$id.jpg", "image/jpeg", 1, state = s)
        val items = (500 downTo 4).map { f(it, FileState.WAITING) } + f(3, FileState.RUNNING) + f(2, FileState.ERROR) + f(1, FileState.DONE)
        assertEquals(listOf("3", "2", "4", "5"), displayOrder(items).take(4).map { it.id })
        assertEquals("1", displayOrder(items).last().id)
        assertEquals(items.size, displayOrder(items).size)
    }

    @Test
    fun names() {
        assertEquals("a.jpg", FileTransferHttp.cleanName("../../a.jpg", "image/jpeg"))
        assertEquals("1000012.mp4", FileTransferHttp.cleanName("1000012", "video/mp4"))
        assertEquals("anh.png", FileTransferHttp.cleanName("", "image/png"))
        assertEquals("a_b.png", FileTransferHttp.cleanName("a:b.png", "image/png"))
        val dir = Files.createTempDirectory("glass").toFile()
        java.io.File(dir, "a.jpg").createNewFile()
        assertEquals("a (1).jpg", MediaSaver.uniqueFile(dir, "a.jpg").name)
    }

    /**
     * Chạy với backend PC thật: đặt GLASS_REAL_PC="cổng|mã ghép nối|id tệp PC gửi|đường dẫn tệp gốc".
     * Không đặt biến thì bỏ qua (CI của repo này không có mã nguồn PC).
     */
    @Test
    fun roundTripWithRealPc() {
        val cfg = System.getenv("GLASS_REAL_PC")
        org.junit.Assume.assumeTrue(!cfg.isNullOrBlank())
        val (port, token, id, path) = cfg!!.split("|")
        val pc = PcEndpoint("127.0.0.1", port.toInt(), token)
        val src = java.io.File(path)
        val got = java.io.File.createTempFile("tai", ".bin")
        got.outputStream().use { http.download(pc, id, src.length(), it) }
        assertArrayEquals(sha(src), sha(got))
        http.report(pc, id, "done")
        assertEquals("Từ điện thoại.mp4", http.upload(pc, "dienthoai1", "Từ điện thoại.mp4", "video/mp4", got.length(), { got.inputStream() }))
        // Sai mã: PC phải từ chối trước khi điện thoại đẩy dữ liệu (Expect: 100-continue).
        var pushed = 0L
        val e = assertThrows(PcRefusedException::class.java) {
            http.upload(pc.copy(token = "sai"), "dienthoai2", "a.mp4", "video/mp4", got.length(), { got.inputStream() }, onProgress = { pushed = it })
        }
        assertEquals(401, e.code)
        assertEquals(0L, pushed)
    }
}
