package com.glassagent.android.ai

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, val detail: String) : Exception(if (code > 0) "HTTP $code: $detail" else detail) {
    /** Model đã bị hãng khai tử hoặc gõ sai tên. */
    fun isModelMissing(): Boolean {
        val d = detail.lowercase()
        if (code == 404) return true
        if (code != 400) return false
        return d.contains("decommission") || d.contains("model_not_found") || d.contains("does not exist") ||
            (d.contains("model") && (d.contains("not found") || d.contains("not supported") || d.contains("invalid") || d.contains("no longer")))
    }
}

/** Tất cả hãng có key đều lỗi: gom lý do từng hãng để người dùng biết sửa chỗ nào. */
class AllProvidersFailedException(message: String) : Exception(message)

class NoKeyException : Exception("Chưa có API Key. Mở Cài đặt, tab Model AI để thêm khóa.")

object Http {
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

    /** Gửi POST, tự thử lại tối đa 2 lần khi hãng báo quá tải (429/5xx) hoặc rớt mạng tạm thời. */
    fun postJson(url: String, headers: Map<String, String>, body: JSONObject): JSONObject {
        var wait = 1500L
        for (attempt in 0 until 2) {
            try {
                return postJsonOnce(url, headers, body)
            } catch (e: ApiException) {
                val transient = e.code == 429 || e.code == 500 || e.code == 502 || e.code == 503 || e.code == 529
                if (!transient) throw e
            } catch (e: java.net.SocketTimeoutException) {
                if (attempt >= 1) throw e
            }
            Thread.sleep(wait)
            wait *= 2
        }
        return postJsonOnce(url, headers, body)
    }

    private fun postJsonOnce(url: String, headers: Map<String, String>, body: JSONObject): JSONObject {
        val builder = Request.Builder().url(url)
        headers.forEach { (k, v) -> builder.addHeader(k, v) }
        val req = builder.post(body.toString().toRequestBody("application/json".toMediaType())).build()
        client.newCall(req).execute().use { r ->
            val s = r.body?.string() ?: ""
            if (!r.isSuccessful) throw ApiException(r.code, errorMessage(s))
            return JSONObject(s)
        }
    }

    fun getJson(url: String, headers: Map<String, String> = emptyMap()): JSONObject {
        val builder = Request.Builder().url(url)
        headers.forEach { (k, v) -> builder.addHeader(k, v) }
        client.newCall(builder.get().build()).execute().use { r ->
            val s = r.body?.string() ?: ""
            if (!r.isSuccessful) throw ApiException(r.code, errorMessage(s))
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
