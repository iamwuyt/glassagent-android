package com.glassagent.android.agent

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PointF
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.glassagent.android.data.AppState
import com.glassagent.android.data.SkillStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.hypot

/**
 * Lớp phủ trong suốt ghi lại CHẤM và VUỐT kèm độ trễ thực tế. Mỗi thao tác được phát lại
 * xuống ứng dụng bên dưới để luồng làm việc vẫn tiếp tục như bình thường.
 */
class GestureRecorder(
    private val ctx: Context,
    private val wm: WindowManager,
    private val onCount: (Int, Int) -> Unit,
) {
    val steps = ArrayList<SkillStep>()
    private var dots = 0
    private var swipes = 0
    private var view: RecView? = null
    private var params: WindowManager.LayoutParams? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var lastEnd = 0L

    /** Phát lại lần lượt từng thao tác, đúng thứ tự người dùng đã chạm. */
    private val turn = Mutex()

    /** Điểm đang phát lại. Chạm đúng điểm này mà rơi vào lớp phủ là của chính cú phát lại, không phải của người dùng. */
    private var replaying: PointF? = null
    private var hitSelf = false

    /** Ứng dụng đích (gói đầu tiên không phải GlassAgent) để phục hồi bằng cách mở lại app. */
    var appPackage: String = ""
        private set

    private class Dot(val x: Float, val y: Float, val t: Long, val swipe: Boolean)

    private inner class RecView(c: Context) : View(c) {
        val marks = ArrayList<Dot>()
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var downX = 0f
        private var downY = 0f
        private var downT = 0L

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            replaying?.let {
                if (hypot(e.rawX - it.x, e.rawY - it.y) < 3f) hitSelf = true
                return true
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    downT = System.currentTimeMillis()
                }
                MotionEvent.ACTION_CANCEL -> downT = 0L
                MotionEvent.ACTION_UP -> if (downT > 0) handleUp(downX, downY, e.rawX, e.rawY, downT)
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            val now = System.currentTimeMillis()
            marks.removeAll { now - it.t > 900 }
            for (m in marks) {
                val a = 1f - (now - m.t) / 900f
                p.style = Paint.Style.STROKE
                p.strokeWidth = 5f
                p.color = Color.argb((a * 255).toInt(), 56, 189, 248)
                canvas.drawCircle(m.x, m.y, 26f + (1f - a) * 40f, p)
            }
            if (marks.isNotEmpty()) postInvalidateOnAnimation()
        }
    }

    fun start() {
        val v = RecView(ctx)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        v.setBackgroundColor(Color.argb(10, 56, 189, 248))
        view = v
        params = lp
        lastEnd = System.currentTimeMillis()
        wm.addView(v, lp)
    }

    fun stop(): List<SkillStep> {
        try {
            view?.let { wm.removeView(it) }
        } catch (_: Exception) {
        }
        view = null
        scope.cancel()
        return steps.toList()
    }

    private fun handleUp(x0: Float, y0: Float, x1: Float, y1: Float, t0: Long) {
        val now = System.currentTimeMillis()
        val isSwipe = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()) > 40.0
        val dur = (now - t0).coerceIn(60L, 2000L)
        val gap = ((t0 - lastEnd) / 1000.0).coerceIn(0.3, 6.0)
        lastEnd = now
        view?.marks?.add(Dot(x1, y1, now, isSwipe))
        view?.postInvalidateOnAnimation()
        val svc = GlassAccessibilityService.instance ?: return
        scope.launch {
            turn.withLock {
                // Đọc tên nút và chụp ảnh neo TRƯỚC khi phát lại, vì chạm xong màn hình có thể đã khác. Đọc ngoài luồng giao diện để không khựng.
                val pkg = withContext(Dispatchers.Default) { svc.currentPackage() }.orEmpty()
                // Chạm vào chính GlassAgent (chưa kịp chuyển app) thì chỉ cho đi qua, không ghi.
                if (pkg != ctx.packageName) record(svc, pkg, isSwipe, x0, y0, x1, y1, dur, gap)
                replay(svc, isSwipe, x0, y0, x1, y1, dur)
            }
        }
    }

    private suspend fun record(svc: GlassAccessibilityService, pkg: String, isSwipe: Boolean, x0: Float, y0: Float, x1: Float, y1: Float, dur: Long, gap: Double) {
        if (appPackage.isEmpty() && !pkg.startsWith("com.android.systemui")) appPackage = pkg
        val (w, h) = ScreenMetrics.real(ctx)
        val order = steps.size + 1
        val dMin = Math.round(gap * 0.8 * 10) / 10.0
        val dMax = Math.round(gap * 1.2 * 10) / 10.0
        if (isSwipe) {
            swipes++
            steps.add(
                SkillStep(
                    order, "swipe", fromX = (x0 / w).toDouble(), fromY = (y0 / h).toDouble(),
                    toX = (x1 / w).toDouble(), toY = (y1 / h).toDouble(), durationMs = dur.toInt(),
                    delayMin = dMin, delayMax = dMax,
                )
            )
        } else {
            val label = withContext(Dispatchers.Default) { UiTreeParser.nodeAt(svc.nodesNow(), x0.toInt(), y0.toInt()) }
            val anchor = if (Build.VERSION.SDK_INT >= 30 && AppState.imageAnchor.value) anchorAt(svc, x0, y0) else ""
            dots++
            steps.add(
                SkillStep(
                    order, "tap", xRatio = (x0 / w).toDouble(), yRatio = (y0 / h).toDouble(),
                    targetText = label?.label ?: "", resourceId = label?.resId ?: "", anchor = anchor,
                    delayMin = dMin, delayMax = dMax,
                )
            )
        }
        onCount(dots, swipes)
    }

    /** Ảnh nhỏ quanh điểm chạm, để lúc chạy tìm lại đúng nút dù bố cục xê dịch. */
    private suspend fun anchorAt(svc: GlassAccessibilityService, x: Float, y: Float): String = try {
        val shot = withTimeoutOrNull(1500L) { svc.screenshot() }
        if (shot == null) "" else withContext(Dispatchers.Default) { AnchorImage.capture(shot, x, y) }.orEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ""
    }

    /**
     * Phát lại thao tác xuống ứng dụng bên dưới bằng cách tạm cho lớp phủ không nhận chạm.
     * Từ Android 12, chạm đi qua lớp phủ của app khác bị hệ thống chặn, trừ khi lớp đó trong suốt hẳn, nên phải hạ cả alpha.
     */
    private suspend fun replay(svc: GlassAccessibilityService, swipe: Boolean, x0: Float, y0: Float, x1: Float, y1: Float, dur: Long) {
        try {
            replaying = PointF(x0, y0)
            var wait = 90L // cửa sổ cần vài khung hình mới thật sự cho chạm đi qua
            do {
                hitSelf = false
                through(true)
                delay(wait)
                if (swipe) svc.swipe(x0, y0, x1, y1, dur) else svc.tap(x0, y0)
                wait *= 3
            } while (hitSelf && wait < 1000L)
        } finally {
            through(false)
            replaying = null
            lastEnd = System.currentTimeMillis()
        }
    }

    private fun through(on: Boolean) {
        val v = view ?: return
        val lp = params ?: return
        lp.alpha = if (on) 0f else 1f
        lp.flags = if (on) lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        else lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        try {
            wm.updateViewLayout(v, lp)
        } catch (_: Exception) {
        }
    }
}
