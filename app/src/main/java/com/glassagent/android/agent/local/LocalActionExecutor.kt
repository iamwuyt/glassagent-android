package com.glassagent.android.agent.local

import android.content.Context
import com.glassagent.android.agent.RunLog
import com.glassagent.android.data.AppState
import com.glassagent.android.data.Msg
import kotlinx.coroutines.CancellationException

/** Chạy tác vụ tại máy và ghi nhật ký. Không gọi AI, không cần mạng. */
object LocalActionExecutor {
    const val LABEL = "Cục bộ · 0 token"

    class Outcome(val text: String, val ok: Boolean, val opened: Boolean = false, val image: String? = null, val stopped: Boolean = false) {
        /** Tin trả lời trong khung chat, có nhãn cho biết không tốn token. */
        val msg: Msg get() = Msg("ai", text, sources = listOf(LABEL), imagePath = image)
    }

    /** Điều làm tiếp sau khi hiểu một câu. */
    sealed interface Decision {
        class Run(val m: LocalMatch) : Decision
        object ToAi : Decision

        /** Người dùng bấm Hủy, hoặc không trả lời. */
        class Stop(val out: Outcome) : Decision
    }

    /** Lumi hỏi lại khi câu dễ nhầm (theo cài đặt), rồi mới quyết định chạy lệnh nào. */
    suspend fun decide(ctx: Context, g: LocalGuess, said: String, sessionId: String, onAsk: ((String) -> Unit)? = null): Decision {
        if (!g.mustAsk(AppState.localConfirm.value, AppState.riskOrange.value)) {
            if (g.learned) AppState.habits.used(said)
            return Decision.Run(g.best)
        }
        val q = Question(LocalGuesser.question(g.best), g.others.map { LocalGuesser.label(it) })
        onAsk?.invoke(q.text)
        return when (val choice = LocalAsk.ask(ctx, q)) {
            Choice.RUN -> {
                // Câu rõ ràng mà bấm "Chạy ngay" thì không có gì để học.
                if (g.learned || g.mustAsk(LocalGuess.AUTO)) learn(said, g.best, sessionId)
                Decision.Run(g.best)
            }
            Choice.OTHER_1, Choice.OTHER_2 -> g.others[choice.ordinal - Choice.OTHER_1.ordinal].let {
                learn(said, it, sessionId)
                Decision.Run(it)
            }
            Choice.AI -> {
                learn(said, null, sessionId)
                Decision.ToAi
            }
            Choice.NO -> {
                val out = Outcome("Mình dừng ở đây, chưa làm gì cả.", false, stopped = true)
                RunLog.saveLocal(ctx, said, sessionId, System.currentTimeMillis(), "${g.best.name} · $LABEL", false, out.text, RunLog.Tier.of(g.best.tier))
                Decision.Stop(out)
            }
        }
    }

    /** Nhớ lựa chọn trên thẻ hỏi lại. Phiên tạm thì không ghi lại gì. */
    private fun learn(said: String, picked: LocalMatch?, sessionId: String) {
        if (sessionId.isEmpty() || sessionId != AppState.tempSession) AppState.habits.learn(said, picked)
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
