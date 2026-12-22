package com.glassagent.android.ai

import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Cài đặt 1 ô Sub-Agent. [key] là "provider:id"; để trống = tự lấy key còn trống. [rpm] = 0 là không giới hạn. */
data class SubAgentSlot(val key: String = "", val model: String = "", val rpm: Int = 0)

/** Xếp key vào 5 ô Sub-Agent và tra giới hạn số lần gọi mỗi phút (cùng quy tắc với backend/key_roles.py bên PC). */
object KeySlots {
    const val COUNT = 5
    const val MAX_RPM = 10_000

    data class Filled(val index: Int, val key: KeyRef, val slot: SubAgentSlot)
    data class Assignment(val filled: List<Filled>, val reserves: List<KeyRef>)

    fun normalize(raw: List<SubAgentSlot>): List<SubAgentSlot> = List(COUNT) { i ->
        val s = raw.getOrNull(i) ?: SubAgentSlot()
        // Model gắn với hãng của key, nên ô "Tự động" không giữ model.
        s.copy(model = if (s.key.isBlank()) "" else s.model.trim(), rpm = s.rpm.coerceIn(0, MAX_RPM))
    }

    /** Ô trỏ tới key đã xóa, trùng ô trước hoặc trùng key Điều phối được coi là "Tự động". */
    fun assign(src: KeySource): Assignment {
        val free = LinkedHashMap<String, KeyRef>()
        src.allKeys().forEach { if (it.ref != src.coordinatorRef) free[it.ref] = it }
        val slots = normalize(src.subAgents)
        val chosen = slots.map { s -> if (s.key.isBlank()) null else free.remove(s.key) }
        val filled = ArrayList<Filled>()
        slots.forEachIndexed { i, s ->
            val own = chosen[i]
            if (own != null) {
                filled.add(Filled(i, own, s))
            } else {
                val next = free.keys.firstOrNull() ?: return@forEachIndexed
                filled.add(Filled(i, free.remove(next)!!, s.copy(model = "")))
            }
        }
        return Assignment(filled, free.values.toList())
    }

    /** Giới hạn số lần gọi mỗi phút của 1 key; 0 = không giới hạn (hoặc Chế độ Key API đang tắt). */
    fun rpmFor(src: KeySource, key: KeyRef): Int {
        if (!src.roleMode || src.coordinatorRef == null) return 0
        if (key.ref == src.coordinatorRef) return src.coordinatorRpm
        val a = assign(src)
        a.filled.firstOrNull { it.key.ref == key.ref }?.let { return it.slot.rpm }
        return if (a.reserves.any { it.ref == key.ref }) src.reserveRpm else 0
    }

    fun encode(slots: List<SubAgentSlot>): String {
        val a = JSONArray()
        normalize(slots).forEach { a.put(JSONObject().put("key", it.key).put("model", it.model).put("rpm", it.rpm)) }
        return a.toString()
    }

    fun decode(raw: String): List<SubAgentSlot> = normalize(
        try {
            val a = JSONArray(raw)
            (0 until a.length()).map { i ->
                val o = a.optJSONObject(i) ?: JSONObject()
                SubAgentSlot(o.optString("key", ""), o.optString("model", ""), o.optInt("rpm", 0))
            }
        } catch (e: Exception) {
            emptyList()
        }
    )
}

/**
 * Đếm số lần gọi của từng key theo cửa sổ trượt: trong 60 giây bất kỳ không gửi quá mức đã đặt.
 * Luôn ghi mọi lượt gọi, để đổi giới hạn giữa chừng vẫn tính đúng.
 */
class RateLimiter(private val clock: () -> Long) {
    private val sent = HashMap<String, ArrayDeque<Long>>()

    private fun recent(id: String): ArrayDeque<Long> {
        val now = clock()
        val q = sent.getOrPut(id) { ArrayDeque() }
        // Bỏ cả mốc ở tương lai: người dùng có thể chỉnh lùi giờ máy.
        q.removeAll { it <= now - WINDOW_MS || it > now }
        return q
    }

    private fun waitLocked(id: String, rpm: Int): Long {
        if (rpm <= 0) return 0L
        val q = recent(id)
        return if (q.size < rpm) 0L else q[q.size - rpm] + WINDOW_MS - clock()
    }

    /** Số mili giây phải chờ trước khi được gửi thêm 1 lượt (0 = gửi ngay). */
    @Synchronized
    fun waitMs(id: String, rpm: Int): Long = waitLocked(id, rpm)

    /** Giữ 1 lượt nếu còn; trả về false khi key đã đủ số lần. */
    @Synchronized
    fun tryTake(id: String, rpm: Int): Boolean {
        if (waitLocked(id, rpm) > 0L) return false
        recent(id).addLast(clock())
        return true
    }

    @Synchronized
    fun record(id: String) {
        recent(id).addLast(clock())
    }

    @Synchronized
    fun clear() = sent.clear()

    companion object {
        /** Cộng thêm 1 giây để bù độ trễ mạng giữa điện thoại và máy chủ của hãng. */
        const val WINDOW_MS = 61_000L
    }
}

/** Thông tin một lần chờ vì mọi key đã đủ số lần gọi trong phút. */
data class RateWait(val key: KeyRef, val rpm: Int, val waitMs: Long)

/** Gắn vào coroutine của Agent để được báo khi bắt đầu chờ (có thông tin) và khi chờ xong (null). */
class RateWaitHook(val onWait: (RateWait?) -> Unit) : AbstractCoroutineContextElement(RateWaitHook) {
    companion object Key : CoroutineContext.Key<RateWaitHook>
}
