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
    /** Cổng mã hóa và dấu vân tay chứng chỉ của PC; [fp] rỗng = mã QR của bản PC cũ. */
    val tlsPort: Int = 0,
    val fp: String = "",
) {
    /** Cổng phải dùng: đã biết [fp] thì chỉ đi đường mã hóa. */
    val linkPort: Int get() = if (fp.isNotEmpty()) tlsPort else port

    /** Đưa IP vừa kết nối được lên đầu để lần sau thử trước. */
    fun first(h: String): Pairing = copy(host = h, hosts = (listOf(h) + hosts).distinct())
}

/** PC trả lời gói tìm kiếm; [tlsPort] = 0 nếu là bản cũ. */
data class PcFound(val port: Int, val hosts: List<String>, val tlsPort: Int = 0)

/** Hàm thuần (không phụ thuộc Android) cho mã QR ghép nối và gói tìm PC qua UDP. */
object PairingCodec {
    const val DISCOVERY_MAGIC = "GLASSAGENT_DISCOVER"

    /** Đọc JSON trong mã QR: {"host","port","token","pcName","hosts":[...],"tlsPort","fp"}. */
    fun parse(json: String): Pairing? {
        return try {
            val o = JSONObject(json.trim())
            val host = o.optString("host", "").trim()
            val port = o.optInt("port", 3777)
            val token = o.optString("token", "")
            val extra = strings(o.optJSONArray("hosts"))
            val all = (listOf(host) + extra).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val fp = o.optString("fp", "")
            val tlsPort = o.optInt("tlsPort", port + 2)
            // Mã có khóa nhưng hỏng thì từ chối, không lặng lẽ chuyển sang kết nối không mã hóa.
            if (all.isEmpty() || port !in 1..65535) null
            else if (fp.isEmpty()) Pairing(all.first(), port, token, o.optString("pcName", all.first()), all)
            else if (!PinnedTls.isFingerprint(fp) || tlsPort !in 1..65535) null
            else Pairing(all.first(), port, token, o.optString("pcName", all.first()), all, tlsPort, fp)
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
            .apply { if (p.fp.isNotEmpty()) put("tlsPort", p.tlsPort).put("fp", p.fp) }
            .toString()
    }

    /** Đọc gói trả lời tìm PC: {"type":"discover_reply","pcName","port","hosts":[...]}. */
    fun parseDiscoverReply(text: String, sourceIp: String?): PcFound? {
        return try {
            val o = JSONObject(text)
            if (o.optString("type") != "discover_reply") return null
            val port = o.optInt("port", 0)
            if (port !in 1..65535) return null
            val hosts = (listOfNotNull(sourceIp) + strings(o.optJSONArray("hosts"))).filter { it.isNotBlank() }.distinct()
            PcFound(port, hosts, o.optInt("tlsPort", 0).takeIf { it in 1..65535 } ?: 0)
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
