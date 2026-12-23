package com.glassagent.android.agent.local

import android.content.Context
import android.content.Intent
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.data.AppState
import java.time.LocalDateTime

/** Kết quả một tác vụ. [opened]: đã mở màn hình khác, khung trợ lý nên đóng lại cho người dùng thấy. */
class LocalReply(val text: String, val opened: Boolean = false)

/** Lý do không làm được, viết cho người dùng đọc. */
class LocalError(message: String) : Exception(message)

/** Máy này không có sẵn thứ được nhắc tới (ví dụ ứng dụng lạ): để AI hiểu lại câu nói. */
class HandOver : Exception()

typealias LocalHandler = suspend (LocalMatch, Context) -> LocalReply

/**
 * Bảng đăng ký các tác vụ chạy ngay trên máy, 0 token AI. Thêm tác vụ: thêm luật vào local-actions/rules.json rồi thêm hàm vào tệp
 * của nhóm tương ứng; LocalActionsTest báo thiếu nếu quên một trong hai.
 */
object LocalActionRegistry {
    val handlers: Map<String, LocalHandler> = LinkedHashMap<String, LocalHandler>().apply {
        for (group in listOf(systemActions, clockActions, placeActions, toolActions)) {
            for ((id, handler) in group) require(put(id, handler) == null) { "Tác vụ $id đăng ký hai lần" }
        }
    }

    val router: LocalActionRouter by lazy { LocalActionRouter(AppState.app.assets.open("rules.json").bufferedReader().use { it.readText() }) }

    /** Dựng sẵn bộ luật để câu lệnh đầu tiên không bị khựng. */
    fun warmUp() {
        Thread {
            router.match("tắt tiếng")
            router.match("tat tieng")
        }.start()
    }
}

/** Mở màn hình khác. Dùng dịch vụ Trợ năng khi có, vì Android chặn ứng dụng nền tự mở cửa sổ. */
internal fun open(ctx: Context, vararg intents: Intent): Boolean {
    val from: Context = GlassAccessibilityService.instance ?: ctx
    return intents.any {
        try {
            from.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Exception) {
            false
        }
    }
}

internal fun now(): LocalDateTime = LocalDateTime.now()
