package com.glassagent.android.agent.skills

import com.glassagent.android.agent.UiNode
import com.glassagent.android.agent.UiTreeParser
import com.glassagent.android.ai.ChatTurn
import com.glassagent.android.ai.ContextPacker
import com.glassagent.android.ai.LlmGateway
import com.glassagent.android.ai.TokenBudget
import com.glassagent.android.data.AppState
import com.glassagent.android.data.SkillStep
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/** Tìm lại một nút đã đổi chỗ hoặc đổi tên, mỗi nút hỏi AI đúng một lần. */
object SkillHealer {
    /** Đổi nhiều hơn ngần này nút thì coi như giao diện khác hẳn, để AI làm nốt. */
    const val MAX = 3

    private const val SYSTEM = ContextPacker.LUMI_CORE + "\n\n" + ContextPacker.AGENT_SAFETY +
        "\n\nVAI TRÒ LẦN NÀY: Lumi đang tự chạy lại một việc đã học trên điện thoại. Có một bước không tìm thấy nút cũ vì giao diện vừa đổi. " +
        "Hãy tìm trong danh sách phần tử đúng nút hoặc ô thay cho nút cũ. Chỉ chọn khi chắc chắn cùng công dụng.\n" +
        "Trả về: {\"found\":true hoặc false,\"index\":số trong ngoặc vuông,\"reason\":\"1 câu ngắn\"}" + ContextPacker.JSON_GUARD

    /** Null: không có nút nào chắc chắn thay được. [spent] nhận số token vừa dùng. */
    suspend fun find(step: SkillStep, what: String, nodes: List<UiNode>, w: Int, h: Int, spent: (Int) -> Unit): UiNode? {
        if (UiTreeParser.isBare(nodes)) return null
        val old = listOf(step.targetText, step.resourceId.substringAfterLast("/")).filter { it.isNotEmpty() }.joinToString(", mã ")
        val prompt = "Bước đang kẹt: $what\nNút cũ: $old\n\nPhần tử trên màn hình:\n" + UiTreeParser.toPrompt(nodes, w, h)
        val text = try {
            LlmGateway.complete(AppState.roleAgent.value, listOf(ChatTurn("user", prompt)), SYSTEM, json = true).text
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppState.log("Agent", "Không tìm lại được nút: " + e.message.orEmpty().take(120))
            return null
        }
        spent(TokenBudget.estimate(SYSTEM) + TokenBudget.estimate(prompt) + TokenBudget.estimate(text))
        return read(text, nodes)
    }

    fun read(text: String, nodes: List<UiNode>): UiNode? {
        val a = text.indexOf('{')
        val b = text.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return try {
            JSONObject(text.substring(a, b + 1)).takeIf { it.optBoolean("found") }?.let { nodes.getOrNull(it.optInt("index", -1)) }
        } catch (_: Exception) {
            null
        }
    }
}
