package com.glassagent.android.agent

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.glassagent.android.data.SkillStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    downT = System.currentTimeMillis()
                }
                MotionEvent.ACTION_UP -> handleUp(downX, downY, e.rawX, e.rawY, downT)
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
                p.color = Color.argb((a * 255).toInt(), 249, 115, 22)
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
        v.setBackgroundColor(Color.argb(10, 249, 115, 22))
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
        val svc = GlassAccessibilityService.instance
        val (rw, rh) = ScreenMetrics.real(ctx)
        val w = rw.toFloat()
        val h = rh.toFloat()
        if (appPackage.isEmpty()) {
            val pkg = svc?.currentPackage() ?: ""
            if (pkg.isNotEmpty() && pkg != ctx.packageName && !pkg.startsWith("com.android.systemui")) appPackage = pkg
        }
        val now = System.currentTimeMillis()
        val dist = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble())
        val dur = (now - t0).coerceIn(60L, 2000L)
        val gap = ((t0 - lastEnd) / 1000.0).coerceIn(0.3, 6.0)
        val isSwipe = dist > 40.0
        val label = svc?.let { UiTreeParser.nodeAt(it.nodesNow(), x0.toInt(), y0.toInt()) }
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
            dots++
            steps.add(
                SkillStep(
                    order, "tap", xRatio = (x0 / w).toDouble(), yRatio = (y0 / h).toDouble(),
                    targetText = label?.label ?: "", resourceId = label?.resId ?: "",
                    delayMin = dMin, delayMax = dMax,
                )
            )
        }
        onCount(dots, swipes)
        view?.marks?.add(Dot(x1, y1, now, isSwipe))
        view?.postInvalidateOnAnimation()
        lastEnd = now
        val idx = steps.size - 1
        val wantAnchor = !isSwipe && svc != null && android.os.Build.VERSION.SDK_INT >= 30 &&
            com.glassagent.android.data.AppState.imageAnchor.value
        if (wantAnchor && svc != null) {
            // Chụp ảnh neo quanh điểm chạm TRƯỚC khi phát lại, để lúc chạy tìm lại đúng nút dù bố cục xê dịch.
            scope.launch {
                try {
                    val shot = svc.screenshot()
                    val a = if (shot != null) kotlinx.coroutines.withContext(Dispatchers.Default) { AnchorImage.capture(shot, x0, y0) } else null
                    if (a != null && idx in steps.indices) steps[idx] = steps[idx].copy(anchor = a)
                } catch (_: Exception) {
                }
                replay(svc, false, x0, y0, x1, y1, dur)
            }
        } else replay(svc, isSwipe, x0, y0, x1, y1, dur)
    }

    /** Phát lại thao tác xuống ứng dụng bên dưới bằng cách tạm cho lớp phủ không nhận chạm. */
    private fun replay(svc: GlassAccessibilityService?, swipe: Boolean, x0: Float, y0: Float, x1: Float, y1: Float, dur: Long) {
        if (svc == null) return
        val v = view ?: return
        val lp = params ?: return
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try {
            wm.updateViewLayout(v, lp)
        } catch (_: Exception) {
        }
        scope.launch {
            if (swipe) svc.swipe(x0, y0, x1, y1, dur) else svc.tap(x0, y0)
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            try {
                wm.updateViewLayout(v, lp)
            } catch (_: Exception) {
            }
            lastEnd = System.currentTimeMillis()
        }
    }
}
