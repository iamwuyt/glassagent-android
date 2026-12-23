package com.glassagent.android.bridge

import org.json.JSONObject

/** Một máy đang nối chéo qua PC (docs/giao-thuc-mobile-bridge.md 7.3). */
data class Peer(
    val id: String,
    val name: String,
    val platform: String,
    val caps: Set<String>,
    val proto: Int,
    val secure: Boolean,
) {
    val kind: String
        get() = when (platform) {
            "pc" -> "PC"
            "ios" -> "iPhone"
            else -> "Android"
        }

    fun can(cap: String): Boolean = proto >= 2 && cap in caps

    companion object {
        const val PC = "pc"
        const val ALL = "all"

        fun parse(payload: JSONObject): List<Peer> {
            val a = payload.optJSONArray("peers") ?: return emptyList()
            return (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id", "")
                if (id.isEmpty()) return@mapNotNull null
                val caps = o.optJSONArray("caps")
                Peer(
                    id, o.optString("name", "").ifBlank { id }, o.optString("platform", "android"),
                    if (caps == null) emptySet() else (0 until caps.length()).map { caps.optString(it, "") }.toSet(),
                    o.optInt("proto", 1), o.optBoolean("secure", false),
                )
            }
        }

        /** Các lựa chọn trong ô chọn máy nhận; có từ hai máy trở lên thì thêm "Mọi máy". */
        fun options(peers: List<Peer>, cap: String, all: Boolean): List<Pair<String, String>> {
            val able = peers.filter { it.can(cap) }
            val list = able.map { it.id to "${it.name} (${it.kind})" }
            return if (all && able.size > 1) list + (ALL to "Mọi máy (${able.size})") else list
        }
    }
}

/** Kĩ Năng của một điện thoại khác, để ra lệnh chạy từ xa. */
data class RemoteSkill(val id: String, val name: String) {
    companion object {
        fun parse(payload: JSONObject): List<RemoteSkill> {
            val a = payload.optJSONArray("skills") ?: return emptyList()
            return (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id", "")
                if (id.isEmpty()) null else RemoteSkill(id, o.optString("name", "").ifBlank { id })
            }
        }
    }
}

/** Một lệnh điện thoại này đã gửi cho máy khác, và diễn biến máy đó báo về. */
data class RemoteCommand(
    val cmdId: String,
    val peerId: String,
    val peerName: String,
    val text: String,
    val state: String = SENT,
    val message: String = "",
    /** Ảnh JPEG dạng Base64 máy đó gửi kèm kết quả. */
    val image: String = "",
) {
    val final: Boolean get() = state in FINAL

    val label: String
        get() = when (state) {
            SENT -> "Đã gửi"
            "queued" -> "Đang xếp hàng"
            "running" -> "Đang chạy"
            "approval" -> "Chờ duyệt trên máy đó"
            "paused" -> "Đang tạm dừng"
            "done" -> "Đã xong"
            "rejected" -> "Không nhận lệnh"
            else -> "Lỗi"
        } + if (message.isBlank()) "" else ": $message"

    companion object {
        const val SENT = "sent"
        val FINAL = setOf("done", "error", "rejected")
        private val KNOWN = FINAL + setOf("queued", "running", "approval", "paused")

        /** Cập nhật đúng lệnh của đúng máy. Lệnh đã kết thúc giữ nguyên kết quả vì trạng thái có thể đến trùng. */
        fun update(list: List<RemoteCommand>, cmdId: String, peerId: String, state: String, message: String): List<RemoteCommand> {
            if (state !in KNOWN) return list
            return list.map { if (it.cmdId == cmdId && it.peerId == peerId && !it.final) it.copy(state = state, message = message) else it }
        }
    }
}

/**
 * Trạng thái của các lệnh máy khác nhờ điện thoại này chạy. Giữ bản mới nhất tới khi chắc chắn PC đã nhận,
 * để kết quả không mất nếu Wi-Fi rớt đúng lúc Agent chạy xong.
 */
class StatusOutbox(private val max: Int = 100) {
    class Entry(val to: String, val payload: JSONObject) {
        internal var sentAt = 0L
    }

    private val items = LinkedHashMap<Pair<String, String>, Entry>()

    @Synchronized
    fun put(to: String, cmdId: String, state: String, message: String): Entry {
        val e = Entry(to, JSONObject().put("cmdId", cmdId).put("state", state).put("message", message.take(MAX_MESSAGE)))
        items.remove(to to cmdId)
        items[to to cmdId] = e
        while (items.size > max) items.remove(items.keys.first())
        return e
    }

    @Synchronized
    fun waiting(): List<Entry> = items.values.toList()

    @Synchronized
    fun sent(e: Entry, now: Long) {
        e.sentAt = now
    }

    /** PC trả lời một ping gửi sau trạng thái này: trạng thái chắc chắn đã tới. */
    @Synchronized
    fun onPong(pingTs: Long) {
        items.values.removeAll { it.sentAt in 1 until pingTs }
    }

    companion object {
        const val MAX_MESSAGE = 4000
    }
}
