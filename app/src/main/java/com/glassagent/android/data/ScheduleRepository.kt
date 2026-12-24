package com.glassagent.android.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.Rounds
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

object ScheduleRepository {
    private fun file(ctx: Context) = File(ctx.filesDir, "schedules.json")

    fun load(ctx: Context): List<ScheduleItem> {
        return try {
            val f = file(ctx)
            if (!f.exists()) return emptyList()
            val a = JSONArray(f.readText())
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                ScheduleItem(
                    id = o.getString("id"),
                    sourceId = o.optString("sourceId", "current"),
                    sourceName = o.optString("sourceName", ""),
                    hour = o.optInt("hour", 8),
                    minute = o.optInt("minute", 0),
                    freq = o.optString("freq", "daily"),
                    enabled = o.optBoolean("enabled", true),
                    rounds = Rounds.clamp(o.optInt("rounds", Rounds.DEFAULT)),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save(ctx: Context, list: List<ScheduleItem>) {
        try {
            val a = JSONArray()
            list.forEach {
                a.put(
                    JSONObject().put("id", it.id).put("sourceId", it.sourceId).put("sourceName", it.sourceName)
                        .put("hour", it.hour).put("minute", it.minute).put("freq", it.freq).put("enabled", it.enabled)
                        .put("rounds", it.rounds)
                )
            }
            file(ctx).writeSafely(a.toString())
        } catch (_: Exception) {
        }
    }

    /** Mốc kích hoạt kế tiếp (đã bỏ qua Thứ 7, Chủ nhật nếu chọn Thứ 2 đến 6). */
    fun nextTrigger(hour: Int, minute: Int, freq: String, fromMillis: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = fromMillis
        c.set(Calendar.HOUR_OF_DAY, hour)
        c.set(Calendar.MINUTE, minute)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        if (c.timeInMillis <= fromMillis) c.add(Calendar.DAY_OF_YEAR, 1)
        if (freq == "weekdays") {
            while (c.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY || c.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) {
                c.add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        return c.timeInMillis
    }

    fun freqLabel(f: String): String = when (f) {
        "weekdays" -> "Thứ 2–6"
        "once" -> "Một lần"
        else -> "Hàng ngày"
    }

    private fun pending(ctx: Context, item: ScheduleItem): PendingIntent {
        val i = Intent(ctx, ScheduleReceiver::class.java).putExtra("id", item.id)
        return PendingIntent.getBroadcast(
            ctx, item.id.hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun schedule(ctx: Context, item: ScheduleItem) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val t = nextTrigger(item.hour, item.minute, item.freq, System.currentTimeMillis())
        val pi = pending(ctx, item)
        try {
            val canExact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
            if (canExact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi)
            AppState.log("Lịch", "Hẹn ${item.sourceName} lúc %02d:%02d (${freqLabel(item.freq)})".format(item.hour, item.minute))
        } catch (e: Exception) {
            AppState.log("Lịch", "Không đặt được báo thức: ${e.message}")
        }
    }

    fun cancel(ctx: Context, item: ScheduleItem) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pending(ctx, item))
    }
}

class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val item = AppState.schedules.firstOrNull { it.id == id } ?: return
        if (!item.enabled) return
        AppState.log("Lịch", "Đến giờ chạy: ${item.sourceName}")
        val skill = if (item.sourceId == "current") AppState.currentScript
        else AppState.findSkill(item.sourceId)
        if (skill == null) {
            AppState.log("Lịch", "Không tìm thấy kịch bản để chạy")
        } else {
            val app = context.applicationContext
            ScheduleStart.go(app, item.sourceName) { AgentRuntime.startSkill(app, skill, rounds = item.rounds) }
        }
        if (item.freq == "once") {
            val i = AppState.schedules.indexOfFirst { it.id == id }
            if (i >= 0) AppState.schedules[i] = item.copy(enabled = false)
            AppState.saveSchedules()
        } else {
            ScheduleRepository.schedule(context, item)
        }
    }
}
