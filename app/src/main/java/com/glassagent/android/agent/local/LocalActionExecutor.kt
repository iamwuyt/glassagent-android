package com.glassagent.android.agent.local

import android.content.Context
import com.glassagent.android.agent.RunLog
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Msg
import kotlinx.coroutines.CancellationException

/** Chạy tác vụ tại máy và ghi nhật ký. Không gọi AI, không cần mạng. */
object LocalActionExecutor {
    const val LABEL = "Cục bộ · 0 token"

    class Outcome(val text: String, val ok: Boolean, val opened: Boolean = false) {
        /** Tin trả lời trong khung chat, có nhãn cho biết không tốn token. */
        val msg: Msg get() = Msg("ai", text, sources = listOf(LABEL))
    }

    /** null: máy không làm được theo cách có sẵn, hãy để AI xử lý câu này. */
    suspend fun run(ctx: Context, m: LocalMatch, said: String, sessionId: String): Outcome? {
        val started = System.currentTimeMillis()
        val out = try {
            LocalActionRegistry.handlers.getValue(m.id)(m, ctx).let { Outcome(it.text, true, it.opened) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: HandOver) {
            return null
        } catch (e: Exception) {
            if (e !is LocalError) AppState.log("Hệ thống", "${m.name}: ${e.message}")
            Outcome((e as? LocalError)?.message ?: "Máy không cho làm việc này lúc này.", false)
        }
        RunLog.saveLocal(ctx, said, sessionId, started, "${m.name} · $LABEL", out.ok, out.text, RunLog.Tier.of(m.tier))
        return out
    }
}
