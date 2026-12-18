package com.glassagent.android.ui.theme

import android.graphics.Bitmap
import android.os.Build
import android.view.LayoutInflater
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.glassagent.android.R
import com.glassagent.android.data.AppState
import com.glassagent.android.data.GlassMode
import com.glassagent.android.data.ThemeInfo

val Orange = Color(0xFFF97316)
val OrangeLight = Color(0xFFFB923C)
val OrangeDark = Color(0xFFEA580C)

/** Phông chữ của maket: Be Vietnam Pro (có đủ dấu tiếng Việt). */
val BeVietnam = FontFamily(
    Font(R.font.bevietnampro_regular, FontWeight.Normal),
    Font(R.font.bevietnampro_medium, FontWeight.Medium),
    Font(R.font.bevietnampro_semibold, FontWeight.SemiBold),
    Font(R.font.bevietnampro_bold, FontWeight.Bold),
)

/** Chiều rộng màn hình maket: 1dp và 1sp trong ứng dụng tương ứng đúng 1px CSS của maket. */
const val MOCK_WIDTH = 336f

data class GlassPalette(
    val fill: Brush,
    val border: Color,
    val text: Color,
    val sub: Color,
    val light: Boolean,
    val liquid: Boolean,
    val chip: Color,
    val menuFill: Color,
    val userFill: Brush,
    val userBorder: Color,
    val userText: Color,
    // nút kính .glass-btn
    val btnFill: Brush,
    val btnBorder: Color,
    val btnText: Color,
    // nút nhấn cam .glass-btn.gb-*
    val warmFill: Brush,
    val warmBorder: Color,
    val warmText: Color,
    // nút tròn nhỏ .whisper-btn
    val whisperFill: Brush,
    val whisperBorder: Color,
    // ô nhập .glass-field
    val fieldFill: Color,
    val fieldBorder: Color,
    // thẻ trong Cài đặt
    val cardFill: Color,
    val cardBorder: Color,
    val divider: Color,
    val label: Color,
    val unselFill: Color,
    val unselBorder: Color,
    val unselText: Color,
    // ngăn kéo và tờ cài đặt
    val drawerFill: Brush,
    val sheetFill: Brush,
    val panelBorder: Color,
    val shadowText: Boolean,
    val highlight: Color,
)

private fun v(vararg c: Long): Brush = Brush.linearGradient(c.map { Color(it) })

fun paletteFor(mode: GlassMode, themeKey: String): GlassPalette {
    val white = Color.White
    return when {
        mode == GlassMode.LIQUID && themeKey == "terranova" -> GlassPalette(
            fill = v(0x6BFFFFFF, 0x2EFFFFFF, 0x57FFFFFF), border = Color(0xD9FFFFFF),
            text = Color(0xFF0B1220), sub = Color(0xB30B1220), light = true, liquid = true,
            chip = Color(0x14000000), menuFill = Color(0xE6FFFFFF),
            userFill = v(0x57FFFFFF, 0x24FFFFFF, 0x3DFFFFFF), userBorder = Color(0x9EFFFFFF), userText = Color(0xFF0B1220),
            btnFill = v(0xADFFFFFF, 0x5CFFFFFF), btnBorder = Color(0xF0FFFFFF), btnText = Color(0xFF0B1220),
            warmFill = v(0xD6FFEDD5, 0xA6FDBA74), warmBorder = Color(0xFFFFFFFF), warmText = Color(0xFF0B1220),
            whisperFill = v(0x7AFFFFFF, 0x33FFFFFF), whisperBorder = Color(0xE0FFFFFF),
            fieldFill = Color(0x8FFFFFFF), fieldBorder = Color(0xB8FFFFFF),
            cardFill = Color(0x0D0F172A), cardBorder = Color(0x1F0F172A), divider = Color(0x1A0F172A),
            label = Color(0xFFEA580C), unselFill = Color(0x0D0F172A), unselBorder = Color(0x1F0F172A), unselText = Color(0xFF1E293B),
            drawerFill = v(0xA6FFFFFF, 0x4DFFFFFF, 0x8CFFFFFF), sheetFill = v(0xB3FFFFFF, 0x59FFFFFF, 0x99FFFFFF),
            panelBorder = Color(0xE0FFFFFF), shadowText = false, highlight = Color(0xF2FFFFFF),
        )
        mode == GlassMode.LIQUID -> GlassPalette(
            fill = v(0x3DFFFFFF, 0x14FFFFFF, 0x2BFFFFFF), border = Color(0x70FFFFFF),
            text = white, sub = white.copy(alpha = 0.74f), light = false, liquid = true,
            chip = Color(0x24FFFFFF), menuFill = Color(0xC70A101E),
            userFill = v(0x57FFFFFF, 0x24FFFFFF, 0x3DFFFFFF), userBorder = Color(0x9EFFFFFF), userText = white,
            btnFill = v(0x52FFFFFF, 0x1FFFFFFF, 0x38FFFFFF), btnBorder = Color(0x8FFFFFFF), btnText = white,
            warmFill = v(0x5CFFEDD5, 0x4DF97316, 0x3DFB923C), warmBorder = Color(0xB8FED7AA), warmText = white,
            whisperFill = v(0x42FFFFFF, 0x14FFFFFF), whisperBorder = Color(0x75FFFFFF),
            fieldFill = Color(0x29FFFFFF), fieldBorder = Color(0x5CFFFFFF),
            cardFill = Color(0x1AFFFFFF), cardBorder = Color(0x2EFFFFFF), divider = Color(0x26FFFFFF),
            label = Color(0xFFFDBA74), unselFill = Color(0x14FFFFFF), unselBorder = Color(0x29FFFFFF), unselText = white,
            drawerFill = v(0x42FFFFFF, 0x14FFFFFF, 0x2EFFFFFF), sheetFill = v(0x47FFFFFF, 0x1AFFFFFF, 0x33FFFFFF),
            panelBorder = Color(0x7AFFFFFF), shadowText = true, highlight = Color(0xA6FFFFFF),
        )
        mode == GlassMode.LIGHT -> GlassPalette(
            fill = SolidColor(Color(0xDBFFFFFF)), border = Color(0x1F0F172A),
            text = Color(0xFF0F172A), sub = Color(0xFF475569), light = true, liquid = false,
            chip = Color(0x140F172A), menuFill = Color(0xDBFFFFFF),
            userFill = v(0xF0FFF8F1, 0xE6F1F5F9), userBorder = Color(0x290F172A), userText = Color(0xFF0F172A),
            btnFill = v(0xF0FFFFFF, 0xE0F8F4F0), btnBorder = Color(0x290F172A), btnText = Color(0xFF0F172A),
            warmFill = v(0xF5FFF2E4, 0xC7FED7AA), warmBorder = Color(0x5CEA580C), warmText = Color(0xFF9A3412),
            whisperFill = v(0x9EFFFFFF, 0x9EFFFFFF), whisperBorder = Color(0x1F0F172A),
            fieldFill = Color(0xB8FFFFFF), fieldBorder = Color(0x290F172A),
            cardFill = Color(0x0D0F172A), cardBorder = Color(0x1F0F172A), divider = Color(0x1A0F172A),
            label = Color(0xFFEA580C), unselFill = Color(0x0D0F172A), unselBorder = Color(0x1F0F172A), unselText = Color(0xFF1E293B),
            drawerFill = v(0xE6FFFFFF, 0xE6FFFFFF), sheetFill = v(0xEBFFFFFF, 0xEBFFFFFF),
            panelBorder = Color(0x1F0F172A), shadowText = false, highlight = Color(0xF5FFFFFF),
        )
        else -> GlassPalette(
            fill = SolidColor(Color(0xC70A101E)), border = Color(0x38FFFFFF),
            text = Color(0xFFF8FAFC), sub = Color(0xFFCBD5E1), light = false, liquid = false,
            chip = Color(0x1AFFFFFF), menuFill = Color(0xC70A101E),
            userFill = v(0xDB243048, 0xE0121A2C), userBorder = Color(0x33FFFFFF), userText = Color(0xFFF8FAFC),
            btnFill = v(0xDB222D44, 0xE00F172A), btnBorder = Color(0x42FFFFFF), btnText = Color(0xFFF8FAFC),
            warmFill = v(0x57F97316, 0xDB1C1618), warmBorder = Color(0x8FFB923C), warmText = Color(0xFFFFEDD5),
            whisperFill = v(0x570A101E, 0x570A101E), whisperBorder = Color(0x2EFFFFFF),
            fieldFill = Color(0x8F0F172A), fieldBorder = Color(0x33FFFFFF),
            cardFill = Color(0x1AFFFFFF), cardBorder = Color(0x2EFFFFFF), divider = Color(0x26FFFFFF),
            label = Color(0xFFFDBA74), unselFill = Color(0x14FFFFFF), unselBorder = Color(0x29FFFFFF), unselText = white,
            drawerFill = v(0xE00A101E, 0xE00A101E), sheetFill = v(0xE60A101E, 0xE60A101E),
            panelBorder = Color(0x38FFFFFF), shadowText = false, highlight = Color(0x29FFFFFF),
        )
    }
}

val LocalGlass = compositionLocalOf { paletteFor(GlassMode.LIQUID, "classic") }

/** Màu chấm theo chế độ làm việc (giống maket). */
fun modeDot(mode: com.glassagent.android.data.Mode): Color = when (mode) {
    com.glassagent.android.data.Mode.CHAT -> Color(0xFFFB923C)
    com.glassagent.android.data.Mode.IMAGE -> Color(0xFFF472B6)
    com.glassagent.android.data.Mode.AGENT -> Color(0xFF38BDF8)
    com.glassagent.android.data.Mode.CODE -> Color(0xFF34D399)
}

@Composable
fun GlassTheme(content: @Composable () -> Unit) {
    val mode = AppState.glass()
    val themeKey = AppState.effectiveTheme().key
    val p = remember(mode, themeKey) { paletteFor(mode, themeKey) }
    // 1dp = 1px CSS của maket: màn hình thật luôn rộng đúng 336 đơn vị như khung điện thoại trong maket.
    val cfg = LocalConfiguration.current
    val base = LocalDensity.current
    val widthPx = cfg.screenWidthDp * base.density
    val d = remember(widthPx) { Density(density = widthPx / MOCK_WIDTH, fontScale = 1f) }
    val backdrop = rememberGraphicsLayer()
    CompositionLocalProvider(LocalGlass provides p, LocalDensity provides d, LocalBackdrop provides backdrop) { content() }
}

/** Lớp nền đã làm mờ + tăng bão hòa (backdrop-filter của maket); chỉ có từ Android 12 (API 31) trở lên. */
val LocalBackdrop = staticCompositionLocalOf<GraphicsLayer?> { null }

val BackdropBlurSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** Tăng mỗi lần lớp nền mờ được ghi lại (khoảng 10 lần/giây khi video chạy). */
internal val BackdropFrame = mutableIntStateOf(0)

/**
 * Vẽ lại phần nền phía sau (đã mờ) vào đúng hình dạng của thẻ kính, giống backdrop-filter: blur() saturate().
 *
 * Vị trí của thẻ được giữ trong một State và được đọc ngay trong lúc vẽ: khi thẻ chỉ bị dời chỗ (trượt vào bằng
 * AnimatedVisibility, cuộn LazyColumn, phóng to menu) Compose không vẽ lại thẻ mà chỉ dời lớp đã vẽ sẵn, nên nếu
 * không có State này thì nền mờ bị "kẹt" ở vị trí của khung hình đầu tiên (gây ra dải tối lệch trong ngăn Lịch sử
 * và vùng trong suốt để lộ chữ phía sau tờ Cài đặt).
 */
@Composable
fun Modifier.backdropBlur(shape: Shape): Modifier {
    val layer = LocalBackdrop.current
    val pos = remember { mutableStateOf(Offset.Unspecified) }
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    if (layer == null || !BackdropBlurSupported) return this
    return this
        .onGloballyPositioned { c ->
            coords[0] = c
            if (c.isAttached) pos.value = c.positionInRoot()
        }
        .drawBehind {
            // Đọc nhịp khung nền để thẻ được vẽ lại cùng nhịp với nền (tự sửa nếu vị trí đổi mà không có callback).
            // Cả hai State đều được đọc ở đây để Compose tự vẽ lại thẻ khi vị trí hoặc nền thay đổi.
            val stored = pos.value
            if (BackdropFrame.intValue < 0) return@drawBehind
            val c = coords[0]
            val at = if (c != null && c.isAttached) c.positionInRoot() else stored
            if (!at.isSpecified) return@drawBehind
            val outline = shape.createOutline(size, layoutDirection, this)
            val path = when (outline) {
                is Outline.Generic -> outline.path
                is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
                is Outline.Rectangle -> Path().apply { addRect(outline.rect) }
            }
            clipPath(path) {
                translate(-at.x, -at.y) { drawLayer(layer) }
            }
        }
}

/** Nền thẻ kính: nền mờ thật phía sau (nếu có), gradient mờ, viền sáng mỏng và vệt highlight đỉnh. */
@Composable
fun Modifier.glass(shape: Shape = RoundedCornerShape(20.dp), solid: Boolean = false, blur: Boolean = false): Modifier {
    val p = LocalGlass.current
    val blurred = if (blur) this.backdropBlur(shape) else this
    val base = if (solid) blurred.background(SolidColor(p.menuFill), shape) else blurred.background(p.fill, shape)
    val bordered = base.border(1.dp, p.border, shape)
    return bordered.drawBehind {
        drawLine(p.highlight, Offset(size.height * 0.3f, 1.2f), Offset(size.width - size.height * 0.3f, 1.2f), 2f)
    }
}

private fun DrawScope.radial(color: Color, cx: Float, cy: Float, r: Float) {
    drawRect(
        Brush.radialGradient(
            colors = listOf(color, Color.Transparent),
            center = Offset(size.width * cx, size.height * cy),
            radius = r * size.width,
        )
    )
}

/** Nền dự phòng giống phần nền gradient của maket khi video chưa tải được. */
@Composable
private fun FallbackBackground(key: String) {
    Canvas(Modifier.fillMaxSize()) {
        val base: List<Color> = when (key) {
            "terranova" -> listOf(Color(0xFFEEF4FC), Color(0xFFF8FAFC), Color(0xFFE2EBF7))
            "consentinel" -> listOf(Color(0xFF130B24), Color(0xFF24123D), Color(0xFF0E172A))
            "equilibrium" -> listOf(Color(0xFF07131A), Color(0xFF0D2230), Color(0xFF09111E))
            "lumen" -> listOf(Color(0xFF060A14), Color(0xFF0F172A), Color(0xFF111827))
            else -> listOf(Color(0xFF1B2A4A), Color(0xFF3D4D6E), Color(0xFFA67458), Color(0xFF1C283E))
        }
        drawRect(Brush.verticalGradient(base))
        when (key) {
            "terranova" -> {
                radial(Color(0x8F7DB4F0), 0.30f, 0.20f, 0.9f)
                radial(Color(0x73FDBA9C), 0.70f, 0.75f, 0.9f)
            }
            "consentinel" -> {
                radial(Color(0x7AEC4899), 0.30f, 0.30f, 0.8f)
                radial(Color(0x666366F1), 0.75f, 0.70f, 0.9f)
            }
            "equilibrium" -> {
                radial(Color(0x6610B981), 0.25f, 0.30f, 0.8f)
                radial(Color(0x540EA5E9), 0.80f, 0.75f, 0.9f)
            }
            "lumen" -> {
                radial(Color(0x540EA5E9), 0.30f, 0.25f, 0.8f)
                radial(Color(0x5C8B5CF6), 0.75f, 0.75f, 0.9f)
            }
            else -> {
                radial(Color(0x8FF97316), 0.68f, 0.36f, 0.95f)
                radial(Color(0x570EA5E9), 0.24f, 0.20f, 0.8f)
            }
        }
    }
}

@Composable
private fun VideoSurface(url: String, onView: (PlayerView) -> Unit = {}) {
    val ctx = LocalContext.current
    val player = remember(url) {
        ExoPlayer.Builder(ctx).build().apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = true
            setMediaItem(MediaItem.fromUri(url))
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { c ->
            val vw = LayoutInflater.from(c).inflate(R.layout.view_bg_player, null) as PlayerView
            vw.player = player
            onView(vw)
            vw
        },
        update = { it.player = player },
    )
}

/** Nền video động lặp vô hạn, tắt tiếng, kèm lớp phủ tương phản thích ứng. */
@Composable
fun BackgroundVideo(theme: ThemeInfo) {
    val backdrop = LocalBackdrop.current
    val density = LocalDensity.current
    var pv by remember { mutableStateOf<PlayerView?>(null) }
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val scrim = if (theme.key == "terranova") {
        Brush.verticalGradient(listOf(Color(0x61F8FAFC), Color(0x2EF8FAFC), Color(0x70F8FAFC)))
    } else {
        Brush.verticalGradient(listOf(Color(0x57060A14), Color(0x1F060A14), Color(0x7A060A14)))
    }
    // Lấy khung hình video thu nhỏ để làm "hậu cảnh" cho hiệu ứng mờ kính (TextureView không nằm trong lớp ghi của Compose).
    LaunchedEffect(pv, backdrop) {
        val view = pv
        if (view == null || backdrop == null || !BackdropBlurSupported) return@LaunchedEffect
        val bmp = Bitmap.createBitmap(54, 96, Bitmap.Config.ARGB_8888)
        val img = bmp.asImageBitmap()
        while (true) {
            kotlinx.coroutines.delay(100)
            val tv = view.videoSurfaceView as? TextureView
            val ready = view.player?.playbackState == Player.STATE_READY
            if (tv != null && tv.isAvailable && ready) {
                tv.getBitmap(bmp)
                frame = img
                tick++
                BackdropFrame.intValue++
            } else if (frame != null) {
                frame = null
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        FallbackBackground(theme.key)
        key(theme.videoUrl) { VideoSurface(theme.videoUrl) { pv = it } }
        Box(Modifier.fillMaxSize().background(scrim))
        if (backdrop != null && BackdropBlurSupported) {
            // Vùng ghi vô hình: vẽ nền (gradient + khung video + lớp phủ) vào lớp backdrop rồi làm mờ, thẻ kính sẽ lấy lại từ đây.
            val r = with(density) { 20.dp.toPx() }
            Box(
                Modifier.fillMaxSize().drawWithContent {
                    if (tick < 0) return@drawWithContent
                    backdrop.renderEffect = BlurEffect(r, r, TileMode.Clamp)
                    backdrop.colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.8f) })
                    backdrop.record(size = IntSize(size.width.toInt(), size.height.toInt())) {
                        this@drawWithContent.drawContent()
                    }
                }
            ) {
                FallbackBackground(theme.key)
                Canvas(Modifier.fillMaxSize()) {
                    val img = frame
                    if (img != null && tick >= 0) {
                        drawImage(img, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
                    }
                }
                Box(Modifier.fillMaxSize().background(scrim))
            }
        }
    }
}

/**
 * Nền tĩnh dùng cho chế độ XEM TRƯỚC (@Preview trong Android Studio và ảnh chụp tự động trên CI).
 * Giống BackgroundVideo nhưng không phát video: nền gradient + lớp phủ, và vẫn ghi vào lớp backdrop để thẻ kính mờ đúng.
 * App thật vẫn dùng BackgroundVideo như cũ.
 */
@Composable
fun StaticBackground(theme: ThemeInfo) {
    val backdrop = LocalBackdrop.current
    val density = LocalDensity.current
    val scrim = if (theme.key == "terranova") {
        Brush.verticalGradient(listOf(Color(0x61F8FAFC), Color(0x2EF8FAFC), Color(0x70F8FAFC)))
    } else {
        Brush.verticalGradient(listOf(Color(0x57060A14), Color(0x1F060A14), Color(0x7A060A14)))
    }
    Box(Modifier.fillMaxSize()) {
        FallbackBackground(theme.key)
        Box(Modifier.fillMaxSize().background(scrim))
        if (backdrop != null && BackdropBlurSupported) {
            val r = with(density) { 20.dp.toPx() }
            Box(
                Modifier.fillMaxSize().drawWithContent {
                    backdrop.renderEffect = BlurEffect(r, r, TileMode.Clamp)
                    backdrop.colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.8f) })
                    backdrop.record(size = IntSize(size.width.toInt(), size.height.toInt())) {
                        this@drawWithContent.drawContent()
                    }
                }
            ) {
                FallbackBackground(theme.key)
                Box(Modifier.fillMaxSize().background(scrim))
            }
        }
    }
}

private class Ripple(val x: Float, val y: Float, val t0: Long)

/** Vòng gợn sóng nước lan tỏa khi chạm, không chặn sự kiện của thành phần bên dưới. */
@Composable
fun RippleLayer(enabled: Boolean, content: @Composable () -> Unit) {
    val ripples = remember { mutableStateListOf<Ripple>() }
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(ripples.size) {
        while (ripples.isNotEmpty()) {
            withFrameNanos { now = it / 1_000_000L }
            ripples.removeAll { now - it.t0 > 900L }
        }
    }
    Box(
        Modifier.fillMaxSize().pointerObserver(enabled) { pos ->
            ripples.add(Ripple(pos.x, pos.y, System.nanoTime() / 1_000_000L))
        }
    ) {
        content()
        Canvas(Modifier.fillMaxSize()) {
            ripples.forEach { r ->
                val f = ((now - r.t0) / 900f).coerceIn(0f, 1f)
                drawCircle(
                    color = Color.White.copy(alpha = 0.38f * (1f - f)),
                    radius = 22.dp.toPx() + f * 120.dp.toPx(),
                    center = Offset(r.x, r.y),
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }
    }
}

private fun Modifier.pointerObserver(enabled: Boolean, onDown: (Offset) -> Unit): Modifier =
    this.pointerInput(enabled) {
        if (enabled) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                onDown(down.position)
                do {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                } while (e.changes.any { it.pressed })
            }
        }
    }
