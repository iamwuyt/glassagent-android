package com.glassagent.android.agent

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import com.glassagent.android.data.AppState
import com.glassagent.android.data.writeSafely
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Nhật ký từng bước của mỗi lần chạy: bước, thời gian, kết quả, ảnh thu nhỏ khi lỗi.
 * Lưu tối đa 20 lần chạy gần nhất trong bộ nhớ riêng của app; xuất được 1 tệp JSON để gửi PC hoặc Claude, nên không ghi
 * chữ Agent đã gõ hộ người dùng.
 */
object RunLog {
    private const val KEEP = 20
    internal const val LOCAL = "_local"

    /** Lặp vô hạn có thể chạy cả đêm: vượt mức này thì bỏ các bước cũ nhất. */
    private const val MAX_ENTRIES = 1000

    /** Tầng an toàn của một bước, cùng tên với nhật ký trên PC (backend/run_log.py). */
    enum class Tier(val key: String, val label: String) {
        GREEN("green", "Tầng Xanh"), ORANGE("orange", "Tầng Cam"), RED("red", "Tầng Đỏ"), STOP("smart_stop", "Smart Stop");

        companion object {
            fun of(key: String): Tier = entries.firstOrNull { it.key == key } ?: GREEN
        }
    }

    data class Entry(
        val t: Long,
        val step: String,
        val action: String,
        val ok: Boolean,
        val ms: Long,
        val note: String,
        val thumb: String?,
        val tier: Tier = Tier.GREEN,
        /** Số thứ tự trong lần chạy, bắt đầu từ 1. */
        val n: Int = 0,
        /** Điểm chạm theo tỷ lệ 0 đến 1; âm = bước không chạm vào đâu. */
        val x: Float = -1f,
        val y: Float = -1f,
        /** Model AI đã quyết định bước này; trống = bước không cần AI. */
        val model: String = "",
        /** Thời gian chờ AI trả lời cho bước này, kể cả lúc chờ lượt; 0 = làm luôn, không hỏi AI. */
        val thinkMs: Long = 0,
    )

    data class Run(
        val id: String,
        val label: String,
        val startedAt: Long,
        var endedAt: Long = 0,
        var summary: String = "",
        val entries: MutableList<Entry> = ArrayList(),
        val sessionId: String = "",
    )

    /** Tăng mỗi khi có bước mới hoặc lần chạy kết thúc, để màn hình nhật ký vẽ lại. */
    val changed = MutableStateFlow(0)

    @Volatile
    private var current: Run? = null

    private fun dir(ctx: Context) = File(ctx.filesDir, "runlogs").apply { mkdirs() }

    fun start(label: String, sessionId: String = ""): Run {
        val r = Run("run_" + System.currentTimeMillis(), label, System.currentTimeMillis(), sessionId = sessionId)
        current = r
        changed.update { it + 1 }
        return r
    }

    fun add(
        step: String, action: String, ok: Boolean, ms: Long, note: String = "", shot: Bitmap? = null,
        tier: Tier = Tier.GREEN, x: Float = -1f, y: Float = -1f, model: String = "", thinkMs: Long = 0,
    ) {
        val r = current ?: return
        val small = shot?.let { thumb(it) }
        synchronized(r) {
            val n = (r.entries.lastOrNull()?.n ?: 0) + 1
            r.entries.add(Entry(System.currentTimeMillis(), step, action, ok, ms, note.take(200), small, tier, n, x, y, model, thinkMs))
            if (r.entries.size > MAX_ENTRIES) r.entries.subList(0, MAX_ENTRIES / 2).clear()
        }
        changed.update { it + 1 }
    }

    /** Bản chụp của lần chạy đang diễn ra ([id] trống) hoặc một lần đã lưu. */
    fun load(ctx: Context, id: String? = null): Run? {
        current?.let { r -> if (id == null || r.id == id) return synchronized(r) { r.copy(entries = r.entries.toMutableList()) } }
        return try {
            id?.let { fromJson(JSONObject(File(dir(ctx), "$it.json").readText())) }
        } catch (_: Exception) {
            null
        }
    }

    /** Lần chạy gần nhất của một phiên trò chuyện, kể cả đang chạy. */
    fun latestOf(ctx: Context, sessionId: String): String? =
        current?.takeIf { it.sessionId == sessionId }?.id ?: list(ctx).firstOrNull { it.sessionId == sessionId }?.id

    fun thumb(b: Bitmap): String {
        val w = 200
        val scaled = if (b.width > w) Bitmap.createScaledBitmap(b, w, (b.height * w.toFloat() / b.width).toInt(), true) else b
        val os = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 55, os)
        return Base64.encodeToString(os.toByteArray(), Base64.NO_WRAP)
    }

    fun finish(ctx: Context, summary: String) {
        val r = current ?: return
        current = null
        r.endedAt = System.currentTimeMillis()
        r.summary = summary
        store(ctx, r)
    }

    /** Lưu lần chạy; tác vụ tại máy đếm riêng để vài câu lệnh ngắn không đẩy mất nhật ký của Agent. */
    private fun store(ctx: Context, r: Run) {
        // Phiên tạm không để lại dấu vết trên máy.
        if (r.sessionId.isNotEmpty() && r.sessionId == AppState.tempSession) return
        try {
            File(dir(ctx), r.id + ".json").writeSafely(toJson(r).toString())
            dir(ctx).listFiles().orEmpty().groupBy { it.name.endsWith("$LOCAL.json") }.values
                .forEach { files -> files.sortedByDescending { it.name }.drop(KEEP).forEach { it.delete() } }
        } catch (_: Exception) {
        }
        changed.update { it + 1 }
    }

    /** Một tác vụ tại máy (0 token) là một lần chạy một bước, không đụng tới lần chạy của Agent đang diễn ra. */
    fun saveLocal(ctx: Context, said: String, sessionId: String, startedAt: Long, action: String, ok: Boolean, result: String, tier: Tier) {
        val now = System.currentTimeMillis()
        val entry = Entry(now, "1", action, ok, now - startedAt, result.take(200), null, tier, 1)
        store(ctx, Run("run_$startedAt$LOCAL", said.take(60), startedAt, now, if (ok) "Đã xong tại máy" else "Chưa làm được", mutableListOf(entry), sessionId))
    }

    fun toJson(r: Run): JSONObject {
        val a = JSONArray()
        synchronized(r) {
            r.entries.forEach { e ->
                val o = JSONObject().put("time", e.t).put("step", e.step).put("action", e.action).put("ok", e.ok)
                    .put("ms", e.ms).put("note", e.note).put("tier", e.tier.key).put("n", e.n)
                if (e.x >= 0) o.put("x", e.x.toDouble()).put("y", e.y.toDouble())
                if (e.model.isNotEmpty()) o.put("model", e.model)
                if (e.thinkMs > 0) o.put("thinkMs", e.thinkMs)
                if (e.thumb != null) o.put("thumbJpegBase64", e.thumb)
                a.put(o)
            }
        }
        return JSONObject().put("id", r.id).put("label", r.label).put("startedAt", r.startedAt)
            .put("endedAt", r.endedAt).put("summary", r.summary).put("sessionId", r.sessionId).put("entries", a)
    }

    fun fromJson(o: JSONObject): Run {
        val a = o.optJSONArray("entries") ?: JSONArray()
        return Run(
            o.optString("id"), o.optString("label"), o.optLong("startedAt"), o.optLong("endedAt"), o.optString("summary"),
            MutableList(a.length()) { i ->
                val e = a.getJSONObject(i)
                Entry(
                    e.optLong("time"), e.optString("step"), e.optString("action"), e.optBoolean("ok", true), e.optLong("ms"), e.optString("note"),
                    e.optString("thumbJpegBase64").ifEmpty { null }, Tier.of(e.optString("tier")), e.optInt("n", i + 1),
                    e.optDouble("x", -1.0).toFloat(), e.optDouble("y", -1.0).toFloat(), e.optString("model"), e.optLong("thinkMs"),
                )
            },
            o.optString("sessionId"),
        )
    }

    /** Tóm tắt bằng chữ để dán vào tin nhắn. */
    fun summaryText(r: Run): String {
        val count = Tier.entries.map { t -> t to r.entries.count { it.tier == t } }.filter { it.second > 0 }
        return listOf(
            r.label, (r.entries.lastOrNull()?.n ?: 0).toString() + " bước, " + duration(r), count.joinToString(", ") { it.first.label + ": " + it.second },
            r.entries.count { !it.ok }.let { if (it > 0) "$it bước không thành công" else "" }, r.summary,
        ).filter { it.isNotBlank() }.joinToString("\n")
    }

    /** Các model đã làm việc này và số bước của từng model, nhiều nhất trước. */
    fun models(r: Run): String = r.entries.filter { it.model.isNotEmpty() }.groupingBy { it.model }.eachCount()
        .entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key} ${it.value} bước" }

    /** Trung bình mỗi lần hỏi AI mất bao lâu; trống nếu lần chạy không hỏi AI. */
    fun thinking(r: Run): String {
        val asked = r.entries.filter { it.thinkMs > 0 }
        if (asked.isEmpty()) return ""
        return "AI trả lời trung bình ${seconds(asked.sumOf { it.thinkMs } / asked.size)}, hỏi ${asked.size} lần cho ${r.entries.size} bước"
    }

    fun seconds(ms: Long): String = String.format(Locale.US, "%.1f", ms / 1000.0).replace('.', ',') + " giây"

    fun duration(r: Run, now: Long = System.currentTimeMillis()): String {
        val s = ((if (r.endedAt > 0) r.endedAt else now) - r.startedAt).coerceAtLeast(0) / 1000
        return if (s >= 3600) "%d giờ %02d phút".format(s / 3600, s / 60 % 60) else "%d phút %02d giây".format(s / 60, s % 60)
    }

    data class Summary(val id: String, val label: String, val startedAt: Long, val summary: String, val steps: Int, val failed: Int, val sessionId: String = "")

    fun list(ctx: Context): List<Summary> = (dir(ctx).listFiles() ?: emptyArray())
        .sortedByDescending { it.name }
        .mapNotNull { f ->
            try {
                val o = JSONObject(f.readText())
                val es = o.optJSONArray("entries") ?: JSONArray()
                var failed = 0
                for (i in 0 until es.length()) if (!es.getJSONObject(i).optBoolean("ok", true)) failed++
                Summary(o.optString("id"), o.optString("label"), o.optLong("startedAt"), o.optString("summary"), es.length(), failed, o.optString("sessionId"))
            } catch (e: Exception) {
                null
            }
        }

    /** Gộp các lần chạy thành 1 tệp JSON (kèm ảnh thu nhỏ base64) để xuất. */
    fun exportAll(ctx: Context, onlyId: String? = null): String {
        val a = JSONArray()
        (dir(ctx).listFiles() ?: emptyArray()).sortedByDescending { it.name }.forEach { f ->
            if (onlyId != null && !f.name.startsWith(onlyId)) return@forEach
            try {
                a.put(JSONObject(f.readText()))
            } catch (_: Exception) {
            }
        }
        return wrap(a)
    }

    /** Tệp JSON của một lần chạy, kể cả khi đang chạy dở. */
    fun export(r: Run): String = wrap(JSONArray().put(toJson(r)))

    private fun wrap(a: JSONArray): String {
        return JSONObject().put("schema", "glassagent-runlog-1").put("exportedAt", fmt(System.currentTimeMillis()))
            .put("device", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL).put("runs", a).toString(2)
    }

    fun count(ctx: Context) = dir(ctx).listFiles().orEmpty().size

    fun clear(ctx: Context) {
        dir(ctx).listFiles()?.forEach { it.delete() }
        changed.update { it + 1 }
    }

    fun fmt(t: Long): String = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(Date(t))
}
