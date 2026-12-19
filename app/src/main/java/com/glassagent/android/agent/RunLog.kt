package com.glassagent.android.agent

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Nhật ký từng bước của mỗi lần chạy: bước, thời gian, kết quả, ảnh thu nhỏ khi lỗi.
 * Lưu tối đa 20 lần chạy gần nhất trong bộ nhớ riêng của app; xuất được 1 tệp JSON để gửi PC hoặc Claude.
 */
object RunLog {
    private const val KEEP = 20

    data class Entry(val t: Long, val step: String, val action: String, val ok: Boolean, val ms: Long, val note: String, val thumb: String?)

    data class Run(val id: String, val label: String, val startedAt: Long, var endedAt: Long = 0, var summary: String = "", val entries: MutableList<Entry> = ArrayList())

    @Volatile
    private var current: Run? = null

    private fun dir(ctx: Context) = File(ctx.filesDir, "runlogs").apply { mkdirs() }

    fun start(label: String): Run {
        val r = Run("run_" + System.currentTimeMillis(), label, System.currentTimeMillis())
        current = r
        return r
    }

    fun add(step: String, action: String, ok: Boolean, ms: Long, note: String = "", shot: Bitmap? = null) {
        val r = current ?: return
        synchronized(r) { r.entries.add(Entry(System.currentTimeMillis(), step, action, ok, ms, note.take(200), shot?.let { thumb(it) })) }
    }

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
        try {
            File(dir(ctx), r.id + ".json").writeText(toJson(r).toString())
            dir(ctx).listFiles()?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
        } catch (_: Exception) {
        }
    }

    fun toJson(r: Run): JSONObject {
        val a = JSONArray()
        synchronized(r) {
            r.entries.forEach { e ->
                val o = JSONObject().put("time", e.t).put("step", e.step).put("action", e.action).put("ok", e.ok)
                    .put("ms", e.ms).put("note", e.note)
                if (e.thumb != null) o.put("thumbJpegBase64", e.thumb)
                a.put(o)
            }
        }
        return JSONObject().put("id", r.id).put("label", r.label).put("startedAt", r.startedAt)
            .put("endedAt", r.endedAt).put("summary", r.summary).put("entries", a)
    }

    data class Summary(val id: String, val label: String, val startedAt: Long, val summary: String, val steps: Int, val failed: Int)

    fun list(ctx: Context): List<Summary> = (dir(ctx).listFiles() ?: emptyArray())
        .sortedByDescending { it.name }
        .mapNotNull { f ->
            try {
                val o = JSONObject(f.readText())
                val es = o.optJSONArray("entries") ?: JSONArray()
                var failed = 0
                for (i in 0 until es.length()) if (!es.getJSONObject(i).optBoolean("ok", true)) failed++
                Summary(o.optString("id"), o.optString("label"), o.optLong("startedAt"), o.optString("summary"), es.length(), failed)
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
        return JSONObject().put("schema", "glassagent-runlog-1").put("exportedAt", fmt(System.currentTimeMillis()))
            .put("device", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL).put("runs", a).toString(2)
    }

    fun clear(ctx: Context) {
        dir(ctx).listFiles()?.forEach { it.delete() }
    }

    fun fmt(t: Long): String = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(Date(t))
}
