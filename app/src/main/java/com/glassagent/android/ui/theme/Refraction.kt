package com.glassagent.android.ui.theme

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.platform.LocalContext
import com.glassagent.android.data.AppState

/**
 * Mép kính bẻ cong hình phía sau như thấu kính thật: càng sát mép càng cong, kênh đỏ và xanh tách ra hai phía
 * một khoảng bằng [DISPERSION] cạnh ngắn của thẻ.
 * Khoảng cách tới mép tính theo hình chữ nhật bo góc, nên đúng cho cả viên thuốc lẫn tấm lớn.
 */
private const val LENS = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float rim;
uniform float bend;
uniform float spread;

float edge(float2 p) {
    float2 q = abs(p - size * 0.5) - (size * 0.5 - radius);
    return radius - (length(max(q, 0.0)) + min(max(q.x, q.y), 0.0));
}

half4 main(float2 p) {
    float d = edge(p);
    if (d <= 0.0 || d >= rim) return content.eval(p);
    float2 n = float2(edge(p + float2(1.0, 0.0)) - edge(p - float2(1.0, 0.0)), edge(p + float2(0.0, 1.0)) - edge(p - float2(0.0, 1.0)));
    n /= max(length(n), 0.001);
    float k = 1.0 - d / rim;
    float2 shift = n * bend * k * k;
    float2 split = n * spread * k * k;
    half4 mid = content.eval(p + shift);
    half r = content.eval(p + shift + split).r;
    half b = content.eval(p + shift - split).b;
    half glint = half(0.10 * k * k * max(0.0, dot(n, float2(0.5, 0.86))));
    return half4(half3(r, mid.g, b) + glint, mid.a);
}
"""

/** Độ tán sắc của kính trong tài liệu thiết kế. */
internal const val DISPERSION = 0.018f

/** Tấm lớn như Cài đặt thì chặn lại, để chữ phía sau không bị viền màu quá rộng. */
internal fun spread(shortSide: Float, dp: Float): Float = (shortSide * DISPERSION).coerceAtMost(5 * dp)

/** Kính khúc xạ cần Android 13. Khi máy bật Tiết kiệm pin thì dùng kính mờ thường. */
@Composable
fun rememberRefracts(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !LocalGlass.current.liquid) return false
    val ctx = LocalContext.current
    // permTick tăng mỗi lần quay lại app, đủ để nhận ra người dùng vừa bật hay tắt Tiết kiệm pin.
    return remember(AppState.permTick) { ctx.getSystemService(PowerManager::class.java)?.isPowerSaveMode != true }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class Lens private constructor() {
    private val shader = RuntimeShader(LENS)
    private var key = Triple(Size.Zero, 0f, 0f)
    private var effect: androidx.compose.ui.graphics.RenderEffect? = null

    /** Chỉ dựng lại khi cỡ thẻ đổi. */
    fun effect(size: Size, radius: Float, dp: Float): androidx.compose.ui.graphics.RenderEffect {
        val next = Triple(size, radius, dp)
        effect?.let { if (key == next) return it }
        key = next
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("radius", radius.coerceAtMost(minOf(size.width, size.height) / 2))
        shader.setFloatUniform("rim", 15 * dp)
        shader.setFloatUniform("bend", 20 * dp)
        shader.setFloatUniform("spread", spread(minOf(size.width, size.height), dp))
        return RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect().also { effect = it }
    }

    companion object {
        /** Bộ dựng hình của bài kiểm tra trên JVM không có createRuntimeShaderEffect nên phải tắt được. */
        @Volatile internal var enabled = true

        /** Máy nào không dịch được bộ lọc thì trả về null và dùng kính mờ thường, không để app dừng vì phần trang trí. */
        fun create(): Lens? = if (!enabled) null else try {
            Lens()
        } catch (e: IllegalArgumentException) {
            AppState.log("Hệ thống", "Kính khúc xạ không chạy trên máy này: ${e.message?.take(120)}")
            null
        }
    }
}
