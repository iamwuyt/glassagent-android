package com.glassagent.android.bridge

import com.glassagent.android.data.EncryptedKeyStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Đồng bộ API key với PC (gói key_sync_request / key_sync, xem docs/giao-thuc-mobile-bridge.md 4.12).
 * Bên nào bấm đồng bộ thì lấy key của bên kia: chỉ thêm key chưa có, key trùng bỏ qua, key đã có giữ nguyên.
 */
object KeySync {
    const val MAX_KEYS = 200
    private const val MAX_KEY_LEN = 512

    data class Plan(
        val toAdd: List<Pair<String, String>>,
        val skipped: Int,
        val unsupported: List<String>,
    )

    /** Mọi key trên điện thoại, dạng gửi lên PC. */
    fun exportKeys(providers: List<String>, keysOf: (String) -> List<String>): JSONArray {
        val a = JSONArray()
        for (p in providers) for (k in keysOf(p)) {
            if (a.length() >= MAX_KEYS) return a
            a.put(JSONObject().put("provider", p).put("key", k).put("label", ""))
        }
        return a
    }

    /** Tính các key cần thêm từ gói của PC; chỉ nhà cung cấp điện thoại hỗ trợ. */
    fun plan(incoming: JSONArray?, providers: List<String>, keysOf: (String) -> List<String>): Plan {
        val existing = HashSet<Pair<String, String>>()
        for (p in providers) for (k in keysOf(p)) existing.add(p to EncryptedKeyStore.clean(k))
        val add = ArrayList<Pair<String, String>>()
        val unsupported = ArrayList<String>()
        var skipped = 0
        val n = minOf(incoming?.length() ?: 0, MAX_KEYS)
        for (i in 0 until n) {
            val o = incoming?.optJSONObject(i) ?: continue
            val prov = o.optString("provider", "").trim().lowercase()
            val key = EncryptedKeyStore.clean(o.optString("key", ""))
            if (prov.isEmpty() || key.isEmpty() || key.length > MAX_KEY_LEN) continue
            if (prov !in providers) {
                if (prov !in unsupported) unsupported.add(prov)
                continue
            }
            if (!existing.add(prov to key)) {
                skipped++
                continue
            }
            add.add(prov to key)
        }
        return Plan(add, skipped, unsupported)
    }

    fun summary(added: Int, skipped: Int, unsupported: List<String>): String {
        val parts = arrayListOf("Đã thêm $added key mới", "bỏ qua $skipped key trùng")
        if (unsupported.isNotEmpty()) parts.add("điện thoại chưa hỗ trợ: " + unsupported.joinToString())
        return parts.joinToString(", ") + ". Key đã có giữ nguyên."
    }
}
