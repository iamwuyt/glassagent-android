package com.glassagent.android.data

import android.content.Context
import com.glassagent.android.agent.Rounds
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Đọc ghi Kĩ Năng theo schema 1.0 dùng chung với GlassAgent Desktop. */
object SkillRepository {

    private fun r2(v: Double): Double = Math.round(v * 1000.0) / 1000.0

    fun stepToJson(s: SkillStep): JSONObject {
        val o = JSONObject()
        o.put("order", s.order)
        o.put("type", s.type)
        when (s.type) {
            "tap" -> {
                o.put("xRatio", r2(s.xRatio))
                o.put("yRatio", r2(s.yRatio))
                if (s.targetText.isNotEmpty()) o.put("targetText", s.targetText)
                if (s.resourceId.isNotEmpty()) o.put("resourceId", s.resourceId)
            }
            "swipe" -> {
                o.put("fromRatio", JSONArray().put(r2(s.fromX)).put(r2(s.fromY)))
                o.put("toRatio", JSONArray().put(r2(s.toX)).put(r2(s.toY)))
                o.put("durationMs", s.durationMs)
            }
            "input" -> {
                o.put("text", s.text)
                if (s.targetText.isNotEmpty()) o.put("targetText", s.targetText)
                if (s.resourceId.isNotEmpty()) o.put("resourceId", s.resourceId)
                if (s.xRatio > 0) o.put("xRatio", r2(s.xRatio)).put("yRatio", r2(s.yRatio))
            }
            "open_app" -> {
                o.put("text", s.text)
                if (s.resourceId.isNotEmpty()) o.put("resourceId", s.resourceId)
            }
            "wait" -> o.put("durationMs", s.durationMs)
        }
        o.put("delayRangeSec", JSONArray().put(s.delayMin).put(s.delayMax))
        o.put("riskTier", s.riskTier)
        if (s.anchor.isNotEmpty()) o.put("anchor", s.anchor)
        if (s.waitText.isNotEmpty()) o.put("waitText", s.waitText)
        if (s.timeoutMs > 0) o.put("timeoutMs", s.timeoutMs)
        return o
    }

    fun stepFromJson(o: JSONObject, fallbackOrder: Int): SkillStep {
        val from = o.optJSONArray("fromRatio")
        val to = o.optJSONArray("toRatio")
        val delay = o.optJSONArray("delayRangeSec")
        return SkillStep(
            order = o.optInt("order", fallbackOrder),
            type = o.optString("type", "tap"),
            xRatio = o.optDouble("xRatio", 0.0),
            yRatio = o.optDouble("yRatio", 0.0),
            targetText = o.optString("targetText", ""),
            resourceId = o.optString("resourceId", ""),
            fromX = from?.optDouble(0, 0.0) ?: 0.0,
            fromY = from?.optDouble(1, 0.0) ?: 0.0,
            toX = to?.optDouble(0, 0.0) ?: 0.0,
            toY = to?.optDouble(1, 0.0) ?: 0.0,
            durationMs = o.optInt("durationMs", 400),
            delayMin = delay?.optDouble(0, 0.8) ?: 0.8,
            delayMax = delay?.optDouble(1, 1.8) ?: 1.8,
            riskTier = o.optString("riskTier", "green"),
            text = o.optString("text", ""),
            anchor = o.optString("anchor", ""),
            waitText = o.optString("waitText", ""),
            timeoutMs = o.optInt("timeoutMs", 0),
        )
    }

    fun skillToJson(s: Skill): JSONObject {
        val o = JSONObject()
        o.put("id", s.id)
        o.put("name", s.name)
        o.put("trigger", s.trigger)
        o.put("mode", s.mode)
        o.put("humanize", s.humanize)
        val steps = JSONArray()
        s.steps.forEach { steps.put(stepToJson(it)) }
        o.put("steps", steps)
        val mems = JSONArray()
        s.memories.forEach { mems.put(JSONObject().put("tag", it.tag).put("text", it.text)) }
        o.put("memories", mems)
        if (s.appPackage.isNotEmpty()) o.put("appPackage", s.appPackage)
        o.put("rounds", s.rounds)
        if (s.guide.isNotEmpty()) o.put("guide", JSONArray(s.guide))
        if (s.open.isNotEmpty()) o.put("open", s.open)
        if (s.ask.isNotEmpty()) o.put("ask", s.ask)
        if (s.example.isNotEmpty()) o.put("example", s.example)
        if (s.phrase.isNotEmpty()) {
            o.put("phrase", s.phrase).put("tokens", s.tokens)
            o.put("params", JSONArray(s.params.map { JSONObject().put("name", it.first).put("example", it.second) }))
        }
        return o
    }

    fun skillFromJson(o: JSONObject): Skill {
        val steps = ArrayList<SkillStep>()
        val sa = o.optJSONArray("steps")
        if (sa != null) for (i in 0 until sa.length()) steps.add(stepFromJson(sa.getJSONObject(i), i + 1))
        val mems = ArrayList<MemoryItem>()
        val ma = o.optJSONArray("memories")
        if (ma != null) for (i in 0 until ma.length()) {
            val m = ma.getJSONObject(i)
            mems.add(MemoryItem(m.optString("tag", "Tự học"), m.optString("text", "")))
        }
        val ga = o.optJSONArray("guide")
        return Skill(
            id = o.optString("id", "sk_" + System.currentTimeMillis()),
            name = o.optString("name", "Kĩ Năng mới"),
            trigger = o.optString("trigger", ""),
            mode = o.optString("mode", "hybrid"),
            humanize = o.optBoolean("humanize", true),
            steps = steps,
            memories = mems,
            appPackage = o.optString("appPackage", ""),
            rounds = Rounds.clamp(o.optInt("rounds", Rounds.DEFAULT)),
            guide = if (ga == null) emptyList() else (0 until ga.length()).map { ga.optString(it, "") }.filter { it.isNotBlank() },
            open = o.optString("open", ""),
            ask = o.optString("ask", ""),
            example = o.optString("example", ""),
            phrase = o.optString("phrase", ""),
            params = o.optJSONArray("params")?.let { p -> (0 until p.length()).map { p.getJSONObject(it) }.map { it.optString("name") to it.optString("example") } }.orEmpty(),
            tokens = o.optInt("tokens", 0),
        )
    }

    /** Cùng cú pháp PC dùng để chạy thẳng quy trình đã lưu (backend/agent_engine.py). */
    fun playbookRunCommand(title: String): String = "[Chạy quy trình đã lưu: $title]"

    fun parsePlaybookList(p: JSONObject): List<PcPlaybook> {
        val arr = p.optJSONArray("playbooks") ?: return emptyList()
        val out = ArrayList<PcPlaybook>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title", "")
            if (title.isEmpty()) continue
            val st = o.optJSONArray("steps")
            val steps = if (st == null) emptyList() else (0 until st.length()).map { st.optString(it, "") }
            out.add(PcPlaybook(o.optString("id", ""), title, steps, o.optString("mode", "")))
        }
        return out
    }

    fun nowIso(): String {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return f.format(Date())
    }

    /** Chuỗi JSON xuất ra tệp .json (có bao ngoài schemaVersion). */
    fun exportJson(s: Skill, exportedAt: String = nowIso()): String {
        val root = JSONObject()
        root.put("schemaVersion", "1.0")
        root.put("exportedAt", exportedAt)
        root.put("sourceDevice", "GlassAgent-Android")
        root.put("skill", skillToJson(s))
        return root.toString(2)
    }

    /** Nhập từ tệp .json: chấp nhận cả dạng có bao ngoài và dạng object Kĩ Năng trần. */
    fun importJson(text: String): Skill {
        val root = JSONObject(text)
        val skillObj = root.optJSONObject("skill") ?: root
        return skillFromJson(skillObj)
    }

    // ---------- Lưu trữ cục bộ ----------
    private fun file(ctx: Context) = File(ctx.filesDir, "skills.json")

    fun loadAll(ctx: Context): List<Skill> {
        return try {
            val f = file(ctx)
            if (!f.exists()) return defaults()
            val arr = JSONArray(f.readText())
            val out = ArrayList<Skill>()
            for (i in 0 until arr.length()) {
                val w = arr.getJSONObject(i)
                val s = skillFromJson(w.getJSONObject("skill"))
                out.add(
                    s.copy(
                        enabled = w.optBoolean("enabled", true),
                        successRate = w.optInt("successRate", 0),
                        runs = w.optInt("runs", 0),
                        saved = w.optInt("saved", 0),
                    )
                )
            }
            out
        } catch (e: Exception) {
            file(ctx).setAside()
            defaults()
        }
    }

    fun saveAll(ctx: Context, list: List<Skill>) {
        try {
            val arr = JSONArray()
            list.forEach {
                arr.put(
                    JSONObject()
                        .put("enabled", it.enabled)
                        .put("successRate", it.successRate)
                        .put("runs", it.runs)
                        .put("saved", it.saved)
                        .put("skill", skillToJson(it))
                )
            }
            file(ctx).writeSafely(arr.toString())
        } catch (_: Exception) {
        }
    }

    fun defaults(): List<Skill> = listOf(
        Skill(
            id = "sk_custom_01",
            name = "Đăng video TikTok (5 bước)",
            trigger = "tiktok",
            mode = "hybrid",
            humanize = true,
            steps = listOf(
                SkillStep(1, "tap", xRatio = 0.50, yRatio = 0.92, targetText = "Tạo", resourceId = "com.zhiliaoapp.musically:id/create_btn", delayMin = 0.8, delayMax = 1.8),
                SkillStep(2, "swipe", fromX = 0.50, fromY = 0.78, toX = 0.50, toY = 0.25, durationMs = 420, delayMin = 1.0, delayMax = 2.4),
            ),
            memories = listOf(MemoryItem("Tự học", "Khi hiện popup cập nhật, bấm Để sau rồi tiếp tục.")),
            successRate = 92,
            runs = 12,
        ),
        Skill(
            id = "sk_scroll_01",
            name = "Cuộn feed 5 lần",
            trigger = "cuon",
            mode = "script",
            humanize = true,
            steps = (1..5).map {
                SkillStep(it, "swipe", fromX = 0.5, fromY = 0.78, toX = 0.5, toY = 0.28, durationMs = 380, delayMin = 1.2, delayMax = 2.6)
            },
            successRate = 100,
            runs = 3,
        ),
    )
}
