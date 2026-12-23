package com.glassagent.android.ui.components

import android.view.HapticFeedbackConstants
import android.view.View
import com.glassagent.android.data.AppState

/** Rung phản hồi khi bấm nút quan trọng. Theo cài đặt rung khi chạm của máy, nên máy đã tắt rung thì không rung. */
object Touch {
    fun buzz(view: View) {
        view.performHapticFeedback(if (AppState.softTouch.value) HapticFeedbackConstants.CLOCK_TICK else HapticFeedbackConstants.VIRTUAL_KEY)
    }
}
