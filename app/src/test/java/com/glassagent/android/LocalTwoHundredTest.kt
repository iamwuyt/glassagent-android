package com.glassagent.android

import android.app.Application
import android.content.ClipData
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Looper
import android.provider.Settings
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.glassagent.android.agent.RunLog
import com.glassagent.android.agent.local.Clips
import com.glassagent.android.agent.local.DayBook
import com.glassagent.android.agent.local.Edits
import com.glassagent.android.agent.local.LocalActionExecutor
import com.glassagent.android.agent.local.LocalActionRegistry
import com.glassagent.android.agent.local.LocalAsk
import com.glassagent.android.agent.local.LocalTimers
import com.glassagent.android.agent.local.PickActivity
import com.glassagent.android.agent.local.Stitch
import com.glassagent.android.agent.local.Undo
import com.glassagent.android.agent.local.backupJson
import com.glassagent.android.agent.local.password
import com.glassagent.android.agent.local.readSkills
import com.glassagent.android.agent.local.siteUrl
import com.glassagent.android.agent.local.smaller
import com.glassagent.android.agent.local.spot
import com.glassagent.android.agent.local.workdays
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.data.AppState
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.overlay.MiniBarService
import com.glassagent.android.sound.Tones
import com.glassagent.android.ui.lumi.Calm
import com.glassagent.android.ui.lumi.CalmView
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.shadows.ShadowSettings
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/** Các tác vụ của Đợt 6 trên Android giả lập. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LocalTwoHundredTest {
    private val ctx: Application get() = ApplicationProvider.getApplicationContext()
    private val picker = PickActivity.source
    private val web = siteUrl
    private var pc: MockWebServer? = null
    private val got = CopyOnWriteArrayList<JSONObject>()

    @Before
    fun setUp() {
        LocalTimers.cancel(ctx) { true }
        Undo.clear()
        Clips.forget()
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

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!ok()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Chờ mãi không thấy: $what")
            idle()
            Thread.sleep(5)
        }
    }

    private fun run(said: String, answer: Boolean? = null): LocalActionExecutor.Outcome {
        val m = LocalActionRegistry.router.match(said)
        assertNotNull(said, m)
        val job = CoroutineScope(Dispatchers.IO).async { LocalActionExecutor.run(ctx, m!!, said, "s1") }
        until(said) {
            LocalAsk.text?.let {
                if (answer == null) throw AssertionError("$said: hỏi ngoài ý muốn: $it")
                LocalAsk.reply(answer)
            }
            job.isCompleted
        }
        return job.getCompleted()!!
    }

    private fun ok(said: String, answer: Boolean? = null) = run(said, answer).let {
        assertTrue("$said: ${it.text}", it.ok)
        it.text
    }

    private fun no(said: String) = run(said).let {
        assertFalse("$said: ${it.text}", it.ok)
        it.text
    }

    private fun has(text: String, vararg parts: String) = parts.forEach { assertTrue("$text | thiếu: $it", it in text) }
    private fun copy(text: String) = Clips.manager(ctx).setPrimaryClip(ClipData.newPlainText("web", text))
    private fun copied() = Clips.manager(ctx).primaryClip!!.getItemAt(0).text.toString()

    /** Trình chọn trả về bản chép mới mỗi lần, vì tệp tạm được xóa ngay khi dùng xong. */
    private fun pick(vararg files: File) {
        val kept = files.map { it.name to it.readBytes() }
        PickActivity.source = { _, _ ->
            kept.mapIndexed { i, (name, raw) -> Uri.fromFile(File(File(ctx.cacheDir, "chon$i").apply { mkdirs() }, name).apply { writeBytes(raw) }) }
        }
    }

    private fun pdf(name: String, pages: Int) = File(ctx.cacheDir, name).also { f ->
        PDDocument().use { d ->
            repeat(pages) { d.addPage(PDPage(PDRectangle.A4)) }
            d.documentInformation.title = "Bảng giá"
            d.save(f)
        }
    }

    @Test
    fun pdfTools() {
        pick(pdf("b10.pdf", 1), pdf("b2.pdf", 2))
        has(ok("gộp file pdf"), "Đã gộp 2 tệp", "3 trang")
        pick(pdf("b.pdf", 3))
        has(ok("tách trang 2 đến 3 của pdf"), "Đã tách 2 trang", "b trang 2-3.pdf")
        has(ok("tách từng trang pdf"), "Đã tách 3 trang", ".zip")
        has(no("tách trang 9 của pdf"), "Tệp này có 3 trang")
        has(ok("xoay trang pdf"), "đã xoay")
        has(ok("xem thông tin pdf"), "có 3 trang, khổ 21 x 29,7 cm", "Tiêu đề: Bảng giá.")
        pick(File(ctx.cacheDir, "giả.pdf").apply { writeText("không phải") })
        has(no("xem thông tin pdf"), "không phải tệp PDF")
    }

    @Test
    fun textAndCodeTools() {
        copy("cam\nẤm\nam\ncam")
        ok("sắp xếp danh sách từ a đến z")
        assertEquals("am\nẤm\ncam\ncam", copied())
        copy("""{"b":1.0,"a":[1,2]}""")
        ok("định dạng json")
        assertTrue(copied(), copied().lines().size > 3 && "1.0" in copied())
        copy("{hỏng")
        has(no("định dạng json"), "không phải JSON")
        has(ok("tạo uuid"), copied())
        assertEquals(36, copied().length)
        copy("Xin chào")
        ok("mã hóa base64")
        assertEquals("WGluIGNow6Bv", copied())
        ok("giải mã base64")
        assertEquals("Xin chào", copied())
        val table = File(ctx.cacheDir, "khach.csv").apply { writeText("ten,sdt\nAn,1\nAn,1\nBình,2\n") }
        pick(table)
        has(ok("lọc trùng trong file csv"), "Đã bỏ 1 dòng trùng", "khach đã lọc.csv")
    }

    private fun picture(w: Int, h: Int, draw: (Canvas) -> Unit) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { draw(Canvas(it).apply { drawColor(Color.WHITE) }) }

    @Test
    fun photoEdits() {
        val p = Paint().apply { color = Color.RED }
        val src = picture(400, 200) { it.drawRect(0f, 0f, 100f, 100f, p) }
        assertEquals(200 to 400, Edits.turn(src, "90").let { it.width to it.height })
        assertEquals(Color.RED, Edits.turn(src, "flip").getPixel(390, 10))
        assertEquals(200 to 200, Edits.middle(src, 1, 1).let { it.width to it.height })
        assertEquals(112 to 200, Edits.middle(src, 9, 16).let { it.width to it.height })
        Edits.gray(src).getPixel(10, 10).let { assertTrue(abs(Color.red(it) - Color.blue(it)) < 3) }
        val lines = picture(400, 200) { c -> for (x in 0 until 400 step 4) c.drawRect(x.toFloat(), 0f, x + 2f, 200f, Paint().apply { color = Color.BLACK }) }
        val hidden = Edits.hide(lines, "tr")
        for (x in 215..385) assertTrue("còn đọc được ở $x", Color.red(hidden.getPixel(x, 20)) in 90..165)
        assertEquals(lines.getPixel(10, 20), hidden.getPixel(10, 20))
        assertEquals(1200 * 2 + 48, Edits.grid(List(4) { src }).width)

        val f = File(ctx.cacheDir, "xe.jpg").apply { outputStream().use { src.compress(Bitmap.CompressFormat.JPEG, 95, it) } }
        pick(f)
        has(ok("xoay ảnh sang phải"), "xoay 90° sang phải 1 ảnh")
        has(ok("cắt ảnh vuông"), "1:1")
        has(ok("làm mờ góc trên bên phải ảnh"), "Đã che góc trên bên phải của 1 ảnh")
        has(ok("chuyển ảnh sang đen trắng"), "đen trắng")
        has(no("ghép 4 ảnh thành lưới"), "đúng 4 ảnh")
        pick(f, f, f, f)
        has(ok("ghép 4 ảnh thành lưới"), "Đã ghép 4 ảnh")
        assertEquals("Đã hoàn tác: Ghép ảnh lưới.", ok("hoàn tác"))
    }

    /** Ba lần chụp của một trang dài có thanh đầu và thanh chân đứng yên ghép lại đúng như trang thật. */
    @Test
    fun longShotIsStitchedExactly() {
        val long = Bitmap.createBitmap(200, 1500, Bitmap.Config.ARGB_8888)
        val dice = java.util.Random(7)
        for (y in 0 until 1500) for (x in 0 until 200 step 5) {
            val c = Color.rgb(dice.nextInt(256), dice.nextInt(256), dice.nextInt(256))
            for (k in 0 until 5) long.setPixel(x + k, y, c)
        }
        fun screen(at: Int) = Bitmap.createBitmap(200, 600, Bitmap.Config.ARGB_8888).also { b ->
            val c = Canvas(b)
            c.drawBitmap(long, 0f, 50f - at, null)
            c.drawRect(0f, 0f, 200f, 50f, Paint().apply { color = Color.BLUE })
            c.drawRect(0f, 560f, 200f, 600f, Paint().apply { color = Color.GREEN })
        }
        val shots = listOf(0, 300, 517).map(::screen)
        val joins = shots.zipWithNext { a, b -> Stitch.join(a, b)!! }
        assertEquals(listOf(300, 217), joins.map { it.shift })
        val out = Stitch.tall(shots, joins)
        assertEquals(600 + 517, out.height)
        for (y in 50 until 1077) assertEquals("dòng $y", long.getPixel(102, y - 50), out.getPixel(102, y))
        assertEquals(Color.GREEN, out.getPixel(102, 1100))
        assertNull(Stitch.join(shots[0], picture(200, 600) { it.drawColor(Color.MAGENTA) }))
    }

    @Test
    fun videoNumbers() {
        assertEquals(listOf("0:05", "1:05,5", "10:00"), listOf(5.0, 65.5, 600.0).map(::spot))
        assertEquals(1280 to 720, smaller(1920, 1080))
        assertEquals(720 to 1280, smaller(2160, 3840))
        assertNull(smaller(640, 480))
        PickActivity.source = { _, _ -> emptyList() }
        assertFalse(run("nén video").ok)
    }

    @Test
    fun passwordsAreStrongAndSecret() {
        val all = List(50) { password() }
        assertEquals(50, all.toSet().size)
        for (p in all) assertTrue(p, p.length == 16 && p.any(Char::isLowerCase) && p.any(Char::isUpperCase) && p.any(Char::isDigit) && p.any { !it.isLetterOrDigit() })
        val said = ok("tạo mật khẩu mạnh")
        assertFalse(said, copied() in said)
        assertTrue(Clips.secret(Clips.manager(ctx).primaryClipDescription!!))
        assertFalse(RunLog.list(ctx).any { copied() in RunLog.export(RunLog.load(ctx, it.id)!!) })
    }

    @Test
    fun websiteCheck() {
        val site = MockWebServer().apply { start() }
        siteUrl = { site.url("/").toString() }
        site.enqueue(MockResponse())
        has(ok("kiểm tra trang xedienvishiko.com còn sống không"), "xedienvishiko.com")
        repeat(2) { site.enqueue(MockResponse().setResponseCode(503)) }
        assertTrue("503" in run("kiểm tra trang xedienvishiko.com còn sống không").text)
        site.shutdown()
        assertFalse(run("kiểm tra trang xedienvishiko.com còn sống không").ok)
    }

    @Test
    fun dayBook() {
        has(ok("uống một cốc nước"), "1 cốc")
        has(ok("uống một cốc nước"), "2 cốc")
        ok("hoàn tác")
        has(ok("hôm nay uống mấy cốc nước rồi"), "1 cốc")
        has(ok("ghi chi 50k ăn trưa"), "ăn trưa: 50.000đ", "Hôm nay đã chi 50.000đ")
        has(ok("ghi chi 1tr2 sửa xe"), "1.250.000đ")
        has(ok("tháng này tiêu bao nhiêu"), "1.250.000đ")
        has(ok("thêm sữa, bánh mì vào danh sách mua"), "2 món")
        has(ok("đã mua sữa"), "Còn 1 món")
        has(ok("xem danh sách mua"), "1. bánh mì")
        ok("ghi nháp quay video xe rùa")
        has(ok("xem hộp nháp"), "quay video xe rùa")
        has(ok("chia tiền 500k cho 3 người"), "mỗi người", "167.000đ")
        assertEquals(setOf("water", "spent", "buy", "drafts"), DayBook.read(ctx).keys().asSequence().toSet())
        // Tháng 12/2026: từ thứ Tư 23 tới thứ Năm 31 còn 7 ngày làm việc.
        has(workdays(LocalDate.of(2026, 12, 23)), "còn 7 ngày", "tính cả hôm nay")
    }

    @Test
    fun focusTimeAddsUp() {
        has(ok("hôm nay tập trung được bao lâu"), "chưa có phiên tập trung nào")
        ok("tập trung 25 phút")
        val t = LocalTimers.all(ctx).single { it.kind == "focus" }
        assertTrue(LocalTimers.focusSeconds(ctx) < 60)
        LocalTimers.ring(ctx, t.id)
        has(ok("hôm nay tập trung được bao lâu"), "25 phút")
    }

    @Test
    fun calmScreens() {
        ok("đồng hồ toàn màn hình")
        assertEquals(CalmView.Clock, Calm.view)
        ok("bài tập thở")
        assertEquals(CalmView.Breathe, Calm.view)
        val said = ok("tập 30 giây nghỉ 15 giây 2 hiệp")
        has(said, "2 hiệp", "1 phút 15 giây")
        assertEquals(CalmView.Workout(30, 15, 2), Calm.view)
        ok("dừng bài tập")
        assertNull(Calm.view)

        fun breath(s: Double) = Calm.breathAt(s)!!.let { "${it.round} ${it.label} ${it.left}" }
        assertEquals(
            listOf("1 Hít vào 4", "1 Hít vào 1", "1 Giữ hơi 7", "1 Giữ hơi 1", "1 Thở ra 8", "1 Thở ra 1", "2 Hít vào 4", "3 Thở ra 1"),
            listOf(0.0, 3.9, 4.0, 10.9, 11.0, 18.9, 19.0, 56.9).map(::breath),
        )
        assertNull(Calm.breathAt(57.0))
        val plan = CalmView.Workout(30, 15, 2)
        fun at(s: Double) = Calm.workoutAt(s, plan)?.let { "${it.kind} ${it.round} ${it.left}" }
        assertEquals("ready 1 5", at(0.0))
        assertEquals(listOf("work 1 30", "work 1 1", "rest 1 15", "work 2 30", "work 2 1", null), listOf(0.0, 29.5, 30.0, 45.0, 74.9, 75.0).map { at(5 + it) })
    }

    @Test
    fun ambientLoopHasNoClick() {
        for (kind in listOf("rain", "white")) {
            val s = Tones.noise(kind)
            val inside = s.toList().windowed(2, 997).maxOf { (a, b) -> abs(a - b) }
            assertTrue(kind, abs(s.last() - s.first()) <= inside * 2 + 1)
            assertTrue(kind, s.maxOf { abs(it.toInt()) } in 2_000..32_000)
        }
    }

    @Test
    fun phoneSettings() {
        has(ok("tăng cỡ chữ"), "115%")
        ok("hoàn tác")
        assertEquals(1f, Settings.System.getFloat(ctx.contentResolver, Settings.System.FONT_SCALE, 1f))
        ok("mở cài đặt pin")
        assertNotNull(shadowOf(ctx).nextStartedActivity)
        val before = AppState.theme.value
        ok("đổi hình nền trắng")
        assertEquals("white", AppState.theme.value)
        ok("hoàn tác")
        assertEquals(before, AppState.theme.value)
    }

    @Test
    fun managingTheApp() {
        ok("tắt âm thanh lumi")
        assertFalse(AppState.soundOn.value)
        ok("hoàn tác")
        assertTrue(AppState.soundOn.value)
        ok("đổi âm thanh giọt nước")
        assertEquals("water", AppState.soundTimbre.value)
        ok("đổi biểu cảm lumi")
        ShadowEnvironment.addExternalDir("the")
        has(ok("kiểm tra toàn bộ quyền hệ thống"), "Chưa: Dịch vụ Trợ năng")
        ShadowSettings.setCanDrawOverlays(true)
        ok("bật mini bar")
        assertTrue(MiniBarService.pinned)
        ok("mở rộng mini bar")
        assertFalse(MiniBarService.pinned)
    }

    @Test
    fun backupHasNoSecretsAndComesBack() {
        val json = JSONObject(backupJson())
        assertEquals(setOf("app", "schema", "exportedAt", "settings", "skills", "memories", "schedules"), json.keys().asSequence().toSet())
        json.getJSONObject("settings").keys().forEach { assertFalse(it, Regex("key|token|pin|pc", RegexOption.IGNORE_CASE).containsMatchIn(it)) }
        has(ok("sao lưu cài đặt"), "Tệp không có API key")

        val file = File(ctx.cacheDir, "quy-trinh.json").apply { writeText("""{"playbooks":[{"title":"Đăng bài nhóm xe","steps":["Mở Facebook","Chọn nhóm"]},{"title":"đăng bài nhóm XE","steps":["x"]},{"title":"Trống"}]}""") }
        assertEquals(listOf("Mở Facebook", "Chọn nhóm"), readSkills(file.readText())[0].guide)
        pick(file)
        has(ok("nhập quy trình"), "Đã nhập 1 quy trình: Đăng bài nhóm xe.", "Bỏ qua 1 quy trình trùng tên")
        idle()
        assertTrue(AppState.skills.any { it.name == "Đăng bài nhóm xe" })
        has(ok("nhập quy trình"), "đều có rồi")
        pick(file.apply { writeText("không phải json") })
        has(no("nhập quy trình"), "không phải tệp quy trình")
        ok("hoàn tác") // lượt nhập thứ hai không đổi gì
        has(ok("hoàn tác"), "Nhập quy trình")
        idle()
        assertFalse(AppState.skills.any { it.name == "Đăng bài nhóm xe" })
        has(ok("xuất nhật ký"), "dòng nhật ký")
    }

    private fun jpeg() = ByteArrayOutputStream().also { picture(60, 40) { }.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()

    private fun connect() {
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

    private fun sent() = got.filter { it.getString("type") == "agent_dispatch" }.map { it.getJSONObject("payload").getString("prompt") }

    /** Mỗi câu gửi đi đều phải là câu bộ lệnh tại máy hiểu và khớp đúng câu PC mong. */
    @Test
    fun thePhoneDrivesThePc() {
        connect()
        for (s in listOf("tạm dừng nhạc trên máy tính", "tăng âm lượng máy tính", "đặt âm lượng máy tính 30%", "tắt tiếng máy tính", "tắt màn hình máy tính", "mở dự án web trên máy tính", "slide tiếp theo", "tắt micro máy tính", "tạm dừng agent máy tính", "khám máy tính")) ok(s)
        assertEquals(
            listOf("tạm dừng nhạc", "tăng âm lượng", "đặt âm lượng 30%", "tắt tiếng", "tắt màn hình", "mở dự án web", "slide tiếp theo", "tắt micro", "tạm dừng agent", "khám máy tính"), sent(),
        )
        assertTrue(got.filter { it.getString("type") == "agent_dispatch" }.all { it.getJSONObject("payload").getBoolean("local") })
        val shot = run("xem màn hình máy tính")
        assertTrue(shot.text, shot.ok)
        assertEquals(60, BitmapFactory.decodeFile(shot.msg.imagePath).width)
    }

    /** Hẹn tắt máy hỏi đúng một lần, ngay trên điện thoại; từ chối thì không gửi gì sang máy tính. */
    @Test
    fun shutdownIsAskedOnceOnThePhone() {
        connect()
        assertTrue(run("tắt máy tính sau 30 phút", false).text.startsWith("Bạn không cho phép"))
        assertEquals(emptyList<String>(), sent())
        ok("tắt máy tính sau 30 phút", true)
        assertEquals(listOf("tắt máy tính sau 30 phút"), sent())
        val answer = got.single { it.getString("type") == "cmd_control" }.getJSONObject("payload")
        assertEquals("allow a1", answer.getString("action") + " " + answer.getString("ask"))
        ok("hủy tắt máy tính")
        assertEquals("hủy tắt máy tính", sent().last())
    }

    @Test
    fun withoutPcItSaysSo() {
        for (s in listOf("tắt tiếng máy tính", "xem màn hình máy tính", "tắt máy tính sau 30 phút", "khám máy tính")) has(no(s), "Chưa kết nối với máy tính")
    }

    /** Việc cần Trợ năng nói rõ phải bật gì thay vì im lặng. */
    @Test
    fun screenWorkNeedsAccessibility() {
        for (s in listOf("cuộn xuống cuối trang", "chụp màn hình cuộn dài", "chia đôi màn hình")) has(no(s), "Dịch vụ Trợ năng")
    }
}
