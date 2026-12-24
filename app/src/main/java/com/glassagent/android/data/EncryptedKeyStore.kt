package com.glassagent.android.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray

/** Lưu API Key mã hóa bằng Android Keystore; nếu máy lỗi Keystore thì dùng bộ nhớ riêng của ứng dụng. */
class EncryptedKeyStore(ctx: Context) {
    private val prefs: SharedPreferences = try {
        val master = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            ctx,
            "glass_keys_enc",
            master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (e: Exception) {
        ctx.getSharedPreferences("glass_keys_plain", Context.MODE_PRIVATE)
    }

    companion object {
        /**
         * Làm sạch key dán từ trình duyệt/ghi chú: bỏ dấu cách, xuống dòng, ký tự vô hình (zero-width),
         * dấu ngoặc kép, tiền tố "Bearer " hay "KEY=". Ký tự lạ trong header làm OkHttp báo lỗi ngay.
         */
        fun clean(raw: String): String {
            var t = raw.trim()
            t = t.replace(Regex("^(?i)(bearer\\s+|[A-Z_]*API_KEY\\s*=\\s*|x-api-key:\\s*)"), "")
            t = t.trim().trim('"', '\'', '`', '“', '”')
            return t.filter { it.code in 0x21..0x7E }
        }
    }

    fun keys(provider: String): List<String> {
        val raw = prefs.getString("keys_$provider", null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map { clean(a.getString(it)) }.filter { it.isNotEmpty() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun write(provider: String, list: List<String>) {
        val a = JSONArray()
        list.forEach { a.put(it) }
        prefs.edit().putString("keys_$provider", a.toString()).apply()
    }

    fun activeIndex(provider: String): Int {
        val n = keys(provider).size
        if (n == 0) return -1
        return prefs.getInt("active_$provider", 0).coerceIn(0, n - 1)
    }

    fun activeKey(provider: String): String? {
        val k = keys(provider)
        val i = activeIndex(provider)
        return if (i >= 0) k[i] else null
    }

    fun add(provider: String, key: String) {
        val t = clean(key)
        if (t.isEmpty()) return
        val list = keys(provider).toMutableList()
        if (!list.contains(t)) list.add(t)
        write(provider, list)
        prefs.edit().putInt("active_$provider", list.indexOf(t)).apply()
    }

    /** Thêm key nếu chưa có, KHÔNG đổi key đang dùng (dùng khi đồng bộ key từ PC). Trả về true nếu đã thêm. */
    fun addIfMissing(provider: String, key: String): Boolean {
        val t = clean(key)
        if (t.isEmpty()) return false
        val list = keys(provider).toMutableList()
        if (list.contains(t)) return false
        list.add(t)
        write(provider, list)
        return true
    }

    fun remove(provider: String, index: Int) {
        val list = keys(provider).toMutableList()
        if (index !in list.indices) return
        list.removeAt(index)
        write(provider, list)
        prefs.edit().putInt("active_$provider", 0).apply()
    }

    fun setActive(provider: String, index: Int) {
        prefs.edit().putInt("active_$provider", index).apply()
    }

    /** Máy chủ MCP nối thẳng từ điện thoại, kèm mã truy cập (xem mcp/McpHub). */
    var mcpServers: String
        get() = prefs.getString("mcp_servers", null) ?: "{}"
        set(v) = prefs.edit().putString("mcp_servers", v).apply()

    /** Mã truy cập GitHub và tên kho riêng tư để gửi báo lỗi. */
    var bugAccount: Pair<String, String>?
        get() {
            val token = prefs.getString("bug_token", null) ?: return null
            return token to (prefs.getString("bug_repo", null) ?: return null)
        }
        set(v) = prefs.edit().putString("bug_token", v?.first).putString("bug_repo", v?.second).apply()
}
