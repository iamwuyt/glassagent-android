package com.glassagent.android

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.os.BatteryManager
import android.os.Environment
import com.glassagent.android.agent.NoticeService
import com.glassagent.android.agent.RunLog
import com.glassagent.android.agent.local.Battery
import com.glassagent.android.agent.local.Clips
import com.glassagent.android.agent.local.Contact
import com.glassagent.android.agent.local.DayBook
import com.glassagent.android.agent.local.Draws
import com.glassagent.android.agent.local.LocalTimer
import com.glassagent.android.agent.local.LocalTimers
import com.glassagent.android.agent.local.Meeting
import com.glassagent.android.agent.local.PickActivity
import com.glassagent.android.agent.local.atHome
import com.glassagent.android.agent.local.changedFiles
import com.glassagent.android.agent.local.csvRow
import com.glassagent.android.agent.local.csvRows
import com.glassagent.android.agent.local.gaps
import com.glassagent.android.agent.local.matching
import com.glassagent.android.agent.local.nextSlot
import com.glassagent.android.agent.local.readWords
import com.glassagent.android.agent.local.wakePacket
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Greetings
import com.glassagent.android.sound.Tones
import com.glassagent.android.ui.lumi.AppLock
import com.glassagent.android.ui.lumi.Calm
import com.glassagent.android.ui.lumi.CalmView
import com.glassagent.android.widget.LumiWidgets
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

private const val DAY = 86_400_000L

/** Các tác vụ của Đợt 7 và 8 trên Android giả lập. Bài nào đụng tới tệp chung thì chạy với Android 9, nơi đó là thư mục thật. */
class LocalFiveHundredTest : LocalDevice() {
    @get:Rule val tmp = TemporaryFolder()

    private fun ms(at: LocalDateTime) = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun at(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDateTime()
    private fun timer(kind: String) = LocalTimers.all(ctx).single { it.kind == kind }
    private fun notes() = shadowOf(ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).allNotifications
        .map { it.extras.getCharSequence(Notification.EXTRA_TITLE).toString() + ": " + it.extras.getCharSequence(Notification.EXTRA_TEXT) }

    @Suppress("DEPRECATION")
    private fun shared(kind: String) = Environment.getExternalStoragePublicDirectory(kind).apply { mkdirs() }

    private fun files() = shadowOf(ctx).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE)

    @Suppress("DEPRECATION")
    private fun pin(level: Int, status: Int = BatteryManager.BATTERY_STATUS_DISCHARGING, heat: Int = 310) = ctx.sendStickyBroadcast(
        Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, level).putExtra(BatteryManager.EXTRA_SCALE, 100)
            .putExtra(BatteryManager.EXTRA_STATUS, status).putExtra(BatteryManager.EXTRA_TEMPERATURE, heat).putExtra(BatteryManager.EXTRA_VOLTAGE, 4000),
    )

    // ---------- ghi chú, học hành ----------
    @Test
    @Config(sdk = [28])
    fun notesLiveInOneFolder() {
        files()
        val folder = File(shared(Environment.DIRECTORY_DOCUMENTS), "GlassAgent/Ghi chú")
        has(no("tìm báo giá trong ghi chú"), "chưa có ghi chú nào")
        ok("thêm vào ghi chú hôm nay gọi khách lúc 3h, hỏi giá")
        ok("thêm vào ghi chú hôm nay gửi Báo Giá cho anh Nam")
        val today = File(folder, "${LocalDate.now()}.md")
        val body = today.readText()
        assertEquals(1, folder.list()!!.size)
        assertTrue(body, body.startsWith("# Ghi chú ") && Regex("- \\d\\d:\\d\\d gọi khách lúc 3h, hỏi giá\n").containsMatchIn(body))
        has(ok("tìm báo giá trong ghi chú"), "Có 1 chỗ", "gửi Báo Giá cho anh Nam")
        has(ok("xem việc chưa xong trong ghi chú"), "Không còn việc nào")
        today.appendText("- [ ] in hợp đồng\n- [x] đã xong\n")
        has(ok("xem việc chưa xong trong ghi chú"), "Còn 1 việc", "in hợp đồng")
        has(ok("gắn thẻ quan trọng cho ghi chú này"), "Đã gắn thẻ Quan trọng")
        assertTrue("#quan-trong" in today.readText())
        // Việc chỉ xem không có gì để trả lại, nói lần nữa mới tới việc trước đó.
        has(ok("mở ghi chú gần nhất"), "in hợp đồng")
        has(ok("hoàn tác"), "không hoàn tác được", "Gắn thẻ ghi chú")
        has(ok("hoàn tác"), "Đã hoàn tác")
        assertFalse("#quan-trong" in today.readText())
        // Người dùng đã tự sửa thì không được ghi đè.
        today.appendText("tự gõ thêm")
        ok("hoàn tác") // bỏ qua lần xem việc chưa xong ở trên
        has(no("hoàn tác"), "đã được sửa thêm")
        assertTrue("tự gõ thêm" in today.readText())
    }

    @Test
    @Config(sdk = [28])
    fun wordCards() {
        files()
        has(no("mở thẻ từ vựng tiếp theo"), "chưa có thẻ từ nào")
        ok("thêm từ mới resilient là kiên cường")
        ok("thêm từ mới \"to look up\" là tra cứu, ngước nhìn")
        has(no("lật thẻ"), "thẻ tiếp theo")
        val first = ok("mở thẻ từ vựng tiếp theo").lines()[0]
        has(ok("lật thẻ"), if (first == "resilient") "kiên cường" else "tra cứu, ngước nhìn")
        has(ok("đánh dấu từ này khó"), first)
        val second = ok("mở thẻ từ vựng tiếp theo").lines()[0]
        assertFalse(first == second)
        // Từ khó quay lại trước dù đã xem.
        assertEquals(first, ok("mở thẻ từ vựng tiếp theo").lines()[0])
        has(ok("xuất danh sách từ khó ra tệp ôn tập"), "Đã xuất 1 từ khó")
        val table = csvRows(File(shared(Environment.DIRECTORY_DOCUMENTS), "GlassAgent/Từ vựng.csv").readText().removePrefix("\uFEFF"))
        assertEquals(listOf("Từ", "Nghĩa", "Khó", "Lần xem"), table[0])
        assertEquals("tra cứu, ngước nhìn", table[2][1])
        val odd = listOf(listOf("a,b", "nói \"chào\"", "hai\ndòng", ""), listOf("x", "", "", "1"))
        assertEquals(odd, csvRows(odd.joinToString("") { csvRow(it) }))
    }

    @Test
    fun studyBook() {
        ok("lưu trang 88 của cuốn Nhà giả kim")
        ok("nhớ trang 142")
        has(ok("tôi đọc sách đến trang mấy rồi"), "trang 142 của Nhà giả kim")
        copy("Toán 3 8,5\nVăn 2 6")
        has(ok("tính điểm trung bình từ bảng điểm vừa copy"), "7,5")
        pick(File(ctx.cacheDir, "Giải tích.pdf").apply { writeText("%PDF-1.4") })
        has(ok("nhớ pdf này ở trang 42"), "Đã nhớ trang 42 của \"Giải tích.pdf\"")
        assertTrue(File(ctx.filesDir, "giao-trinh/Giải tích.pdf").isFile)
        has(ok("mở giáo trình đang học"), "trang 42")
    }

    // ---------- tiền, mua sắm ----------
    @Test
    @Config(sdk = [28])
    fun purse() {
        files()
        ok("chi 35k cà phê")
        ok("thu 5 triệu từ khách Lan")
        ok("chi 200k tiền điện")
        has(ok("chi tiêu tháng này theo nhóm"), "235.000đ", "Ăn uống: 35.000đ (15%)")
        has(ok("tháng này thu bao nhiêu"), "thu 5.000.000đ, chi 235.000đ", "còn dư 4.765.000đ")
        has(ok("xuất chi tiêu tháng này ra csv"), "3 khoản")
        val rows = csvRows(File(shared(Environment.DIRECTORY_DOCUMENTS), "GlassAgent/Thu chi ${LocalDate.now().toString().take(7)}.csv").readText().removePrefix("\uFEFF"))
        assertEquals(setOf("35000", "5000000", "200000"), rows.drop(1).map { it[5] }.toSet())
        assertEquals("5000000", rows.single { it[2] == "Thu" }[5])
        has(ok("xóa khoản chi vừa ghi"), "200.000đ")
        ok("hoàn tác")
        has(ok("chi tiêu tháng này theo nhóm"), "235.000đ")
        has(ok("đặt ngân sách tuần 200k"), "200.000đ")
        has(ok("ngân sách tuần này còn bao nhiêu"), "vượt ngân sách 35.000đ")
        has(ok("lưu tỷ giá usd là 26.300"), "1 USD = 26.300đ")
        has(ok("100 đô bằng bao nhiêu tiền việt"), "100 USD = 2.630.000đ")
        copy("Đơn của bạn: SPXVN012345678912, giao ngày mai")
        has(ok("tra vận đơn vừa copy"), "SPXVN012345678912", "SPX Express")
        pick(File(ctx.cacheDir, "hd.jpg").apply { writeBytes(jpeg()) })
        has(ok("lưu hóa đơn bảo hành máy giặt"), "Đã cất 1 ảnh hóa đơn máy giặt")
        assertEquals(listOf("${LocalDate.now()} máy giặt.jpg"), File(shared(Environment.DIRECTORY_DOCUMENTS), "GlassAgent/Bảo hành").list()!!.toList())
    }

    @Test
    fun listsAndCards() {
        ok("hết nước mắm rồi cần mua")
        ok("ghi món cần mua trứng gà")
        ok("chép danh sách cần mua")
        assertEquals("Cần mua:\n- nước mắm\n- trứng gà", copied())
        has(ok("ghim danh sách mua ra màn hình khóa"), "Đã ghim 2 món")
        assertTrue(notes().toString(), "Cần mua 2 món: nước mắm, trứng gà" in notes())
        ok("hoàn tác")
        assertTrue(notes().none { "Cần mua" in it })
        has(ok("đã xếp quần áo vào vali"), "Đã xếp Quần áo", "Còn thiếu", "Căn cước")
        has(ok("hoàn tác"), "Danh sách đồ công tác")
        assertFalse(ok("xem danh sách đồ đi công tác"), "(đã xếp)" in ok("xem danh sách đồ đi công tác"))
        pick(File(ctx.cacheDir, "the.jpg").apply { writeBytes(jpeg()) })
        val card = run("lưu ảnh thẻ thành viên")
        assertTrue(File(card.image!!).isFile)
        assertEquals(card.image, run("mở thẻ thành viên siêu thị").image)
        ok("lưu chữ ký là Lê An, ĐT: 0901 234 567")
        ok("chép chữ ký email")
        assertEquals("Lê An, ĐT: 0901 234 567", copied())
    }

    // ---------- hẹn giờ ----------
    @Test
    fun timersKeepTheirClock() {
        ok("nhắc uống thuốc hằng ngày lúc 8 giờ sáng")
        assertEquals(LocalTime.of(8, 0), at(timer("reminder").at).toLocalTime())
        assertEquals(86_400, timer("reminder").every)
        ok("nhắc uống thuốc hằng ngày lúc 9 giờ sáng")
        assertEquals(LocalTime.of(9, 0), at(timer("reminder").at).toLocalTime())
        ok("tắt nhắc uống thuốc")
        ok("nhắc đóng tiền điện ngày 31 hằng tháng")
        val bill = timer("reminder")
        assertEquals(31, bill.month)
        assertEquals(LocalDateTime.of(2027, 2, 28, 9, 0), at(LocalTimers.next(bill.copy(at = ms(LocalDateTime.of(2027, 1, 31, 9, 0))), ms(LocalDateTime.of(2027, 1, 31, 9, 0)))!!))
        // Tới giờ thì nhắc rồi tự hẹn tháng sau.
        LocalTimers.ring(ctx, bill.id)
        assertTrue(notes().toString(), "Lumi nhắc bạn: Đóng tiền điện" in notes())
        assertTrue(timer("reminder").at > bill.at)
        val daily = LocalTimer(1, "reminder", "", ms(LocalDateTime.of(2026, 12, 1, 7, 30)), 86_400)
        assertEquals(LocalDateTime.of(2026, 12, 6, 7, 30), at(LocalTimers.next(daily, ms(LocalDateTime.of(2026, 12, 5, 12, 0)))!!))
        assertNull(LocalTimers.next(daily.copy(every = 0), daily.at))
    }

    @Test
    fun laterRunsThePhrase() {
        ok("tự tắt nhạc sau 30 phút")
        val t = timer("later")
        assertEquals("tạm dừng nhạc", t.then)
        ok("hẹn giờ tắt nhạc để ngủ")
        assertFalse("đặt lại thì bỏ lần cũ", LocalTimers.all(ctx).any { it.id == t.id })
        LocalTimers.ring(ctx, timer("later").id)
        until("báo kết quả") { notes().any { "nhạc" in it } }
        assertTrue(LocalTimers.all(ctx).isEmpty())
        // Lỡ quá lâu thì chỉ báo, không làm nữa.
        LocalTimers.put(ctx, LocalTimer(77, "later", "Tắt nhạc", System.currentTimeMillis() - 3_600_000, then = "dừng nhạc"))
        LocalTimers.ring(ctx, 77)
        assertTrue(notes().toString(), notes().any { "Đã lỡ giờ hẹn" in it })
    }

    @Test
    fun batteryWatch() {
        pin(60, BatteryManager.BATTERY_STATUS_CHARGING, 402)
        has(ok("xem nhiệt độ pin"), "40,2°C, hơi nóng", "Đang sạc")
        has(ok("báo tôi khi pin đầy 85%"), "85%")
        val t = timer("charge")
        LocalTimers.ring(ctx, t.id)
        assertEquals("chưa đủ thì xem tiếp", 1, LocalTimers.all(ctx).size)
        pin(86, BatteryManager.BATTERY_STATUS_CHARGING)
        LocalTimers.ring(ctx, t.id)
        assertTrue(LocalTimers.all(ctx).isEmpty())
        assertTrue(notes().toString(), notes().any { "Pin đã 86%" in it })
        has(ok("báo tôi khi pin đầy 85%"), "rút sạc được luôn")
        assertEquals(18.0, Battery.watts(4_500_000, 4000)!!, 0.01)
        assertEquals(8.0, Battery.watts(-2_000, 4000)!!, 0.01)
        assertNull(Battery.watts(Int.MIN_VALUE, 4000))
        pin(20)
        ok("tự giảm hiệu ứng khi pin yếu")
        assertTrue(AppState.weakBattery && AppState.lumiEase.value)
        ok("hoàn tác")
        assertFalse(AppState.lumiEase.value)
    }

    // ---------- họp, sức khỏe, thói quen ----------
    @Test
    fun meetingMath() {
        val day = LocalDate.of(2026, 12, 23)
        fun m(a: String, b: String) = Meeting("Họp", day.atTime(LocalTime.parse(a)), day.atTime(LocalTime.parse(b)))
        val free = gaps(listOf(m("10:00", "11:00"), m("08:30", "10:15"), m("11:20", "12:00")), day.atTime(8, 0), day.atTime(18, 0))
        assertEquals(listOf("08:00" to "08:30", "12:00" to "18:00"), free.map { (a, b) -> a.toLocalTime().toString() to b.toLocalTime().toString() })
        assertTrue(gaps(listOf(m("07:00", "19:00")), day.atTime(8, 0), day.atTime(18, 0)).isEmpty())
        assertEquals(day.atTime(13, 15), nextSlot(day.atTime(13, 13, 40)))
        assertEquals(day.atTime(13, 30), nextSlot(day.atTime(13, 15)))
        has(ok("3 giờ chiều New York là mấy giờ Việt Nam"), "15:00 ở New York là", "hôm sau")
        copy("Vào họp: https://zoom.us/j/123?pwd=a, nhớ đúng giờ")
        has(ok("lưu link vừa copy làm link họp"), "https://zoom.us/j/123?pwd=a")
        has(ok("vào cuộc họp tiếp theo"), "https://zoom.us/j/123")
    }

    @Test
    fun habits() {
        has(ok("điểm danh tập thể dục"), "ngày đầu tiên")
        has(ok("điểm danh tập thể dục"), "đã điểm danh")
        has(ok("xem chuỗi ngày thói quen"), "tập thể dục: 1 ngày liền")
        ok("thêm 15 cái hít đất")
        has(ok("thêm 10 cái hít đất"), "hôm nay được 25 cái")
        ok("đếm một cái squat")
        has(ok("tôi tập được bao nhiêu cái rồi"), "25 cái hít đất", "1 cái squat")
        has(ok("đêm qua tôi ngủ 5 tiếng"), "nên ngủ từ 7 tiếng")
        has(ok("ngày thi là ${LocalDate.now().plusDays(9).let { "${it.dayOfMonth}/${it.monthValue}" }}"), "còn 9 ngày nữa")
        has(ok("còn bao nhiêu ngày nữa đến kỳ thi"), "còn 9 ngày")
        repeat(40) { assertTrue(Regex("Xúc xắc ra mặt [1-6]\\.").matches(ok("tung xúc xắc"))) }
        ok("thêm bún chả vào danh sách quán ăn trưa")
        assertEquals("Hay là bún chả?", ok("trưa nay ăn gì"))
        has(no("bật metronome 900 bpm"), "từ 30 đến 250")
    }

    @Test
    fun stretching() {
        ok("tập giãn cổ và vai")
        val view = Calm.view as CalmView.Stretch
        assertEquals(8, view.moves.size)
        assertEquals("ready", Calm.stretchAt(0.0, view)!!.kind)
        val second = Calm.stretchAt(5.0 + view.sec + 1, view)!!
        assertEquals(view.moves[1], second.label)
        assertEquals(2, second.round)
        assertNull(Calm.stretchAt(5.0 + view.sec * view.moves.size + 0.1, view))
    }

    // ---------- tệp, đèn, máy tính ----------
    @Test
    @Config(sdk = [28])
    fun filesOnThePhone() {
        files()
        val now = System.currentTimeMillis()
        fun put(dir: File, name: String, at: Long) = File(dir, name).apply { parentFile!!.mkdirs(); writeText(name); setLastModified(at) }
        val shots = File(shared(Environment.DIRECTORY_PICTURES), "Screenshots")
        val old = put(shots, "a.png", ms(LocalDateTime.of(2026, 3, 4, 10, 0)))
        put(shots, "b.jpg", now)
        put(shots, "ghi chu.txt", now)
        has(ok("tìm ảnh chụp màn hình cũ hơn 30 ngày"), "Có 1 ảnh", "xóa ảnh nào")
        has(ok("chuyển ảnh chụp màn hình vào thư mục theo tháng", answer = true), "Đã xếp 2 ảnh vào 2 thư mục tháng")
        assertTrue(File(shots, "2026-03/a.png").isFile && !old.exists() && File(shots, "ghi chu.txt").isFile)
        ok("hoàn tác")
        assertTrue(old.isFile && !File(shots, "2026-03").exists())
        val down = shared(Environment.DIRECTORY_DOWNLOADS)
        has(no("mở file vừa tải về"), "đang trống")
        put(down, "cũ.pdf", now - DAY)
        put(down, "mới.apk", now)
        put(down, "đang tải.zip.crdownload", now + 1000)
        has(ok("mở file vừa tải về"), "mới.apk", "không tự mở")
        @Suppress("DEPRECATION")
        put(Environment.getExternalStorageDirectory(), "Zalo/ảnh.jpg", now)
        has(ok("tìm tệp sửa đổi trong 24 giờ qua"), "Zalo/ảnh.jpg")
        put(tmp.root, "Android/data/x.bin", now)
        put(tmp.root, ".an/x.bin", now)
        put(tmp.root, "sau/hai.txt", now - 1000)
        put(tmp.root, "mot.txt", now)
        put(tmp.root, "xua.txt", now - 3 * DAY)
        assertEquals(listOf("mot.txt", "hai.txt"), changedFiles(tmp.root, now - DAY, now + 5_000).map { it.name })
        assertTrue(changedFiles(tmp.root, now - DAY, now - 1).isEmpty())
    }

    @Test
    fun lampsAndWakeUp() {
        val hub = MockWebServer().apply { enqueue(MockResponse()); enqueue(MockResponse().setResponseCode(404)); start() }
        try {
            has(no("webhook bật đèn là http://8.8.8.8/den"), "trong mạng nhà")
            ok("webhook bật đèn là http://127.0.0.1:${hub.port}/api/webhook/den")
            has(ok("bật đèn bàn"), "Đã gửi lệnh bật đèn")
            val seen = hub.takeRequest()
            assertEquals("POST /api/webhook/den", "${seen.method} ${seen.path}")
            has(no("bật đèn bàn"), "mã 404")
        } finally {
            hub.shutdown()
        }
        assertTrue(atHome("192.168.1.10") && atHome("127.0.0.1"))
        assertFalse(atHome("8.8.8.8"))
        val packet = wakePacket("AA:bb-01.02 03:fF")!!
        assertEquals(102, packet.size)
        assertArrayEquals(ByteArray(6) { -1 }, packet.copyOf(6))
        assertArrayEquals(byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 1, 2, 3, -1), packet.copyOfRange(96, 102))
        assertNull(wakePacket("aa:bb:cc:dd:ee"))
        assertNull(wakePacket("aa:bb:cc:dd:ee:gg"))
    }

    // ---------- riêng tư ----------
    @Test
    fun codesNeverLeaveThePhone() {
        for (t in listOf(
            "Mã xác minh của bạn là 482913", "Ma xac thuc: 1234 5678", "G-482913 is your Google verification code", "OTP 991 204 giao dich 5,000,000 VND",
            "Your login code is 55-19-20", "Mật khẩu mới: Abc@123", "Mã PIN thẻ của bạn: 4821",
        )) assertTrue(t, NoticeService.secretive(t))
        for (t in listOf("Lan: 7 giờ tối nay ăn lẩu nhé", "Đơn hàng 482913 đã giao", "TK 0123 +5.000.000 VND", "Pin yếu, còn 15%")) assertFalse(t, NoticeService.secretive(t))
        has(no("tạm dừng gương thông báo"), "chưa bật")
        run("đưa thông báo lên máy tính", answer = true)
        assertTrue(AppState.noticeToPc.value)
        ok("tạm dừng thông báo sang máy tính 30 phút")
        assertTrue(NoticeService.quietUntil - System.currentTimeMillis() in 1_790_000..1_800_000)
        ok("bật lại gương thông báo")
        assertEquals(0L, NoticeService.quietUntil)
        ok("tắt gương thông báo")
        assertFalse(AppState.noticeToPc.value)
        run("đưa thông báo lên máy tính", answer = false)
        assertFalse(AppState.noticeToPc.value)
    }

    @Test
    fun forgetting() {
        copy("số thẻ 1234")
        Clips.read(ctx)
        ok("xóa sạch clipboard")
        assertEquals("", runCatching { Clips.read(ctx) }.getOrDefault(""))
        ok("nhớ trang 10")
        ok("xóa lịch sử tìm kiếm", answer = true)
        assertEquals("không còn nhật ký cũ", 0, RunLog.count(ctx).coerceAtMost(1) - 1)
        has(no("hoàn tác"), "")
        has(ok("tôi đọc sách đến trang mấy rồi"), "trang 10")
    }

    @Test
    fun appLockAsksAgain() {
        val guard = shadowOf(ctx.getSystemService(android.app.KeyguardManager::class.java))
        AppLock.reset()
        guard.setIsDeviceSecure(false)
        run("khóa GlassAgent bằng vân tay")
        assertFalse("máy chưa có khóa màn hình", AppState.appLock.value)
        guard.setIsDeviceSecure(true)
        ok("khóa GlassAgent bằng vân tay")
        assertTrue(AppState.appLock.value)
        AppLock.entered(ctx, 1_000)
        assertTrue("lần mở đầu luôn hỏi", AppLock.locked)
        AppLock.asker = { _, done -> done(false) }
        has(no("tắt khóa ứng dụng"), "giữ nguyên khóa")
        assertTrue(AppState.appLock.value)
        // Hoàn tác không được là đường tắt để gỡ khóa.
        run("hoàn tác")
        assertTrue(AppState.appLock.value)
        AppLock.asker = { _, done -> done(true) }
        ok("tắt khóa ứng dụng")
        AppLock.entered(ctx, 2_000)
        assertFalse(AppLock.locked)
        AppState.appLock.set(true)
        AppLock.left(10_000)
        AppLock.entered(ctx, 10_000 + AppLock.GRACE_MS)
        assertFalse("vừa rời đi chưa lâu", AppLock.locked)
        AppLock.left(10_000)
        AppLock.entered(ctx, 10_001 + AppLock.GRACE_MS)
        assertTrue(AppLock.locked)
        AppState.appLock.set(false)
        AppLock.asker = null
        AppLock.reset()
    }

    // ---------- ảnh ----------
    @Test
    fun drawings() {
        val dark = Paint().apply { color = Color.rgb(40, 40, 40) }
        val page = picture(300, 400) { c -> c.drawColor(Color.rgb(205, 195, 170)); c.drawRect(100f, 100f, 200f, 110f, dark) }
        val scan = Draws.scanned(page)
        assertTrue("giấy phải trắng", Color.red(scan.getPixel(20, 300)) > 245)
        assertTrue("chữ phải đậm", Color.red(scan.getPixel(150, 105)) < 40)
        val two = picture(100, 100) { c -> c.drawColor(Color.RED); c.drawRect(0f, 0f, 30f, 100f, Paint().apply { color = Color.BLUE }) }
        assertEquals(listOf(Color.RED, Color.BLUE), Draws.palette(two).take(2))
        val pair = Draws.pair(listOf(two, picture(200, 200) { }))
        assertEquals(100, pair.height)
        assertTrue(pair.width in 201..215)
        val marked = Draws.mark(picture(400, 400) { }, "tr", "circle")
        fun red(x: IntRange, y: IntRange) = x.any { i -> y.any { j -> marked.getPixel(i, j).let { Color.red(it) > 200 && Color.green(it) < 120 } } }
        assertTrue(red(210..399, 0..190))
        assertFalse(red(0..190, 210..399))
        pick(File(ctx.cacheDir, "man.jpg").apply { outputStream().use { page.compress(Bitmap.CompressFormat.JPEG, 90, it) } })
        has(ok("xem kích thước ảnh vừa copy"), "300 x 400 điểm ảnh")
        has(ok("đóng dấu ngày giờ lên ảnh chụp màn hình"), "man có giờ.jpg")
        has(ok("vẽ mũi tên vào góc trên bên phải ảnh vừa chụp"), "góc trên bên phải", "man đánh dấu.jpg")
        has(ok("lấy bảng màu từ ảnh này"), "#")
        val real = readWords
        try {
            readWords = { listOf(" Xin chào ", "", "2026") }
            has(ok("lấy chữ trong ảnh chụp màn hình"), "Đã chép 2 dòng")
            assertEquals("Xin chào\n2026", copied())
        } finally {
            readWords = real
        }
        assertEquals(PORTRAIT, run("xuất ảnh lumi nét cao").let { if (it.ok) PORTRAIT else it.text })
    }

    // ---------- nhiều máy ----------
    @Test
    fun manyDevices() {
        connect()
        has(ok("đo tốc độ truyền giữa các máy"), "PC phòng khách", "MB/s")
        assertEquals(16, got.count { it.getString("type") == "ping" && it.getJSONObject("payload").optString("pad").length == 256 * 1024 })
        ok("tập trung 25 phút trên mọi máy")
        until("PC nhận lệnh") { "tập trung 25 phút" in sent() }
        assertEquals(1, LocalTimers.all(ctx).count { it.kind == "focus" })
        has(ok("đang nối với máy tính không"), "PC phòng khách")
    }

    @Test
    fun contacts() {
        val all = listOf(Contact("Mẹ", "0901"), Contact("Mẹ Lan", "0902"), Contact("Anh Tuấn", "0903 111"), Contact("Tuân", "0904"), Contact("Anh Tuấn", "0903111"), Contact("Metro", "1900"))
        assertEquals(listOf("0901"), matching(all, "mẹ").map { it.phone })
        assertEquals(listOf("0901"), matching(all, "me").map { it.phone })
        assertEquals(listOf("0903 111"), matching(all, "Tuấn").map { it.phone })
        assertEquals(listOf("0904"), matching(all, "tuân").map { it.phone })
        assertTrue(matching(all, "Hùng").isEmpty() && matching(all, "!").isEmpty())
    }

    // ---------- Lumi, widget ----------
    @Test
    fun looksGoBackToDefault() {
        ok("tắt mắt lumi nhìn theo chuột")
        ok("đổi mắt lumi sang màu trắng")
        ok("đổi tất cả widget sang kính lỏng")
        assertEquals("liquid", AppState.widgetGlass.value)
        assertNotNull(LumiWidgets.build(ctx, LumiWidgets.Kind.TALL))
        ok("bật chế độ một tay")
        ok("khôi phục giao diện về mặc định", answer = true)
        assertEquals(listOf("light", "white", "auto", ""), listOf(AppState.glassMode, AppState.theme, AppState.lumiEyes, AppState.widgetGlass).map { it.value })
        assertTrue(AppState.lumiGaze.value && !AppState.oneHand.value)
        ok("hoàn tác")
        assertEquals("white" to "liquid", AppState.lumiEyes.value to AppState.widgetGlass.value)
        assertTrue(!AppState.lumiGaze.value && AppState.oneHand.value)
        ok("khôi phục giao diện về mặc định", answer = true)
        has(ok("khôi phục giao diện về mặc định"), "đúng mặc định rồi")
    }

    @Test
    fun widgetGreetsByTheClock() {
        val day = LocalDate.of(2026, 12, 23)
        for ((h, words) in listOf(8 to Greetings.morning, 15 to Greetings.afternoon, 20 to Greetings.evening)) {
            val said = LumiWidgets.greeting(day.atTime(h, 0))
            assertTrue(said, words.any { it.replace("{name}", AppState.userName.value) == said })
        }
        has(ok("đổi lời chào trên widget"), LumiWidgets.greeting())
        assertTrue(AppState.widgetGreet.value)
        ok("hoàn tác")
        assertFalse(AppState.widgetGreet.value)
    }

    @Test
    fun agentSettings() {
        ok("chuyển agent sang thuần kịch bản")
        assertEquals("script", AppState.runMode.value)
        ok("hoàn tác")
        assertEquals("hybrid", AppState.runMode.value)
        val before = AppState.lowBattery.value
        ok("tắt smart stop khi pin yếu")
        assertFalse(AppState.lowBattery.value)
        has(ok("xem điều kiện tự dừng"), "pin yếu: đang tắt")
        AppState.lowBattery.set(before)
        has(no("tạm dừng agent trên điện thoại này"), "không chạy việc nào")
        ok("ghim ghi chú Gọi cho kho lên mini-bar")
        assertEquals("Gọi cho kho", AppState.miniNote.value)
        ok("bỏ ghim ghi chú")
        assertEquals("", AppState.miniNote.value)
    }

    /** Tiếng thử loa phải nằm hẳn ở từng bên, và máy đếm nhịp phải đúng nhịp. */
    @Test
    fun soundsAreRight() {
        val s = Tones.sides()
        val half = s.size / 2
        assertTrue((0 until half step 2).any { abs(s[it].toInt()) > 5000 } && (1 until half - 30_000 step 2).all { s[it].toInt() == 0 })
        assertTrue((half + 30_001 until s.size step 2).any { abs(s[it].toInt()) > 5000 } && (half + 30_000 until s.size step 2).all { s[it].toInt() == 0 })
        assertEquals(Tones.beat(60).size, Tones.beat(120).size * 2)
        assertTrue(DayBook.today().length == 10)
    }

    private companion object {
        const val PORTRAIT = 1000
    }
}
