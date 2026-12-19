package com.glassagent.android.bridge

import org.json.JSONArray
import org.json.JSONObject

data class Pairing(
    val host: String,
    val port: Int,
    val token: String,
    val pcName: String,
    /** Mọi IP của PC (Wi-Fi, LAN dây, hotspot), host chính đứng đầu. */
    val hosts: List<String> = listOf(host),
)

/** Hàm thuần (không phụ thuộc Android) cho mã QR ghép nối và gói tìm PC qua UDP. */
object PairingCodec {
    const val DISCOVERY_MAGIC = "GLASSAGENT_DISCOVER"

    /** Đọc JSON trong mã QR: {"host","port","token","pcName","hosts":[...]}. */
    fun parse(json: String): Pairing? {
        return try {
            val o = JSONObject(json.trim())
            val host = o.optString("host", "").trim()
            val port = o.optInt("port", 3777)
            val token = o.optString("token", "")
            val extra = strings(o.optJSONArray("hosts"))
            val all = (listOf(host) + extra).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (all.isEmpty() || port !in 1..65535) null
            else Pairing(all.first(), port, token, o.optString("pcName", all.first()), all)
        } catch (e: Exception) {
            null
        }
    }

    /** Ghi lại mã ghép nối với host vừa kết nối được đứng đầu, để lần sau thử nó trước. */
    fun withHost(p: Pairing, host: String, extraHosts: List<String> = emptyList()): String {
        val hosts = (listOf(host) + p.hosts + extraHosts).filter { it.isNotBlank() }.distinct()
        return JSONObject()
            .put("host", host)
            .put("port", p.port)
            .put("token", p.token)
            .put("pcName", p.pcName)
            .put("hosts", JSONArray(hosts))
            .toString()
    }

    /** Đọc gói trả lời tìm PC: {"type":"discover_reply","pcName","port","hosts":[...]}. */
    fun parseDiscoverReply(text: String, sourceIp: String?): Pair<Int, List<String>>? {
        return try {
            val o = JSONObject(text)
            if (o.optString("type") != "discover_reply") return null
            val port = o.optInt("port", 0)
            if (port !in 1..65535) return null
            val hosts = (listOfNotNull(sourceIp) + strings(o.optJSONArray("hosts"))).filter { it.isNotBlank() }.distinct()
            port to hosts
        } catch (e: Exception) {
            null
        }
    }

    /** Địa chỉ broadcast /24 đoán từ các IP trong QR (dùng thêm khi không đọc được card mạng). */
    fun guessBroadcasts(hosts: List<String>): List<String> =
        hosts.mapNotNull { h ->
            val parts = h.split(".")
            if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) "${parts[0]}.${parts[1]}.${parts[2]}.255" else null
        }.distinct()

    private fun strings(a: JSONArray?): List<String> {
        if (a == null) return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until a.length()) a.optString(i, "").let { if (it.isNotBlank()) out.add(it) }
        return out
    }
}
