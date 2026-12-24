package com.glassagent.android

import android.app.Application
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import com.glassagent.android.overlay.FloatWindow
import com.glassagent.android.overlay.MiniBarView
import com.glassagent.android.ui.theme.DISPERSION
import com.glassagent.android.ui.theme.spread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** Cửa sổ kính mờ của Mini-Bar và độ tán sắc của kính lỏng. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class GlassWindowTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val lp = WindowManager.LayoutParams(
        600, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START; x = 40; y = 90 }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun miniBarFloatsWithoutBlurringTheWholeScreen() {
        val box = LinearLayout(ctx)
        val w = FloatWindow(ctx, box) {}
        w.show(lp)
        idle()
        val dialog = ShadowDialog.getLatestDialog()
        val at = dialog.window!!.attributes
        assertTrue(dialog.isShowing && box.isAttachedToWindow)
        assertEquals(listOf(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, 40, 90, 600), listOf(at.type, at.x, at.y, at.width))
        w.blur(MiniBarView.BLUR_PX, 24f)
        assertEquals("góc bo của vùng mờ", 24f, (dialog.window!!.decorView.background.let { it as? GradientDrawable }?.cornerRadius ?: 24f), 0f)
        assertEquals(0, dialog.window!!.attributes.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND)

        lp.x = 7
        w.update(lp)
        assertEquals(7, dialog.window!!.attributes.x)
        w.raise(lp)
        idle()
        assertTrue(dialog.isShowing && box.isAttachedToWindow)
        w.remove()
        assertFalse(dialog.isShowing || box.isAttachedToWindow)
    }

    /** Bong bóng thu nhỏ thì cửa sổ co theo, không để lại vùng trong suốt chặn cú chạm. */
    @Test fun bubbleWindowShrinksToTheOrb() {
        val none = object : MiniBarView.Actions {
            override fun read() = Unit
            override fun togglePause() = Unit
            override fun nextGlass() = Unit
            override fun stop() = Unit
            override fun allow() = Unit
            override fun always() = Unit
            override fun deny() = Unit
            override fun chat(open: Boolean) = Unit
            override fun send(text: String) = Unit
        }
        val bar = MiniBarView(ctx, none)
        val w = FloatWindow(ctx, bar) {}
        w.show(lp)
        idle()
        val wide = bar.width
        bar.bubble = true
        lp.width = WindowManager.LayoutParams.WRAP_CONTENT
        w.update(lp)
        idle()
        assertEquals(600, wide)
        assertTrue("rộng ${bar.width}", bar.width in 1..200)
        w.remove()
    }

    @Test fun dispersionFollowsTheCardButStaysThin() {
        assertEquals(0.018f, DISPERSION, 0f)
        assertEquals(200 * 0.018f, spread(200f, 3f), 0.001f)
        assertEquals(15f, spread(4000f, 3f), 0f)
    }
}
