package com.glassagent.android.agent.local

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import com.glassagent.android.MainActivity
import com.glassagent.android.data.AppState
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.sound.AmbientService
import com.glassagent.android.sound.Tones
import com.glassagent.android.ui.lumi.Calm
import com.glassagent.android.ui.lumi.CalmView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Quyền sửa cài đặt hệ thống (độ sáng, cỡ chữ, tự xoay). Chưa có thì mở trang cấp quyền. */
internal fun needSettings(ctx: Context) {
    if (Settings.System.canWrite(ctx)) return
    open(ctx, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + ctx.packageName)))
    throw NeedsGrant("Bạn bật quyền \"Sửa đổi cài đặt hệ thống\" cho GlassAgent một lần, rồi nói lại nhé.")
}

/** Một điểm trong suốt giữ màn hình sáng trên mọi ứng dụng. */
internal object Awake {
    private val main = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var end: Runnable? = null

    val on: Boolean get() = view != null

    suspend fun hold(ctx: Context, seconds: Int) = withContext(Dispatchers.Main) {
        letGo(ctx)
        val dot = View(ctx)
        val flags = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        wm(ctx).addView(dot, WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT))
        view = dot
        end = Runnable { drop(ctx) }.also { main.postDelayed(it, seconds * 1000L) }
    }

    suspend fun letGo(ctx: Context): Boolean = withContext(Dispatchers.Main) { drop(ctx) }

    private fun drop(ctx: Context): Boolean {
        end?.let(main::removeCallbacks)
        end = null
        val held = view ?: return false
        view = null
        runCatching { wm(ctx).removeView(held) }
        return true
    }

    private fun wm(ctx: Context) = ctx.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
}

private suspend fun awake(m: LocalMatch, ctx: Context): LocalReply {
    if (m.op == "off") return LocalReply(if (Awake.letGo(ctx)) "Màn hình sẽ tự tắt như bình thường." else "Hiện mình không giữ màn hình sáng.")
    if (!Settings.canDrawOverlays(ctx)) {
        open(ctx, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)))
        throw NeedsGrant("Bạn bật quyền \"Hiển thị trên ứng dụng khác\" cho GlassAgent một lần, rồi nói lại nhé.")
    }
    val seconds = m.args.getValue("sec").toInt()
    Awake.hold(ctx, seconds)
    Undo.push("Giữ màn hình sáng") { Awake.letGo(ctx) }
    return LocalReply("Mình giữ màn hình sáng trong ${LocalClock.spokenLength(seconds)}, sau đó máy tự tắt màn hình như thường.")
}

private fun fontSize(m: LocalMatch, ctx: Context): LocalReply {
    needSettings(ctx)
    val cr = ctx.contentResolver
    val before = Settings.System.getFloat(cr, Settings.System.FONT_SCALE, 1f)
    val want = when (m.op) {
        "up" -> before + 0.15f
        "down" -> before - 0.15f
        else -> 1f
    }.coerceIn(0.85f, 1.3f)
    if (want == before) return LocalReply(if (m.op == "reset") "Cỡ chữ đang ở mức mặc định rồi." else "Cỡ chữ đã ở mức ${if (m.op == "up") "lớn" else "nhỏ"} nhất rồi.")
    Settings.System.putFloat(cr, Settings.System.FONT_SCALE, want)
    Undo.push("Cỡ chữ") { Settings.System.putFloat(cr, Settings.System.FONT_SCALE, before) }
    return LocalReply("Cỡ chữ của điện thoại đang ở ${(want * 100).roundToInt()}%.")
}

/** Mở một màn hình yên tĩnh trong GlassAgent. Đang ở ứng dụng khác thì mở GlassAgent lên trước. */
internal fun showCalm(ctx: Context, view: CalmView, said: String): LocalReply {
    Calm.view = view
    val opened = !AppForeground.inApp.value
    if (opened && !open(ctx, Intent(ctx, MainActivity::class.java))) {
        Calm.view = null
        throw LocalError("Bạn mở GlassAgent rồi ra lệnh lại nhé.")
    }
    return LocalReply(said, opened)
}

private fun workout(m: LocalMatch, ctx: Context): LocalReply {
    if (m.op == "off") {
        val on = Calm.view is CalmView.Workout
        if (on) Calm.view = null
        return LocalReply(if (on) "Đã dừng bài tập." else "Hiện không có bài tập nào đang chạy.")
    }
    val work = m.args.getValue("work").toInt()
    val rest = m.args.getValue("rest").toInt()
    val rounds = m.args.getValue("n").toDouble().toInt()
    if (work !in 5..600 || rest !in 5..600 || rounds !in 1..50) throw LocalError("Mỗi lượt tập hoặc nghỉ từ 5 đến 600 giây, tối đa 50 hiệp nhé.")
    return showCalm(ctx, CalmView.Workout(work, rest, rounds), "Bắt đầu $rounds hiệp, mỗi hiệp $work giây tập và $rest giây nghỉ, hết khoảng ${LocalClock.spokenLength((work + rest) * rounds - rest)}.")
}

/** Mở một trang cài đặt cho việc Android không để ứng dụng tự làm. */
private fun page(ctx: Context, said: String, vararg pages: String): LocalReply {
    if (!open(ctx, *pages.map { Intent(it) }.toTypedArray())) throw LocalError("Máy này không cho mở trang cài đặt đó.")
    return LocalReply(said, opened = true)
}

/** Nhóm 16 và 17: đỡ mỏi mắt, tập trung, thư giãn. */
internal val comfortActions: Map<String, LocalHandler> = mapOf(
    "151" to { m, ctx ->
        page(ctx, "Android không cho ứng dụng tự gạt công tắc này. Mình đã mở trang Ánh sáng đêm, bạn chạm để ${if (m.op == "on") "bật" else "tắt"} nhé.", Settings.ACTION_NIGHT_DISPLAY_SETTINGS, Settings.ACTION_DISPLAY_SETTINGS)
    },
    "153" to { m, ctx -> fontSize(m, ctx) },
    "154" to { m, ctx ->
        page(
            ctx, "Android không cho ứng dụng tự đổi màu cả màn hình. Mình đã mở trang Trợ năng, bạn vào Chỉnh màu rồi ${if (m.op == "on") "bật và chọn Thang độ xám" else "tắt đi"} nhé.",
            "com.android.settings.ACCESSIBILITY_COLOR_SPACE_SETTINGS", Settings.ACTION_ACCESSIBILITY_SETTINGS,
        )
    },
    "155" to { m, ctx ->
        val name = AmbientService.NAMES[m.op]
        if (name == null) {
            val on = AmbientService.playing != null
            AmbientService.stop(ctx)
            LocalReply(if (on) "Đã tắt tiếng nền." else "Hiện không có tiếng nền nào đang phát.")
        } else {
            runCatching { AmbientService.play(ctx, m.op) }.onFailure { throw LocalError("Bạn mở GlassAgent lên rồi ra lệnh lại nhé, Android không cho phát tiếng khi app đang đóng.") }
            Undo.push("Tiếng nền") { AmbientService.stop(ctx) }
            LocalReply("Đang phát $name, tắt màn hình vẫn kêu. Nói \"tắt $name\" để dừng.")
        }
    },
    "156" to { _, _ ->
        try {
            withContext(Dispatchers.Default) { Tones.ring() }
        } catch (_: IllegalStateException) {
            throw LocalError("Máy đang bận loa nên chưa phát được tiếng chuông, bạn thử lại nhé.")
        }
        LocalReply("Đã rung một tiếng chuông pha lê.")
    },
    "157" to { m, ctx -> awake(m, ctx) },
    "158" to { m, _ ->
        val theme = AppState.theme.value
        val auto = AppState.wallpaperAuto.value
        AppState.wallpaperAuto.set("off") // đang tự đổi theo giờ thì màu vừa chọn sẽ mất ngay
        AppState.theme.set(m.op)
        Undo.push("Đổi hình nền") {
            AppState.theme.set(theme)
            AppState.wallpaperAuto.set(auto)
        }
        LocalReply("Đã đổi hình nền GlassAgent sang màu ${if (m.op == "white") "trắng" else "đen"}.")
    },
    "160" to { _, ctx -> showCalm(ctx, CalmView.Clock, "Đã mở đồng hồ toàn màn hình. Chạm vào màn hình để đóng.") },
    "163" to { _, ctx -> showCalm(ctx, CalmView.Breathe, "Mình thở cùng nhau một phút nhé: hít vào 4 giây, giữ 7 giây, thở ra 8 giây.") },
    "164" to { m, ctx -> workout(m, ctx) },
)
