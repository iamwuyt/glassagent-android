package com.glassagent.android.data

import android.content.Context
import android.content.SharedPreferences
import com.glassagent.android.ai.KeyHealth
import com.glassagent.android.ai.KeySlots
import com.glassagent.android.ai.KeySource
import com.glassagent.android.ai.KeySources
import com.glassagent.android.ai.LiveModels
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.ModelCatalog
import com.glassagent.android.ai.ModelQuota
import com.glassagent.android.ai.ProviderRouter
import com.glassagent.android.ai.SubAgentSlot
import org.json.JSONArray
import org.json.JSONObject

/**
 * Nguồn key của app: key mã hóa trong [EncryptedKeyStore], trạng thái key (OK, sai, chờ hạn mức) và
 * danh sách model đã tải lưu ở bộ nhớ riêng (không chứa key, chỉ mã băm).
 */
class AppKeySource(private val sp: SharedPreferences) : KeySource {
    override fun keys(provider: String): List<String> = AppState.keys.keys(provider)
    override fun activeIndex(provider: String): Int = AppState.keys.activeIndex(provider)

    override fun health(id: String): KeyHealth {
        val raw = sp.getString("h_$id", null) ?: return KeyHealth()
        return try {
            val o = JSONObject(raw)
            KeyHealth(
                status = o.optString("status", "unknown"),
                cooldownUntil = o.optLong("cooldownUntil", 0L),
                lastError = o.optString("lastError", ""),
                latencyMs = o.optLong("latencyMs", -1L),
                model = o.optString("model", ""),
                checkedAt = o.optLong("checkedAt", 0L),
            )
        } catch (e: Exception) {
            KeyHealth()
        }
    }

    override fun setHealth(id: String, h: KeyHealth) {
        val o = JSONObject()
            .put("status", h.status).put("cooldownUntil", h.cooldownUntil).put("lastError", h.lastError)
            .put("latencyMs", h.latencyMs).put("model", h.model).put("checkedAt", h.checkedAt)
        sp.edit().putString("h_$id", o.toString()).apply()
        AppState.onMain { AppState.keyHealthTick++ }
    }

    override val roleMode: Boolean get() = AppState.keyRolesEnabled.value
    override val coordinatorRef: String? get() = AppState.coordinatorKey.value.ifBlank { null }
    override val autoRotate: Boolean get() = AppState.autoRotate.value
    override val coordinatorRpm: Int get() = AppState.coordinatorRpm.value
    override val reserveRpm: Int get() = AppState.reserveRpm.value
    override val subAgents: List<SubAgentSlot> get() = KeySlots.decode(AppState.subAgents.value)

    override fun testedModel(provider: String): String? = sp.getString("tested_$provider", null)

    fun setTestedModel(provider: String, model: String) {
        sp.edit().putString("tested_$provider", model).apply()
    }

    fun cachedModels(provider: String): List<String> {
        val raw = sp.getString("models_$provider", null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map { a.getString(it) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun saveModels(provider: String, ids: List<String>) {
        val a = JSONArray()
        ids.forEach { a.put(it) }
        sp.edit().putString("models_$provider", a.toString()).apply()
    }

    companion object {
        @Volatile
        var instance: AppKeySource? = null

        fun install(ctx: Context) {
            val src = AppKeySource(ctx.getSharedPreferences("glass_key_health", Context.MODE_PRIVATE))
            instance = src
            KeySources.default = src
            ModelCatalog.cached = { p -> src.cachedModels(p) }
            LlmGateway.quota.load(src.sp.getString("model_quota", null))
            LlmGateway.quota.onChange = { src.sp.edit().putString("model_quota", it).apply() }
            LiveModels.onFetched = { p, ids -> if (ids.isNotEmpty()) src.saveModels(p, ids) }
        }

        /**
         * Sau khi test thành công (giống PC "set_tested_model"): ghi model chạy được của hãng; vai nào đang trỏ
         * vào model đã chết của hãng này thì chuyển sang model vừa test.
         */
        fun syncTested(provider: String, model: String, liveChatModels: List<String>) {
            instance?.setTestedModel(provider, model)
            if (liveChatModels.isEmpty()) return
            listOf(AppState.roleChat, AppState.roleCode, AppState.roleAgent).forEach { pref ->
                val cur = ProviderRouter.migrate(pref.value)
                if (ProviderRouter.providerOf(cur) == provider && !ModelQuota.isAuto(cur) && !liveChatModels.contains(cur)) {
                    pref.set(ModelQuota.AUTO[provider] ?: model)
                }
            }
        }
    }
}
