package com.glassagent.android.overlay

import kotlinx.coroutines.flow.MutableStateFlow

/** GlassAgent đang mở trên màn hình hay không. Mini-Bar dựa vào đây để thu gọn, không đè lên khung chat. */
object AppForeground {
    val inApp = MutableStateFlow(false)

    /** Đưa GlassAgent xuống nền để lộ ứng dụng phía sau; null khi màn hình chính chưa mở. */
    var leave: (() -> Unit)? = null
}
