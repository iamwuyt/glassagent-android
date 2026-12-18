package com.glassagent.android.ai

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, message: String) : Exception("HTTP $code: $message")

class NoKeyException : Exception("Chưa có API Key. Mở Cài đặt, tab Model AI để thêm khóa.")

object Http {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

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

    fun postJson(url: String, headers: Map<String, String>, body: JSONObject): JSONObject {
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
