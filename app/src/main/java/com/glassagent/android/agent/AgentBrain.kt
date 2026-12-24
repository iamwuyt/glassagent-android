package com.glassagent.android.agent

import com.glassagent.android.ai.AiProblem
import com.glassagent.android.ai.AllProvidersFailedException
import kotlinx.coroutines.delay

/**
 * Giữ cho một việc của Agent chạy tới cùng khi AI trục trặc:
 * - mất mạng, máy chủ bận hoặc hết lượt trong chốc lát thì chờ rồi hỏi lại, không bỏ cả việc;
 * - model đang dùng làm mãi màn hình không đổi, hoặc trả lời sai định dạng, thì lượt sau hỏi model khác.
 */
class AgentBrain(
    /** Số mili giây tới khi có model dùng được; null nếu không còn key nào. */
    private val untilFree: () -> Long?,
    /** Việc còn trong thời lượng chạy đã đặt. Lúc chờ không bị trừ vào thời lượng này. */
    private val mayWait: () -> Boolean = { true },
    /** Báo lý do và số mili giây sắp chờ; null khi chờ xong. */
    private val onWait: (AiProblem?, Long) -> Unit = { _, _ -> },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private val used = LinkedHashSet<String>()
    private var stuck = StuckDetector(MAX_SAME)
    private val acts = ArrayList<String>()
    private var same = 0

    /** Các model vừa thử mà việc chưa tiến triển. */
    val avoid: Set<String> get() = used.toSet()

    /** Cần model mạnh hơn và khác model vừa dùng. */
    val struggling: Boolean get() = same >= SWITCH_AT || repeating()

    /** Màn hình trước mỗi bước. Trả về true khi đã đổi model mà màn hình vẫn không đổi, nên dừng. */
    fun see(sig: Int): Boolean {
        val stop = stuck.offer(sig)
        same = stuck.times
        if (same <= 1 && !repeating()) used.clear()
        return stop
    }

    fun answeredBy(model: String) {
        if (model.isNotEmpty()) used.add(model)
    }

    /** Người dùng vừa nhắn thêm: việc đã khác, không tính các bước cũ là kẹt. */
    fun restart() {
        stuck = StuckDetector(MAX_SAME)
        same = 0
        acts.clear()
        used.clear()
    }

    fun did(act: String) {
        acts.add(act)
    }

    /** Đi vòng giữa hai việc (A, B, A, B). Làm mãi một việc mà màn hình vẫn đổi, như cuộn danh sách, thì không phải kẹt. */
    private fun repeating(): Boolean {
        val n = acts.size
        return n >= 4 && acts[n - 1] != acts[n - 2] && acts[n - 1] == acts[n - 3] && acts[n - 2] == acts[n - 4]
    }

    /** Lời nhắc cho model kế tiếp biết cách cũ không có tác dụng. */
    fun hint(): String = if (same < SWITCH_AT) "" else "\n\n[LƯU Ý] Màn hình không đổi sau ${same - 1} bước gần nhất, cách vừa làm không có tác dụng. Hãy chọn cách khác."

    /** Hỏi AI; lỗi tạm thời thì chờ rồi hỏi lại, tối đa ba lần. Lỗi phải do người dùng xử lý thì báo ngay. */
    suspend fun <T> patient(ask: suspend () -> T): T {
        for (wait in AiProblem.NETWORK_RETRY_SEC) {
            try {
                return ask()
            } catch (e: AllProvidersFailedException) {
                val problem = AiProblem.of(e)
                val ms = when (problem.kind) {
                    AiProblem.Kind.NETWORK, AiProblem.Kind.BUSY -> wait * 1000L
                    AiProblem.Kind.QUOTA -> untilFree()?.takeIf { it <= MAX_QUOTA_WAIT_MS }?.coerceAtLeast(MIN_QUOTA_WAIT_MS)
                    else -> null
                }
                if (ms == null || !mayWait()) throw e
                onWait(problem, ms)
                try {
                    sleep(ms)
                } finally {
                    onWait(null, 0)
                }
            }
        }
        return ask()
    }

    companion object {
        /** Màn hình giống nhau ngần này lần liên tiếp thì đổi model. */
        const val SWITCH_AT = 3

        /** Đã hỏi cả năm model mạnh mà vẫn giống nhau thì dừng. */
        const val MAX_SAME = 8
        const val MAX_QUOTA_WAIT_MS = 5 * 60_000L
        private const val MIN_QUOTA_WAIT_MS = 3_000L
    }
}
