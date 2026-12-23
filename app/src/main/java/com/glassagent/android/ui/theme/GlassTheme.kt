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

/** Phông chữ của maket: Inter (đã cắt gọn, giữ đủ dấu tiếng Việt). */
val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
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
    // bong bóng trả lời của Lumi
    val bubbleFill: Brush = fill,
    // chữ nằm thẳng trên hình nền, theo độ sáng của hình nền chứ không theo màu thẻ
    val onWp: Color = text,
    val onWpSub: Color = sub,
    val wpLight: Boolean = light,
)

private fun v(vararg c: Long): Brush = Brush.linearGradient(c.map { Color(it) })

/** Bong bóng của người dùng: cam nhấn ở độ đậm 85% như maket; nền sáng dùng chữ tối, nền tối dùng chữ trắng. */
private val UserOrange = SolidColor(Color(0xD9F97316))
private val UserInk = Color(0xFF0F172A)

/** [wpLight]: hình nền sáng hay tối. */
fun paletteFor(mode: GlassMode, wpLight: Boolean): GlassPalette {
    val p = basePalette(mode, wpLight)
    return p.copy(
        onWp = if (wpLight) Color(0xFF0F172A) else Color(0xFFF8FAFC),
        onWpSub = if (wpLight) Color(0xFF475569) else Color(0xFFCBD5E1),
        wpLight = wpLight,
    )
}

private fun basePalette(mode: GlassMode, wpLight: Boolean): GlassPalette {
    val white = Color.White
    return when {
        mode == GlassMode.LIQUID && wpLight -> GlassPalette(
            fill = v(0x6BFFFFFF, 0x2EFFFFFF, 0x57FFFFFF), border = Color(0xD9FFFFFF),
            text = Color(0xFF0B1220), sub = Color(0xB30B1220), light = true, liquid = true,
            chip = Color(0x14000000), menuFill = Color(0xE6FFFFFF),
            userFill = UserOrange, userBorder = Color.Transparent, userText = UserInk,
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
            userFill = UserOrange, userBorder = Color.Transparent, userText = white,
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
            fill = SolidColor(white), border = Color(0x1F0F172A),
            text = Color(0xFF0F172A), sub = Color(0xFF475569), light = true, liquid = false,
            chip = Color(0x0F0F172A), menuFill = white,
            userFill = UserOrange, userBorder = Color.Transparent, userText = UserInk,
            btnFill = SolidColor(white), btnBorder = Color(0x240F172A), btnText = Color(0xFF0F172A),
            warmFill = SolidColor(Color(0xFFFFF1E6)), warmBorder = Color(0x73EA580C), warmText = Color(0xFF9A3412),
            whisperFill = SolidColor(Color.Transparent), whisperBorder = Color.Transparent,
            fieldFill = white, fieldBorder = Color(0x240F172A),
            cardFill = Color(0xFFF8FAFC), cardBorder = Color(0x1A0F172A), divider = Color(0x1A0F172A),
            label = Color(0xFFC2410C), unselFill = white, unselBorder = Color(0x240F172A), unselText = Color(0xFF1E293B),
            drawerFill = SolidColor(white), sheetFill = SolidColor(white),
            panelBorder = Color(0x1F0F172A), shadowText = false, highlight = Color.Transparent,
            bubbleFill = SolidColor(Color(0x0F0F172A)),
        )
        else -> GlassPalette(
            fill = SolidColor(Color(0xFF0B0F17)), border = Color(0x24FFFFFF),
            text = Color(0xFFF8FAFC), sub = Color(0xFFCBD5E1), light = false, liquid = false,
            chip = Color(0x1AFFFFFF), menuFill = Color(0xFF0B0F17),
            userFill = UserOrange, userBorder = Color.Transparent, userText = white,
            btnFill = SolidColor(Color(0xFF161C28)), btnBorder = Color(0x33FFFFFF), btnText = Color(0xFFF8FAFC),
            warmFill = SolidColor(Color(0xFF3A1D0D)), warmBorder = Color(0x8FFB923C), warmText = Color(0xFFFFEDD5),
            whisperFill = SolidColor(Color.Transparent), whisperBorder = Color.Transparent,
            fieldFill = Color(0xFF111722), fieldBorder = Color(0x33FFFFFF),
            cardFill = Color(0xFF111722), cardBorder = Color(0x24FFFFFF), divider = Color(0x24FFFFFF),
            label = Color(0xFFFDBA74), unselFill = Color(0x14FFFFFF), unselBorder = Color(0x29FFFFFF), unselText = white,
            drawerFill = SolidColor(Color(0xFF0B0F17)), sheetFill = SolidColor(Color(0xFF0B0F17)),
            panelBorder = Color(0x24FFFFFF), shadowText = false, highlight = Color.Transparent,
            bubbleFill = SolidColor(Color(0x1AFFFFFF)),
        )
    }
}

val LocalGlass = compositionLocalOf { paletteFor(GlassMode.LIGHT, true) }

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
    val wpLight = AppState.effectiveTheme().light
    val p = remember(mode, wpLight) { paletteFor(mode, wpLight) }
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
    val lens = if (rememberRefracts() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) remember { Lens.create() } else null
    val bent = rememberGraphicsLayer()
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
            if (lens != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && size.minDimension > 1f) {
                val round = (outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f
                bent.record { translate(-at.x, -at.y) { drawLayer(layer) } }
                bent.renderEffect = lens.effect(size, round, density)
                clipPath(path) { drawLayer(bent) }
            } else clipPath(path) {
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

/** Quầng sáng tròn, giống `radial-gradient(circle at x y, màu, transparent stop)` của CSS. */
private fun DrawScope.glow(color: Long, cx: Float, cy: Float, stop: Float) {
    val c = Offset(size.width * cx, size.height * cy)
    val far = Offset(maxOf(c.x, size.width - c.x), maxOf(c.y, size.height - c.y)).getDistance()
    drawRect(Brush.radialGradient(listOf(Color(color), Color(color).copy(alpha = 0f)), c, far * stop))
}

/** Dải màu nghiêng theo góc của CSS (0 độ hướng lên, quay theo chiều kim đồng hồ). */
private fun DrawScope.slope(degrees: Float, vararg colors: Long) {
    val a = Math.toRadians(degrees.toDouble())
    val dx = kotlin.math.sin(a).toFloat()
    val dy = -kotlin.math.cos(a).toFloat()
    val half = (kotlin.math.abs(size.width * dx) + kotlin.math.abs(size.height * dy)) / 2
    drawRect(
        Brush.linearGradient(
            colors.map { Color(it) },
            Offset(center.x - dx * half, center.y - dy * half), Offset(center.x + dx * half, center.y + dy * half),
        )
    )
}

/** Vẽ hình nền tĩnh. Với nền video, đây là phần hiện ra khi video chưa tải được. */
fun DrawScope.drawWallpaper(key: String) {
    when (key) {
        "white" -> drawRect(Color.White)
        "black" -> drawRect(Color.Black)
        "peach" -> { slope(155f, 0xFFFFF7ED, 0xFFE0F2FE); glow(0xFFFED7AA, 0.20f, 0.20f, 0.55f) }
        "mist" -> { slope(150f, 0xFFF0F9FF, 0xFFFFEDD5); glow(0xFFFDE68A, 0.75f, 0.22f, 0.50f) }
        "blue" -> { slope(160f, 0xFF1E3A8A, 0xFF312E81, 0xFF7C2D12); glow(0xBFFB923C, 0.18f, 0.18f, 0.48f) }
        "amber" -> { slope(155f, 0xFF3B82F6, 0xFF6366F1, 0xFFEA580C); glow(0xB8FDBA74, 0.78f, 0.18f, 0.46f) }
        "sunset" -> { slope(165f, 0xFF431407, 0xFF1E1B4B, 0xFF090D16); glow(0xD9F97316, 0.26f, 0.24f, 0.48f) }
        "tea" -> { slope(160f, 0xFF1F1218, 0xFF2E1509, 0xFF0F172A); glow(0x85F43F5E, 0.72f, 0.24f, 0.48f) }
        "lumen_night" -> { slope(180f, 0xFF05070C, 0xFF0F172A, 0xFF1C1010); glow(0x6BF97316, 0.50f, 0.82f, 0.48f) }
        "obsidian" -> { slope(180f, 0xFF020307, 0xFF090B10); glow(0x3838BDF8, 0.80f, 0.16f, 0.44f) }
        "terranova" -> {
            slope(180f, 0xFFEEF4FC, 0xFFF8FAFC, 0xFFE2EBF7)
            radial(Color(0x8F7DB4F0), 0.30f, 0.20f, 0.9f)
            radial(Color(0x73FDBA9C), 0.70f, 0.75f, 0.9f)
        }
        "consentinel" -> {
            slope(180f, 0xFF130B24, 0xFF24123D, 0xFF0E172A)
            radial(Color(0x7AEC4899), 0.30f, 0.30f, 0.8f)
            radial(Color(0x666366F1), 0.75f, 0.70f, 0.9f)
        }
        "equilibrium" -> {
            slope(180f, 0xFF07131A, 0xFF0D2230, 0xFF09111E)
            radial(Color(0x6610B981), 0.25f, 0.30f, 0.8f)
            radial(Color(0x540EA5E9), 0.80f, 0.75f, 0.9f)
        }
        "lumen" -> {
            slope(180f, 0xFF060A14, 0xFF0F172A, 0xFF111827)
            radial(Color(0x540EA5E9), 0.30f, 0.25f, 0.8f)
            radial(Color(0x5C8B5CF6), 0.75f, 0.75f, 0.9f)
        }
        else -> {
            slope(180f, 0xFF1B2A4A, 0xFF3D4D6E, 0xFFA67458, 0xFF1C283E)
            radial(Color(0x8FF97316), 0.68f, 0.36f, 0.95f)
            radial(Color(0x570EA5E9), 0.24f, 0.20f, 0.8f)
        }
    }
}

@Composable
private fun WallpaperCanvas(key: String) {
    Canvas(Modifier.fillMaxSize()) { drawWallpaper(key) }
}

private fun videoScrim(theme: ThemeInfo): Brush =
    if (theme.light) Brush.verticalGradient(listOf(Color(0x61F8FAFC), Color(0x2EF8FAFC), Color(0x70F8FAFC)))
    else Brush.verticalGradient(listOf(Color(0x57060A14), Color(0x1F060A14), Color(0x7A060A14)))

/** Hình nền của app: nền tĩnh hoặc video tùy lựa chọn. */
@Composable
fun AppBackground(theme: ThemeInfo) {
    if (theme.videoUrl.isEmpty()) StaticBackground(theme) else BackgroundVideo(theme)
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
private fun BackgroundVideo(theme: ThemeInfo) {
    val backdrop = LocalBackdrop.current
    val density = LocalDensity.current
    var pv by remember { mutableStateOf<PlayerView?>(null) }
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val scrim = videoScrim(theme)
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
        WallpaperCanvas(theme.key)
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
                WallpaperCanvas(theme.key)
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
 * Nền tĩnh, vẫn ghi vào lớp backdrop để thẻ kính mờ đúng. Bản xem trước (@Preview, ảnh chụp trên CI) dùng hàm này
 * cho cả nền video vì ở đó không phát được video.
 */
@Composable
fun StaticBackground(theme: ThemeInfo) {
    val backdrop = LocalBackdrop.current
    val density = LocalDensity.current
    val scrim = videoScrim(theme)
    Box(Modifier.fillMaxSize()) {
        WallpaperCanvas(theme.key)
        if (theme.videoUrl.isNotEmpty()) Box(Modifier.fillMaxSize().background(scrim))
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
                WallpaperCanvas(theme.key)
                if (theme.videoUrl.isNotEmpty()) Box(Modifier.fillMaxSize().background(scrim))
            }
        }
    }
}

private class Ripple(val x: Float, val y: Float, val t0: Long)

/** Vòng gợn sóng nước lan tỏa khi chạm, không chặn sự kiện của thành phần bên dưới. */
@Composable
fun RippleLayer(enabled: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val ripples = remember { mutableStateListOf<Ripple>() }
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(ripples.size) {
        while (ripples.isNotEmpty()) {
            withFrameNanos { now = it / 1_000_000L }
            ripples.removeAll { now - it.t0 > 900L }
        }
    }
    Box(
        modifier.fillMaxSize().pointerObserver(enabled) { pos ->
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
