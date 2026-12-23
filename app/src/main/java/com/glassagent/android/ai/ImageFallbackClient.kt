package com.glassagent.android.ai

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class ImageResult(val bytes: ByteArray, val usedModel: String, val notes: List<String>)

object ImageFallbackClient {

    fun stylePrefix(style: String): String = when (style) {
        "3D Kính" -> "3D glass render, translucent glassmorphism, soft studio light, "
        "Anime" -> "anime illustration, clean line art, vibrant colors, "
        "Tối giản" -> "minimalist composition, clean negative space, soft palette, "
        else -> "cinematic lighting, film still, shallow depth of field, "
    }

    private fun pollinations(prompt: String, w: Int, h: Int): ByteArray {
        val q = URLEncoder.encode(prompt, "UTF-8").replace("+", "%20")
        val seed = (System.currentTimeMillis() % 100000).toInt()
        return Http.getBytes("https://image.pollinations.ai/prompt/$q?width=$w&height=$h&nologo=true&model=flux&seed=$seed")
    }

    private suspend fun horde(prompt: String, w: Int, h: Int): ByteArray {
        val hdr = mapOf("apikey" to "0000000000", "Client-Agent" to "glassagent-android:1.0:user")
        val body = JSONObject()
            .put("prompt", prompt)
            .put("params", JSONObject().put("width", w).put("height", h).put("steps", 20).put("n", 1))
            .put("nsfw", false)
            .put("models", JSONArray().put("SDXL 1.0"))
        val sub = Http.postJson("https://aihorde.net/api/v2/generate/async", hdr, body)
        val id = sub.optString("id", "")
        if (id.isEmpty()) throw ApiException(0, "AI Horde không nhận yêu cầu")
        var tries = 0
        while (tries < 45) {
            delay(2500)
            val c = Http.getJson("https://aihorde.net/api/v2/generate/check/$id", hdr)
            if (c.optBoolean("done", false)) break
            tries++
        }
        val st = Http.getJson("https://aihorde.net/api/v2/generate/status/$id", hdr)
        val gens = st.optJSONArray("generations")
        val img = gens?.optJSONObject(0)?.optString("img", "") ?: ""
        if (img.isEmpty()) throw ApiException(0, "AI Horde chưa trả ảnh")
        return if (img.startsWith("http")) Http.getBytes(img) else android.util.Base64.decode(img, android.util.Base64.DEFAULT)
    }

    suspend fun generate(
        chain: List<String>,
        prompt: String,
        ratio: String,
        style: String,
        refBase64: String?,
        geminiKey: KeyRef?,
        beforeGemini: suspend (KeyRef) -> Unit = {},
    ): ImageResult = withContext(Dispatchers.IO) {
        val full = stylePrefix(style) + prompt
        val (w, h) = ProviderRouter.imageSize(ratio)
        val notes = ArrayList<String>()
        val errors = ArrayList<Exception>()
        for (m in chain) {
            try {
                val bytes: ByteArray? = when (m) {
                    "pollinations-flux" -> pollinations(full, w, h)
                    "ai-horde-sdxl" -> horde(full, w, h)
                    else -> if (geminiKey == null) null else {
                        beforeGemini(geminiKey)
                        GeminiClient.generateImage(geminiKey.key, m, full, refBase64, ratio)
                    }
                }
                if (bytes != null && bytes.size > 500) return@withContext ImageResult(bytes, m, notes)
                notes.add("$m không trả ảnh")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                notes.add("$m lỗi: ${e.message?.take(80)}")
                errors.add(e)
            }
        }
        // Mọi nguồn đều không tới được là do mạng, báo đúng như vậy để app tự thử lại.
        errors.firstOrNull()?.let { if (notes.size == errors.size && errors.all { e -> e is IOException }) throw it }
        throw ApiException(0, "Tất cả nguồn tạo ảnh đều lỗi: " + notes.joinToString("; "))
    }
}
