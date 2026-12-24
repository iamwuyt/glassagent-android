package com.glassagent.android.ui.lumi

import android.content.Context
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.glassagent.android.data.AppState
import com.glassagent.android.sound.Sounds
import com.glassagent.android.ui.components.GText
import com.glassagent.android.ui.components.tap
import com.glassagent.android.ui.theme.Orange
import kotlinx.coroutines.delay

/** Màn hình mở đầu và hướng dẫn: đang hiện gì, và khi nào thì hiện. */
object Welcome {
    var intro: LumiScript.Intro? by mutableStateOf(null)
        private set
    var touring by mutableStateOf(false)
        private set
    var splash by mutableStateOf(false)
        private set
    /** Mỗi lần app được mở mới hoàn toàn chỉ xét một lần. */
    private var asked = false

    private fun read(ctx: Context, name: String) = ctx.assets.open(name).bufferedReader().use { it.readText() }
    fun intros(ctx: Context) = LumiScript.intros(read(ctx, "intros.json"))
    fun steps(ctx: Context) = LumiScript.tour(read(ctx, "tour.json"))
    fun guide(ctx: Context) = LumiScript.guide(read(ctx, "guide.json"))

    fun still(ctx: Context) = Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    fun onLaunch(ctx: Context) {
        if (asked) return
        asked = true
        if (AppState.busy) return
        if (AppState.introOnOpen.value && !still(ctx)) {
            intro = LumiScript.pick(intros(ctx), AppState.lastIntro.value).also { AppState.lastIntro.set(it.id) }
        } else {
            splash = true
            Sounds.sfx("boot")
            touring = !AppState.tourDone.value
        }
    }

    /** Phát lại một đoạn mở đầu khác đoạn vừa xem. */
    fun replayIntro(ctx: Context) {
        AppState.settingsOpen = false
        splash = false
        touring = false
        intro = LumiScript.pick(intros(ctx), AppState.lastIntro.value).also { AppState.lastIntro.set(it.id) }
    }

    fun closeIntro() {
        intro = null
        touring = !AppState.tourDone.value
    }

    fun closeSplash() {
        splash = false
    }

    fun closeTour() {
        touring = false
        AppState.tourDone.set(true)
    }

    fun replayTour() {
        AppState.settingsOpen = false
        AppState.newSession()
        touring = true
    }

    /** Có việc chạy (ví dụ PC ra lệnh) thì nhường chỗ ngay để thấy tiến độ. */
    fun stepAside() {
        intro = null
        splash = false
        touring = false
    }
}

private val Ink = Color(0xFF0F172A)
private val InkSoft = Color(0xFF475569)
internal val OrangeDeep = Color(0xFFD4470C)

private val STINGS = mapOf("minimal" to "intro_zen", "dynamic" to "intro_pulse", "cute" to "intro_cute", "cinematic" to "intro_cine")

/** Xem hết đoạn mở đầu thì tự vào app sau chừng này, không bắt bấm nút. */
private const val LINGER_MS = 1_600L

/** Màn hình mở đầu cùng Lumi. Luôn nền trắng, bỏ qua được bất cứ lúc nào bằng nút hoặc cử chỉ quay lại. */
@Composable
fun IntroScreen(intro: LumiScript.Intro, onDone: () -> Unit) {
    val done by rememberUpdatedState(onDone)
    val renderer = remember { LumiRenderer() }
    var e by remember { mutableDoubleStateOf(0.0) }
    var clock by remember { mutableLongStateOf(0L) }
    var beat by remember { mutableIntStateOf(0) }
    var awake by remember { mutableStateOf(false) }
    var aim by remember { mutableStateOf(Offset.Zero) }
    var eyes by remember { mutableStateOf(Offset.Zero) }
    val ready = awake || e >= intro.sec

    fun leave() {
        Sounds.stopMusic()
        done()
    }
    BackHandler { leave() }
    LaunchedEffect(intro) {
        Sounds.track(intro.track)
        // Tắt nhạc nền thì vẫn có một tiếng chào ngắn.
        if (AppState.musicVolume.value <= 0) Sounds.sfx(STINGS[intro.id] ?: "intro_zen")
        var began = 0L
        while (true) withFrameNanos { ns ->
            if (began == 0L) began = ns
            clock = ns / 1_000_000
            e = minOf(intro.sec, (ns - began) / 1e9)
            beat = intro.beatAt(e)
            eyes += (aim - eyes) * 0.14f
        }
    }
    LaunchedEffect(beat) { Sounds.sfx(intro.beats[beat].sfx) }
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        delay(LINGER_MS)
        leave()
    }

    Box(
        Modifier.fillMaxSize().background(Color.White)
            // Nhận hết thao tác chạm để không lọt xuống màn hình chính; mắt Lumi nhìn theo ngón tay.
            .pointerInput(Unit) {
                awaitEachGesture {
                    do {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        ev.changes.firstOrNull()?.position?.let { at ->
                            val reach = size.width * 0.6f
                            aim = Offset(((at.x - size.width / 2f) / reach).coerceIn(-1f, 1f), ((at.y - size.height * 0.42f) / reach).coerceIn(-1f, 1f))
                        }
                    } while (ev.changes.any { it.pressed })
                }
            }
            .tap {},
    ) {
        if (intro.sheen) Canvas(Modifier.fillMaxSize()) { sheen(e) }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                GText("GlassAgent", size = 12f, color = InkSoft, weight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                PlainPill("Bỏ qua", Ink.copy(alpha = 0.07f), Color(0xFF334155), ::leave)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                val pose = IntroPose.at(intro.id, e)
                Canvas(
                    Modifier.size(190.dp).graphicsLayer {
                        translationY = (pose.y / 260 * size.height).toFloat()
                        scaleX = pose.scaleX.toFloat()
                        scaleY = pose.scaleY.toFloat()
                        rotationZ = Math.toDegrees(pose.tilt).toFloat()
                    }.semantics { contentDescription = "Chạm vào Lumi" }.tap {
                        if (intro.id == "interactive" && !awake) {
                            awake = true
                            Sounds.sfx("wake_tap")
                        } else Sounds.sfx("blink")
                    },
                ) {
                    val gaze = if (pose.follow) eyes else Offset(pose.gaze.toFloat(), 0f)
                    val shown = if (awake) LumiMood.SMILE else intro.beats[beat].mood
                    drawIntoCanvas {
                        renderer.drawIntro(it.nativeCanvas, size.width, (clock % 3_600_000L) / 1000f, shown, pose.copy(sparkles = pose.sparkles || awake), gaze.x, gaze.y)
                    }
                }
                Words(
                    if (awake) "Lumi đã sẵn sàng!" else intro.beats[beat].title,
                    if (awake) "Chào mừng bạn đến với không gian làm việc GlassAgent." else intro.beats[beat].sub,
                )
            }
            Box(Modifier.height(96.dp), contentAlignment = Alignment.Center) {
                if (ready) {
                    PlainPill(intro.button, OrangeDeep, Color.White, ::leave, size = 14f, h = 26.dp, v = 13.dp)
                } else {
                    Box(Modifier.width(168.dp).height(4.dp).clip(RoundedCornerShape(4.dp)).background(Ink.copy(alpha = 0.10f)).drawBehind {
                        drawRect(Orange, size = Size((size.width * e / intro.sec).toFloat(), size.height))
                    })
                }
            }
        }
    }
}

/** Mỗi lần đổi lời thì chữ mờ vào và nhích lên một chút. */
@Composable
private fun Words(title: String, sub: String) {
    val shown = remember(title) { Animatable(0.1f) }
    LaunchedEffect(title) { shown.animateTo(1f, tween(420)) }
    Column(
        Modifier.padding(top = 20.dp, start = 28.dp, end = 28.dp).heightIn(min = 86.dp).graphicsLayer {
            alpha = shown.value
            translationY = (1 - shown.value) * 6.dp.toPx()
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        GText(title, size = 20f, weight = FontWeight.SemiBold, color = Ink, align = TextAlign.Center, lineHeight = 27f)
        GText(sub, modifier = Modifier.padding(top = 7.dp), size = 13f, color = InkSoft, align = TextAlign.Center, lineHeight = 20f)
    }
}

@Composable
internal fun PlainPill(
    text: String, fill: Color, ink: Color, onClick: () -> Unit, modifier: Modifier = Modifier,
    size: Float = 12f, h: androidx.compose.ui.unit.Dp = 14.dp, v: androidx.compose.ui.unit.Dp = 8.dp, enabled: Boolean = true,
) {
    Box(
        modifier.graphicsLayer { alpha = if (enabled) 1f else 0.4f }.clip(RoundedCornerShape(50)).background(fill)
            .tap { if (enabled) onClick() }.padding(horizontal = h, vertical = v),
        contentAlignment = Alignment.Center,
    ) { GText(text, size = size, weight = FontWeight.SemiBold, color = ink, maxLines = 1) }
}

/** Dải sáng cam rất nhạt lướt ngang màn hình trong đoạn Điện ảnh. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.sheen(e: Double) {
    val k = ((e % 2.6) / 2.6).toFloat()
    val fade = if (k < 0.35f) k / 0.35f else 1 - (k - 0.35f) / 0.65f
    val w = size.width * 0.42f
    val x = -1.4f * w + k * (size.width + 2.2f * w)
    rotate(12f) {
        drawRect(
            Brush.horizontalGradient(listOf(Color.Transparent, Color(0xFFFB923C).copy(alpha = 0.14f * fade), Color.Transparent), x, x + w),
            topLeft = Offset(x, -size.height * 0.3f), size = Size(w, size.height * 1.6f),
        )
    }
}
