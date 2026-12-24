package com.glassagent.android

import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.agent.local.Battery
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.bridge.QrPairingScanner
import com.glassagent.android.bridge.RemoteMicCamStreamer
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Mode
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.ui.Pickers
import com.glassagent.android.ui.components.HistoryDrawer
import com.glassagent.android.ui.components.LocalAskCard
import com.glassagent.android.ui.components.ModeMenu
import com.glassagent.android.ui.components.Perms
import com.glassagent.android.ui.components.RunLogSheet
import com.glassagent.android.ui.components.SettingsSheet
import com.glassagent.android.ui.components.TopBar
import com.glassagent.android.ui.lumi.AppLock
import com.glassagent.android.ui.lumi.IntroScreen
import com.glassagent.android.ui.lumi.LanMeet
import com.glassagent.android.ui.lumi.LockScreen
import com.glassagent.android.ui.lumi.LumiFlightLayer
import com.glassagent.android.ui.lumi.Splash
import com.glassagent.android.ui.lumi.CalmLayer
import com.glassagent.android.ui.lumi.Tour
import com.glassagent.android.ui.lumi.Welcome
import com.glassagent.android.ui.lumi.lumiGazeSource
import com.glassagent.android.ui.screens.AgentWorkspace
import com.glassagent.android.ui.screens.ChatWorkspace
import com.glassagent.android.ui.screens.CodeWorkspace
import com.glassagent.android.ui.screens.ImageWorkspace
import com.glassagent.android.ui.theme.AppBackground
import com.glassagent.android.ui.theme.BackdropBlurSupported
import com.glassagent.android.ui.theme.GlassTheme
import com.glassagent.android.ui.theme.RippleLayer
import com.journeyapps.barcodescanner.ScanContract
import java.io.File
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Chế độ một tay hạ giao diện xuống chừng này chiều cao màn hình. */
private const val ONE_HAND = 0.3f

class MainActivity : ComponentActivity() {
    private var streamer: RemoteMicCamStreamer? = null
    private val stepBack: () -> Unit = { moveTaskToBack(true) }

    private var imageCb: ((Uri?) -> Unit)? = null
    private var mediaCb: ((List<Uri>) -> Unit)? = null
    private var fileCb: ((Uri?) -> Unit)? = null
    private var importCb: ((String?) -> Unit)? = null
    private var qrCb: ((String?) -> Unit)? = null
    private var permCb: (() -> Unit)? = null
    private var pendingExportText: String = ""
    private var pendingExportFile: String? = null

    private val imageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        imageCb?.invoke(uri); imageCb = null
    }
    private val mediaLauncher = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        mediaCb?.invoke(uris); mediaCb = null
    }
    private val manyMediaLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        mediaCb?.invoke(uris); mediaCb = null
    }
    private val fileLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        fileCb?.invoke(uri); fileCb = null
    }
    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val text = try {
            if (uri == null) null else contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        } catch (e: Exception) {
            null
        }
        importCb?.invoke(text); importCb = null
    }
    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { out ->
                    val f = pendingExportFile
                    if (f != null) out.write(File(f).readBytes()) else out.write(pendingExportText.toByteArray(Charsets.UTF_8))
                }
                AppState.log("Hệ thống", "Đã lưu tệp")
            } catch (e: Exception) {
                AppState.log("Hệ thống", "Không lưu được tệp: " + e.message)
            }
        }
        pendingExportFile = null
    }
    private val qrLauncher = registerForActivityResult(ScanContract()) { res ->
        val c = res?.contents
        if (c != null) AppState.lastPairing.set(c)
        qrCb?.invoke(c); qrCb = null
    }
    private var proof: ((Boolean) -> Unit)? = null
    private val proofLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        proof?.invoke(r.resultCode == RESULT_OK); proof = null
    }
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        AppState.permTick++
        if (ok) permCb?.invoke()
        permCb = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) AppState.appOpened()
        lifecycleScope.launch {
            // Màn chờ của hệ thống hiện trước khi app chạy, nên màu được nhớ sẵn cho lần mở sau.
            snapshotFlow { AppState.isLightGlass() }.collect { light ->
                window.setBackgroundDrawable(ColorDrawable(if (light) Color.WHITE else 0xFF07090E.toInt()))
                if (Build.VERSION.SDK_INT >= 31) splashScreen.setSplashScreenTheme(if (light) R.style.Theme_GlassAgent_Splash_Light else R.style.Theme_GlassAgent_Splash_Dark)
            }
        }
        streamer = RemoteMicCamStreamer(this)
        AppForeground.leave = stepBack

        Pickers.pickImage = { cb -> imageCb = cb; imageLauncher.launch("image/*") }
        Pickers.pickMedia = { cb ->
            mediaCb = cb
            mediaLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        }
        Pickers.pickManyMedia = { cb ->
            mediaCb = cb
            manyMediaLauncher.launch(arrayOf("image/*", "video/*"))
        }
        Pickers.pickFile = { cb -> fileCb = cb; fileLauncher.launch(arrayOf("*/*")) }
        Pickers.importText = { cb -> importCb = cb; importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
        Pickers.exportText = { name, content, _ ->
            if (name.startsWith("image:")) {
                pendingExportFile = name.removePrefix("image:")
                pendingExportText = ""
                exportLauncher.launch("glassagent_" + System.currentTimeMillis() + ".png")
            } else {
                pendingExportFile = null
                pendingExportText = content
                exportLauncher.launch(name)
            }
        }
        Pickers.scanQr = { cb ->
            val go = {
                qrCb = cb
                qrLauncher.launch(QrPairingScanner.options())
            }
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) go()
            else {
                permCb = go
                permLauncher.launch(android.Manifest.permission.CAMERA)
            }
        }
        Pickers.requestOverlay = {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        Pickers.openAccessibility = {
            val service = ComponentName(this, GlassAccessibilityService::class.java).flattenToString()
            try {
                // Trang riêng của GlassAgent; nhiều máy chỉ cho ứng dụng hệ thống mở trang này.
                startActivity(Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, service))
            } catch (_: Exception) {
                // Trang danh sách, máy nào hỗ trợ thì cuộn tới và làm nổi dòng GlassAgent.
                val key = ":settings:fragment_args_key"
                startActivity(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).putExtra(key, service)
                        .putExtra(":settings:show_fragment_args", Bundle().apply { putString(key, service) }),
                )
            }
        }
        Pickers.requestNotifications = {
            if (Build.VERSION.SDK_INT >= 33) permLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        Pickers.requestAllFiles = {
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
                }
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }
        Pickers.requestExactAlarm = {
            if (Build.VERSION.SDK_INT >= 31) {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            }
        }
        Perms.ask = { perm, then ->
            if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) then()
            else {
                permCb = then
                permLauncher.launch(perm)
            }
        }

        AppLock.asker = ::prove
        lifecycleScope.launch {
            // Khi khóa, ảnh xem trước ở danh sách ứng dụng gần đây cũng không được lộ nội dung.
            snapshotFlow { AppState.appLock.value }.collect { on -> if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!on) }
        }
        lifecycleScope.launch {
            snapshotFlow { AppState.micToPc }.collect { on -> if (on) streamer?.startMic() else streamer?.stopMic() }
        }
        lifecycleScope.launch {
            snapshotFlow { AppState.camToPc }.collect { on -> if (on) streamer?.startCamera() else streamer?.stopCamera() }
        }

        if (savedInstanceState == null) Welcome.onLaunch(this)
        setContent {
            GlassTheme { if (AppLock.locked) LockScreen(AppState.isLightGlass()) else Root() }
        }
    }

    override fun onStart() {
        super.onStart()
        AppLock.entered(this)
    }

    override fun onStop() {
        // Hộp nhập mã khóa của hệ thống cũng che app, đừng tính là đã rời app khi còn đang khóa.
        if (!AppLock.locked) AppLock.left()
        super.onStop()
    }

    /** Hỏi vân tay, khuôn mặt hoặc mã khóa máy bằng hộp của hệ thống. */
    private fun prove(title: String, done: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT >= 30) {
            val box = BiometricPrompt.Builder(this).setTitle(title)
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL).build()
            box.authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = done(true)
                override fun onAuthenticationError(code: Int, words: CharSequence) = done(false)
            })
            return
        }
        @Suppress("DEPRECATION")
        val ask = getSystemService(KeyguardManager::class.java)?.createConfirmDeviceCredentialIntent(title, null) ?: return done(false)
        proof = done
        proofLauncher.launch(ask)
    }

    override fun onResume() {
        super.onResume()
        AppState.permTick++
        com.glassagent.android.overlay.AppForeground.inApp.value = true
        if (AppState.micAsked) {
            AppState.micAsked = false
            if (AppState.micToPc) AppState.micToPc = false
            else Perms.ask?.invoke(android.Manifest.permission.RECORD_AUDIO) { AppState.micCam.set(true); AppState.micToPc = true }
        }
        if (AppState.camAsked) {
            AppState.camAsked = false
            Perms.ask?.invoke(android.Manifest.permission.CAMERA) { AppState.micCam.set(true); AppState.camToPc = true }
        }
    }

    override fun onPause() {
        if (isFinishing) com.glassagent.android.sound.Sounds.sfx("app_close")
        com.glassagent.android.overlay.AppForeground.inApp.value = false
        super.onPause()
    }

    override fun onDestroy() {
        streamer?.stopAll()
        if (AppForeground.leave === stepBack) AppForeground.leave = null
        super.onDestroy()
    }

    @Composable
    private fun Root() {
        BackHandler(AppState.logRunId != null || AppState.settingsOpen || AppState.drawerOpen || AppState.modeMenuOpen || AppState.plusMenuOpen) {
            when {
                AppState.logRunId != null -> AppState.logRunId = null
                AppState.settingsOpen -> AppState.settingsOpen = false
                AppState.drawerOpen -> AppState.drawerOpen = false
                else -> {
                    AppState.modeMenuOpen = false
                    AppState.plusMenuOpen = false
                }
            }
        }
        // Khi mở ngăn Lịch sử / tờ Cài đặt: làm mờ toàn bộ nội dung phía sau (giống backdrop-filter của lớp nền tối
        // trong maket) để chữ, ô nhập và thanh trên cùng không hiện sắc nét xuyên qua tấm kính. Máy dưới Android 12 không
        // có hiệu ứng mờ nên làm nhạt nội dung thay thế. Chỉ là lớp vẽ (graphicsLayer), không ảnh hưởng thao tác chạm.
        val panelOpen = AppState.settingsOpen || AppState.drawerOpen || AppState.logRunId != null
        val behindBlur by animateDpAsState(
            if (panelOpen && BackdropBlurSupported) 14.dp else 0.dp, tween(180), label = "behindBlur",
        )
        val behindAlpha by animateFloatAsState(
            if (panelOpen && !BackdropBlurSupported) 0.15f else 1f, tween(180), label = "behindAlpha",
        )
        // Giờ, pin trên thanh trạng thái đổi màu theo hình nền; khi mở Lịch sử hoặc Cài đặt thì theo màu của tấm đó.
        val wallpaper = AppState.effectiveTheme()
        val darkIcons = if (Welcome.intro != null) true else if (panelOpen) AppState.isLightGlass() else wallpaper.light
        SideEffect {
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = darkIcons
                isAppearanceLightNavigationBars = darkIcons
            }
        }
        LaunchedEffect(Unit) {
            while (true) {
                AppState.tickClock()
                AppState.weakBattery = Battery.read(this@MainActivity).let { !it.charging && it.level in 0 until Battery.WEAK }
                kotlinx.coroutines.delay(60_000)
            }
        }
        // Chế độ một tay: hạ cả giao diện xuống. Bàn phím đang mở thì trả lại chỗ, vì lúc đó phần dưới đã bị che.
        val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val drop by animateDpAsState(if (AppState.oneHand.value && !typing) (LocalConfiguration.current.screenHeightDp * ONE_HAND).dp else 0.dp, tween(220), label = "oneHand")
        Box(Modifier.fillMaxSize().lumiGazeSource()) {
            AppBackground(wallpaper)
            RippleLayer(AppState.ripple.value, Modifier.padding(top = drop)) {
                Column(
                    Modifier.fillMaxSize()
                        .then(if (behindBlur > 0.dp) Modifier.blur(behindBlur) else Modifier)
                        .then(if (behindAlpha < 1f) Modifier.alpha(behindAlpha) else Modifier)
                        .statusBarsPadding().navigationBarsPadding().imePadding()
                ) {
                    TopBar()
                    Box(Modifier.weight(1f)) {
                        when (AppState.mode) {
                            Mode.CHAT -> ChatWorkspace()
                            Mode.IMAGE -> ImageWorkspace()
                            Mode.AGENT -> AgentWorkspace()
                            Mode.CODE -> CodeWorkspace()
                        }
                        if (Welcome.intro == null && !Welcome.touring) LanMeet(Modifier.align(Alignment.TopCenter))
                    }
                }
                Box(Modifier.fillMaxSize().statusBarsPadding()) { ModeMenu() }
                HistoryDrawer()
                SettingsSheet()
                RunLogSheet()
            }
            CalmLayer(AppState.isLightGlass())
            LocalAskCard(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(12.dp))
            LumiFlightLayer(AppState.isLightGlass())
            LaunchedEffect(AppState.busy) { if (AppState.busy) Welcome.stepAside() }
            LaunchedEffect(Unit) { AgentRuntime.ui.map { it.running }.distinctUntilChanged().collect { if (it) Welcome.stepAside() } }
            val steps = remember { Welcome.steps(this@MainActivity) }
            if (Welcome.touring) Tour(steps, AppState.isLightGlass(), onDone = Welcome::closeTour)
            Welcome.intro?.let { IntroScreen(it, Welcome::closeIntro) }
            if (Welcome.splash) Splash(AppState.userName.value.trim(), PcBridge.splashLine(), AppState.isLightGlass(), Welcome::closeSplash)
        }
    }
}
