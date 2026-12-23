package com.glassagent.android.agent.local

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.bridge.MediaSaver
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.overlay.OverlayZones
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

private const val MAX_SCROLLS = 60
private const val MAX_SHOTS = 10
private const val MAX_TALL = 16_000

internal fun service() = GlassAccessibilityService.instance ?: throw LocalError("Bạn bật Dịch vụ Trợ năng của GlassAgent trước nhé, trong Cài đặt, mục Quyền.")

/** Đưa ứng dụng người dùng đang xem ra trước mặt. Khung trợ lý tự đóng (xem PICKS), còn đang ở GlassAgent thì về ứng dụng ngay trước đó. */
internal suspend fun toTheApp(s: GlassAccessibilityService) {
    delay(700)
    if (!AppForeground.inApp.value) return
    back(s)
    delay(700)
}

private suspend fun back(s: GlassAccessibilityService) {
    // Bấm nút Đa nhiệm hai lần là về ứng dụng ngay trước đó.
    if (!s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)) throw LocalError("Máy không cho chuyển ứng dụng lúc này.")
    delay(450)
    s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
}

/** Vùng cuộn dọc lớn nhất trên màn hình. */
private fun scroller(s: GlassAccessibilityService): AccessibilityNodeInfo? {
    val todo = ArrayDeque<AccessibilityNodeInfo>()
    s.rootInActiveWindow?.let(todo::add)
    var best: AccessibilityNodeInfo? = null
    var most = 0
    var seen = 0
    val box = android.graphics.Rect()
    while (todo.isNotEmpty() && seen++ < 3000) {
        val n = todo.removeFirst()
        if (n.isScrollable && n.isVisibleToUser) {
            n.getBoundsInScreen(box)
            // Dải ảnh vuốt ngang cũng báo là cuộn được nên bỏ những vùng thấp.
            if (box.height() > box.width() / 2 && box.width() * box.height() > most) {
                best = n
                most = box.width() * box.height()
            }
        }
        for (i in 0 until n.childCount) n.getChild(i)?.let(todo::add)
    }
    return best
}

private suspend fun scroll(up: Boolean): LocalReply {
    val s = service()
    toTheApp(s)
    val area = scroller(s) ?: throw LocalError("Màn hình này không có gì để cuộn.")
    val way = if (up) AccessibilityAction.ACTION_SCROLL_BACKWARD else AccessibilityAction.ACTION_SCROLL_FORWARD
    var n = 0
    while (n < MAX_SCROLLS && area.refresh() && area.actionList.any { it.id == way.id } && area.performAction(way.id)) {
        n++
        delay(90)
    }
    val end = if (up) "đầu" else "cuối"
    val text = if (n == 0) "Trang đang ở $end rồi." else if (n == MAX_SCROLLS) "Trang dài quá, mình đã cuộn $n lần. Bạn nói lại nếu muốn cuộn tiếp." else "Đã cuộn tới $end trang."
    return LocalReply(text, opened = true)
}

/** Ghép các ảnh chụp liên tiếp thành một ảnh dài. */
internal object Stitch {
    private const val STEP = 8

    private fun rows(b: Bitmap): Array<IntArray> {
        val line = IntArray(b.width)
        val at = IntArray(24) { (it + 1) * b.width / 26 } // bỏ mép phải, nơi thanh cuộn chạy
        return Array(b.height) { y ->
            b.getPixels(line, 0, b.width, 0, y, b.width, 1)
            IntArray(at.size) { line[at[it]].let { c -> (c shr 16 and 255) + (c shr 8 and 255) + (c and 255) } }
        }
    }

    private fun near(a: IntArray, b: IntArray): Boolean {
        var d = 0
        for (i in a.indices) d += abs(a[i] - b[i])
        return d <= a.size * 12
    }

    /** [next] cuộn thêm [shift] điểm ảnh so với [prev]; [bottom] là phần chân đứng yên của app. */
    class Join(val bottom: Int, val shift: Int)

    /** null: hai ảnh không có chỗ nào trùng nhau. */
    fun join(prev: Bitmap, next: Bitmap): Join? {
        val a = rows(prev)
        val b = rows(next)
        val h = minOf(a.size, b.size)
        var top = 0
        while (top < h / 3 && near(a[top], b[top])) top++
        var bottom = 0
        while (bottom < h / 3 && near(a[h - 1 - bottom], b[h - 1 - bottom])) bottom++
        val end = h - bottom
        val room = end - top
        var best: Join? = null
        var score = 0.86
        for (shift in 1..room * 9 / 10) {
            var same = 0
            var all = 0
            var y = top
            while (y + shift < end) {
                all++
                if (near(a[y + shift], b[y])) same++
                y += STEP
            }
            val part = same.toDouble() / all
            if (all >= 6 && part > score) {
                score = part
                best = Join(bottom, shift)
            }
        }
        return best
    }

    fun tall(shots: List<Bitmap>, joins: List<Join>): Bitmap {
        val first = shots[0]
        val total = first.height + joins.sumOf { it.shift }
        return Bitmap.createBitmap(first.width, total, Bitmap.Config.ARGB_8888).also { out ->
            val c = Canvas(out)
            c.drawBitmap(first, 0f, 0f, null)
            var y = first.height
            joins.forEachIndexed { i, j ->
                val shot = shots[i + 1]
                // Vẽ cả phần chân của ảnh sau đè lên chân của ảnh trước, nên thanh điều hướng chỉ còn một lần ở cuối.
                val from = shot.height - j.bottom - j.shift
                c.drawBitmap(shot, android.graphics.Rect(0, from, shot.width, shot.height), android.graphics.Rect(0, y - j.bottom, shot.width, y + j.shift), null)
                y += j.shift
            }
        }
    }
}

private suspend fun longShot(ctx: Context): LocalReply {
    if (Build.VERSION.SDK_INT < 30) throw LocalError("Chụp màn hình cuộn dài cần Android 11 trở lên.")
    val s = service()
    toTheApp(s)
    val shots = ArrayList<Bitmap>()
    val joins = ArrayList<Stitch.Join>()
    OverlayZones.withHidden {
        shots += s.screenshot() ?: throw LocalError("Ứng dụng này không cho chụp màn hình.")
        while (shots.size < MAX_SHOTS && shots.sumOf { it.height } < MAX_TALL) {
            val area = scroller(s) ?: break
            if (!area.performAction(AccessibilityAction.ACTION_SCROLL_FORWARD.id)) break
            delay(1_100) // chờ trang dừng hẳn; Android cũng chỉ cho chụp khoảng một ảnh mỗi giây
            val next = s.screenshot() ?: break
            val join = withContext(Dispatchers.Default) { Stitch.join(shots.last(), next) } ?: break
            shots += next
            joins += join
        }
    }
    val name = "Chụp dài ${Storage.stamp()}.jpg"
    withContext(Dispatchers.IO) {
        val sink = MediaSaver.open(ctx, name, "image/jpeg")
        try {
            Photos.writeJpeg(Stitch.tall(shots, joins), sink.out, 90)
            sink.commit()?.let { made -> Undo.push("Chụp màn hình cuộn dài") { ctx.contentResolver.delete(made, null, null) } }
        } catch (e: Throwable) {
            sink.abort()
            throw e
        }
    }
    val said = if (joins.isEmpty()) "Trang này không cuộn được nên mình chỉ chụp một màn hình" else "Đã chụp và ghép ${shots.size} màn hình"
    return LocalReply("$said, ảnh ở Ảnh/GlassAgent/$name", opened = true)
}

private val PAGES = mapOf(
    "battery" to ("Pin" to listOf(Intent.ACTION_POWER_USAGE_SUMMARY, Settings.ACTION_BATTERY_SAVER_SETTINGS)),
    "access" to ("Trợ năng" to listOf(Settings.ACTION_ACCESSIBILITY_SETTINGS)),
    "display" to ("Màn hình" to listOf(Settings.ACTION_DISPLAY_SETTINGS)),
    "sound" to ("Âm thanh" to listOf(Settings.ACTION_SOUND_SETTINGS)),
    "storage" to ("Bộ nhớ" to listOf(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)),
    "notify" to ("Thông báo" to listOf("android.settings.NOTIFICATION_SETTINGS", "android.settings.ALL_APPS_NOTIFICATION_SETTINGS")),
    "location" to ("Vị trí" to listOf(Settings.ACTION_LOCATION_SOURCE_SETTINGS)),
)

private suspend fun scanCode(ctx: Context): LocalReply {
    val found = PickActivity.use(ctx, Pick.CODE) { it[0].schemeSpecificPart }
    Clips.write(ctx, found, "Quét mã QR")
    val link = LocalText.links(found).firstOrNull()
    return LocalReply("Mã chứa: ${LocalText.short(found)}\nĐã chép vào clipboard." + if (link != null) " Nói \"mở link vừa copy\" nếu bạn tin trang này." else "")
}

/** Nhóm 18: màn hình và thao tác của điện thoại. */
internal val screenActions: Map<String, LocalHandler> = mapOf(
    "172" to { _, ctx -> scanCode(ctx) },
    "173" to { m, ctx ->
        val (name, pages) = PAGES.getValue(m.args.getValue("what"))
        if (!open(ctx, *pages.map { Intent(it) }.toTypedArray(), Intent(Settings.ACTION_SETTINGS))) throw LocalError("Máy này không cho mở cài đặt $name.")
        LocalReply("Đã mở cài đặt $name.", opened = true)
    },
    "174" to { _, _ ->
        back(service())
        LocalReply("Đã về ứng dụng vừa mở trước đó.", opened = true)
    },
    "175" to { _, _ -> scroll(up = true) },
    "176" to { _, _ -> scroll(up = false) },
    "177" to { _, ctx -> longShot(ctx) },
    "178" to { _, _ ->
        val s = service()
        toTheApp(s)
        if (!s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)) throw LocalError("Ứng dụng này không cho chia đôi màn hình.")
        LocalReply("Đã bật chia đôi màn hình, bạn chọn ứng dụng thứ hai nhé.", opened = true)
    },
    "179" to { m, ctx ->
        needSettings(ctx)
        val cr = ctx.contentResolver
        val before = Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0)
        val want = if (m.op == "on") 1 else 0
        Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, want)
        if (before != want) Undo.push(m.name) { Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, before) }
        LocalReply(if (want == 1) "Đã bật tự xoay màn hình." else "Đã khóa xoay màn hình.")
    },
)
