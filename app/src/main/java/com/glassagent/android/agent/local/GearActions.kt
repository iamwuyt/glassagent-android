package com.glassagent.android.agent.local

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.os.Environment
import android.webkit.MimeTypeMap
import com.glassagent.android.ai.Http
import com.glassagent.android.bridge.SharedFiles
import com.glassagent.android.data.AppState
import com.glassagent.android.overlay.AppForeground
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val DAY_MS = 86_400_000L
private const val LISTED = 15
private const val WALK_MS = 12_000L
private const val GLIDES = 200
private const val GLIDE_MS = 7_000L
private const val CHARGE_LABEL = "Báo khi pin đủ ${Battery.FULL_ENOUGH}%"
private const val CHARGE_LOOK_SEC = 300
private val LAMPS = mapOf("lampon" to "bật đèn", "lampoff" to "tắt đèn", "lampwork" to "cảnh đèn làm việc", "lamprelax" to "cảnh đèn thư giãn")
private val LAMP_LINK = mapOf("lampon" to "webhook bật đèn", "lampoff" to "webhook tắt đèn", "lampwork" to "webhook đèn làm việc", "lamprelax" to "webhook đèn thư giãn")
private val PARTIAL = setOf("crdownload", "part", "partial", "download", "tmp")

// ---------- tự cuộn ----------
/** Kéo trang lên thật chậm như ngón tay đang đẩy. Người dùng chạm vào màn hình thì Android hủy cử chỉ và việc này dừng. */
private object Glide {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    val on: Boolean get() = job?.isActive == true

    fun start() {
        job?.cancel()
        job = scope.launch {
            for (i in 0 until GLIDES) {
                val s = com.glassagent.android.agent.GlassAccessibilityService.instance ?: break
                if (AppForeground.inApp.value) break
                val (w, h) = s.displaySize()
                if (!s.swipe(w * 0.93f, h * 0.7f, w * 0.93f, h * 0.35f, GLIDE_MS)) break
            }
        }
    }

    fun stop(): Boolean = on.also { job?.cancel() }
}

private suspend fun glide(m: LocalMatch): LocalReply {
    if (m.op == "off") return LocalReply(if (Glide.stop()) "Đã dừng tự cuộn." else "Hiện không có trang nào đang tự cuộn.")
    val s = service()
    toTheApp(s)
    withContext(Dispatchers.Main) { Glide.start() }
    Undo.push("Tự cuộn trang") { Glide.stop() }
    return LocalReply("Trang đang tự cuộn chậm. Chạm vào màn hình là dừng.", opened = true)
}

// ---------- tệp ----------
@Suppress("DEPRECATION")
private fun root(): File = Environment.getExternalStorageDirectory()

private fun shownPath(f: File) = f.path.removePrefix(root().path + "/")

/** Tệp đổi sau mốc [since], bỏ thư mục Android và tệp ẩn. */
internal fun changedFiles(root: File, since: Long, until: Long): List<File> {
    val out = ArrayList<File>()
    val todo = ArrayDeque(listOf(root))
    while (todo.isNotEmpty() && System.currentTimeMillis() < until) {
        for (f in todo.removeLast().listFiles().orEmpty()) {
            if (f.name.startsWith(".") || (f.parentFile == root && f.name == "Android")) continue
            if (f.isDirectory) todo.addLast(f) else if (f.lastModified() >= since) out += f
        }
    }
    return out.sortedByDescending { it.lastModified() }
}

private suspend fun recent(ctx: Context): LocalReply = withContext(Dispatchers.IO) {
    Storage.need(ctx)
    val now = System.currentTimeMillis()
    val found = changedFiles(root(), now - DAY_MS, now + WALK_MS)
    if (found.isEmpty()) return@withContext LocalReply("24 giờ qua không có tệp nào thay đổi trong bộ nhớ máy.")
    LocalReply(
        "${found.size} tệp thay đổi trong 24 giờ qua, mới nhất đứng đầu:\n" + DayBook.listed(found.take(LISTED).map(::shownPath)) +
            if (found.size > LISTED) "\nvà ${found.size - LISTED} tệp nữa." else "",
    )
}

private suspend fun lastDownload(ctx: Context): LocalReply {
    Storage.need(ctx)
    val file = withContext(Dispatchers.IO) {
        Storage.downloads().listFiles().orEmpty().filter { it.isFile && !it.name.startsWith(".") && it.extension.lowercase() !in PARTIAL }.maxByOrNull { it.lastModified() }
    } ?: throw LocalError("Thư mục Tải xuống đang trống.")
    if (file.extension.equals("apk", true)) {
        open(ctx, folderPage("Download"))
        return LocalReply("Tệp mới nhất là \"${file.name}\", một bộ cài ứng dụng nên mình không tự mở. Mình đã mở thư mục Tải xuống cho bạn.", opened = true)
    }
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(SharedFiles.uri(ctx, file), mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    if (!open(ctx, view)) throw LocalError("Máy không có ứng dụng nào mở được \"${file.name}\".")
    return LocalReply("Đã mở \"${file.name}\".", opened = true)
}

/** Thư mục ảnh chụp màn hình: mỗi hãng để một nơi. */
@Suppress("DEPRECATION")
private fun shotFolders(): List<File> = listOf(Environment.DIRECTORY_PICTURES, Environment.DIRECTORY_DCIM)
    .map { File(Environment.getExternalStoragePublicDirectory(it), "Screenshots") }.filter { it.isDirectory }

private fun shots(folder: File) = folder.listFiles().orEmpty().filter { it.isFile && it.extension.lowercase() in setOf("png", "jpg", "jpeg", "webp") }

private suspend fun oldShots(ctx: Context): LocalReply {
    Storage.need(ctx)
    val old = withContext(Dispatchers.IO) { shotFolders().flatMap(::shots).filter { it.lastModified() < System.currentTimeMillis() - 30 * DAY_MS } }
    if (old.isEmpty()) return LocalReply("Không có ảnh chụp màn hình nào cũ hơn 30 ngày.")
    val opened = open(ctx, folderPage(shownPath(old[0].parentFile!!)))
    return LocalReply("Có ${old.size} ảnh chụp màn hình cũ hơn 30 ngày, nặng ${LocalFiles.size(old.sumOf { it.length() })}. " + (if (opened) "Mình đã mở thư mục để bạn xem, chưa" else "Mình chưa") + " xóa ảnh nào.", opened)
}

private suspend fun shotsByMonth(ctx: Context): Plan {
    Storage.need(ctx)
    val groups = withContext(Dispatchers.IO) {
        shotFolders().associateWith { folder ->
            shots(folder).groupBy { Instant.ofEpochMilli(it.lastModified()).atZone(ZoneId.systemDefault()).let { at -> "%d-%02d".format(at.year, at.monthValue) } }
        }.filterValues { it.isNotEmpty() }
    }
    val count = groups.values.sumOf { months -> months.values.sumOf { it.size } }
    if (count == 0) return Plan("") { LocalReply("Không có ảnh chụp màn hình nào cần xếp.") }
    return Plan("Chuyển $count ảnh chụp màn hình vào thư mục con theo tháng trong \"${groups.keys.joinToString("\", \"", transform = ::shownPath)}\". Không xóa ảnh nào.") {
        val moved = withContext(Dispatchers.IO) { groups.map { (folder, months) -> LocalFiles.tidy(folder, months) } }
        val done = moved.flatMap { it.done }
        // Báo cho Thư viện ảnh biết ảnh đã đổi chỗ.
        fun rescan() = MediaScannerConnection.scanFile(ctx, done.flatMap { listOf(it.first.path, it.second.path) }.toTypedArray(), null, null)
        rescan()
        Undo.push("Xếp ảnh chụp màn hình") {
            val lost = withContext(Dispatchers.IO) { moved.sumOf(LocalFiles::back) }
            rescan()
            if (lost > 0) throw LocalError("Đã trả lại ${done.size - lost} ảnh, còn $lost ảnh không trả được vì đã bị đổi tên hoặc xóa.")
        }
        val missed = moved.sumOf { it.missed }
        LocalReply("Đã xếp ${done.size} ảnh vào ${done.map { it.second.parent }.toSet().size} thư mục tháng." + if (missed > 0) " Có $missed ảnh không chuyển được nên mình để nguyên." else "")
    }
}

// ---------- chỗ đỗ xe ----------
private suspend fun park(ctx: Context): LocalReply {
    val at = whereAmI(ctx)
    val spot = "%.6f,%.6f".format(Locale.US, at.latitude, at.longitude)
    val off = if (at.hasAccuracy()) at.accuracy.toInt() else 0
    val said = "Đã lưu chỗ đỗ xe." + (if (off > 30) " Vị trí có thể lệch khoảng $off m, bạn nên nhớ thêm số tầng hoặc số cột." else "") + " Lúc về bạn nói \"dẫn đường về chỗ đỗ xe\"."
    return DayBook.keep(ctx, "Lưu chỗ đỗ xe", "car", "$spot|${now()}", LocalReply(said))
}

private fun backToCar(ctx: Context): LocalReply {
    val (spot, time) = (DayBook.kept(ctx, "car") as? String)?.split("|") ?: throw LocalError("Bạn chưa lưu chỗ đỗ xe. Lúc vừa đỗ xong, bạn nói \"lưu chỗ đỗ xe\" nhé.")
    if (!open(ctx, view("google.navigation:q=$spot&mode=w"), view("geo:0,0?q=$spot"), view("https://www.google.com/maps/dir/?api=1&destination=$spot&travelmode=walking"))) {
        throw LocalError("Không tìm thấy ứng dụng bản đồ trên máy.")
    }
    return LocalReply("Đang dẫn bạn về chỗ đỗ xe đã lưu lúc ${LocalClock.spokenTime(LocalDateTime.parse(time), now())}.", opened = true)
}

// ---------- đèn, đánh thức máy tính ----------
/** Địa chỉ nằm trong mạng nhà hoặc trên máy này. */
internal fun atHome(host: String): Boolean = runCatching { InetAddress.getAllByName(host) }.getOrNull()?.let { all -> all.isNotEmpty() && all.all { it.isSiteLocalAddress || it.isLoopbackAddress || it.isLinkLocalAddress } } == true

private suspend fun lamp(m: LocalMatch, ctx: Context): LocalReply = withContext(Dispatchers.IO) {
    val key = m.data.getValue("key")
    if (m.op == "save") {
        val link = m.args.getValue("text").trim()
        val url = link.toHttpUrlOrNull() ?: throw LocalError("Webhook cần là một link http hoặc https, ví dụ http://192.168.1.10:8123/api/webhook/den-ban")
        if (!url.isHttps && !atHome(url.host)) throw LocalError("Link http chỉ dùng được cho thiết bị trong mạng nhà. Ra Internet thì cần https.")
        return@withContext DayBook.keep(ctx, "Lưu ${LAMP_LINK[key]}", key, link, LocalReply("Đã lưu ${LAMP_LINK[key]}. Từ giờ bạn chỉ cần nói \"${LAMPS[key]}\"."))
    }
    val link = (DayBook.kept(ctx, key) as? String).orEmpty()
    val url = link.toHttpUrlOrNull()
        ?: throw LocalError("Mình điều khiển đèn qua webhook của Home Assistant hoặc hub trong nhà. Bạn lưu một lần: \"${LAMP_LINK[key]} là http://192.168.1.10:8123/api/webhook/...\".")
    val web = Http.client.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()
    val code = try {
        web.newCall(Request.Builder().url(url).post(ByteArray(0).toRequestBody()).build()).execute().use { it.code }
    } catch (_: IOException) {
        throw LocalError("Đèn không trả lời. Bạn xem hub có đang bật và cùng mạng nhà không nhé.")
    }
    if (code >= 400) throw LocalError("Hub từ chối lệnh (mã $code). Bạn kiểm tra lại webhook đã lưu nhé.")
    LocalReply("Đã gửi lệnh ${LAMPS[key]}.")
}

/** Gói Wake-on-LAN: 6 byte FF rồi 16 lần địa chỉ card mạng. null nếu địa chỉ sai dạng. */
internal fun wakePacket(mac: String): ByteArray? {
    val hex = mac.filter { it.isLetterOrDigit() }
    if (hex.length != 12 || hex.any { it.digitToIntOrNull(16) == null }) return null
    val card = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    return ByteArray(6) { -1 } + ByteArray(16 * 6) { card[it % 6] }
}

private suspend fun wakePc(): LocalReply = withContext(Dispatchers.IO) {
    val packet = wakePacket(AppState.pcMac.value) ?: throw LocalError("Mình chưa biết card mạng của máy tính. Bạn mở GlassAgent trên máy tính, nối điện thoại một lần là mình tự nhớ.")
    val targets = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast }
    }.getOrDefault(emptyList()) + InetAddress.getByName("255.255.255.255")
    val sent = DatagramSocket().use { socket ->
        socket.broadcast = true
        targets.toSet().count { to -> runCatching { socket.send(DatagramPacket(packet, packet.size, to, 9)) }.isSuccess }
    }
    if (sent == 0) throw LocalError("Không gửi được gói đánh thức. Bạn nối Wi-Fi nhà rồi thử lại nhé.")
    LocalReply("Đã gửi gói đánh thức tới máy tính. Máy chỉ dậy khi đã bật Wake-on-LAN trong BIOS và trong trình điều khiển card mạng, và thường cần cắm dây mạng.")
}

// ---------- pin, bộ nhớ ----------
private fun heat(ctx: Context): LocalReply {
    val pin = Battery.read(ctx)
    val lines = ArrayList<String>()
    lines += if (pin.heat == null) "Máy không báo nhiệt độ pin." else {
        val word = when {
            pin.heat >= 45 -> "rất nóng, bạn nên rút sạc và để máy nghỉ"
            pin.heat >= 39 -> "hơi nóng"
            else -> "bình thường"
        }
        "Pin đang ${LocalMath.pretty(pin.heat)}°C, $word."
    }
    lines += when {
        !pin.charging -> "Máy không cắm sạc, pin còn ${pin.level}%."
        pin.level >= 100 -> "Pin đã đầy."
        pin.watts == null -> "Đang sạc, pin ${pin.level}%. Máy không báo công suất sạc."
        else -> "Đang sạc ${if (pin.watts >= 15) "nhanh" else if (pin.watts >= 7) "thường" else "chậm"}, khoảng ${LocalMath.pretty(pin.watts)} W vào pin, pin ${pin.level}%."
    }
    return LocalReply(lines.joinToString("\n"))
}

private fun fullEnough(m: LocalMatch, ctx: Context): LocalReply {
    val had = LocalTimers.cancel(ctx) { it.kind == "charge" }
    if (m.op == "off") return LocalReply(if (had > 0) "Đã tắt báo pin ${Battery.FULL_ENOUGH}%." else "Hiện mình không theo dõi pin sạc.")
    val level = Battery.read(ctx).level
    if (level >= Battery.FULL_ENOUGH) return LocalReply("Pin đang $level% rồi, bạn rút sạc được luôn.")
    LocalTimers.add(ctx, "charge", CHARGE_LABEL, inSeconds(CHARGE_LOOK_SEC), CHARGE_LOOK_SEC)
    return LocalReply("Khi pin sạc tới ${Battery.FULL_ENOUGH}% mình báo một lần. Mình xem pin 5 phút một lần nên có thể trễ chút." + caveat(ctx))
}

private fun weigh(f: File): Long = if (f.isDirectory) f.listFiles().orEmpty().sumOf(::weigh) else f.length()

/** Tệp tạm của app. Giữ lại tệp vừa tạo vì có thể đang dùng dở. */
private fun scraps(ctx: Context): List<File> {
    val before = System.currentTimeMillis() - 10 * 60_000
    return listOfNotNull(ctx.cacheDir, ctx.externalCacheDir).flatMap { it.walkBottomUp().filter { f -> f.isFile && f.lastModified() < before }.toList() }
}

private suspend fun ownSpace(ctx: Context): LocalReply = withContext(Dispatchers.IO) {
    val temp = listOfNotNull(ctx.cacheDir, ctx.externalCacheDir).sumOf(::weigh)
    val data = weigh(File(ctx.applicationInfo.dataDir)) - weigh(ctx.cacheDir)
    LocalReply("GlassAgent đang dùng ${LocalFiles.size(data.coerceAtLeast(0))} cho dữ liệu và ${LocalFiles.size(temp)} tệp tạm.\n${disk()}." + if (temp > 50L shl 20) "\nNói \"dọn ảnh tạm của GlassAgent\" để lấy lại chỗ." else "")
}

private suspend fun sweep(ctx: Context): LocalReply = withContext(Dispatchers.IO) {
    val freed = scraps(ctx).sumOf { f -> f.length().takeIf { f.delete() } ?: 0 }
    LocalReply(if (freed == 0L) "GlassAgent không có tệp tạm nào cần dọn." else "Đã dọn ${LocalFiles.size(freed)} tệp tạm. Cuộc trò chuyện và ảnh đã lưu còn nguyên.")
}

/** Bật hoặc tắt một cài đặt của app, có hoàn tác. */
internal fun flip(label: String, pref: com.glassagent.android.data.BoolPref, on: Boolean, said: String): LocalReply {
    val before = pref.value
    pref.set(on)
    if (before != on) Undo.push(label) { pref.set(before) }
    return LocalReply(said)
}

/** Nhóm 23, 24, 36, 39 đến 41: tệp, xe, đèn, pin và chính app này. */
internal val gearActions: Map<String, LocalHandler> = mapOf(
    "228" to { m, _ -> glide(m) },
    "231" to { _, ctx -> recent(ctx) },
    "239" to { _, ctx -> lastDownload(ctx) },
    "311" to { _, ctx -> oldShots(ctx) },
    "351" to { _, ctx -> park(ctx) },
    "352" to { _, ctx -> backToCar(ctx) },
    "384" to { m, ctx -> lamp(m, ctx) },
    "389" to { _, _ -> wakePc() },
    "401" to { _, ctx -> heat(ctx) },
    "402" to { m, ctx -> fullEnough(m, ctx) },
    "403" to { m, ctx ->
        val on = m.op == "on"
        AppState.weakBattery = Battery.read(ctx).let { !it.charging && it.level in 0 until Battery.WEAK }
        flip(m.name, AppState.lumiEase, on, if (on) "Khi pin dưới ${Battery.WEAK}% mà chưa cắm sạc, Lumi tự hạ xuống 24 hình mỗi giây." else "Lumi giữ nhịp bình thường cả khi pin yếu.")
    },
    "405" to { _, ctx -> ownSpace(ctx) },
    "406" to { _, ctx -> sweep(ctx) },
    "408" to { m, _ ->
        val on = m.op == "on"
        flip(m.name, AppState.oneHand, on, if (on) "Đã kéo giao diện GlassAgent xuống nửa dưới màn hình, mọi nút nằm trong tầm ngón cái." else "Đã trả giao diện về đầy màn hình.")
    },
    "409" to { m, _ ->
        val on = m.op == "on"
        flip(m.name, AppState.softTouch, on, if (on) "GlassAgent chỉ rung thật nhẹ khi bấm gửi và khi trả lời câu xin phép. Chuông hẹn giờ vẫn rung như cũ." else "Đã trả độ rung như cũ.")
    },
)

internal val gearPlans: Map<String, LocalPlanner> = mapOf("234" to { _, ctx -> shotsByMonth(ctx) })
