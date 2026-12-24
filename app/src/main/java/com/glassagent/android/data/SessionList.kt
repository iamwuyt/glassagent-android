package com.glassagent.android.data

import com.glassagent.android.agent.RiskGuard
import com.glassagent.android.ai.AiProblem

/** Trạng thái của một phiên trong danh sách. [ask] = đang chờ người dùng, luôn xếp lên đầu. */
data class SessionStatus(val text: String, val tone: Tone) {
    enum class Tone { ASK, LIVE, PAUSE, BAD, DONE }

    val ask: Boolean get() = tone == Tone.ASK

    /** Việc cần người dùng để mắt thì ghi thành chữ, còn lại chỉ hiện chấm màu. */
    val needsWords: Boolean get() = tone == Tone.ASK || tone == Tone.BAD || tone == Tone.PAUSE
}

/** Lọc và sắp xếp danh sách phiên. Hàm thuần, có kiểm thử. */
object SessionList {
    fun shown(all: List<Session>, query: String, mode: String?, status: (String) -> SessionStatus?): List<Session> {
        val words = RiskGuard.normalize(query).split(" ").filter { it.isNotEmpty() }
        return all
            .filter { mode == null || it.mode == mode }
            .filter { s ->
                words.isEmpty() || RiskGuard.normalize(s.title + " " + s.messages.joinToString(" ") { it.text }).let { text -> words.all { it in text } }
            }
            .sortedWith(
                compareByDescending<Session> { status(it.id)?.ask == true }.thenByDescending { it.pinned }.thenByDescending { it.updatedAt },
            )
    }

    fun ago(then: Long, now: Long): String {
        val min = (now - then).coerceAtLeast(0) / 60_000
        return when {
            min < 1 -> "Mới đây"
            min < 60 -> "$min phút"
            min < 1440 -> "${min / 60} giờ"
            min < 2880 -> "Hôm qua"
            else -> "${min / 1440} ngày"
        }
    }
}

/** Lỗi nguồn AI của một phiên và cách làm lại việc đang dở. */
data class PendingProblem(
    val problem: AiProblem,
    /** Chữ trên nút làm lại. */
    val again: String = "Gửi lại",
    val retry: (() -> Unit)? = null,
    /** Lúc tự thử lại khi mất mạng; 0 = không tự thử. */
    val autoAt: Long = 0,
)
