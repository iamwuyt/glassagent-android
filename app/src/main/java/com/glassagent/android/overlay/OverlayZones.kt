package com.glassagent.android.overlay

import com.glassagent.android.agent.Zone
import kotlinx.coroutines.delay

/**
 * Khung Mini-Bar trên màn hình, để Agent không chạm nhầm vào Mini-Bar và ẩn Mini-Bar khỏi ảnh chụp gửi AI.
 * MiniBarService cập nhật [miniBar] mỗi khi đổi vị trí/kích thước và gán [hider].
 */
object OverlayZones {
    @Volatile
    var miniBar: Zone? = null

    /** true = tạm ẩn Mini-Bar (không nhận chạm, trong suốt), false = hiện lại. */
    @Volatile
    var hider: ((Boolean) -> Unit)? = null

    /** Chạy [block] khi Mini-Bar đang tạm ẩn. */
    suspend fun <T> withHidden(block: suspend () -> T): T {
        val h = hider ?: return block()
        return try {
            h(true)
            delay(90)
            block()
        } finally {
            h(false)
        }
    }
}
