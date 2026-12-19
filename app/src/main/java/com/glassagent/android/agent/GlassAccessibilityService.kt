package com.glassagent.android.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.glassagent.android.data.AppState
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class GlassAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: GlassAccessibilityService? = null

        fun isEnabled(ctx: Context): Boolean {
            val s = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?: return false
            return s.contains(ctx.packageName) && s.contains("GlassAccessibilityService")
        }
    }

    private val volumeHold = LongPressDetector(2000L)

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
        AppState.log("Agent", "Dịch vụ Trợ năng đã ngắt")
        AgentRuntime.onAccessibilityLost(applicationContext)
        return super.onUnbind(intent)
    }

    /** Giữ phím giảm âm lượng 2 giây để dừng khẩn cấp mọi thao tác. Không chặn phím khi không có tác vụ. */
    override fun onKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.keyCode != android.view.KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (!AppState.volumeStop.value || !AgentRuntime.ui.value.running) {
            volumeHold.onEvent(false, event.eventTime)
            return false
        }
        val down = event.action == android.view.KeyEvent.ACTION_DOWN
        if (volumeHold.onEvent(down, event.eventTime)) {
            AppState.log("Agent", "Dừng khẩn cấp bằng phím âm lượng")
            AgentRuntime.stop()
            return true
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

    fun currentPackage(): String? = rootInActiveWindow?.packageName?.toString()

    fun nodesNow(max: Int = 160): List<UiNode> = UiTreeParser.flatten(rootInActiveWindow, max)

    fun screenText(): String = UiTreeParser.visibleText(nodesNow())

    private suspend fun gesture(path: Path, durationMs: Long): Boolean = suspendCancellableCoroutine { cont ->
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

    suspend fun tap(x: Float, y: Float): Boolean {
        val p = Path()
        p.moveTo(x, y)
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
        val root = rootInActiveWindow
        if (root != null) {
            val target = findByBounds(root, n, 0)
            val clickable = clickableAncestor(target)
            if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        }
        return safeTap(n.cx.toFloat(), n.cy.toFloat())
    }

    private fun findByBounds(node: AccessibilityNodeInfo, n: UiNode, depth: Int): AccessibilityNodeInfo? {
        if (depth > 40) return null
        try {
            val r = android.graphics.Rect()
            node.getBoundsInScreen(r)
            if (r.left == n.left && r.top == n.top && r.right == n.right && r.bottom == n.bottom &&
                (node.viewIdResourceName ?: "") == n.resId
            ) return node
            for (i in 0 until node.childCount) {
                val c = node.getChild(i) ?: continue
                findByBounds(c, n, depth + 1)?.let { return it }
            }
        } catch (_: Exception) {
        }
        return null
    }

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val p = Path()
        p.moveTo(x1, y1)
        p.lineTo(x2, y2)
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
        val root = rootInActiveWindow ?: return false
        val list = root.findAccessibilityNodeInfosByText(text) ?: return false
        val best = list.firstOrNull { it.isVisibleToUser && (it.text?.toString() ?: "").equals(text, true) }
            ?: list.firstOrNull { it.isVisibleToUser }
        val target = clickableAncestor(best) ?: return false
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    fun clickByResId(resId: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val list = root.findAccessibilityNodeInfosByViewId(resId) ?: return false
        val best = list.firstOrNull { it.isVisibleToUser } ?: return false
        val target = clickableAncestor(best) ?: return false
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    fun inputText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        var field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (field == null) {
            val nodes = mutableListOf<AccessibilityNodeInfo>()
            collectEditable(root, nodes, 0)
            field = nodes.firstOrNull()
            field?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        if (field == null) return false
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

    suspend fun screenshot(): Bitmap? {
        if (Build.VERSION.SDK_INT < 30) return null
        return suspendCancellableCoroutine { cont ->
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
}
