package com.glassagent.android.agent

import android.graphics.Bitmap
import android.util.Base64
import com.glassagent.android.data.AppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** Chụp màn hình rồi nhờ mô hình thị giác định vị khi UI Tree bị ẩn (WebView, Canvas, Game). */
object VisionFallbackEngine {

    suspend fun screenshotBase64(maxWidth: Int = 720): String? {
        val svc = GlassAccessibilityService.instance ?: return null
        // Ẩn Mini-Bar khỏi ảnh gửi AI để AI không nhầm Mini-Bar là nút của ứng dụng.
        val bmp = com.glassagent.android.overlay.OverlayZones.withHidden { svc.screenshot() } ?: return null
        return withContext(Dispatchers.Default) {
            val scale = if (bmp.width > maxWidth) maxWidth.toFloat() / bmp.width else 1f
            val scaled = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
            val os = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 70, os)
            Base64.encodeToString(os.toByteArray(), Base64.NO_WRAP)
        }
    }

    /** Trả về tỷ lệ (x, y) trong khoảng 0..1 hoặc null. */
    suspend fun locate(target: String): Pair<Float, Float>? {
        val b64 = screenshotBase64() ?: return null
        val prompt = "Đây là ảnh chụp màn hình điện thoại. Tìm phần tử giao diện có nhãn hoặc ý nghĩa \"$target\". " +
            "Chỉ trả về JSON dạng {\"x\":0.5,\"y\":0.5} là tọa độ tâm theo tỷ lệ 0 đến 1. Nếu không thấy trả {\"x\":-1,\"y\":-1}."
        val out = try {
            com.glassagent.android.ai.LlmGateway.vision(prompt, b64, json = true)
        } catch (e: Exception) {
            AppState.log("Vision", "Không định vị được: " + com.glassagent.android.ai.Http.friendly(e).take(100))
            return null
        }
        return parseXY(out)
    }

    fun parseXY(text: String): Pair<Float, Float>? {
        val m = Regex("\\{[^{}]*\\}").find(text) ?: return null
        return try {
            val o = JSONObject(m.value)
            val x = o.optDouble("x", -1.0).toFloat()
            val y = o.optDouble("y", -1.0).toFloat()
            if (x in 0f..1f && y in 0f..1f) x to y else null
        } catch (e: Exception) {
            null
        }
    }
}
