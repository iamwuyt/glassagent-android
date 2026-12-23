package com.glassagent.android.agent.local

import android.content.Context
import com.glassagent.android.agent.RunLog
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Msg
import kotlinx.coroutines.CancellationException

/** Chạy tác vụ tại máy và ghi nhật ký. Không gọi AI, không cần mạng. */
object LocalActionExecutor {
    const val LABEL = "Cục bộ · 0 token"

    class Outcome(val text: String, val ok: Boolean, val opened: Boolean = false, val image: String? = null) {
        /** Tin trả lời trong khung chat, có nhãn cho biết không tốn token. */
        val msg: Msg get() = Msg("ai", text, sources = listOf(LABEL), imagePath = image)
    }

    /** null: máy không làm được theo cách có sẵn, hãy để AI xử lý câu này. [onAsk] được gọi khi bắt đầu chờ người dùng cho phép. */
    suspend fun run(ctx: Context, m: LocalMatch, said: String, sessionId: String, onAsk: ((String) -> Unit)? = null): Outcome? {
        val started = System.currentTimeMillis()
        val out = try {
            LocalActionRegistry.perform(m, ctx) { what ->
                !AppState.riskOrange.value || run {
                    onAsk?.invoke(what)
                    LocalAsk.allowed(ctx, what)
                }
            }.let { Outcome(it.text, true, it.opened, it.image) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: HandOver) {
            return null
        } catch (e: NeedsGrant) {
            Outcome(e.message.orEmpty(), true, opened = true)
        } catch (e: Exception) {
            if (e !is LocalError) AppState.log("Hệ thống", "${m.name}: ${e.javaClass.simpleName} ${e.message.orEmpty()}")
            Outcome((e as? LocalError)?.message ?: "Máy không cho làm việc này lúc này.", false)
        }
        RunLog.saveLocal(ctx, said, sessionId, started, "${m.name} · $LABEL", out.ok, out.text, RunLog.Tier.of(m.tier))
        return out
    }
}
