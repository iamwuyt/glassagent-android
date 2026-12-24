package com.glassagent.android.ai

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

/**
 * Xoay giữa các model trong cùng một key miễn phí (Gemini, Groq, OpenRouter) để công việc không bị ngắt quãng.
 *
 * Gemini và Groq tính hạn mức riêng cho từng model, nên một model hết lượt thì key vẫn còn dùng được bằng model khác.
 * OpenRouter tính chung mọi model miễn phí của tài khoản, nên đổi model chỉ giúp khi model đó đang nghẽn ở hãng gốc.
 * - Bảng [MODELS]: Gemini chép từ các ảnh Quýt gửi ngày 24/12/2026, Groq từ https://console.groq.com/docs/rate-limits,
 *   OpenRouter từ https://openrouter.ai/docs/api_reference/limits.
 * - Gemini: việc khó dùng model mạnh trước. Bước của Agent chỉ đọc chữ ([TAP]) và việc vặt dùng hai model Gemma trước,
 *   bước cần nhìn ảnh ([STEP]) dùng Flash-Lite trước. Model mạnh chỉ có 20 lượt mỗi ngày nên để dành lúc khó:
 *   lập kế hoạch ([PLAN]) hoặc bước đang kẹt, theo thứ tự [HARD_ORDER] Quýt chọn.
 * - Trò chuyện đi từ model nhẹ lên mạnh theo độ khó của câu (Quýt chọn): câu dễ ([QUICK]) Gemma, câu vừa ([MID])
 *   Flash-Lite, câu khó hoặc bật suy nghĩ kĩ ([HARD]) theo [HARD_ORDER]. Groq là 20B, Qwen, 120B. [chatKind] đoán độ khó
 *   ngay tại máy, không tốn lượt gọi.
 * - Groq khi chạy Agent (Quýt chọn): lập kế hoạch 120B, nhìn ảnh Qwen, bấm nút 20B rồi 120B. Các việc khác của Groq và mọi
 *   việc của OpenRouter dùng model tốt trước, trừ việc vặt, vì model nào cũng có số lượt như nhau.
 * - Lượt đếm tại máy chỉ để chọn model còn chỗ. Hãng báo hết thì tin hãng: nghỉ đúng thời gian được báo, hoặc tới lúc
 *   sang ngày mới (Gemini: 0 giờ theo giờ Thái Bình Dương, OpenRouter: 0 giờ UTC).
 *
 * `key` trong tệp này luôn là [KeyRef.ref], dạng "hãng:mã key".
 * Quy tắc giống hệt backend/model_quota.py (PC) và ModelQuota.swift (iPhone); ba bên cùng thử với lumi-doi-chieu/model_quota.json.
 */
class ModelQuota(private val clock: () -> Long) {
    data class FreeModel(
        val provider: String, val id: String, val tier: String, val rpm: Int, val tpm: Int, val rpd: Int, val vision: Boolean = true,
    )

    /** Model và chặng: 0 thử ngay trên key này, 1 sau khi các key khác đã thử, 2 là model máy đếm đã đủ lượt trong ngày. */
    data class Step(val model: String, val stage: Int)

    /** Nơi lưu số lượt và model đang nghỉ để tắt mở app không quên (gán khi khởi động). */
    @Volatile
    var onChange: ((String) -> Unit)? = null

    private val sent = HashMap<String, List<Pair<Long, Int>>>()
    private val spent = HashMap<String, Pair<String, Int>>() // ngày của hãng, số lượt
    private val blocked = HashMap<String, Long>()

    /** OpenRouter đếm chung mọi model miễn phí của tài khoản. */
    private fun counter(key: String, model: String): String =
        "$key|" + if (providerOf(key) == "openrouter" && find("openrouter", model) != null) "*" else model

    @Synchronized
    fun load(raw: String?) {
        spent.clear()
        blocked.clear()
        try {
            val o = JSONObject(raw ?: return)
            o.optJSONObject("spent")?.let { s -> s.keys().forEach { k -> s.getJSONArray(k).let { spent[k] = it.getString(0) to it.getInt(1) } } }
            o.optJSONObject("blocked")?.let { b -> b.keys().forEach { blocked[it] = b.getLong(it) } }
        } catch (e: org.json.JSONException) {
            spent.clear()
            blocked.clear()
        }
    }

    private fun save() {
        val now = clock()
        blocked.values.removeAll { it <= now }
        spent.entries.removeAll { it.value.first != quotaDay(providerOf(it.key), now) }
        val counts = JSONObject()
        spent.forEach { (k, v) -> counts.put(k, JSONArray().put(v.first).put(v.second)) }
        onChange?.invoke(JSONObject().put("spent", counts).put("blocked", JSONObject(blocked as Map<*, *>)).toString())
    }

    @Synchronized
    fun spent(key: String, model: String): Int =
        spent[counter(key, model)]?.takeIf { it.first == quotaDay(providerOf(key), clock()) }?.second ?: 0

    /** Các model key này đã dùng hôm nay và số lượt của từng model. */
    @Synchronized
    fun usage(key: String): Map<String, Int> {
        val day = quotaDay(providerOf(key), clock())
        return spent.filter { (k, v) -> k.startsWith("$key|") && !k.endsWith("|*") && v.first == day }.entries.associate { it.key.substringAfter('|') to it.value.second }
    }

    /** Số mili giây model này còn phải nghỉ theo lời hãng. */
    @Synchronized
    fun blockedFor(key: String, model: String): Long = ((blocked["$key|$model"] ?: 0L) - clock()).coerceAtLeast(0L)

    private fun recent(ref: String): List<Pair<Long, Int>> {
        val now = clock()
        return sent[ref].orEmpty().filter { it.first > now - RateLimiter.WINDOW_MS && it.first <= now }.also { sent[ref] = it }
    }

    private fun cost(key: String, tokens: Int): Int = tokens + if (providerOf(key) == "groq") GROQ_ANSWER_TOKENS else 0

    /** Số mili giây phải chờ để không vượt lượt và token mỗi phút của bảng. */
    @Synchronized
    fun minuteWait(key: String, model: String, tokens: Int): Long {
        val limits = find(providerOf(key), model) ?: return 0L
        val log = recent(counter(key, model))
        var until = if (log.size >= limits.rpm) log[log.size - limits.rpm].first + RateLimiter.WINDOW_MS else 0L
        var total = log.sumOf { it.second }
        for ((t, n) in log) {
            if (total <= limits.tpm - cost(key, tokens)) break
            total -= n
            until = maxOf(until, t + RateLimiter.WINDOW_MS)
        }
        return (until - clock()).coerceAtLeast(0L)
    }

    @Synchronized
    fun note(key: String, model: String, tokens: Int) {
        val r = counter(key, model)
        sent[r] = recent(r) + (clock() to cost(key, tokens))
    }

    @Synchronized
    fun succeeded(key: String, model: String) {
        val day = quotaDay(providerOf(key), clock())
        spent[counter(key, model)] = day to spent(key, model) + 1
        // OpenRouter tính chung mọi model, nên ghi thêm lượt của riêng model này để người dùng xem.
        val own = "$key|$model"
        if (counter(key, model) != own) spent[own] = day to (spent[own]?.takeIf { it.first == day }?.second ?: 0) + 1
        blocked.remove("$key|$model")
        save()
    }

    @Synchronized
    fun block(key: String, model: String, ms: Long) {
        blocked["$key|$model"] = clock() + ms
        save()
    }

    fun blockUntilTomorrow(key: String, model: String) = block(key, model, nextMidnight(providerOf(key), clock()) - clock())

    /** Hãng báo 429. Trả về số mili giây model này phải nghỉ. */
    fun hitLimit(key: String, model: String, body: String): Long {
        val provider = providerOf(key)
        val low = body.lowercase()
        // Hết lượt trong ngày mà hãng không nói bao giờ có lại thì một giờ sau mới hỏi lại.
        val wait = retrySec(body) ?: if (isDaily(body)) 3600.0 else 60.0
        val rest = ((wait.coerceAtLeast(1.0) + 0.5) * 1000).toLong().coerceAtMost(86_400_000L)
        when {
            provider == "gemini" && isDaily(body) -> blockUntilTomorrow(key, model)
            provider == "openrouter" && "free-models-per-" in low -> {
                val all = if ("per-day" in low) nextMidnight(provider, clock()) - clock() else rest
                (modelsOf(provider).map { it.id } + model).distinct().forEach { block(key, it, all) }
            }
            // Hết tiền cho model trả phí, hoặc tài khoản đang âm.
            provider == "openrouter" && "credit" in low -> block(key, model, 3_600_000L)
            else -> block(key, model, rest)
        }
        return blockedFor(key, model)
    }

    /** Google báo 429 cho lượt có tìm Google. Lượt tìm tính chung cho các model cùng đời, nên cả đời đó thôi tìm. */
    fun hitSearch(key: String, model: String, body: String) {
        if (!isSearchLimit(body)) {
            hitLimit(key, model, body)
            return
        }
        val group = modelsOf("gemini").map { it.id }.filter { (it == FREE_SEARCH) == (model == FREE_SEARCH) }
        (group + model).distinct().forEach { hitLimit(key, it + SEARCH, body) }
    }

    /** Số mili giây tới khi key có lại ít nhất một model; 0 nếu key vẫn còn model dùng được. */
    fun keyOutFor(key: String): Long = modelsOf(providerOf(key)).minOfOrNull { blockedFor(key, it.id) } ?: 0L

    /** Người dùng bấm kiểm tra key: hỏi hãng lại từ đầu, vẫn giữ số lượt đã đếm. */
    @Synchronized
    fun forgetBlocks(key: String) {
        blocked.keys.removeAll { it.startsWith("$key|") }
        sent.keys.removeAll { it.startsWith("$key|") }
        save()
    }

    @Synchronized
    fun clear() {
        sent.clear()
        spent.clear()
        blocked.clear()
    }

    companion object {
        /** Để Lumi tự chọn model theo việc. */
        const val GEMINI_AUTO = "gemini-auto"
        val AUTO = mapOf("gemini" to GEMINI_AUTO, "groq" to "groq-auto", "openrouter" to "openrouter-auto")
        const val AUTO_LABEL = "Tự xoay model"

        fun isAuto(model: String): Boolean = model in AUTO.values

        /** Hạn mức Google Search tính riêng, hết lượt tìm kiếm thì model vẫn trò chuyện được. */
        const val SEARCH = "+search"

        /** Gói miễn phí chỉ cho đời 2.5 tìm Google (key mới tạo có thể không có model này); đời mới hơn cần key trả tiền. */
        const val FREE_SEARCH = "gemini-2.5-flash-lite"

        /** OpenRouter tự chọn một model miễn phí đang chạy. */
        const val OPENROUTER_ANY = "openrouter/free"

        const val DEEP = "deep"
        const val CHAT = "chat"
        const val PLAN = "plan"
        const val STEP = "step"
        const val TAP = "tap"
        const val QUICK = "quick"
        const val MID = "mid"
        const val HARD = "hard"
        private val AGENT = listOf(PLAN, STEP, TAP)

        /** Model mạnh theo [HARD_ORDER], không cần chừa lượt vì chỉ việc khó mới gọi tới trước. */
        private val RISING = AGENT + listOf(QUICK, MID, HARD)

        /** Việc khó: Flash đời thấp trước, không được mới tới Helium và Hydrogen. */
        val HARD_ORDER = listOf("gemini-3-flash-preview", "gemini-3.6-flash", "gemini-3.8-flash", "gemini-helium", "gemini-4-hydrogen")

        /** Trò chuyện chừa lại ngần này lượt mỗi ngày của từng model mạnh cho việc khó. */
        private const val CHAT_RESERVE = 5
        private const val GEMMA_MAX_TOKENS = 14_000

        /** Groq tính cả câu trả lời vào giới hạn token mỗi phút. */
        private const val GROQ_ANSWER_TOKENS = 1000
        const val BUSY_MS = 30_000L

        /** Model còn phải nghỉ lâu hơn mức này thì bỏ qua, không gọi hụt. */
        const val MAX_WAIT_MS = 65_000L

        val MODELS = listOf(
            FreeModel("gemini", "gemini-helium", "strong", 5, 250_000, 20),
            FreeModel("gemini", "gemini-4-hydrogen", "strong", 5, 250_000, 20),
            FreeModel("gemini", "gemini-3.8-flash", "strong", 5, 250_000, 20),
            FreeModel("gemini", "gemini-3.6-flash", "strong", 5, 250_000, 20),
            FreeModel("gemini", "gemini-3-flash-preview", "strong", 5, 250_000, 20),
            FreeModel("gemini", "gemini-3.5-flash-lite", "lite", 15, 250_000, 500),
            FreeModel("gemini", "gemini-3.1-flash-lite", "lite", 15, 250_000, 500),
            FreeModel("gemini", FREE_SEARCH, "lite", 10, 250_000, 20),
            FreeModel("gemini", "gemma-4-31b-it", "small", 30, 16_000, 14_400),
            FreeModel("gemini", "gemma-4-26b-a4b-it", "small", 30, 16_000, 14_400),
            FreeModel("groq", "openai/gpt-oss-120b", "strong", 10, 8_000, 100, vision = false),
            FreeModel("groq", "qwen/qwen3.8-27b", "lite", 10, 8_000, 100),
            FreeModel("groq", "openai/gpt-oss-20b", "small", 10, 8_000, 100, vision = false),
            // Tài khoản từng nạp từ 10 credit được 1.000 lượt mỗi ngày, còn lại 50. OpenRouter không giới hạn token mỗi phút.
            FreeModel("openrouter", "z-ai/glm-5.3:free", "strong", 20, 1_000_000, 50, vision = false),
            FreeModel("openrouter", "nvidia/nemotron-3-ultra-550b-a55b:free", "strong", 20, 1_000_000, 50, vision = false),
            FreeModel("openrouter", "nvidia/nemotron-3.5-super-vl:free", "strong", 20, 1_000_000, 50),
            FreeModel("openrouter", "google/gemma-4-31b-it:free", "lite", 20, 1_000_000, 50),
            FreeModel("openrouter", "google/gemma-4-26b-a4b-it:free", "lite", 20, 1_000_000, 50),
            FreeModel("openrouter", OPENROUTER_ANY, "small", 20, 1_000_000, 50),
        )

        fun modelsOf(provider: String): List<FreeModel> = MODELS.filter { it.provider == provider }

        private fun find(provider: String, model: String): FreeModel? = MODELS.firstOrNull { it.provider == provider && it.id == model }

        private fun providerOf(key: String): String = key.substringBefore(':')

        /** Gỡ rối trên Groq luôn hỏi model này, sau khi model nhìn ảnh đã mô tả màn hình. */
        const val GROQ_PLANNER = "openai/gpt-oss-120b"

        /** Bấm nút trên Groq chừa lại ngần này lượt mỗi ngày của model lập kế hoạch. */
        private const val PLAN_RESERVE = 20

        /** Model miễn phí có ít lượt mỗi ngày, nên Agent không dồn mọi bước vào model mạnh của Gemini hay một model Groq người dùng chọn mà theo thang. */
        fun savesPicked(provider: String, kind: String, model: String): Boolean =
            kind in AGENT && if (provider == "gemini") model in HARD_ORDER else provider == "groq" && find(provider, model) != null

        /** Các model không nên hỏi tiếp khi [used] chưa làm được việc: model nhẹ thì bỏ cả nhóm và nhóm kém hơn. */
        fun outgrown(used: Set<String>): Set<String> {
            val weak = MODELS.filter { it.id in used }.flatMap { m ->
                when (m.tier) {
                    "small" -> listOf("small")
                    "lite" -> listOf("small", "lite")
                    else -> emptyList()
                }.map { m.provider to it }
            }
            return used + MODELS.filter { it.provider to it.tier in weak }.map { it.id }
        }

        fun tierOf(provider: String, model: String): String = find(provider, model)?.tier ?: "strong"

        /** Model này đọc được ảnh. Model lạ của Groq coi như không, vì Groq chỉ có một model đọc ảnh. */
        fun canSee(provider: String, model: String): Boolean = when (provider) {
            "gemini", "anthropic" -> true
            "groq", "openrouter" -> find(provider, model)?.vision ?: (provider == "openrouter")
            else -> false
        }

        private val hardWords = Regex(
            "\\b(" + "phan tich|chung minh|ke hoach|chien luoc|lap trinh|thuat toan|code|debug|sua loi|bai toan|giai bai|phuong trinh|" +
                "toi uu|nghien cuu|chuyen sau|danh gia|uu nhuoc diem|suy luan|tung buoc" + ")\\b",
        )
        private val someWords = Regex(
            "\\b(" + "viet bai|viet cho|viet mot|viet doan|viet thu|viet email|viet lai|soan|dich|tom tat|giai thich|vi sao|tai sao|so sanh|" +
                "khac nhau|huong dan|lam sao|the nao|cach|goi y|tu van|liet ke|danh sach|y tuong|nen" + ")\\b",
        )
        private val social = Regex("^(cam on|ok|chao|tam biet|thanks)\\b")
        private val marks = Regex("\\p{Mn}+")
        private val junk = Regex("[^a-z0-9]+")
        private const val FOLLOW_UP = 24
        private const val LONG_TEXT = 160
        private const val HUGE_TEXT = 4000

        /** Từ khóa chỉ tìm ở phần đầu, sau đó thường là nội dung tệp. */
        private const val ASK_PART = 400

        /** Độ khó của một câu; null là câu nối tiếp thật ngắn như "chi tiết hơn". */
        private fun level(text: String): String? {
            val flat = Normalizer.normalize(text.lowercase(Locale.ROOT).replace('đ', 'd'), Normalizer.Form.NFD).replace(marks, "")
            val plain = flat.replace(junk, " ").trim()
            val head = plain.take(ASK_PART)
            return when {
                "```" in text || plain.length > HUGE_TEXT || hardWords.containsMatchIn(head) -> HARD
                plain.length > LONG_TEXT || someWords.containsMatchIn(head) -> MID
                plain.length > FOLLOW_UP || social.containsMatchIn(plain) -> QUICK
                else -> null
            }
        }

        /** Độ khó của câu cuối trong [said] (các câu người dùng đã nhắn). Câu nối tiếp thật ngắn khó bằng câu trước. */
        fun chatKind(said: List<String>, think: Boolean = false): String =
            if (think) HARD else said.asReversed().firstNotNullOfOrNull { level(it) } ?: QUICK

        private fun order(provider: String, kind: String, image: Boolean): List<String> = when {
            // Nhóm small của OpenRouter là để hãng chọn bừa một model nên đứng sau cùng.
            (kind == QUICK || kind == MID) && provider == "openrouter" -> listOf("lite", "strong", "small")
            kind == MID || kind == QUICK && image && provider == "gemini" -> listOf("lite", "small", "strong")
            kind == QUICK || kind == TAP && provider == "gemini" -> listOf("small", "lite", "strong")
            kind == TAP && provider == "groq" -> listOf("small", "strong", "lite")
            kind == STEP && provider == "gemini" -> listOf("lite", "small", "strong")
            else -> listOf("strong", "lite", "small")
        }

        /** Các model nên thử cho loại việc này, theo thứ tự. */
        fun ladder(
            provider: String, kind: String, tokens: Int, web: Boolean = false, image: Boolean = false, spent: (String) -> Int,
        ): List<Step> {
            val order = order(provider, kind, image)
            val first = ArrayList<Step>()
            val reserve = ArrayList<Step>()
            val tail = ArrayList<Step>()
            val full = ArrayList<Step>()
            val models = modelsOf(provider).let { all -> if (kind in RISING) all.sortedBy { HARD_ORDER.indexOf(it.id) } else all }
            for (tier in order) for (m in models.filter { it.tier == tier }) {
                if (image && !m.vision) continue
                if (provider == "gemini" && tier == "small" && (web || tokens > GEMMA_MAX_TOKENS)) continue
                // Gói miễn phí của Helium không có Google Search.
                if (web && m.id == "gemini-helium") continue
                val used = spent(m.id)
                when {
                    used >= m.rpd - (if (kind == TAP && m.id == GROQ_PLANNER) PLAN_RESERVE else 0) -> full.add(Step(m.id, 2))
                    tier == order.last() -> tail.add(Step(m.id, 1))
                    kind != DEEP && kind !in RISING && tier == "strong" && used >= m.rpd - CHAT_RESERVE -> reserve.add(Step(m.id, 0))
                    else -> first.add(Step(m.id, 0))
                }
            }
            val steps = first + reserve + tail + full
            return if (web) steps.sortedBy { it != Step(FREE_SEARCH, 0) } else steps
        }

        private fun zone(provider: String): ZoneId = if (provider == "gemini") ZoneId.of("America/Los_Angeles") else ZoneOffset.UTC

        fun quotaDay(provider: String, now: Long): String = Instant.ofEpochMilli(now).atZone(zone(provider)).toLocalDate().toString()

        /** Lúc hãng tính sang ngày mới. */
        fun nextMidnight(provider: String, now: Long): Long =
            Instant.ofEpochMilli(now).atZone(zone(provider)).toLocalDate().plusDays(1).atStartOfDay(zone(provider)).toInstant().toEpochMilli()

        private val ZERO_LIMIT = Regex("limit:\\s*0\\b")
        private val RETRY_DELAY = Regex("\"retryDelay\"\\s*:\\s*\"([0-9.]+)s\"")

        // Groq ghi thời gian chờ dài theo dạng "2h14m8.5s".
        private val RETRY_TEXT = Regex("(?:retry|try again) in (?:(\\d+)h)?(?:(\\d+)m(?!s))?(?:([0-9.]+)\\s*(ms|s))?", RegexOption.IGNORE_CASE)

        /** Lỗi 429 của Gemini: hết lượt trong ngày (hoặc model không có gói miễn phí), chờ vài giây cũng không có lại. */
        fun isDaily(body: String): Boolean {
            val low = body.lowercase()
            return "perday" in low.replace("_", "").replace(" ", "") || ZERO_LIMIT.containsMatchIn(low)
        }

        /** Lỗi 429 của lượt có tìm Google: true là hết lượt tìm, false là chính model hết lượt. */
        fun isSearchLimit(body: String): Boolean {
            val low = body.lowercase()
            val own = "permodel" in low && "search" !in low && "ground" !in low
            return !own || ZERO_LIMIT.containsMatchIn(low)
        }

        /** Groq từ chối vì câu hỏi dài hơn hạn mức một phút: chờ hay đổi model cùng key cũng vậy. */
        fun isTooLarge(body: String): Boolean = "request too large" in body.lowercase()

        fun retrySec(body: String): Double? {
            RETRY_DELAY.find(body)?.let { return it.groupValues[1].toDoubleOrNull() }
            val (h, m, s, unit) = (RETRY_TEXT.find(body) ?: return null).destructured
            if (h.isEmpty() && m.isEmpty() && s.isEmpty()) return null
            val last = (s.toDoubleOrNull() ?: 0.0) * if (unit.lowercase() == "ms") 0.001 else 1.0
            return (h.toDoubleOrNull() ?: 0.0) * 3600 + (m.toDoubleOrNull() ?: 0.0) * 60 + last
        }
    }
}
