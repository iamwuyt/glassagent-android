package com.glassagent.android.agent

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Một mục Agent đọc được trong lúc làm, để người dùng nhắc lại bằng "cái thứ 2". */
data class RunItem(val title: String, val where: String = "", val note: String = "")

/** Vì sao việc dừng, ghi vào thẻ. */
object RunWhy {
    const val DONE = "done"
    const val TIME = "time_up"
    const val COUNT = "count_done"
    const val ASKED = "asked"
    const val HELD = "held"
    const val STUCK = "stuck"
    const val STEPS = "step_cap"
    const val USER = "user_stop"
    const val LOCKED = "locked"
    const val ERROR = "error"
}

/**
 * Thẻ tóm tắt một lần chạy, app tự ghi từ nhật ký, không tốn token. Cùng cấu trúc với thẻ trên PC.
 * Thẻ có thể chứa chữ đọc được và bản nháp nên chỉ nằm trong cuộc trò chuyện, không vào tệp nhật ký xuất ra.
 */
object RunCard {
    private const val DID = 6
    private const val ERRORS = 5
    const val ITEMS = 20

    fun of(
        r: RunLog.Run, goal: String, stop: StopRule, counted: Int = 0, end: String = "", pausedSec: Int = 0,
        items: List<RunItem> = emptyList(), draft: String = "", now: Long = System.currentTimeMillis(),
    ): String {
        val ran = ((if (r.endedAt > 0) r.endedAt else now) - r.startedAt).coerceAtLeast(0) / 1000
        val steps = r.entries.filter { it.tier != RunLog.Tier.STOP }
        val o = JSONObject().put("goal", goal.take(500))
        if (stop.timed || stop.counted) o.put("stop", JSONObject().apply {
            if (stop.timed) put("minutes", if (stop.seconds % 60 == 0) stop.seconds / 60 else stop.seconds / 60.0)
            if (stop.counted) put("count", stop.count).put("unit", stop.thing)
        })
        o.put("started_at", SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.US).format(Date(r.startedAt))).put("ran_sec", ran)
        if (pausedSec > 0) o.put("paused_sec", pausedSec)
        o.put("steps_ok", steps.count { it.ok }).put("steps_failed", steps.count { !it.ok })
        if (stop.counted) o.put("counted", counted)
        o.put("did", JSONArray(JobReport.tally(r).take(DID).map { JSONObject().put("action", it.first).put("times", it.second) }))
        val bad = steps.filter { !it.ok }.groupBy { it.action to it.note }.entries.sortedByDescending { it.value.last().n }.take(ERRORS)
        o.put("errors", JSONArray(bad.map { (k, v) -> JSONObject().put("step", v.last().n).put("what", k.first).put("why", k.second).put("times", v.size) }))
        o.put("end", end.ifEmpty { "running" })
        if (items.isNotEmpty()) o.put("items", JSONArray(items.take(ITEMS).mapIndexed { i, it ->
            JSONObject().put("n", i + 1).put("title", it.title).put("where", it.where).put("note", it.note)
        }))
        if (draft.isNotEmpty()) o.put("draft", draft)
        return o.toString()
    }

    private fun read(card: String): JSONObject? = try {
        if (card.isEmpty()) null else JSONObject(card)
    } catch (_: Exception) {
        null
    }

    /** Bản nháp đã soạn mà chưa gửi. */
    fun draft(card: String): String = read(card)?.optString("draft").orEmpty()

    /** Việc trong thẻ có hẹn giờ hoặc đếm số lần. */
    fun limited(card: String): Boolean = read(card)?.has("stop") == true

    /** Các mục đọc được viết bằng chữ, dùng khi AI không viết được báo cáo. */
    fun list(items: List<RunItem>): String = items.mapIndexed { i, it ->
        "${i + 1}. " + listOf(it.title, it.note, it.where.let { w -> if (w.isEmpty()) "" else "($w)" }).filter { s -> s.isNotEmpty() }.joinToString(". ").replace(". (", " (")
    }.joinToString("\n")
}
