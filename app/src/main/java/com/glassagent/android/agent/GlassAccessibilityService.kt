package com.glassagent.android.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import com.glassagent.android.assist.Assistant
import com.glassagent.android.data.AppState
import com.glassagent.android.overlay.AppForeground
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

open class GlassAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: GlassAccessibilityService? = null

        fun isEnabled(ctx: Context): Boolean {
            val s = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?: return false
            return s.contains(ctx.packageName) && s.contains("GlassAccessibilityService")
        }
    }

    private val main = Handler(Looper.getMainLooper())

    // Android chỉ gửi cho Trợ năng 1 sự kiện nhấn và 1 sự kiện nhả (không có sự kiện lặp), nên phải tự hẹn giờ khi giữ phím.
    private val holdToStop = Runnable {
        if (AppState.volumeStop.value && AgentRuntime.ui.value.running) {
            AppState.log("Agent", "Dừng khẩn cấp bằng phím âm lượng")
            AgentRuntime.stop()
        }
    }
    private var volumeBefore = -1
    private var assistFired = false
    private val holdToAssist = Runnable {
        if (Assistant.locked(this) || audio().mode != AudioManager.MODE_NORMAL) return@Runnable
        assistFired = true
        restoreVolume()
        Assistant.open(this)
    }

    private fun audio() = getSystemService(Context.AUDIO_SERVICE) as AudioManager

    /** Giữ phím làm âm lượng nhạc tăng dần: trả về mức trước khi giữ. */
    private fun restoreVolume() {
        try {
            if (volumeBefore >= 0) audio().setStreamVolume(AudioManager.STREAM_MUSIC, volumeBefore, 0)
        } catch (_: Exception) {
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        AppState.log("Agent", "Dịch vụ Trợ năng đã kết nối")
        AppState.onMain { AppState.permTick++ }
        // Bị tắt giữa chừng rồi được bật lại: chạy tiếp đúng bước đã lưu.
        AgentRuntime.resumeFromCheckpoint(applicationContext)
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        main.removeCallbacks(holdToStop)
        main.removeCallbacks(holdToAssist)
        AppState.log("Agent", "Dịch vụ Trợ năng đã ngắt")
        AgentRuntime.onAccessibilityLost(applicationContext)
        AppState.onMain { AppState.permTick++ }
        return super.onUnbind(intent)
    }

    /**
     * Giữ phím giảm âm lượng 2 giây: dừng khẩn cấp. Giữ phím tăng âm lượng 0,8 giây: gọi trợ lý giọng nói.
     * Không bao giờ chặn phím, nên bấm ngắn vẫn chỉnh âm lượng (và chụp ảnh) như bình thường.
     */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                main.removeCallbacks(holdToStop)
                if (down) main.postDelayed(holdToStop, 2000L)
            }
            KeyEvent.KEYCODE_VOLUME_UP -> {
                main.removeCallbacks(holdToAssist)
                if (down && AppState.assistVolume.value) {
                    assistFired = false
                    volumeBefore = audio().getStreamVolume(AudioManager.STREAM_MUSIC)
                    main.postDelayed(holdToAssist, 800L)
                } else if (!down && assistFired) {
                    assistFired = false
                    main.postDelayed({ restoreVolume() }, 80L)
                }
            }
        }
        return false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    /** Kích thước thật của màn hình (gồm cả thanh trạng thái và thanh điều hướng), cùng hệ tọa độ với cử chỉ. */
    fun displaySize(): Pair<Int, Int> = ScreenMetrics.real(this)

    fun zones(): List<Zone> {
        val (w, h) = displaySize()
        return TapZones.systemZones(w, h, ScreenMetrics.statusBar(this), ScreenMetrics.navBar(this))
    }

    /**
     * Cửa sổ Agent đọc và thao tác. Lớp nổi của GlassAgent (Mini-Bar, khung trợ lý) có lúc đang được chọn, ví dụ khi
     * nhận bàn phím; khi đó lấy ứng dụng nằm ngay bên dưới.
     */
    private fun screenRoot(): AccessibilityNodeInfo? {
        val top = rootInActiveWindow
        if (top?.packageName?.toString() != packageName || AppForeground.inApp.value) return top
        return windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.sortedByDescending { it.layer }
            .firstNotNullOfOrNull { w -> w.root?.takeIf { it.packageName?.toString() != packageName } } ?: top
    }

    fun currentPackage(): String? = screenRoot()?.packageName?.toString()

    fun nodesNow(): List<UiNode> = UiTreeParser.flatten(screenRoot())

    fun screenText(): String = UiTreeParser.visibleText(nodesNow())

    /** Hệ thống có lúc không báo lại kết quả cử chỉ; quá giờ thì coi như hỏng để Agent không đứng chờ mãi. */
    private suspend fun gesture(path: Path, durationMs: Long): Boolean = withTimeoutOrNull(durationMs + 3000L) { dispatch(path, durationMs) } ?: false

    private suspend fun dispatch(path: Path, durationMs: Long): Boolean = suspendCancellableCoroutine { cont ->
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs.coerceAtLeast(1L)))
            .build()
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (cont.isActive) cont.resume(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (cont.isActive) cont.resume(false)
            }
        }, null)
        if (!ok && cont.isActive) cont.resume(false)
    }

    /** Điểm nằm ngoài màn hình (chạm sát mép cộng độ lệch tự nhiên) làm Android báo lỗi, nên kéo vào trong. */
    private fun inside(x: Float, y: Float): Pair<Float, Float> {
        val (w, h) = displaySize()
        return x.coerceIn(0f, (w - 1).coerceAtLeast(0).toFloat()) to y.coerceIn(0f, (h - 1).coerceAtLeast(0).toFloat())
    }

    suspend fun tap(x: Float, y: Float): Boolean {
        val (px, py) = inside(x, y)
        val p = Path()
        p.moveTo(px, py)
        return gesture(p, 60)
    }

    /**
     * Chạm có kiểm tra vùng cấm: không chạm thanh trạng thái/thanh điều hướng (trừ khi [allowSystem] — điểm do chính
     * người dùng ghi, ví dụ game toàn màn hình); nếu điểm chạm nằm dưới Mini-Bar
     * thì tạm ẩn Mini-Bar để cú chạm rơi đúng vào ứng dụng bên dưới.
     */
    suspend fun safeTap(x: Float, y: Float, allowSystem: Boolean = false): Boolean {
        val z = if (allowSystem) null else TapZones.hit(zones(), x, y)
        if (z != null) {
            AppState.log("Agent", "Bỏ qua chạm vào vùng cấm: " + z.name)
            return false
        }
        val mb = com.glassagent.android.overlay.OverlayZones.miniBar
        return if (mb != null && mb.contains(x, y)) {
            com.glassagent.android.overlay.OverlayZones.withHidden { tap(x, y) }
        } else tap(x, y)
    }

    /** Bấm đúng phần tử đã tìm thấy: dùng thao tác Trợ năng (không cần tọa độ), không được thì chạm vào tâm. */
    suspend fun clickNode(n: UiNode): Boolean {
        val root = screenRoot()
        if (root != null) {
            val target = findByBounds(root, n)
            val clickable = clickableAncestor(target)
            if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        }
        return safeTap(n.cx.toFloat(), n.cy.toFloat())
    }

    private fun findByBounds(root: AccessibilityNodeInfo, n: UiNode): AccessibilityNodeInfo? {
        val stack = arrayListOf(root)
        val r = android.graphics.Rect()
        var visits = 0
        while (stack.isNotEmpty() && visits < UiTreeParser.MAX_VISITS) {
            val node = stack.removeAt(stack.size - 1)
            visits++
            try {
                node.getBoundsInScreen(r)
                if (r.left == n.left && r.top == n.top && r.right == n.right && r.bottom == n.bottom &&
                    (node.viewIdResourceName ?: "") == n.resId
                ) return node
                for (i in node.childCount - 1 downTo 0) node.getChild(i)?.let { stack.add(it) }
            } catch (_: Exception) {
            }
        }
        return null
    }

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val (ax, ay) = inside(x1, y1)
        val (bx, by) = inside(x2, y2)
        val p = Path()
        p.moveTo(ax, ay)
        p.lineTo(bx, by)
        return gesture(p, durationMs)
    }

    private fun clickableAncestor(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var cur = n
        var guard = 0
        while (cur != null && guard < 8) {
            if (cur.isClickable) return cur
            cur = cur.parent
            guard++
        }
        return null
    }

    fun clickByText(text: String): Boolean {
        val root = screenRoot() ?: return false
        val list = root.findAccessibilityNodeInfosByText(text) ?: return false
        val best = list.firstOrNull { it.isVisibleToUser && (it.text?.toString() ?: "").equals(text, true) }
            ?: list.firstOrNull { it.isVisibleToUser }
        val target = clickableAncestor(best) ?: return false
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    fun clickByResId(resId: String): Boolean {
        val root = screenRoot() ?: return false
        val list = root.findAccessibilityNodeInfosByViewId(resId) ?: return false
        val best = list.firstOrNull { it.isVisibleToUser } ?: return false
        val target = clickableAncestor(best) ?: return false
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    /** Ô sẽ nhận chữ: ô [into] nếu còn trên màn hình, rồi tới ô đang chọn, rồi tới ô nhập đầu tiên. */
    private fun fieldFor(into: UiNode?): AccessibilityNodeInfo? {
        val root = screenRoot() ?: return null
        into?.let { n -> findByBounds(root, n)?.takeIf { it.isEditable }?.let { return it } }
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { return it }
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        collectEditable(root, nodes, 0)
        return nodes.firstOrNull()
    }

    /** Ô sẽ nhận chữ là ô mật khẩu. */
    fun asksPassword(into: UiNode? = null): Boolean = fieldFor(into)?.isPassword == true

    /** Phần tử của ô sẽ nhận chữ, để nhớ lại cho lần chạy sau. */
    fun fieldNode(into: UiNode? = null): UiNode? = fieldFor(into)?.let { UiTreeParser.one(it) }

    fun inputText(text: String, into: UiNode? = null): Boolean {
        val field = fieldFor(into) ?: return false
        if (!field.isFocused) field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun collectEditable(n: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>, depth: Int) {
        if (depth > 30 || out.size > 3) return
        if (n.isEditable) out.add(n)
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            collectEditable(c, out, depth + 1)
        }
    }

    fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    fun home(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    fun openNotifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)

    fun openQuickSettings(): Boolean = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)

    suspend fun screenshot(): Bitmap? {
        if (Build.VERSION.SDK_INT < 30) return null
        return withTimeoutOrNull(5000L) { capture() }
    }

    @RequiresApi(30)
    private suspend fun capture(): Bitmap? = suspendCancellableCoroutine { cont ->
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val hb = screenshot.hardwareBuffer
                    val bmp = Bitmap.wrapHardwareBuffer(hb, screenshot.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    hb.close()
                    if (cont.isActive) cont.resume(bmp)
                }

                override fun onFailure(errorCode: Int) {
                    if (cont.isActive) cont.resume(null)
                }
            })
        } catch (e: Exception) {
            if (cont.isActive) cont.resume(null)
        }
    }
}
