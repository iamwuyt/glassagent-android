package com.glassagent.android.agent

import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager

/** Kích thước màn hình thật (cùng hệ tọa độ với cử chỉ Trợ năng và rawX/rawY khi ghi). */
object ScreenMetrics {
    @Suppress("DEPRECATION")
    fun real(ctx: Context): Pair<Int, Int> {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val m = DisplayMetrics()
            wm.defaultDisplay.getRealMetrics(m)
            m.widthPixels to m.heightPixels
        }
    }

    private fun dimen(ctx: Context, name: String): Int {
        val id = ctx.resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) ctx.resources.getDimensionPixelSize(id) else 0
    }

    fun statusBar(ctx: Context): Int = dimen(ctx, "status_bar_height")

    /** Chiều cao thanh điều hướng; 0 khi máy dùng cử chỉ vuốt (thanh rất mỏng vẫn cho chạm sát đáy). */
    fun navBar(ctx: Context): Int {
        val mode = ctx.resources.getIdentifier("config_navBarInteractionMode", "integer", "android")
        if (mode > 0 && ctx.resources.getInteger(mode) == 2) return 0
        return dimen(ctx, "navigation_bar_height")
    }
}
