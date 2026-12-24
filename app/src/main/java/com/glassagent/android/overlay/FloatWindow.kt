package com.glassagent.android.overlay

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import com.glassagent.android.R
import com.glassagent.android.data.AppState
import java.util.function.Consumer

/**
 * Cửa sổ nổi chứa [view], làm mờ được phần app khác nằm ngay sau nó.
 *
 * Kính mờ cần Android 12 và chỉ có ở cửa sổ có Window, nên từ Android 12 dùng Dialog, bản cũ hơn thêm thẳng view.
 * Không dùng FLAG_BLUR_BEHIND cho Mini-Bar: cờ đó làm mờ cả màn hình, người dùng và Agent sẽ không đọc được app đang mở.
 */
class FloatWindow(private val ctx: Context, private val view: View, private val onOutside: () -> Unit = {}, private val onBlur: () -> Unit) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var dialog: Dialog? = null
    private var radius = 0
    private var listener: Consumer<Boolean>? = null

    /** Máy có hỗ trợ và không bị tắt vì Tiết kiệm pin. */
    var canBlur = false
        private set

    fun show(lp: WindowManager.LayoutParams) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val d = Dialog(ctx, R.style.Theme_GlassAgent_Float)
                d.setCancelable(false)
                d.setContentView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                d.window!!.attributes = lp
                d.window!!.decorView.hearOutside()
                d.show()
                dialog = d
                watchBlur()
                return
            } catch (e: Exception) {
                AppState.log("Hệ thống", "Mini-Bar không dùng được kính mờ: ${e.message?.take(120)}")
                (view.parent as? ViewGroup)?.removeView(view)
            }
        }
        view.hearOutside()
        wm.addView(view, lp)
    }

    /** Chỉ có khi cửa sổ mang FLAG_WATCH_OUTSIDE_TOUCH. */
    private fun View.hearOutside() = setOnTouchListener { _, e -> (e.actionMasked == MotionEvent.ACTION_OUTSIDE).also { if (it) onOutside() } }

    fun update(lp: WindowManager.LayoutParams) {
        val d = dialog
        if (d != null) d.window?.attributes = lp else wm.updateViewLayout(view, lp)
    }

    /** Đưa lên trên các cửa sổ nổi khác. */
    fun raise(lp: WindowManager.LayoutParams) {
        val d = dialog
        if (d != null) {
            d.dismiss()
            d.window?.attributes = lp
            d.show()
        } else {
            wm.removeView(view)
            wm.addView(view, lp)
        }
    }

    /** Độ mờ và góc bo tính theo px; [px] bằng 0 là tắt. */
    fun blur(px: Int, corner: Float) {
        val w = dialog?.window ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || px == radius) return
        radius = px
        // Vùng mờ lấy góc bo từ hình nền của cửa sổ, nên hình nền trong suốt vẫn phải có đúng góc bo của thẻ.
        w.setBackgroundDrawable(GradientDrawable().apply { setColor(Color.TRANSPARENT); cornerRadius = corner })
        w.setBackgroundBlurRadius(px)
    }

    fun remove() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) listener?.let { wm.removeCrossWindowBlurEnabledListener(it) }
        listener = null
        val d = dialog
        dialog = null
        if (d != null) d.dismiss() else wm.removeView(view)
    }

    private fun watchBlur() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        canBlur = wm.isCrossWindowBlurEnabled
        val hear = Consumer<Boolean> { on ->
            if (canBlur != on) {
                canBlur = on
                onBlur()
            }
        }
        listener = hear
        wm.addCrossWindowBlurEnabledListener(ctx.mainExecutor, hear)
    }
}
