package com.glassagent.android.agent.local

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.data.AppState
import com.glassagent.android.data.StrPref
import com.glassagent.android.ui.components.Perms
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

private const val BUSY_TEXT = "Mình đang bận lái xe, lát gọi lại nhé"
private val QR_APPS = listOf("MoMo", "ZaloPay", "VNPAY", "Viettel Money")

internal fun view(uri: String) = Intent(Intent.ACTION_VIEW, Uri.parse(uri))

private fun go(m: LocalMatch, ctx: Context, saved: StrPref, name: String): LocalReply {
    if (m.op == "save") {
        saved.set(m.args.getValue("text").take(200))
        return LocalReply("Đã lưu địa chỉ $name: ${saved.value}. Địa chỉ chỉ nằm trên máy này.")
    }
    val address = saved.value
    if (address.isEmpty()) return LocalReply("Mình chưa biết địa chỉ $name. Bạn nói một lần, ví dụ: \"địa chỉ $name là 12 Lý Thường Kiệt, Hà Nội\".")
    val to = Uri.encode(address)
    if (!open(ctx, view("google.navigation:q=$to"), view("geo:0,0?q=$to"), view("https://www.google.com/maps/dir/?api=1&destination=$to"))) {
        throw LocalError("Không tìm thấy ứng dụng bản đồ trên máy.")
    }
    return LocalReply("Đã mở chỉ đường tới $address.", opened = true)
}

private fun nearest(m: LocalMatch, ctx: Context): LocalReply {
    val q = m.args.getValue("q")
    if (!open(ctx, view("geo:0,0?q=" + Uri.encode(q)), view("https://www.google.com/maps/search/?api=1&query=" + Uri.encode("$q gần đây")))) {
        throw LocalError("Không tìm thấy ứng dụng bản đồ trên máy.")
    }
    return LocalReply("Đã mở bản đồ tìm $q gần đây.", opened = true)
}

/** Chỉ mở bàn phím gọi với số đã điền; người dùng tự bấm nút gọi. */
private fun call(m: LocalMatch, ctx: Context): Plan {
    fun tell(text: String) = Plan("") { LocalReply(text) }
    val tel = when (m.op) {
        "save" -> {
            AppState.favoritePhone.set(m.args.getValue("tel"))
            return tell("Đã lưu số ưu tiên ${AppState.favoritePhone.value}. Sau này bạn chỉ cần nói \"gọi số ưu tiên\".")
        }
        "fav" -> AppState.favoritePhone.value.ifEmpty { return tell("Mình chưa biết số ưu tiên. Bạn nói một lần, ví dụ: \"số ưu tiên là 0912345678\".") }
        else -> m.args["tel"].orEmpty()
    }
    return Plan(if (tel.isEmpty()) "" else "Điền sẵn số $tel vào bàn phím gọi. Bạn vẫn tự bấm nút gọi.") {
        if (!open(ctx, Intent(Intent.ACTION_DIAL, if (tel.isEmpty()) null else Uri.fromParts("tel", tel, null)))) throw LocalError("Máy này không gọi điện được.")
        LocalReply(if (tel.isEmpty()) "Đã mở bàn phím gọi." else "Đã điền sẵn số $tel, bạn bấm nút gọi nhé.", opened = true)
    }
}

/** Vị trí mới nhất trong tối đa 8 giây, không có thì lấy vị trí máy đã biết. */
@SuppressLint("MissingPermission")
private suspend fun locate(ctx: Context): Location? {
    val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val on = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).filter { it in lm.allProviders && lm.isProviderEnabled(it) }
    if (on.isEmpty()) return null
    if (Build.VERSION.SDK_INT >= 30) {
        val fresh = withTimeoutOrNull(8_000) {
            suspendCancellableCoroutine { cont ->
                val stop = CancellationSignal()
                cont.invokeOnCancellation { stop.cancel() }
                lm.getCurrentLocation(on.last(), stop, ctx.mainExecutor) { if (cont.isActive) cont.resume(it) }
            }
        }
        if (fresh != null) return fresh
    }
    return on.mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
}

/** Vị trí hiện tại; chưa có quyền thì hỏi quyền và báo lý do. */
internal suspend fun whereAmI(ctx: Context): Location {
    val allowed = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    if (!allowed) {
        Perms.ask?.invoke(Manifest.permission.ACCESS_COARSE_LOCATION) {}
        throw LocalError("Bạn cho phép GlassAgent xem vị trí rồi nói lại nhé.")
    }
    return locate(ctx) ?: throw LocalError("Chưa lấy được vị trí. Bạn bật Vị trí của máy rồi thử lại nhé.")
}

/** Mở bảng chia sẻ có sẵn liên kết bản đồ; người dùng tự chọn người nhận và bấm gửi. */
private suspend fun shareLocation(ctx: Context): LocalReply {
    val at = whereAmI(ctx)
    val link = "https://www.google.com/maps?q=%.5f,%.5f".format(Locale.US, at.latitude, at.longitude)
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Vị trí của mình: $link")
    if (!open(ctx, Intent.createChooser(send, "Gửi vị trí cho"))) throw LocalError("Không mở được bảng chia sẻ.")
    return LocalReply("Đã tạo liên kết vị trí, bạn chọn người nhận rồi tự bấm gửi.", opened = true)
}

/** Chỉ mở ứng dụng. Quét mã và chuyển tiền luôn do người dùng tự làm. */
private fun qr(ctx: Context): LocalReply {
    val app = QR_APPS.firstOrNull { AgentRuntime.launchApp(ctx, it) }
    if (app != null) return LocalReply("Đã mở $app. Bạn tự bấm Quét mã, GlassAgent không thao tác tiền.", opened = true)
    if (open(ctx, Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))) return LocalReply("Đã mở máy ảnh, bạn đưa mã QR vào khung hình nhé.", opened = true)
    throw LocalError("Không tìm thấy ứng dụng quét mã QR trên máy.")
}

internal val placePlans: Map<String, LocalPlanner> = mapOf(
    "84" to { m, ctx -> call(m, ctx) },
    "86" to { _, ctx -> Plan("Lấy vị trí hiện tại của bạn và mở bảng chia sẻ. Bạn tự chọn người nhận và tự bấm gửi.") { shareLocation(ctx) } },
)

/** Nhóm 9 (81 đến 86 và 89): đường đi, cuộc gọi, vị trí. */
internal val placeActions: Map<String, LocalHandler> = mapOf(
    "81" to { m, ctx -> go(m, ctx, AppState.homeAddress, "nhà") },
    "82" to { m, ctx -> go(m, ctx, AppState.workAddress, "cơ quan") },
    "83" to { m, ctx -> nearest(m, ctx) },
    "85" to { _, ctx ->
        if (!open(ctx, Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).putExtra("sms_body", BUSY_TEXT))) throw LocalError("Không tìm thấy ứng dụng Tin nhắn trên máy.")
        LocalReply("Đã soạn sẵn \"$BUSY_TEXT\". Bạn chọn người nhận rồi tự bấm gửi.", opened = true)
    },
    "89" to { _, ctx -> qr(ctx) },
)
