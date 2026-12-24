package com.glassagent.android.ai

import java.security.MessageDigest

/** Một API key cụ thể của một hãng. [id] là mã băm ngắn, dùng để ghi trạng thái mà không lưu lại key. */
data class KeyRef(val provider: String, val key: String) {
    val id: String get() = KeyIds.of(key)
    val ref: String get() = "$provider:$id"
    val masked: String get() = if (key.length <= 10) "••••" else key.take(4) + "••••" + key.takeLast(4)
}

object KeyIds {
    fun of(key: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        return d.take(5).joinToString("") { "%02x".format(it) }
    }
}

/**
 * Tình trạng một key, giống cột trạng thái key bên PC.
 * status: unknown, ok, invalid (key sai), quota (hết hạn mức), busy (máy chủ hãng quá tải), no_credit (hết tiền).
 */
data class KeyHealth(
    val status: String = "unknown",
    val cooldownUntil: Long = 0L,
    val lastError: String = "",
    val latencyMs: Long = -1L,
    val model: String = "",
    val checkedAt: Long = 0L,
) {
    fun coolingDown(now: Long): Boolean = cooldownUntil > now

    /** 0 = dùng được, 1 = đang chờ hồi hạn mức, 2 = key hỏng. Dùng để đẩy key xấu xuống cuối. */
    fun rank(now: Long): Int = when {
        status == "invalid" -> 2
        coolingDown(now) -> 1
        else -> 0
    }
}

/** Nguồn key và cài đặt Chế độ Key API. Bản Android đọc từ máy; bộ kiểm thử dùng bản giả trong bộ nhớ. */
interface KeySource {
    fun keys(provider: String): List<String>
    fun activeIndex(provider: String): Int
    fun health(id: String): KeyHealth
    fun setHealth(id: String, h: KeyHealth)

    /** Bật Chế độ Key API (1 key Điều phối, còn lại là Sub-Agent). */
    val roleMode: Boolean

    /** "provider:id" của key Điều phối. */
    val coordinatorRef: String?

    /** Tự chuyển sang key khác khi key đang dùng lỗi hoặc hết hạn mức. */
    val autoRotate: Boolean

    /** Model đã kiểm tra chạy được gần nhất của hãng (giống "set_tested_model" bên PC). */
    fun testedModel(provider: String): String?

    /** Số lần gọi mỗi phút của key Điều phối và của mỗi key dự phòng; 0 = không giới hạn. */
    val coordinatorRpm: Int get() = 0
    val reserveRpm: Int get() = 0

    /** 5 ô Sub-Agent (key, model, số lần gọi mỗi phút). */
    val subAgents: List<SubAgentSlot> get() = emptyList()

    fun allKeys(): List<KeyRef> = ProviderRouter.providers.flatMap { p -> keys(p).map { KeyRef(p, it) } }
}

/** Một lần thử: hãng + model + key + vai. */
data class Attempt(
    val provider: String,
    val model: String,
    val key: KeyRef,
    val role: String,
    /** Chặng thử, xem [ModelQuota.Step]. */
    val stage: Int = 0,
    /** Model do người dùng tự chọn: không áp bảng miễn phí, chỉ nghỉ khi hãng báo. */
    val picked: Boolean = false,
    /** Lần thử này có tìm Google. */
    val web: Boolean = false,
)

object KeyRouter {
    const val ROLE_COORDINATOR = "Điều phối"
    const val ROLE_SUBAGENT = "Sub-Agent"
    const val ROLE_RESERVE = "Dự phòng"
    const val ROLE_KEY = "Key"

    fun modelFor(provider: String, preferredModel: String, src: KeySource): String {
        val pref = ProviderRouter.migrate(preferredModel)
        if (pref.isNotBlank() && ProviderRouter.providerOf(pref) == provider) return pref
        ModelQuota.AUTO[provider]?.let { return it }
        val tested = src.testedModel(provider)?.let { ProviderRouter.migrate(it) }
        if (!tested.isNullOrBlank()) return tested
        return ProviderRouter.models(provider).first().id
    }

    fun coordinator(src: KeySource): KeyRef? {
        val ref = src.coordinatorRef ?: return null
        return src.allKeys().firstOrNull { it.ref == ref }
    }

    /**
     * Thứ tự key cần thử cho 1 yêu cầu.
     *
     * Chế độ Key API bật: key Điều phối làm mọi việc; key Sub-Agent chỉ được gọi khi Điều phối lỗi
     * hoặc hết hạn mức và "Tự xoay key" bật (giống PC). Thứ tự: 5 ô Sub-Agent rồi tới key dự phòng.
     *
     * Chế độ tắt: hãng của model đã chọn trước (key đang dùng trước, rồi các key khác cùng hãng),
     * sau đó các hãng khác. Key đang chờ hồi hạn mức và key hỏng luôn bị đẩy xuống cuối.
     */
    fun plan(preferredModel: String, src: KeySource, now: Long = System.currentTimeMillis()): List<Attempt> {
        if (src.roleMode) {
            val coord = coordinator(src)
            if (coord != null) {
                val head = Attempt(coord.provider, modelFor(coord.provider, preferredModel, src), coord, ROLE_COORDINATOR)
                if (!src.autoRotate) return listOf(head)
                val slots = KeySlots.assign(src)
                val subs = slots.filled.map {
                    val model = it.slot.model.ifBlank { modelFor(it.key.provider, preferredModel, src) }
                    Attempt(it.key.provider, model, it.key, ROLE_SUBAGENT)
                } + slots.reserves.map {
                    Attempt(it.provider, modelFor(it.provider, preferredModel, src), it, ROLE_RESERVE)
                }
                return sortByHealth(listOf(head) + subs, src, now)
            }
        }
        val prefProvider = ProviderRouter.providerOf(ProviderRouter.migrate(preferredModel))
        val order = (listOfNotNull(prefProvider) + ProviderRouter.providers).distinct()
        val out = ArrayList<Attempt>()
        for (p in order) {
            val ks = src.keys(p)
            if (ks.isEmpty()) continue
            val active = src.activeIndex(p).coerceIn(0, ks.size - 1)
            val ordered = listOf(ks[active]) + ks.filterIndexed { i, _ -> i != active }
            val model = modelFor(p, preferredModel, src)
            ordered.forEach { out.add(Attempt(p, model, KeyRef(p, it), ROLE_KEY)) }
        }
        if (!src.autoRotate) return out.take(1)
        return sortByHealth(out, src, now)
    }

    /**
     * Mỗi key Gemini, Groq, OpenRouter được thử lần lượt nhiều model theo loại việc [kind]. Model người dùng tự chọn
     * luôn đứng trước; "Tự xoay key" tắt thì chỉ dùng đúng model đó. Hết lượt tìm Google thì các lần thử không tìm web
     * đứng cuối. [image]: có ảnh nên chỉ thử model đọc được ảnh.
     */
    fun spread(
        plan: List<Attempt>, kind: String, sizes: (String) -> Int, web: Boolean, image: Boolean, rotate: Boolean, quota: ModelQuota,
    ): List<Attempt> {
        val out = ArrayList<Attempt>()
        for (a in plan) {
            val auto = ModelQuota.AUTO[a.provider]
            if (auto == null) {
                out.add(a)
                continue
            }
            val picked = a.model != auto
            // Danh sách model miễn phí của OpenRouter đổi thường xuyên, nên bỏ model không còn trong danh sách đã tải.
            val live = if (a.provider == "openrouter") ModelCatalog.cached(a.provider) else emptyList()
            val google = web && a.provider == "gemini"
            for (search in if (google) listOf(true, false) else listOf(false)) {
                val late = if (google && !search) 3 else 0
                val blind = image && rotate && !ModelQuota.canSee(a.provider, a.model)
                if (picked && !blind) out.add(a.copy(stage = late, picked = true, web = search))
                if (picked && !rotate) continue
                ModelQuota.ladder(a.provider, kind, sizes(a.provider), search, image) { quota.spent(a.key.ref, it) }
                    .filter { it.model != a.model && (live.isEmpty() || it.model in live || it.model == ModelQuota.OPENROUTER_ANY) }
                    .forEach { out.add(a.copy(model = it.model, stage = late + it.stage, web = search)) }
            }
        }
        return out.sortedBy { it.stage }
    }

    /** Key Gemini để tạo ảnh, theo đúng phân vai; ưu tiên key khỏe còn lượt gọi trong phút này. */
    fun imageKey(src: KeySource, limiter: RateLimiter, now: Long = System.currentTimeMillis()): KeyRef? {
        val keys = plan(ProviderRouter.GEMINI_VISION, src, now).map { it.key }.filter { it.provider == "gemini" }
            .ifEmpty { src.keys("gemini").map { KeyRef("gemini", it) } }
        return keys.firstOrNull {
            src.health(it.id).rank(now) == 0 && limiter.waitMs(it.id, KeySlots.rpmFor(src, it)) <= 0L
        } ?: keys.firstOrNull()
    }

    private fun sortByHealth(list: List<Attempt>, src: KeySource, now: Long): List<Attempt> =
        list.sortedBy { src.health(it.key.id).rank(now) } // sortedBy ổn định: giữ thứ tự trong cùng hạng
}

/** Ghi nhận kết quả mỗi lần gọi vào tình trạng key (thành công, sai key, hết hạn mức...). */
object KeyHealthPolicy {
    const val DEFAULT_QUOTA_COOLDOWN_MS = 60_000L
    const val NO_CREDIT_COOLDOWN_MS = 30 * 60_000L
    const val BUSY_COOLDOWN_MS = 15_000L

    fun onSuccess(old: KeyHealth, model: String, latencyMs: Long, now: Long): KeyHealth =
        old.copy(status = "ok", cooldownUntil = 0L, lastError = "", latencyMs = latencyMs, model = model, checkedAt = now)

    fun onFailure(old: KeyHealth, e: Throwable, now: Long): KeyHealth {
        val msg = Http.friendly(e).take(200)
        if (e !is ApiException) return old.copy(lastError = msg, checkedAt = now)
        return when {
            e.isAuth() -> old.copy(status = "invalid", lastError = msg, checkedAt = now)
            e.code == 402 -> old.copy(status = "no_credit", cooldownUntil = now + NO_CREDIT_COOLDOWN_MS, lastError = msg, checkedAt = now)
            e.isQuota() -> {
                val wait = e.retryAfterSec?.let { (it * 1000).toLong().coerceIn(1_000L, 24 * 3600_000L) } ?: DEFAULT_QUOTA_COOLDOWN_MS
                old.copy(status = "quota", cooldownUntil = now + wait, lastError = msg, checkedAt = now)
            }
            e.isBusy() -> old.copy(status = "busy", cooldownUntil = now + BUSY_COOLDOWN_MS, lastError = msg, checkedAt = now)
            else -> old.copy(lastError = msg, checkedAt = now)
        }
    }

    /** Nhãn ngắn cho giao diện. */
    fun label(h: KeyHealth, now: Long = System.currentTimeMillis()): String = when {
        h.status == "invalid" -> "Key sai"
        h.status == "no_credit" && h.coolingDown(now) -> "Hết tiền"
        h.coolingDown(now) -> "Chờ hạn mức " + ((h.cooldownUntil - now + 999) / 1000) + "s"
        h.status == "busy" -> "Máy chủ bận"
        h.status == "ok" -> "OK" + (if (h.latencyMs >= 0) " · " + h.latencyMs + " ms" else "")
        else -> "Chưa kiểm tra"
    }
}

/** KeySource đơn giản trong bộ nhớ, dùng cho bộ kiểm thử và khi gọi bằng 1 hàm keyFor. */
class MemoryKeySource(
    private val map: Map<String, List<String>>,
    override val roleMode: Boolean = false,
    override val coordinatorRef: String? = null,
    override val autoRotate: Boolean = true,
    private val tested: Map<String, String> = emptyMap(),
    override var coordinatorRpm: Int = 0,
    override var reserveRpm: Int = 0,
    override var subAgents: List<SubAgentSlot> = emptyList(),
) : KeySource {
    private val healthMap = HashMap<String, KeyHealth>()
    override fun keys(provider: String): List<String> = map[provider] ?: emptyList()
    override fun activeIndex(provider: String): Int = 0
    override fun health(id: String): KeyHealth = healthMap[id] ?: KeyHealth()
    override fun setHealth(id: String, h: KeyHealth) {
        healthMap[id] = h
    }
    override fun testedModel(provider: String): String? = tested[provider]

    companion object {
        fun fromKeyFor(keyFor: (String) -> String?): MemoryKeySource =
            MemoryKeySource(ProviderRouter.providers.mapNotNull { p -> keyFor(p)?.let { p to listOf(it) } }.toMap())
    }
}
