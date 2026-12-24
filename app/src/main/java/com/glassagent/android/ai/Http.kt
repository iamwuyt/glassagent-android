package com.glassagent.android.ai

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class ApiException(
    val code: Int,
    val detail: String,
    /** Số giây hãng yêu cầu chờ (header Retry-After hoặc câu "try again in 7s"); null nếu không có. */
    val retryAfterSec: Double? = null,
    /** Nội dung lỗi gần như nguyên vẹn: Gemini ghi loại hạn mức và số giây phải chờ ở phần cuối. */
    val body: String = detail,
) : Exception(if (code > 0) "HTTP $code: $detail" else detail) {
    /** Key sai / bị thu hồi / không có quyền. */
    fun isAuth(): Boolean {
        if (detail.contains("api key", true) && (detail.contains("not valid", true) || detail.contains("invalid", true))) return true
        if (code == 401) return true
        return code == 403 && !detail.contains("region", true) && !detail.contains("location", true)
    }

    /** Hết hạn mức tạm thời (rate limit) hoặc hết tiền. */
    fun isQuota(): Boolean = code == 429 || code == 402 ||
        detail.contains("quota", true) || detail.contains("rate limit", true) || detail.contains("resource_exhausted", true)

    fun isBusy(): Boolean = code == 500 || code == 502 || code == 503 || code == 504 || code == 529 ||
        detail.contains("overloaded", true)

    /** Model không nhận chế độ JSON, hoặc Groq báo câu trả lời không phải JSON (json_validate_failed). */
    fun isJsonModeRejected(): Boolean = (code == 400 || code == 422) && !isAuth() &&
        listOf("json", "response_format", "mime").any { detail.contains(it, true) }

    /** Model không nhận mức suy nghĩ đã gửi. */
    fun isThinkingRejected(): Boolean = (code == 400 || code == 422) && !isAuth() &&
        listOf("thinking", "reasoning").any { body.contains(it, true) }

    /** Model đã bị hãng khai tử hoặc gõ sai tên. */
    fun isModelMissing(): Boolean {
        val d = detail.lowercase()
        if (code == 404) return true
        if (code != 400) return false
        return d.contains("decommission") || d.contains("model_not_found") || d.contains("not exist") ||
            (d.contains("model") && (d.contains("not found") || d.contains("not supported") || d.contains("invalid") || d.contains("no longer")))
    }
}

/** Tất cả hãng có key đều lỗi: gom lý do từng hãng để người dùng biết sửa chỗ nào. */
class AllProvidersFailedException(
    message: String,
    /** Lỗi gốc của từng lần thử: hãng và nguyên nhân. */
    val causes: List<Pair<String, Throwable>> = emptyList(),
) : Exception(message)

class NoKeyException : Exception("Chưa có API Key. Mở Cài đặt, mục API Key để thêm khóa.")

/** Địa chỉ API của từng hãng. Để biến (var) để bộ kiểm thử trỏ sang máy chủ giả trong máy. */
object Endpoints {
    var gemini = "https://generativelanguage.googleapis.com"
    var anthropic = "https://api.anthropic.com"
    var deepseek = "https://api.deepseek.com"
    var groq = "https://api.groq.com/openai"
    var openrouter = "https://openrouter.ai/api"

    fun reset() {
        gemini = "https://generativelanguage.googleapis.com"
        anthropic = "https://api.anthropic.com"
        deepseek = "https://api.deepseek.com"
        groq = "https://api.groq.com/openai"
        openrouter = "https://openrouter.ai/api"
    }
}

object Http {
    /** Cho phép bộ kiểm thử tắt thời gian chờ giữa các lần thử lại. */
    @Volatile
    var sleeper: (Long) -> Unit = { Thread.sleep(it) }

    /** Model chưa trả lời một bước của Agent sau ngần này giây thì chuyển model khác. */
    @Volatile
    var briefWaitSec = 25L

    /** Như [briefWaitSec], cho bước khó: model được suy nghĩ lâu hơn. */
    @Volatile
    var hardWaitSec = 60L

    /** Xin thêm 1 lượt gọi trên key đang dùng trước khi gửi lại yêu cầu (đặt bởi [LlmGateway], theo từng luồng). */
    val beforeResend = ThreadLocal<(() -> Unit)?>()

    /** Đọc thời gian chờ từ header Retry-After hoặc nội dung lỗi của hãng. */
    fun parseRetryAfter(header: String?, body: String): Double? {
        header?.trim()?.toDoubleOrNull()?.let { return it }
        // Groq ghi thời gian chờ dài theo dạng "2h14m8.5s".
        Regex("try again in (?:(\\d+)h)?(?:(\\d+)m(?!s))?(?:([0-9.]+)s)?", RegexOption.IGNORE_CASE).find(body)?.let { m ->
            val (h, min, s) = m.destructured
            if (h.isNotEmpty() || min.isNotEmpty()) return (h.toDoubleOrNull() ?: 0.0) * 3600 + (min.toDoubleOrNull() ?: 0.0) * 60 + (s.toDoubleOrNull() ?: 0.0)
        }
        val pats = listOf(
            Regex("try again in ([0-9.]+)\\s*(ms|s)", RegexOption.IGNORE_CASE),
            Regex("\"retryDelay\"\\s*:\\s*\"([0-9.]+)s\""),
            Regex("retry after ([0-9.]+)\\s*(ms|s|seconds)?", RegexOption.IGNORE_CASE),
        )
        for (p in pats) {
            val m = p.find(body) ?: continue
            val v = m.groupValues[1].toDoubleOrNull() ?: continue
            return if (m.groupValues.getOrNull(2)?.lowercase() == "ms") v / 1000.0 else v
        }
        return null
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    /** Câu báo lỗi dễ hiểu cho người dùng. */
    fun friendly(e: Throwable): String = when (e) {
        is ApiException -> when {
            e.detail.contains("api key", true) && (e.detail.contains("not valid", true) || e.detail.contains("invalid", true)) ->
                "Key sai hoặc không hợp lệ (HTTP ${e.code}). Kiểm tra đã dán đúng key của hãng này chưa."
            e.code == 401 || e.code == 403 && !e.detail.contains("region", true) ->
                "Key sai, hết hạn hoặc bị thu hồi (HTTP ${e.code}). Tạo key mới rồi dán lại."
            e.code == 403 -> "Hãng chặn truy cập từ khu vực này (HTTP 403): ${e.detail.take(120)}"
            e.code == 402 -> "Tài khoản hết tiền hoặc chưa nạp (HTTP 402)."
            e.code == 429 -> "Hết hạn mức gọi (HTTP 429). Đợi 1 phút hoặc thêm key khác."
            e.isModelMissing() -> "Model không còn được hỗ trợ (HTTP ${e.code}). Chọn model khác trong Cài đặt."
            e.code >= 500 -> "Máy chủ của hãng đang lỗi (HTTP ${e.code}). Thử lại sau."
            else -> e.message ?: "lỗi không rõ"
        }
        is java.net.UnknownHostException -> "Không có mạng hoặc không phân giải được tên miền."
        is java.net.SocketTimeoutException -> "Quá thời gian chờ phản hồi."
        is javax.net.ssl.SSLException -> "Lỗi kết nối bảo mật (SSL). Kiểm tra giờ hệ thống và mạng."
        is IllegalArgumentException -> "Key có ký tự lạ (thường do dán thừa dấu cách/xuống dòng). Xóa key và dán lại."
        else -> (e.message ?: e.javaClass.simpleName).take(200)
    }

    private fun errorMessage(raw: String): String {
        return try {
            val o = JSONObject(raw)
            val e = o.opt("error")
            when (e) {
                is JSONObject -> e.optString("message", raw)
                is String -> e
                else -> raw
            }.take(300)
        } catch (ex: Exception) {
            raw.take(300)
        }
    }

    /**
     * Gửi POST. Lỗi máy chủ tạm thời (5xx) hoặc hết thời gian chờ được thử lại 1 lần sau 1,5 giây.
     * Lỗi hết hạn mức (429) KHÔNG chờ ở đây: [LlmGateway] chuyển ngay sang key khác.
     * [retryBusy] tắt khi còn model khác để chuyển sang ngay, khỏi gửi lại cho model đang bận.
     * [waitSec]: số giây chờ trả lời, để trống thì theo [client].
     */
    fun postJson(url: String, headers: Map<String, String>, body: JSONObject, retryBusy: Boolean = true, waitSec: Long? = null): JSONObject {
        if (!retryBusy) return postJsonOnce(url, headers, body, waitSec)
        try {
            return postJsonOnce(url, headers, body)
        } catch (e: ApiException) {
            if (!e.isBusy()) throw e
        } catch (e: java.net.SocketTimeoutException) {
            // thử lại 1 lần
        }
        sleeper(1500)
        beforeResend.get()?.invoke()
        return postJsonOnce(url, headers, body)
    }

    private fun postJsonOnce(url: String, headers: Map<String, String>, body: JSONObject, waitSec: Long? = null): JSONObject {
        val builder = Request.Builder().url(url)
        headers.forEach { (k, v) -> builder.addHeader(k, v) }
        val req = builder.post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val http = if (waitSec == null) client else client.newBuilder().readTimeout(waitSec, TimeUnit.SECONDS).build()
        http.newCall(req).execute().use { r ->
            val s = r.body?.string() ?: ""
            if (!r.isSuccessful) throw ApiException(r.code, errorMessage(s), retryAfter(r.header("retry-after"), s), s.take(8000))
            return JSONObject(s)
        }
    }

    /** Gemini hết lượt trong ngày vẫn ghi "thử lại sau 20 giây", nhưng thật ra phải chờ tới lúc hãng sang ngày mới. */
    private fun retryAfter(header: String?, body: String): Double? {
        val provider = when {
            "\"quotaId\"" in body && ModelQuota.isDaily(body) -> "gemini"
            "free-models-per-day" in body -> "openrouter"
            else -> return parseRetryAfter(header, body)
        }
        val now = LlmGateway.clock()
        return (ModelQuota.nextMidnight(provider, now) - now) / 1000.0
    }

    fun getJson(url: String, headers: Map<String, String> = emptyMap()): JSONObject {
        val builder = Request.Builder().url(url)
        headers.forEach { (k, v) -> builder.addHeader(k, v) }
        client.newCall(builder.get().build()).execute().use { r ->
            val s = r.body?.string() ?: ""
            if (!r.isSuccessful) throw ApiException(r.code, errorMessage(s), parseRetryAfter(r.header("retry-after"), s))
            return JSONObject(s)
        }
    }

    fun getBytes(url: String, headers: Map<String, String> = emptyMap()): ByteArray {
        val builder = Request.Builder().url(url)
        headers.forEach { (k, v) -> builder.addHeader(k, v) }
        client.newCall(builder.get().build()).execute().use { r ->
            if (!r.isSuccessful) throw ApiException(r.code, "Không tải được ảnh")
            return r.body?.bytes() ?: ByteArray(0)
        }
    }
}
