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
    private lateinit var rightCol: LinearLayout
    private lateinit var btnRow: LinearLayout
    private lateinit var approvalSlot: LinearLayout
    private lateinit var approvalTv: TextView
    private lateinit var btnPause: TextView
    private lateinit var btnStop: TextView
    private lateinit var btnCollapse: TextView
    private lateinit var btnRead: TextView
    private lateinit var btnApprove: TextView
    private lateinit var btnDeny: TextView
    private val pills = ArrayList<TextView>()

    private var bubble = false
    private var light = false
    private var approvalShown = false
    private var lastPulse = -1
    private var recorder: GestureRecorder? = null
    private var wasRecording = false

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
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(4401, n, 1073741824) // FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            startForeground(4401, n)
        }
    }

    // ---------------- Dựng giao diện bằng View ----------------
    private fun pill(text: String, primary: Boolean, onClick: () -> Unit): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 11.5f
        tv.gravity = Gravity.CENTER
        tv.setPadding(dp(8), dp(7), dp(8), dp(7))
        tv.tag = primary
        tv.setOnClickListener { onClick() }
        val lpp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        lpp.setMargins(dp(3), 0, dp(3), 0)
        tv.layoutParams = lpp
        pills.add(tv)
        return tv
    }

    private fun buildViews() {
        val sw = resources.displayMetrics.widthPixels
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(10), dp(8), dp(10), dp(8))

        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL

        ring = IridescentRingView(this)
        ring.layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
        top.addView(ring)

        rightCol = LinearLayout(this)
        rightCol.orientation = LinearLayout.VERTICAL
        val rcLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        rcLp.leftMargin = dp(10)
        rightCol.layoutParams = rcLp
        titleTv = TextView(this)
        titleTv.textSize = 13f
        titleTv.setTypeface(titleTv.typeface, android.graphics.Typeface.BOLD)
        titleTv.maxLines = 1
        titleTv.ellipsize = android.text.TextUtils.TruncateAt.END
        descTv = TextView(this)
        descTv.textSize = 11f
        descTv.maxLines = 3
        descTv.ellipsize = android.text.TextUtils.TruncateAt.END
        wave = HarmonicWaveView(this)
        wave.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(22))
        rightCol.addView(titleTv)
        rightCol.addView(descTv)
        rightCol.addView(wave)
        top.addView(rightCol)
        box.addView(top)

        btnRow = LinearLayout(this)
        btnRow.orientation = LinearLayout.HORIZONTAL
        val brLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        brLp.topMargin = dp(6)
        btnRow.layoutParams = brLp
        btnPause = pill("Tạm dừng", false) { AgentRuntime.togglePause() }
        btnStop = pill("Dừng", true) { onStopClick() }
        btnCollapse = pill("Thu gọn", false) { toggleBubble() }
        btnRead = pill("Đọc", false) { AgentRuntime.readScreen(this) }
        btnRow.addView(btnPause)
        btnRow.addView(btnStop)
        btnRow.addView(btnCollapse)
        btnRow.addView(btnRead)
        box.addView(btnRow)

        approvalSlot = LinearLayout(this)
        approvalSlot.orientation = LinearLayout.VERTICAL
        approvalSlot.visibility = View.GONE
        val asLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        asLp.topMargin = dp(8)
        approvalSlot.layoutParams = asLp
        approvalTv = TextView(this)
        approvalTv.textSize = 12f
        approvalTv.maxLines = 3
        val row2 = LinearLayout(this)
        row2.orientation = LinearLayout.HORIZONTAL
        val r2Lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        r2Lp.topMargin = dp(6)
        row2.layoutParams = r2Lp
        btnApprove = pill("Duyệt chạy", true) { AgentRuntime.resolveApproval(true) }
        btnDeny = pill("Hủy bỏ", false) { AgentRuntime.resolveApproval(false) }
        row2.addView(btnApprove)
        row2.addView(btnDeny)
        approvalSlot.addView(approvalTv)
        approvalSlot.addView(row2)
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
        lp.y = dp(48)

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
                        if (moved) {
                            lp.x = ox + dx
                            lp.y = oy + dy
                            updateLayout()
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) onRingClick()
                        return true
                    }
                }
                return false
            }
        })

        root = box
        applyTheme()
        wm.addView(box, lp)
    }

    private fun updateLayout() {
        try {
            root?.let { wm.updateViewLayout(it, lp) }
        } catch (_: Exception) {
        }
    }

    private fun applyTheme() {
        val box = root ?: return
        val bg = GradientDrawable()
        if (bubble) {
            bg.shape = GradientDrawable.OVAL
        } else {
            bg.cornerRadius = dp(24).toFloat()
        }
        if (light) {
            bg.setColor(Color.argb(238, 255, 255, 255))
            bg.setStroke(dp(1), Color.argb(40, 15, 23, 42))
        } else {
            bg.setColor(Color.argb(220, 14, 16, 22))
            bg.setStroke(dp(1), Color.argb(70, 255, 255, 255))
        }
        box.background = bg
        val main = if (light) Color.parseColor("#0F172A") else Color.WHITE
        val sub = if (light) Color.parseColor("#475569") else Color.argb(190, 255, 255, 255)
        titleTv.setTextColor(main)
        descTv.setTextColor(sub)
        approvalTv.setTextColor(main)
        ring.darkText = light
        for (p in pills) {
            val primary = p.tag as? Boolean ?: false
            val d = GradientDrawable()
            d.cornerRadius = dp(16).toFloat()
            if (primary) {
                d.setColor(Color.parseColor("#F97316"))
                p.setTextColor(Color.WHITE)
            } else {
                d.setColor(if (light) Color.argb(20, 15, 23, 42) else Color.argb(36, 255, 255, 255))
                d.setStroke(dp(1), if (light) Color.argb(40, 15, 23, 42) else Color.argb(60, 255, 255, 255))
                p.setTextColor(main)
            }
            p.background = d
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
        btnRow.visibility = vis
        if (b) approvalSlot.visibility = View.GONE
        else if (approvalShown) approvalSlot.visibility = View.VISIBLE
        lp.width = if (b) WindowManager.LayoutParams.WRAP_CONTENT else resources.displayMetrics.widthPixels - dp(20)
        if (!b) lp.x = lp.x.coerceIn(0, dp(24))
        applyTheme()
        updateLayout()
        root?.let { morph(it) }
    }

    private fun toggleBubble() = setBubble(!bubble)

    private fun onRingClick() {
        if (AgentRuntime.ui.value.recording) {
            finishRecording(save = true)
            setBubble(false)
        } else {
            toggleBubble()
        }
    }

    private fun onStopClick() {
        if (AgentRuntime.ui.value.recording) finishRecording(save = true) else AgentRuntime.stop()
    }

    private fun finishRecording(save: Boolean) {
        val steps = try {
            recorder?.stop() ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        recorder = null
        wasRecording = false
        AgentRuntime.finishRecording(if (save) steps else emptyList())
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
            s.running && s.infinite -> "∞"
            s.running -> fmt(s.remainingSec)
            else -> ""
        }
        if (s.pulse != lastPulse) {
            lastPulse = s.pulse
            wave.pulse()
        }

        btnPause.text = if (s.paused) "Tiếp tục" else "Tạm dừng"
        btnPause.visibility = if (s.running) View.VISIBLE else View.GONE
        btnStop.text = if (s.recording) "Lưu Kĩ Năng" else "Dừng"
        btnStop.visibility = if (s.running || s.recording) View.VISIBLE else View.GONE
        btnRead.visibility = if (AppState.screenAware.value && !s.recording) View.VISIBLE else View.GONE

        val showApproval = s.approvalText != null
        if (showApproval && !approvalShown) {
            approvalShown = true
            approvalTv.text = "Xin duyệt: " + s.approvalText
            if (bubble) setBubble(false)
            approvalSlot.visibility = View.VISIBLE
            approvalSlot.pivotY = 0f
            approvalSlot.scaleY = 0f
            approvalSlot.alpha = 0f
            approvalSlot.animate().scaleY(1f).alpha(1f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
        } else if (!showApproval && approvalShown) {
            approvalShown = false
            approvalSlot.visibility = View.GONE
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
                if (isLight != light) {
                    light = isLight
                    applyTheme()
                }
            } catch (_: Exception) {
            }
        }
    }
}
