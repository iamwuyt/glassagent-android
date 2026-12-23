package com.glassagent.android.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.widget.RemoteViews
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import com.glassagent.android.R
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.RunUi
import com.glassagent.android.assist.AssistActivity
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.data.AppState
import com.glassagent.android.data.GlassMode
import com.glassagent.android.data.Greetings
import com.glassagent.android.data.ScheduleItem
import com.glassagent.android.data.ScheduleRepository
import com.glassagent.android.ui.lumi.LumiMood
import com.glassagent.android.ui.lumi.LumiFrame
import com.glassagent.android.ui.lumi.LumiRenderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDateTime

class LumiWidget : LumiWidgetProvider()
class LumiTallWidget : LumiWidgetProvider()
class TalkWidget : LumiWidgetProvider()
class ScheduleWidget : LumiWidgetProvider()
class NextWidget : LumiWidgetProvider()
class PcWidget : LumiWidgetProvider()

/** Hệ thống gọi khi đặt widget và 30 phút một lần; chạm vào Lumi hoặc công tắc lịch cũng gửi về đây. */
abstract class LumiWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) = LumiWidgets.refresh(ctx)

    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            LumiWidgets.TAP -> LumiWidgets.onLumiTap(ctx) { goAsync() }
            LumiWidgets.TOGGLE -> LumiWidgets.toggleSchedule(ctx, intent.getStringExtra("id"))
            else -> super.onReceive(ctx, intent)
        }
    }
}

/** Sáu widget màn hình chính: nội dung lấy thẳng từ trạng thái của app, màu theo kiểu kính đang chọn. */
object LumiWidgets {
    const val TAP = "com.glassagent.android.widget.TAP"
    const val TOGGLE = "com.glassagent.android.widget.TOGGLE"
    private const val DOUBLE_TAP_MS = 700L

    /** Các nét mặt khi chạm, bắt đầu bằng nét đang hiện sẵn. */
    internal val FACES = listOf(LumiMood.HAPPY, LumiMood.WINK, LumiMood.CUTE, LumiMood.SMILE, LumiMood.CURIOUS, LumiMood.ZEN, LumiMood.LOOK_LEFT)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var face = 0
    private var lastTap = 0L

    /** Vẽ lại widget mỗi khi thứ đang hiện trên đó đổi. */
    fun watch(ctx: Context) {
        // Khi app chỉ chạy nền thì không có giao diện Compose nào báo thay đổi giúp, nên tự báo.
        val writes = Channel<Unit>(Channel.CONFLATED)
        Snapshot.registerGlobalWriteObserver { writes.trySend(Unit) }
        scope.launch { for (w in writes) Snapshot.sendApplyNotifications() }
        val shown = snapshotFlow {
            listOf(AppState.glassMode.value, AppState.widgetGlass.value, AppState.widgetGreet.value, AppState.schedules.toList(), AppState.pcClipboard.take(160), AppState.micToPc, PcBridge.connected, PcBridge.pcName, smartStops())
        }
        scope.launch {
            combine(shown, AgentRuntime.ui.map { statusOf(it) }.distinctUntilChanged()) { a, b -> a to b }
                .distinctUntilChanged()
                .collectLatest {
                    delay(300)
                    refresh(ctx)
                }
        }
    }

    fun refresh(ctx: Context) {
        val manager = AppWidgetManager.getInstance(ctx) ?: return
        for (kind in Kind.entries) {
            val name = ComponentName(ctx, kind.provider)
            if (manager.getAppWidgetIds(name).isNotEmpty()) manager.updateAppWidget(name, build(ctx, kind))
        }
    }

    enum class Kind(val provider: Class<out LumiWidgetProvider>, val layout: Int) {
        LUMI(LumiWidget::class.java, R.layout.widget_lumi_square),
        TALL(LumiTallWidget::class.java, R.layout.widget_lumi_tall),
        TALK(TalkWidget::class.java, R.layout.widget_talk),
        SCHEDULE(ScheduleWidget::class.java, R.layout.widget_schedule),
        NEXT(NextWidget::class.java, R.layout.widget_next),
        PC(PcWidget::class.java, R.layout.widget_pc),
    }

    enum class Status(val label: String, val dot: Int, val mood: LumiMood?) {
        READY("Sẵn sàng · Chạm đổi", R.drawable.widget_dot_green, null),
        RUNNING("Lumi đang làm việc", R.drawable.widget_dot_orange, LumiMood.THINK),
        PAUSED("Đang tạm dừng", R.drawable.widget_dot_gray, LumiMood.PAUSE),
        ASKING("Chờ bạn xác nhận", R.drawable.widget_dot_orange, LumiMood.ASK),
    }

    fun statusOf(s: RunUi): Status = when {
        s.approvalText != null -> Status.ASKING
        s.running && s.paused -> Status.PAUSED
        s.running -> Status.RUNNING
        else -> Status.READY
    }

    /** Lịch sẽ chạy sớm nhất; không có lịch nào đang bật thì trả về lịch đầu tiên để còn bật lại được. */
    fun nextSchedule(all: List<ScheduleItem>, now: Long): ScheduleItem? =
        all.filter { it.enabled }.minByOrNull { ScheduleRepository.nextTrigger(it.hour, it.minute, it.freq, now) } ?: all.firstOrNull()

    fun smartStops(): String {
        val on = listOfNotNull(
            "Pin".takeIf { AppState.lowBattery.value }, "Wi-Fi".takeIf { AppState.wifiLost.value }, "Captcha".takeIf { AppState.captcha.value },
        )
        return if (on.isEmpty()) "Smart Stop đang tắt" else "Smart Stop: " + on.joinToString(" · ")
    }

    /** Lời chào theo buổi. Hệ thống gọi vẽ lại 30 phút một lần nên câu tự đổi khi sang buổi khác. */
    fun greeting(now: LocalDateTime = LocalDateTime.now()): String =
        Greetings.pick(AppState.userName.value, Greetings.slotOf(now.hour), AppState.greetSeed.value + now.dayOfYear)

    fun build(ctx: Context, kind: Kind, blink: Float = 0f): RemoteViews {
        val v = RemoteViews(ctx.packageName, kind.layout)
        val glass = AppState.widgetGlass.value.ifEmpty { null }?.let(GlassMode::fromKey) ?: AppState.glass()
        val light = glass == GlassMode.LIGHT
        val status = statusOf(AgentRuntime.ui.value)
        v.setInt(
            R.id.w_root, "setBackgroundResource",
            when (glass) {
                GlassMode.LIGHT -> R.drawable.widget_bg_light
                GlassMode.DARK -> R.drawable.widget_bg_dark
                GlassMode.LIQUID -> R.drawable.widget_bg_liquid
            },
        )
        val main = if (light) 0xFF0B0F19.toInt() else Color.WHITE
        val sub = if (light) 0xFF475569.toInt() else 0xFFCBD5E1.toInt()
        val accent = if (light) 0xFFC2410C.toInt() else 0xFFFDBA74.toInt()
        val next = nextSchedule(AppState.schedules.toList(), System.currentTimeMillis())
        when (kind) {
            Kind.LUMI, Kind.TALL -> {
                v.setImageViewBitmap(R.id.w_lumi, lumi(status.mood ?: FACES[face], light, blink))
                v.setOnClickPendingIntent(R.id.w_root, broadcast(ctx, kind.provider, TAP))
                if (kind == Kind.TALL) {
                    v.setImageViewResource(R.id.w_dot, status.dot)
                    // Lời chào chỉ hiện lúc rảnh; Lumi đang làm việc thì phải thấy đang làm gì.
                    val greet = AppState.widgetGreet.value && status == Status.READY
                    v.setTextViewText(R.id.w_title, if (greet) greeting() else status.label)
                    v.setInt(R.id.w_title, "setMaxLines", if (greet) 3 else 1)
                    v.setTextColor(R.id.w_kind, sub)
                    v.setTextColor(R.id.w_title, main)
                    v.setTextColor(R.id.w_sub, sub)
                }
            }
            Kind.TALK -> {
                v.setImageViewBitmap(R.id.w_lumi, lumi(status.mood ?: LumiMood.HAPPY, light, 0f))
                v.setTextColor(R.id.w_kind, accent)
                v.setTextColor(R.id.w_title, main)
                v.setTextColor(R.id.w_sub, sub)
                v.setOnClickPendingIntent(R.id.w_root, talk(ctx))
            }
            Kind.SCHEDULE -> {
                v.setTextColor(R.id.w_kind, accent)
                v.setTextViewText(R.id.w_time, next?.let(::clock) ?: "--:--")
                v.setTextColor(R.id.w_time, if (next?.enabled == true) main else sub)
                v.setTextViewText(R.id.w_title, next?.let { "${it.sourceName}, ${ScheduleRepository.freqLabel(it.freq).lowercase()}" } ?: "Chưa có lịch, chạm để tạo")
                v.setTextColor(R.id.w_title, main)
                v.setTextViewText(R.id.w_sub, smartStops())
                v.setTextColor(R.id.w_sub, sub)
                v.setImageViewResource(R.id.w_switch, if (next?.enabled == true) R.drawable.widget_switch_on else R.drawable.widget_switch_off)
                v.setContentDescription(R.id.w_switch, if (next?.enabled == true) "Tắt lịch" else "Bật lịch")
                v.setViewVisibility(R.id.w_switch, if (next == null) android.view.View.INVISIBLE else android.view.View.VISIBLE)
                if (next != null) v.setOnClickPendingIntent(R.id.w_switch, broadcast(ctx, kind.provider, TOGGLE, next.id))
                v.setOnClickPendingIntent(R.id.w_root, open(ctx, WidgetActionActivity.SCHEDULES))
            }
            Kind.NEXT -> {
                v.setTextColor(R.id.w_kind, sub)
                v.setTextViewText(R.id.w_title, next?.takeIf { it.enabled }?.let { clock(it) + " · " + it.sourceName } ?: "Chưa có lịch")
                v.setTextColor(R.id.w_title, main)
                v.setOnClickPendingIntent(R.id.w_talk, talk(ctx))
                v.setOnClickPendingIntent(R.id.w_root, open(ctx, WidgetActionActivity.SCHEDULES))
            }
            Kind.PC -> {
                val online = PcBridge.connected
                v.setTextColor(R.id.w_kind, accent)
                v.setTextViewText(R.id.w_pc, if (online) PcBridge.pcName.ifBlank { "Đã nối PC" } else "Chưa nối PC")
                v.setTextColor(R.id.w_pc, if (!online) sub else if (light) 0xFF047857.toInt() else 0xFF6EE7B7.toInt())
                val clip = AppState.pcClipboard.trim().replace(Regex("\\s+"), " ").take(160)
                v.setTextViewText(R.id.w_title, if (clip.isEmpty()) "Chưa có nội dung sao chép từ PC" else "Clipboard: $clip")
                v.setTextColor(R.id.w_title, main)
                val plain = if (light) R.drawable.widget_btn else R.drawable.widget_btn_dark
                v.setInt(R.id.w_paste, "setBackgroundResource", plain)
                v.setTextColor(R.id.w_paste, main)
                v.setInt(R.id.w_mic, "setBackgroundResource", if (AppState.micToPc) R.drawable.widget_btn_main else plain)
                v.setTextColor(R.id.w_mic, if (AppState.micToPc) Color.WHITE else main)
                v.setTextViewText(R.id.w_mic, if (AppState.micToPc) "Tắt micro" else "Micro PC")
                v.setOnClickPendingIntent(R.id.w_paste, open(ctx, WidgetActionActivity.PASTE))
                v.setOnClickPendingIntent(R.id.w_mic, open(ctx, WidgetActionActivity.MIC))
                v.setOnClickPendingIntent(R.id.w_root, open(ctx, WidgetActionActivity.PC))
            }
        }
        return v
    }

    private fun clock(s: ScheduleItem) = "%02d:%02d".format(s.hour, s.minute)

    private fun lumi(mood: LumiMood, light: Boolean, blink: Float): Bitmap {
        val bmp = Bitmap.createBitmap(LUMI_PX, LUMI_PX, Bitmap.Config.ARGB_8888)
        LumiRenderer().draw(Canvas(bmp), LUMI_PX.toFloat(), STILL_AT, LumiFrame(mood).apply { lidY = 1 - 0.92 * blink; flow = STILL_AT.toDouble() }, light)
        return bmp
    }

    /** Chạm một lần thì chớp mắt đổi nét, chạm nhanh hai lần thì gọi trợ lý (giữ lâu trên widget là lệnh dời chỗ của màn hình chính). */
    fun onLumiTap(ctx: Context, async: () -> android.content.BroadcastReceiver.PendingResult) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTap < DOUBLE_TAP_MS) {
            lastTap = 0
            try {
                talk(ctx).send()
            } catch (_: PendingIntent.CanceledException) {
            }
            return
        }
        lastTap = now
        val done = async()
        scope.launch {
            try {
                for (k in listOf(0.6f, 1f)) blinkFrame(ctx, k)
                face = (face + 1) % FACES.size
                for (k in listOf(0.5f, 0f)) blinkFrame(ctx, k)
            } finally {
                done.finish()
            }
        }
    }

    private suspend fun blinkFrame(ctx: Context, blink: Float) {
        val manager = AppWidgetManager.getInstance(ctx) ?: return
        for (kind in listOf(Kind.LUMI, Kind.TALL)) {
            val name = ComponentName(ctx, kind.provider)
            if (manager.getAppWidgetIds(name).isNotEmpty()) manager.updateAppWidget(name, build(ctx, kind, blink))
        }
        delay(55)
    }

    fun toggleSchedule(ctx: Context, id: String?) {
        val i = AppState.schedules.indexOfFirst { it.id == id }
        if (i < 0) return
        val item = AppState.schedules[i].let { it.copy(enabled = !it.enabled) }
        AppState.schedules[i] = item
        AppState.saveSchedules()
        if (item.enabled) ScheduleRepository.schedule(ctx.applicationContext, item) else ScheduleRepository.cancel(ctx.applicationContext, item)
        refresh(ctx)
    }

    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    private fun broadcast(ctx: Context, to: Class<*>, action: String, id: String = ""): PendingIntent =
        PendingIntent.getBroadcast(ctx, id.hashCode(), Intent(ctx, to).setAction(action).putExtra("id", id), FLAGS)

    private fun talk(ctx: Context): PendingIntent =
        PendingIntent.getActivity(ctx, 0, Intent(ctx, AssistActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS)

    private fun open(ctx: Context, what: String): PendingIntent =
        PendingIntent.getActivity(ctx, 0, Intent(ctx, WidgetActionActivity::class.java).setAction(what).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS)

    private const val LUMI_PX = 360

    /** Thời điểm của hình tĩnh, chọn lúc mắt đang mở. */
    private const val STILL_AT = 0.4f
}
