package com.glassagent.android.agent.local

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Một câu đã học. [said] là câu người dùng nói, [to] là mã tác vụ hoặc [PersonalHabits.AI], [say] là câu mẫu của lệnh gần nghĩa đã chọn
 * (rỗng khi chính câu nói đã khớp lệnh đó).
 */
data class Habit(val said: String, val to: String, val op: String = "", val say: String = "", val count: Int = 1, val last: Long = 0) {
    val ai: Boolean get() = to == PersonalHabits.AI
}

/**
 * Thói quen nói của riêng người dùng: câu nào thì chạy lệnh nào, câu nào thì để AI. Chỉ nằm trong máy này.
 *
 * Lumi học từ thẻ hỏi lại (xem LocalActionExecutor.decide). Thói quen chỉ giúp hiểu đúng câu nói: lệnh và tầng an toàn luôn được đọc lại
 * từ rules.json mỗi lần chạy, nên việc Tầng Cam vẫn hỏi như thường. Cùng cách làm với habits_store.py (PC) và PersonalHabits.swift (iPhone).
 */
class PersonalHabits(private val file: File, book: () -> LocalActionRouter) {
    private val router by lazy(book)
    private var items: LinkedHashMap<String, Habit>? = null

    /** Đọc tệp ở lần dùng đầu. Chưa có tệp, hoặc tệp hỏng: học lại từ đầu. */
    private fun all(): LinkedHashMap<String, Habit> = items ?: LinkedHashMap<String, Habit>().also { map ->
        try {
            val a = JSONArray(file.readText())
            for (i in 0 until a.length()) from(a.getJSONObject(i))?.let { map[key(it.said)] = it }
        } catch (_: Exception) {
        }
        items = map
    }

    private fun from(o: JSONObject) = Habit(o.optString("said"), o.optString("to"), o.optString("op"), o.optString("say"), o.optInt("count", 1), o.optLong("last")).takeIf(::valid)
    private fun valid(h: Habit) = key(h.said).isNotEmpty() && (h.ai || h.to in router.names)

    /**
     * Nhớ lệnh người dùng đã chọn cho câu này, null là để AI. false: câu này không học được.
     *
     * Câu hẹn "6 giờ" chưa rõ sáng hay chiều thì không học, vì mỗi lần nói có thể là một giờ khác.
     */
    @Synchronized
    fun learn(text: String, picked: LocalMatch?): Boolean {
        if (picked == null) {
            put(Habit(text.trim(), AI))
            return true
        }
        if (picked.tier !in TIERS) return false
        val say = listOf("", picked.eg).firstOrNull { say ->
            router.matches(say.ifEmpty { text }).any { it.id == picked.id && it.op == picked.op && it.args == picked.args }
        } ?: return false
        put(Habit(text.trim(), picked.id, picked.op, say))
        return true
    }

    private fun put(h: Habit) {
        val map = all()
        val old = map.remove(key(h.said))
        val same = old != null && old.to == h.to && old.op == h.op && old.say == h.say
        map[key(h.said)] = h.copy(count = if (same) old!!.count + 1 else 1, last = System.currentTimeMillis())
        while (map.size > MOST) map.remove(map.entries.minBy { it.value.last }.key)
        save()
    }

    @Synchronized
    fun find(text: String): Habit? = all()[key(text)]

    /** Lệnh của thói quen này theo luật đang có. null: câu để AI, hoặc bản mới đã bỏ lệnh đó. */
    fun match(h: Habit, text: String = h.said): LocalMatch? =
        router.matches(h.say.ifEmpty { text }).firstOrNull { it.id == h.to && it.op == h.op && it.tier in TIERS }

    @Synchronized
    fun used(text: String) {
        val h = find(text) ?: return
        all()[key(text)] = h.copy(count = h.count + 1, last = System.currentTimeMillis())
        save()
    }

    /** Mới dùng đứng trước, để hiện trong Cài đặt. */
    @Synchronized
    fun rows(): List<Habit> = all().values.toList().asReversed().sortedByDescending { it.last }

    /** Tên việc của một câu đã học: "Tắt Wi-Fi", hoặc "Hỏi AI". */
    fun name(h: Habit): String =
        (if (h.ai) "Hỏi AI" else match(h)?.let { LocalGuesser.label(it) } ?: router.names[h.to].orEmpty()).replaceFirstChar { it.uppercase(Locale.ROOT) }

    @Synchronized
    fun forget(text: String) {
        if (all().remove(key(text)) != null) save()
    }

    /** Hoàn tác một lần xóa. */
    @Synchronized
    fun restore(h: Habit): Boolean {
        if (!valid(h)) return false
        all()[key(h.said)] = h
        save()
        return true
    }

    @Synchronized
    fun clear() {
        items = LinkedHashMap()
        save()
    }

    private fun save() {
        val a = JSONArray()
        for (h in all().values) {
            a.put(JSONObject().put("said", h.said).put("to", h.to).put("op", h.op).put("say", h.say).put("count", h.count).put("last", h.last))
        }
        try {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(a.toString())
            tmp.renameTo(file)
        } catch (_: java.io.IOException) { // bộ nhớ đầy: vẫn nhớ tới khi đóng app
        }
    }

    companion object {
        const val AI = "always_ai"

        /** Đầy thì bỏ câu lâu nhất chưa dùng. */
        const val MOST = 300
        private val TIERS = setOf("green", "orange")

        fun key(text: String): String = LocalActionRouter.clean(text).lowercase(Locale.ROOT)
    }
}
