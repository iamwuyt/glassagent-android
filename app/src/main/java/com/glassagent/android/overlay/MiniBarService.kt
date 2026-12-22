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
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.glassagent.android.MainActivity
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.agent.GestureRecorder
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.agent.RunUi
import com.glassagent.android.data.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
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

        fun show(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, MiniBarService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var wm: WindowManager
    private var root: LinearLayout? = null
    private lateinit var lp: WindowManager.LayoutParams
    private lateinit var ring: IridescentRingView
    private lateinit var wave: HarmonicWaveView
    private lateinit var titleTv: TextView
    private lateinit var descTv: TextView
    private lateinit var statusTv: TextView
    private lateinit var statusDot: View
    private lateinit var rightCol: LinearLayout
    private lateinit var approvalSlot: LinearLayout
    private lateinit var approvalBox: LinearLayout
    private lateinit var approvalTv: TextView
    private lateinit var btnPause: TextView
    private lateinit var btnTheme: TextView
    private lateinit var btnStop: TextView
    private lateinit var btnRead: TextView
    private lateinit var btnAllow: TextView
    private lateinit var btnAlways: TextView
    private lateinit var btnDeny: TextView
    private val smallBtns = ArrayList<TextView>()
    private var sampledLight: Boolean? = null

    private var bubble = false
    /** Lựa chọn của người dùng (bấm vòng tròn). Khi rời app, Mini-Bar trở về đúng lựa chọn này. */
    private var userBubble = false
    /** Đang tự thu gọn và nép vào mép vì GlassAgent đang mở. */
    private var docked = false
    private var savedX = 0
    private var savedY = 0
    private var light = false
    private var approvalShown = false
    private var lastPulse = -1
    private var recorder: GestureRecorder? = null
    private var wasRecording = false
    private var approvalKind = ""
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
            stopSelf()
            return START_NOT_STICKY
        }
        if (root == null) {
            buildViews()
            scope.launch { AgentRuntime.ui.collect { render(it) } }
            scope.launch { sampleBackground() }
            scope.launch { AppForeground.inApp.collect { onAppForeground(it) } }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        try {
            recorder?.stop()
        } catch (_: Exception) {
        }
        recorder = null
        try {
            root?.let { wm.removeView(it) }
        } catch (_: Exception) {
        }
        root = null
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
            .setContentTitle("GlassAgent đang chạy")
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

    // ---------------- Dựng giao diện bằng View (theo .android-lmb-frame của maket) ----------------
    private fun sp(tv: TextView, size: Float, bold: Boolean = false, semi: Boolean = false) {
        tv.textSize = size
        if (bold) tv.setTypeface(tv.typeface, android.graphics.Typeface.BOLD)
        else if (semi) tv.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }

    /** Nút tròn 20px của hàng tiêu đề: kind 0 trung tính, 1 đổi kính, 2 dừng (hồng đậm), 3 viên thuốc "Đọc". */
    private fun smallBtn(text: String, size: Float, kind: Int, onClick: () -> Unit): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.gravity = Gravity.CENTER
        tv.includeFontPadding = false
        tv.textSize = size
        tv.tag = kind
        tv.setOnClickListener { onClick() }
        val w = if (kind == 3) LinearLayout.LayoutParams.WRAP_CONTENT else dp(20)
        val lpp = LinearLayout.LayoutParams(w, dp(20))
        lpp.leftMargin = dp(4)
        tv.layoutParams = lpp
        if (kind == 3) {
            tv.setPadding(dp(6), 0, dp(6), 0)
            tv.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        } else if (kind == 2) {
            tv.setTypeface(tv.typeface, android.graphics.Typeface.BOLD)
        }
        smallBtns.add(tv)
        return tv
    }

    /** Nút của thẻ Xin duyệt: kind 0 Cho phép (cam), 1 Luôn phép, 2 Từ chối. */
    private fun approvalBtn(text: String, kind: Int, onClick: () -> Unit): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 10.5f
        tv.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        tv.gravity = Gravity.CENTER
        tv.setPadding(dp(4), dp(6), dp(4), dp(6))
        tv.tag = kind
        tv.setOnClickListener { onClick() }
        val lpp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        lpp.setMargins(dp(3), 0, dp(3), 0)
        tv.layoutParams = lpp
        return tv
    }

    private fun buildViews() {
        val sw = resources.displayMetrics.widthPixels
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL

        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL

        ring = IridescentRingView(this)
        ring.layoutParams = LinearLayout.LayoutParams(dp(68), dp(68))
        top.addView(ring)

        rightCol = LinearLayout(this)
        rightCol.orientation = LinearLayout.VERTICAL
        val rcLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        rcLp.leftMargin = dp(10)
        rightCol.layoutParams = rcLp

        // Hàng tiêu đề: chấm trạng thái + nhãn | Đọc, tạm dừng, đổi kính, dừng
        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        statusDot = View(this)
        statusDot.layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).also { it.rightMargin = dp(6) }
        statusTv = TextView(this)
        sp(statusTv, 11f, bold = true)
        statusTv.maxLines = 1
        statusTv.ellipsize = android.text.TextUtils.TruncateAt.END
        statusTv.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        btnRead = smallBtn("Đọc", 8.5f, 3) { AgentRuntime.readScreen(this) }
        btnPause = smallBtn("❚❚", 9f, 0) { AgentRuntime.togglePause() }
        btnTheme = smallBtn("◌", 10f, 1) { cycleGlass() }
        btnStop = smallBtn("■", 9f, 2) { onStopClick() }
        header.addView(statusDot)
        header.addView(statusTv)
        header.addView(btnRead)
        header.addView(btnPause)
        header.addView(btnTheme)
        header.addView(btnStop)

        titleTv = TextView(this)
        sp(titleTv, 11f, semi = true)
        titleTv.maxLines = 1
        titleTv.ellipsize = android.text.TextUtils.TruncateAt.END
        descTv = TextView(this)
        descTv.textSize = 10f
        descTv.maxLines = 1
        descTv.ellipsize = android.text.TextUtils.TruncateAt.END
        wave = HarmonicWaveView(this)
        wave.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(16)).also { it.topMargin = dp(3) }
        header.setPadding(0, 0, 0, dp(2))
        rightCol.addView(header)
        rightCol.addView(titleTv)
        rightCol.addView(descTv)
        rightCol.addView(wave)
        top.addView(rightCol)
        box.addView(top)

        // Thẻ Xin duyệt: 3 nút Cho phép / Luôn phép / Từ chối
        approvalSlot = LinearLayout(this)
        approvalSlot.orientation = LinearLayout.VERTICAL
        approvalSlot.visibility = View.GONE
        val asLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        asLp.topMargin = dp(8)
        approvalSlot.layoutParams = asLp
        approvalBox = LinearLayout(this)
        approvalBox.orientation = LinearLayout.VERTICAL
        approvalBox.setPadding(dp(8), dp(8), dp(8), dp(8))
        approvalTv = TextView(this)
        approvalTv.textSize = 10.5f
        approvalTv.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        approvalTv.maxLines = 3
        approvalTv.setPadding(0, 0, 0, dp(6))
        val row2 = LinearLayout(this)
        row2.orientation = LinearLayout.HORIZONTAL
        row2.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        btnAllow = approvalBtn("Cho phép", 0) { AgentRuntime.resolveApproval(true) }
        btnAlways = approvalBtn("Luôn phép", 1) {
            if (approvalKind == "step") AgentRuntime.runAllSteps()
            else AppState.askBeforePost.set(false)
            AgentRuntime.resolveApproval(true)
        }
        btnDeny = approvalBtn("Từ chối", 2) { AgentRuntime.resolveApproval(false) }
        (btnAllow.layoutParams as LinearLayout.LayoutParams).leftMargin = 0
        (btnDeny.layoutParams as LinearLayout.LayoutParams).rightMargin = 0
        row2.addView(btnAllow)
        row2.addView(btnAlways)
        row2.addView(btnDeny)
        approvalBox.addView(approvalTv)
        approvalBox.addView(row2)
        approvalSlot.addView(approvalBox)
        box.addView(approvalSlot)

        lp = WindowManager.LayoutParams(
            sw - dp(20),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = dp(10)
        lp.y = dp(8) + statusBarHeight()

        ring.setOnTouchListener(object : View.OnTouchListener {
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
                        if (moved && bubble) {
                            lp.x = ox + dx
                            lp.y = oy + dy
                            updateLayout()
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) onRingClick() else if (bubble) snapToEdge()
                        return true
                    }
                }
                return false
            }
        })

        root = box
        applyTheme()
        wm.addView(box, lp)
        box.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> publishZone() }
        OverlayZones.hider = { hide -> main.post { setHidden(hide) } }
    }

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    private fun updateLayout() {
        try {
            root?.let { wm.updateViewLayout(it, lp) }
        } catch (_: Exception) {
        }
        publishZone()
    }

    /** Báo khung Mini-Bar cho Agent để không chạm nhầm vào nó. */
    private fun publishZone() {
        val v = root ?: return
        val w = if (v.width > 0) v.width else return
        OverlayZones.miniBar = Zone(lp.x, lp.y, lp.x + w, lp.y + v.height, "Mini-Bar")
    }

    /** Tạm ẩn Mini-Bar (trong suốt, cho chạm xuyên qua) để Agent chạm/chụp màn hình bên dưới. */
    private fun setHidden(hide: Boolean) {
        if (root == null) return
        lp.alpha = if (hide) 0f else 1f
        lp.flags = if (hide) lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        else lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        try {
            root?.let { wm.updateViewLayout(it, lp) }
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
        com.glassagent.android.data.GlassMode.LIQUID -> sampledLight ?: (AppState.effectiveTheme().key == "terranova")
    }

    private fun applyTheme() {
        val box = root ?: return
        val mode = AppState.glass()
        light = onLightBg()
        val liquid = mode == com.glassagent.android.data.GlassMode.LIQUID
        val bg = GradientDrawable()
        if (bubble) {
            // .is-collapsed: không nền, không viền, chỉ còn vòng tròn kéo thả.
            box.background = null
            box.setPadding(0, 0, 0, 0)
        } else {
            bg.orientation = GradientDrawable.Orientation.TL_BR
            bg.cornerRadius = dp(24).toFloat()
            val stroke = (1.25f * resources.displayMetrics.density).toInt()
            when {
                mode == com.glassagent.android.data.GlassMode.LIGHT -> {
                    bg.colors = intArrayOf(Color.argb(214, 255, 255, 255), Color.argb(184, 241, 245, 249), Color.argb(209, 255, 255, 255))
                    bg.setStroke(stroke, Color.argb(235, 255, 255, 255))
                }
                mode == com.glassagent.android.data.GlassMode.DARK -> {
                    bg.colors = intArrayOf(Color.argb(214, 22, 30, 48), Color.argb(230, 10, 16, 30), Color.argb(209, 20, 28, 44))
                    bg.setStroke(stroke, Color.argb(61, 255, 255, 255))
                }
                light -> {
                    bg.colors = intArrayOf(Color.argb(194, 255, 255, 255), Color.argb(148, 241, 245, 249), Color.argb(184, 255, 255, 255))
                    bg.setStroke(stroke, Color.argb(41, 15, 23, 42))
                }
                else -> {
                    bg.colors = intArrayOf(Color.argb(71, 255, 255, 255), Color.argb(26, 255, 255, 255), Color.argb(51, 255, 255, 255))
                    bg.setStroke(stroke, Color.argb(133, 255, 255, 255))
                }
            }
            box.background = bg
            box.setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val main = when {
            mode == com.glassagent.android.data.GlassMode.LIGHT || (liquid && light) -> Color.parseColor("#0B1220")
            mode == com.glassagent.android.data.GlassMode.DARK -> Color.parseColor("#F8FAFC")
            else -> Color.WHITE
        }
        val sub = if (light) Color.parseColor("#334155") else Color.parseColor("#CBD5E1")
        val shadow = liquid && !light
        for (tv in listOf(statusTv, titleTv, descTv)) {
            if (shadow) tv.setShadowLayer(dp(4).toFloat(), 0f, dp(1).toFloat(), Color.argb(133, 0, 0, 0))
            else tv.setShadowLayer(0f, 0f, 0f, 0)
        }
        statusTv.setTextColor(main)
        titleTv.setTextColor(main)
        descTv.setTextColor(sub)
        ring.coreStyle = when {
            mode == com.glassagent.android.data.GlassMode.LIGHT -> 0
            mode == com.glassagent.android.data.GlassMode.DARK -> 1
            light -> 3
            else -> 2
        }
        ring.darkText = light && mode != com.glassagent.android.data.GlassMode.DARK
        btnTheme.text = when (mode) {
            com.glassagent.android.data.GlassMode.LIQUID -> "◌"
            com.glassagent.android.data.GlassMode.DARK -> "☀"
            else -> "☾"
        }
        for (b in smallBtns) {
            val kind = b.tag as? Int ?: 0
            val d = GradientDrawable()
            d.shape = if (kind == 3) GradientDrawable.RECTANGLE else GradientDrawable.OVAL
            if (kind == 3) d.cornerRadius = dp(10).toFloat()
            when (kind) {
                2 -> {
                    d.setColor(Color.argb(56, 244, 63, 94))
                    b.setTextColor(Color.parseColor("#E11D48"))
                }
                3 -> {
                    d.setColor(if (light) Color.argb(26, 15, 23, 42) else Color.argb(36, 255, 255, 255))
                    b.setTextColor(Color.parseColor(if (light) "#C2410C" else "#FED7AA"))
                }
                1 -> {
                    d.setColor(if (light) Color.argb(31, 15, 23, 42) else Color.argb(36, 255, 255, 255))
                    b.setTextColor(Color.parseColor(if (light) "#1E293B" else "#FCD34D"))
                }
                else -> {
                    d.setColor(if (light) Color.argb(31, 15, 23, 42) else Color.argb(36, 255, 255, 255))
                    b.setTextColor(if (light) Color.parseColor("#1E293B") else Color.WHITE)
                }
            }
            b.background = d
        }
        // Thẻ Xin duyệt
        val ab = GradientDrawable()
        ab.cornerRadius = dp(16).toFloat()
        if (light) {
            ab.setColor(Color.argb(31, 245, 158, 11))
            ab.setStroke(dp(1), Color.argb(77, 217, 119, 6))
            approvalTv.setTextColor(Color.parseColor("#451A03"))
        } else {
            ab.setColor(Color.argb(46, 245, 158, 11))
            ab.setStroke(dp(1), Color.argb(89, 251, 191, 36))
            approvalTv.setTextColor(Color.parseColor("#FEF3C7"))
        }
        approvalBox.background = ab
        for (b in listOf(btnAllow, btnAlways, btnDeny)) {
            val kind = b.tag as? Int ?: 0
            val d = GradientDrawable()
            d.cornerRadius = dp(12).toFloat()
            when (kind) {
                0 -> {
                    // .glass-btn.gb-emerald của maket (cùng bộ màu cam với gb-warm) theo chế độ kính.
                    d.orientation = GradientDrawable.Orientation.TL_BR
                    when (mode) {
                        com.glassagent.android.data.GlassMode.LIGHT -> {
                            d.colors = intArrayOf(Color.argb(245, 255, 242, 228), Color.argb(199, 254, 215, 170))
                            d.setStroke(dp(1), Color.argb(92, 234, 88, 12))
                            b.setTextColor(Color.parseColor("#9A3412"))
                        }
                        com.glassagent.android.data.GlassMode.DARK -> {
                            d.colors = intArrayOf(Color.argb(87, 249, 115, 22), Color.argb(219, 28, 22, 24))
                            d.setStroke(dp(1), Color.argb(143, 251, 146, 60))
                            b.setTextColor(Color.parseColor("#FFEDD5"))
                        }
                        else -> {
                            d.colors = intArrayOf(Color.argb(92, 255, 237, 213), Color.argb(77, 249, 115, 22), Color.argb(61, 251, 146, 60))
                            d.setStroke(dp(1), Color.argb(184, 254, 215, 170))
                            b.setTextColor(Color.WHITE)
                        }
                    }
                }
                1 -> {
                    d.setColor(if (light) Color.argb(217, 255, 255, 255) else Color.argb(38, 255, 255, 255))
                    d.setStroke(dp(1), Color.argb(26, 15, 23, 42))
                    b.setTextColor(if (light) Color.parseColor("#0F172A") else Color.WHITE)
                }
                else -> {
                    d.setColor(Color.argb(51, 244, 63, 94))
                    d.setStroke(dp(1), Color.argb(77, 244, 63, 94))
                    b.setTextColor(Color.parseColor("#BE123C"))
                }
            }
            b.background = d
        }
    }

    private fun morph(v: View) {
        v.animate().cancel()
        v.scaleX = 0.88f
        v.scaleY = 0.88f
        v.alpha = 0.6f
        v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(240).setInterpolator(DecelerateInterpolator()).start()
    }

    private fun setBubble(b: Boolean) {
        if (bubble == b) return
        bubble = b
        val vis = if (b) View.GONE else View.VISIBLE
        rightCol.visibility = vis
        if (b) approvalSlot.visibility = View.GONE
        else if (approvalShown) approvalSlot.visibility = View.VISIBLE
        val size = if (b) dp(78) else dp(68)
        ring.layoutParams = LinearLayout.LayoutParams(size, size)
        lp.width = if (b) WindowManager.LayoutParams.WRAP_CONTENT else resources.displayMetrics.widthPixels - dp(20)
        if (!b) lp.x = lp.x.coerceIn(0, dp(24))
        applyTheme()
        updateLayout()
        root?.let { morph(it) }
    }

    private fun toggleBubble() {
        userBubble = !bubble
        docked = false
        setBubble(!bubble)
    }

    private fun screenH(): Int = resources.displayMetrics.heightPixels

    private fun navBarHeight(): Int {
        val id = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    /** Bong bóng thả ra thì hít vào mép gần nhất, không nằm giữa nội dung. */
    private fun snapToEdge() {
        val w = root?.width?.takeIf { it > 0 } ?: dp(78)
        val h = root?.height?.takeIf { it > 0 } ?: dp(78)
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
            lp.x = resources.displayMetrics.widthPixels - dp(82)
            lp.y = (screenH() * 0.34f).toInt()
            root?.alpha = 0.9f
            updateLayout()
            // Sau khi đo lại kích thước bong bóng, hít đúng vào mép phải.
            root?.post { if (docked) snapToEdge() }
        } else if (docked) {
            docked = false
            root?.alpha = 1f
            lp.x = savedX
            lp.y = savedY
            setBubble(userBubble)
            updateLayout()
        }
    }

    private fun onRingClick() {
        if (AgentRuntime.ui.value.recording) {
            finishRecording(save = true)
            userBubble = false
            setBubble(false)
        } else {
            toggleBubble()
        }
    }

    private fun onStopClick() {
        if (AgentRuntime.ui.value.recording) finishRecording(save = true) else AgentRuntime.stop()
    }

    private fun finishRecording(save: Boolean) {
        val pkg = recorder?.appPackage ?: ""
        val steps = try {
            recorder?.stop() ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        recorder = null
        wasRecording = false
        AgentRuntime.finishRecording(if (save) steps else emptyList(), pkg)
    }

    // ---------------- Hiển thị theo trạng thái ----------------
    private fun fmt(sec: Int): String = "%02d:%02d".format(sec / 60, sec % 60)

    private fun render(s: RunUi) {
        if (!s.visible) {
            stopSelf()
            return
        }
        if (s.recording && !wasRecording) {
            wasRecording = true
            startRecorder()
        }
        if (s.title != titleTv.text.toString()) titleTv.text = s.title
        if (s.desc != descTv.text.toString()) descTv.text = s.desc

        ring.active = s.running && !s.paused
        ring.centerText = when {
            s.recording -> "${s.dotCount}.${s.swipeCount}"
            s.running && s.totalRounds > 0 -> "${(s.rounds + 1).coerceAtMost(s.totalRounds)}/${s.totalRounds}"
            s.running && s.infinite -> "∞"
            s.running -> fmt(s.remainingSec)
            else -> ""
        }
        if (s.pulse != lastPulse) {
            lastPulse = s.pulse
            wave.pulse()
        }

        val waiting = s.approvalText != null
        setShake(s.running && AppState.shakeStop.value)
        setKeepOn(s.running && AppState.keepScreenOn.value)
        if (s.approvalKind != approvalKind) {
            approvalKind = s.approvalKind
            val step = s.approvalKind == "step"
            btnAllow.text = if (step) "Tiếp" else "Cho phép"
            btnAlways.text = if (step) "Chạy hết" else "Luôn phép"
            btnDeny.text = if (step) "Dừng" else "Từ chối"
        }
        statusTv.text = when {
            waiting && s.approvalKind == "step" -> "Chạy thử · chờ bấm Tiếp"
            waiting -> "Cần xác nhận"
            s.recording -> "Đang ghi thao tác"
            s.paused -> "Tạm dừng"
            s.running && s.totalRounds > 1 -> "Đang xử lý · Lượt ${(s.rounds + 1).coerceAtMost(s.totalRounds)}/${s.totalRounds}"
            s.running && s.totalRounds == 0 && s.infinite -> "Đang xử lý · Vòng #${s.rounds + 1}"
            else -> "Đang xử lý"
        }
        val dotColor = when {
            waiting -> "#F59E0B"
            s.recording -> "#F97316"
            s.paused -> "#94A3B8"
            else -> "#10B981"
        }
        val dd = GradientDrawable()
        dd.shape = GradientDrawable.OVAL
        dd.setColor(Color.parseColor(dotColor))
        statusDot.background = dd
        btnPause.text = if (s.paused) "▶" else "❚❚"
        btnPause.visibility = if (s.running) View.VISIBLE else View.GONE
        btnStop.visibility = if (s.running || s.recording) View.VISIBLE else View.GONE
        btnRead.visibility = if (AppState.screenAware.value && !s.recording) View.VISIBLE else View.GONE
        wave.visibility = if (waiting) View.GONE else View.VISIBLE
        applyTheme()

        val showApproval = s.approvalText != null
        if (showApproval && !approvalShown) {
            approvalShown = true
            approvalTv.text = (if (s.approvalKind == "step") "Chạy thử từng bước: " else "Xin duyệt: ") + s.approvalText
            if (docked) {
                docked = false
                root?.alpha = 1f
                lp.x = savedX
                lp.y = savedY
            }
            if (bubble) setBubble(false)
            approvalSlot.visibility = View.VISIBLE
            approvalSlot.pivotY = 0f
            approvalSlot.scaleY = 0f
            approvalSlot.alpha = 0f
            approvalSlot.animate().scaleY(1f).alpha(1f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
        } else if (showApproval) {
            approvalTv.text = (if (s.approvalKind == "step") "Chạy thử từng bước: " else "Xin duyệt: ") + s.approvalText
        } else if (!showApproval && approvalShown) {
            approvalShown = false
            approvalSlot.visibility = View.GONE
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
            root?.let {
                wm.removeView(it)
                wm.addView(it, lp)
            }
            setBubble(true)
        } catch (e: Exception) {
            AppState.log("Ghi", "Không bật được lớp ghi: ${e.message}")
            wasRecording = false
        }
    }

    // Lấy mẫu độ sáng nền bên dưới để đổi màu chữ Mini-Bar cho dễ đọc.
    private suspend fun sampleBackground() {
        while (scope.isActive) {
            delay(4000)
            if (bubble || Build.VERSION.SDK_INT < 30) continue
            val svc = GlassAccessibilityService.instance ?: continue
            try {
                val bmp = svc.screenshot() ?: continue
                val box = root ?: continue
                val y0 = (lp.y + box.height + dp(6)).coerceIn(0, bmp.height - 2)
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
