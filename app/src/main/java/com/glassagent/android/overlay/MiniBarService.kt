package com.glassagent.android.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.ContextCompat
import com.glassagent.android.MainActivity
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.GestureRecorder
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.agent.RunUi
import com.glassagent.android.data.AppState
import com.glassagent.android.ui.ChatController
import com.glassagent.android.ui.components.HoldToTalkTouch
import com.glassagent.android.ui.components.VoiceController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import com.glassagent.android.agent.ShakeDetector
import com.glassagent.android.agent.Zone

/** Mini-Bar nổi trên mọi ứng dụng: vòng trạng thái, sóng âm, nút điều khiển và thẻ Xin duyệt. */
class MiniBarService : Service() {

    companion object {
        const val CHANNEL = "glass_minibar"

        /** Người dùng muốn Mini-Bar ở lại màn hình cả khi Agent không chạy. */
        var pinned = false
            private set

        /** Ghim Mini-Bar ([bubble] false) hoặc bong bóng nổi. */
        fun pin(ctx: Context, bubble: Boolean) {
            pinned = true
            ContextCompat.startForegroundService(ctx, Intent(ctx, MiniBarService::class.java).putExtra("bubble", bubble))
        }

        fun unpin(ctx: Context) {
            pinned = false
            AgentRuntime.putAway()
            if (!AgentRuntime.ui.value.visible) ctx.stopService(Intent(ctx, MiniBarService::class.java))
        }

        /** false khi Android không cho mở (app đang ở nền): việc vẫn chạy, chỉ thiếu Mini-Bar. */
        fun show(ctx: Context): Boolean = try {
            ContextCompat.startForegroundService(ctx, Intent(ctx, MiniBarService::class.java))
            true
        } catch (e: Exception) {
            AppState.log("Hệ thống", "Không mở được Mini-Bar: ${e.message?.take(120)}")
            false
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var wm: WindowManager
    private var root: MiniBarView? = null
    private var window: FloatWindow? = null
    private lateinit var lp: WindowManager.LayoutParams
    private var sampledLight: Boolean? = null

    /** Lựa chọn của người dùng (bấm vòng tròn). Khi rời app, Mini-Bar trở về đúng lựa chọn này. */
    private var userBubble = false
    /** Đang tự thu gọn và nép vào mép vì GlassAgent đang mở. */
    private var docked = false
    private var savedX = 0
    private var savedY = 0
    private var approvalShown = false
    private var voice: VoiceController? = null
    private var recorder: GestureRecorder? = null
    private var wasRecording = false
    private val main = Handler(Looper.getMainLooper())
    private var shakeOn = false
    private val shake = ShakeDetector()
    private val shakeListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            if (shake.onSample(e.values[0], e.values[1], e.values[2], System.currentTimeMillis())) {
                AppState.log("Agent", "Dừng khẩn cấp: lắc máy")
                AgentRuntime.stop()
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startAsForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Settings.canDrawOverlays(this)) {
            AppState.log("Hệ thống", "Mini-Bar cần quyền Hiển thị trên ứng dụng khác")
            if (AgentRuntime.ui.value.recording) AgentRuntime.finishRecording(emptyList())
            stopSelf()
            return START_NOT_STICKY
        }
        if (root == null) {
            buildViews()
            scope.launch { AgentRuntime.ui.collect { render(it) } }
            scope.launch { sampleBackground() }
            scope.launch { snapshotFlow { AppState.miniNote.value }.collect { root?.pin(it) } }
            scope.launch { AppForeground.inApp.collect { onAppForeground(it) } }
        }
        if (intent?.hasExtra("bubble") == true) {
            userBubble = intent.getBooleanExtra("bubble", false)
            if (!docked) setBubble(userBubble)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        if (recorder != null) finishRecording()
        try {
            window?.remove()
        } catch (_: Exception) {
        }
        window = null
        root = null
        voice?.destroy()
        main.removeCallbacks(publish)
        AgentRuntime.setWriting(false)
        OverlayZones.miniBar = null
        OverlayZones.hider = null
        setShake(false)
        super.onDestroy()
    }

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "GlassAgent Mini-Bar", NotificationManager.IMPORTANCE_LOW))
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n: Notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("GlassAgent Mini-Bar")
            .setContentText("Mini-Bar đang hiển thị trên màn hình")
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(4401, n, 1073741824) // FOREGROUND_SERVICE_TYPE_SPECIAL_USE (API 34+)
        } else {
            startForeground(4401, n)
        }
    }

    private val actions = object : MiniBarView.Actions {
        override fun read() = AgentRuntime.readScreen(this@MiniBarService)
        override fun togglePause() = AgentRuntime.togglePause()
        override fun nextGlass() = cycleGlass()
        override fun stop() = onStopClick()
        override fun allow() = AgentRuntime.resolveApproval(true)
        override fun deny() = AgentRuntime.resolveApproval(false)
        override fun chat(open: Boolean) = onChat(open)
        override fun send(text: String) = sendMore(text)
        override fun always() {
            if (AgentRuntime.ui.value.approvalKind == "step") AgentRuntime.runAllSteps() else AppState.askBeforePost.set(false)
            AgentRuntime.resolveApproval(true)
        }
    }

    /** Chỗ cũ của Mini-Bar khi phải dời lên cao để bàn phím không che ô chat. */
    private var beforeChat: Int? = null

    /** Cửa sổ nổi chỉ giành bàn phím trong lúc ô chat mở; Agent đứng chờ, vì lúc này nó gõ hay đọc đều nhầm chỗ. */
    private fun onChat(open: Boolean) {
        val alone = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        val outside = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        AgentRuntime.setWriting(open)
        if (!open) {
            voice?.destroy()
            voice?.problem = ""
            root?.listening(on = false, locked = false, problem = "")
        }
        if (open) {
            lp.flags = lp.flags and alone.inv() or outside
            if (lp.y > screenH() / 4) {
                beforeChat = lp.y
                lp.y = dp(8) + statusBarHeight()
            }
        } else {
            lp.flags = lp.flags and outside.inv() or alone
            beforeChat?.let { lp.y = it }
            beforeChat = null
        }
        updateLayout()
    }

    /** Agent đang làm thì nhận thêm lời nhắn ngay trong việc đó, không thì đây là một yêu cầu mới. */
    private fun sendMore(text: String) {
        if (ChatController.tellRunning(applicationContext, text)) return
        val s = AgentRuntime.ui.value
        val sid = if (s.visible && s.sessionId.isNotEmpty()) s.sessionId else AppState.currentSessionId
        // Chờ bàn phím đóng để việc mới bắt đầu từ đúng ứng dụng phía sau.
        main.postDelayed({ ChatController.agent(applicationContext, text, sid) }, AgentRuntime.REFOCUS_MS)
    }

    private fun barWidth(): Int = min(dp(MiniBarView.WIDTH_DP), resources.displayMetrics.widthPixels - dp(20))

    private fun buildViews() {
        val box = MiniBarView(this, actions)
        lp = WindowManager.LayoutParams(
            barWidth(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = (resources.displayMetrics.widthPixels - barWidth()) / 2
        lp.y = dp(8) + statusBarHeight()

        box.orb.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f
            var sy = 0f
            var ox = 0
            var oy = 0
            var moved = false
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - sx).toInt()
                        val dy = (e.rawY - sy).toInt()
                        if (abs(dx) > dp(8) || abs(dy) > dp(8)) moved = true
                        if (moved && box.bubble) {
                            lp.x = ox + dx
                            lp.y = oy + dy
                            updateLayout()
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) onRingClick() else if (box.bubble) snapToEdge()
                        return true
                    }
                }
                return false
            }
        })

        box.orb.setOnClickListener { onRingClick() } // cho trình đọc màn hình, chạm tay đã xử lý ở trên
        voice = VoiceController(this, { box.hear(it, done = true) }, { box.hear(it, done = false) }, inApp = false) {
            voice?.let { box.listening(it.holding, it.locked, it.problem) }
        }.also { box.send.setOnTouchListener(HoldToTalkTouch(it)) }
        root = box
        window = FloatWindow(this, box, { box.openChat(false) }) { applyTheme() }.also { it.show(lp) }
        applyTheme()
        box.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            publishZone()
            main.removeCallbacks(publish)
            main.postDelayed(publish, 120)
        }
        OverlayZones.hider = { hide -> main.post { setHidden(hide) } }
    }

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    private fun updateLayout() {
        try {
            window?.update(lp)
        } catch (_: Exception) {
        }
        // Hệ thống dời cửa sổ xong mới biết chỗ thật.
        main.removeCallbacks(publish)
        main.postDelayed(publish, 120)
    }

    private val publish = Runnable { publishZone() }

    /**
     * Báo khung Mini-Bar cho Agent để không chạm nhầm vào nó. Hỏi chỗ thật trên màn hình, vì lp.y tính từ dưới
     * thanh trạng thái còn cử chỉ tính từ mép trên cùng.
     */
    private fun publishZone() {
        val v = root ?: return
        if (v.width <= 0) return
        val at = IntArray(2)
        v.getLocationOnScreen(at)
        OverlayZones.miniBar = Zone(at[0], at[1], at[0] + v.width, at[1] + v.height, "Mini-Bar")
    }

    /** Tạm ẩn Mini-Bar (trong suốt, cho chạm xuyên qua) để Agent chạm/chụp màn hình bên dưới. */
    private fun setHidden(hide: Boolean) {
        if (root == null) return
        lp.alpha = if (hide) 0f else 1f
        lp.flags = if (hide) lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        else lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        try {
            window?.update(lp)
            frost(hide)
        } catch (_: Exception) {
        }
    }

    private fun setShake(on: Boolean) {
        if (on == shakeOn) return
        val sm = getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        if (on) {
            val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            sm.registerListener(shakeListener, acc, SensorManager.SENSOR_DELAY_UI)
        } else sm.unregisterListener(shakeListener)
        shakeOn = on
    }

    private fun setKeepOn(on: Boolean) {
        val has = lp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0
        if (has == on) return
        lp.flags = if (on) lp.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        else lp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
        updateLayout()
    }

    private fun cycleGlass() {
        val next = when (AppState.glass()) {
            com.glassagent.android.data.GlassMode.LIQUID -> com.glassagent.android.data.GlassMode.LIGHT
            com.glassagent.android.data.GlassMode.LIGHT -> com.glassagent.android.data.GlassMode.DARK
            com.glassagent.android.data.GlassMode.DARK -> com.glassagent.android.data.GlassMode.LIQUID
        }
        AppState.glassMode.set(next.key)
        applyTheme()
    }

    /** isMiniBarOnLightBg() của maket: kính sáng luôn chữ tối; kính lỏng theo độ sáng nền; kính tối luôn chữ sáng. */
    private fun onLightBg(): Boolean = when (AppState.glass()) {
        com.glassagent.android.data.GlassMode.LIGHT -> true
        com.glassagent.android.data.GlassMode.DARK -> false
        com.glassagent.android.data.GlassMode.LIQUID -> sampledLight ?: (AppState.effectiveTheme().light)
    }

    private fun applyTheme() {
        val liquid = AppState.glass() == com.glassagent.android.data.GlassMode.LIQUID
        root?.theme(AppState.glass(), onLightBg(), blurred = liquid && window?.canBlur == true)
        frost()
    }

    /** Làm mờ app nằm sau thanh kính lỏng; bong bóng và lúc tạm ẩn thì không. */
    private fun frost(hidden: Boolean = lp.alpha == 0f) {
        val box = root ?: return
        val on = !hidden && !box.bubble && AppState.glass() == com.glassagent.android.data.GlassMode.LIQUID && window?.canBlur == true
        window?.blur(if (on) MiniBarView.BLUR_PX else 0, dp(MiniBarView.CORNER_DP).toFloat())
    }

    private fun setBubble(b: Boolean) {
        val box = root ?: return
        if (box.bubble == b) return
        box.bubble = b
        lp.width = if (b) WindowManager.LayoutParams.WRAP_CONTENT else barWidth()
        if (!b) lp.x = (resources.displayMetrics.widthPixels - barWidth()) / 2
        updateLayout()
        frost()
    }

    private fun toggleBubble() {
        userBubble = root?.bubble == false
        com.glassagent.android.sound.Sounds.sfx(if (userBubble) "sleep_fade" else "wake_tap")
        docked = false
        setBubble(userBubble)
    }

    private fun screenH(): Int = resources.displayMetrics.heightPixels

    private fun navBarHeight(): Int {
        val id = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    /** Bong bóng thả ra thì hít vào mép gần nhất, không nằm giữa nội dung. */
    private fun snapToEdge() {
        val w = root?.width?.takeIf { it > 0 } ?: dp(MiniBarView.BUBBLE_DP)
        val h = root?.height?.takeIf { it > 0 } ?: dp(MiniBarView.BUBBLE_DP)
        val sw = resources.displayMetrics.widthPixels
        lp.x = if (lp.x + w / 2 < sw / 2) 0 else sw - w
        lp.y = lp.y.coerceIn(statusBarHeight(), (screenH() - navBarHeight() - h).coerceAtLeast(statusBarHeight()))
        updateLayout()
    }

    /**
     * Khi GlassAgent đang mở: thu Mini-Bar thành bong bóng, nép mép phải ở khoảng 1/3 màn hình,
     * tránh thanh tiêu đề và ô nhập chat. Rời app thì trả về vị trí và kích thước cũ.
     * Thẻ Xin duyệt vẫn bung ra vì cần người dùng bấm.
     */
    private fun onAppForeground(inApp: Boolean) {
        if (root == null || recorder != null) return
        if (inApp) {
            if (docked || approvalShown) return
            savedX = lp.x
            savedY = lp.y
            docked = true
            setBubble(true)
            lp.x = resources.displayMetrics.widthPixels - dp(MiniBarView.BUBBLE_DP + 4)
            lp.y = (screenH() * 0.34f).toInt()
            updateLayout()
            // Sau khi đo lại kích thước bong bóng, hít đúng vào mép phải.
            root?.post { if (docked) snapToEdge() }
        } else if (docked) {
            docked = false
            lp.x = savedX
            lp.y = savedY
            setBubble(userBubble)
            updateLayout()
        }
    }

    private fun onRingClick() {
        if (AgentRuntime.ui.value.recording) {
            finishRecording()
            userBubble = false
            setBubble(false)
        } else {
            toggleBubble()
        }
    }

    private fun onStopClick() {
        if (AgentRuntime.ui.value.recording) finishRecording()
        else if (AgentRuntime.ui.value.running) AgentRuntime.stop()
        else unpin(this)
    }

    /** Gỡ lớp ghi rồi lưu những gì đã chấm. Lớp này phủ kín màn hình, còn sót lại là người dùng không bấm được gì. */
    private fun finishRecording() {
        val pkg = recorder?.appPackage ?: ""
        val steps = try {
            recorder?.stop() ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        recorder = null
        wasRecording = false
        docked = false
        AgentRuntime.finishRecording(steps, pkg)
    }

    // ---------------- Hiển thị theo trạng thái ----------------
    private fun render(now: RunUi) {
        // Bản ghi có thể bị dừng từ nơi khác (nút Dừng trong app, lệnh từ máy tính).
        if (!now.recording && recorder != null) return finishRecording()
        if (!now.visible && !pinned) {
            stopSelf()
            return
        }
        val s = if (now.visible) now else RunUi(visible = true, title = "Lumi đang ở đây", desc = "Bấm nút X để cất Mini-Bar")
        if (s.recording && !wasRecording) {
            wasRecording = true
            startRecorder()
        }
        root?.bind(s, AppState.screenAware.value)
        setShake(s.running && AppState.shakeStop.value)
        setKeepOn(s.running && AppState.keepScreenOn.value)
        applyTheme()

        val showApproval = s.approvalText != null
        if (showApproval && !approvalShown) {
            approvalShown = true
            if (docked) {
                docked = false
                lp.x = savedX
                lp.y = savedY
            }
            setBubble(false)
        } else if (!showApproval && approvalShown) {
            approvalShown = false
            if (AppForeground.inApp.value) {
                docked = false
                onAppForeground(true)
            }
        }
    }

    private fun startRecorder() {
        try {
            val r = GestureRecorder(this, wm) { d, sw -> AgentRuntime.recordCount(d, sw) }
            r.start()
            recorder = r
            // Đưa Mini-Bar lên trên lớp ghi để vẫn bấm được.
            window?.raise(lp)
            setBubble(true)
        } catch (e: Exception) {
            AppState.log("Ghi", "Không bật được lớp ghi: ${e.message}")
            wasRecording = false
            AgentRuntime.finishRecording(emptyList())
        }
    }

    // Lấy mẫu độ sáng nền bên dưới để đổi màu chữ Mini-Bar cho dễ đọc.
    private suspend fun sampleBackground() {
        val power = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        while (scope.isActive) {
            // Mini-Bar có thể ở lại cả ngày: lúc nghỉ thì chụp thưa, và chỉ chụp khi màu chữ thật sự tùy vào nền.
            delay(if (AgentRuntime.ui.value.running) 4000 else 15_000)
            if (root?.bubble != false || Build.VERSION.SDK_INT < 30) continue
            if (AppState.glass() != com.glassagent.android.data.GlassMode.LIQUID || !power.isInteractive) continue
            val svc = GlassAccessibilityService.instance ?: continue
            try {
                val bmp = svc.screenshot() ?: continue
                val y0 = ((OverlayZones.miniBar?.bottom ?: continue) + dp(6)).coerceIn(0, bmp.height - 2)
                val y1 = (y0 + dp(80)).coerceIn(y0 + 1, bmp.height - 1)
                var sum = 0.0
                var n = 0
                var y = y0
                while (y < y1) {
                    var x = 0
                    while (x < bmp.width) {
                        val c = bmp.getPixel(x, y)
                        sum += (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255.0
                        n++
                        x += 60
                    }
                    y += 20
                }
                val isLight = n > 0 && (sum / n) > 0.62
                if (isLight != sampledLight) {
                    sampledLight = isLight
                    applyTheme()
                }
            } catch (_: Exception) {
            }
        }
    }
}
