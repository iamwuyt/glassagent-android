package com.glassagent.android.agent.skills

import com.glassagent.android.agent.RiskConfig
import com.glassagent.android.agent.RiskGuard
import com.glassagent.android.agent.RiskTier
import com.glassagent.android.agent.UiNode
import com.glassagent.android.agent.local.LocalActionRouter
import com.glassagent.android.data.Skill
import com.glassagent.android.data.SkillStep
import kotlin.math.hypot

/** Biến chuỗi thao tác AI vừa làm xong thành Kĩ Năng: bỏ bước thừa, tách chỗ thay đổi, chặn việc Tầng Đỏ. Không gọi AI. */
object SkillCompiler {
    const val MIN_STEPS = 3
    const val MAX_LABEL = 80

    /** Chữ dài do AI tự soạn, lần sau gõ lại y nguyên là sai. */
    private const val LONG_TEXT = 120
    private const val LONG_PROMPT = 200
    private const val WORD = "[\\p{L}\\p{N}_]"
    private val understood = Regex(" \\(hiểu là: .*\\)$")

    /** Các chỗ thay đổi: chữ đã gõ mà người dùng có nói trong câu nhờ. */
    private class Slots(prompt: String) {
        var phrase = SkillPhrase.plain(prompt)
        val params = ArrayList<Pair<String, String>>()

        private fun word(value: String) =
            Regex("(?<!$WORD)" + value.split(Regex("\\s+")).joinToString("[^\\p{L}\\p{N}_]+") { Regex.escape(it) } + "(?!$WORD)", RegexOption.IGNORE_CASE)

        private fun title(label: String): String {
            val base = if (Regex("tìm|search|tra cứu", RegexOption.IGNORE_CASE).containsMatchIn(label)) "từ khóa" else "nội dung"
            return (sequenceOf(base) + generateSequence(2) { it + 1 }.map { "$base $it" }).first { n -> params.none { it.first == n } }
        }

        /** Đưa giá trị này thành chỗ thay đổi nếu nó nằm trọn trong câu nhờ và câu còn đủ chữ để nhận ra. */
        fun add(value: String, label: String): Boolean {
            val said = LocalActionRouter.clean(value)
            if (params.any { LocalActionRouter.clean(it.second).equals(said, true) }) return true
            if (said.length < 2) return false
            val at = word(said).find(phrase) ?: return false
            val name = title(label)
            val after = phrase.replaceRange(at.range, "{{$name}}")
            if (SkillPhrase.fixedWords(after) < SkillPhrase.MIN_FIXED_WORDS || SkillPhrase.touches(after)) return false
            phrase = after
            params += name to value.trim()
            return true
        }
    }

    /** Thay mọi giá trị đã biết trong chữ này bằng {{tên}}. */
    fun mask(text: String, params: Collection<Pair<String, String>>): String {
        var out = text
        for ((name, value) in params.sortedByDescending { it.second.length }) {
            if (value.isBlank()) continue
            val at = Regex("\\{\\{[^{}]*\\}\\}|(?<!$WORD)" + value.trim().split(Regex("\\s+")).joinToString("[^\\p{L}\\p{N}_]+") { Regex.escape(it) } + "(?!$WORD)", RegexOption.IGNORE_CASE)
            out = at.replace(out) { if (it.value.startsWith("{{")) it.value else "{{$name}}" }
        }
        return out
    }

    fun mask(step: SkillStep, params: Collection<Pair<String, String>>): SkillStep = step.copy(text = mask(step.text, params), targetText = mask(step.targetText, params))

    /** Bước chạm hoặc gõ, kèm cách nhận lại đúng nút đó lần sau. */
    fun touch(type: String, node: UiNode?, x: Double, y: Double, w: Int, h: Int, tier: RiskTier, text: String = "") = SkillStep(
        order = 0, type = type, text = text, riskTier = tier.key,
        xRatio = if (node != null) node.cx.toDouble() / w else x, yRatio = if (node != null) node.cy.toDouble() / h else y,
        targetText = node?.title.orEmpty().trim().take(MAX_LABEL), resourceId = node?.resId.orEmpty(),
    )

    /**
     * Kĩ Năng từ chuỗi bước đã chạy; null nếu quá ngắn, không lặp lại được hoặc đụng Tầng Đỏ.
     * [startIn]: ứng dụng đang mở lúc bắt đầu, rỗng nếu là màn hình chính hoặc chính GlassAgent.
     */
    fun build(prompt: String, trace: List<SkillStep>, startIn: String, tokens: Int, now: Long = System.currentTimeMillis()): Skill? {
        val asked = prompt.replace(understood, "").trim()
        if ('\n' in asked || asked.length > LONG_PROMPT || SkillPhrase.SLOT.containsMatchIn(asked) || SkillPhrase.fixedWords(asked) < SkillPhrase.MIN_FIXED_WORDS) return null
        val steps = ArrayList<SkillStep>()
        for (s in trace) {
            if (s.type == "wait") continue
            // Vừa mở đã chuyển sang ứng dụng khác thì ứng dụng trước không cần.
            if (s.type == "open_app" && steps.lastOrNull()?.type == "open_app") steps.removeAt(steps.lastIndex)
            // Gõ lại vào đúng ô đó thì chỉ giữ lần sau cùng.
            val last = steps.lastOrNull()
            if (s.type == "input" && last?.type == "input" && last.resourceId == s.resourceId && last.xRatio == s.xRatio && last.yRatio == s.yRatio) steps.removeAt(steps.lastIndex)
            steps += s
        }
        if (steps.size < MIN_STEPS || steps.any { it.type == "mcp" || red(it) }) return null
        val slots = Slots(asked)
        for (s in steps) if (s.type == "input" && !slots.add(s.text, s.targetText + " " + s.resourceId) && s.text.length > LONG_TEXT) return null
        // Lúc đó màn hình cần thao tác đã mở sẵn, lần sau phải tự mở.
        if (steps[0].type !in setOf("open_app", "home", "notifications", "quick_settings")) {
            steps.add(0, if (startIn.isEmpty()) SkillStep(0, "home") else SkillStep(0, "open_app", resourceId = startIn))
        }
        return Skill(
            id = "sk_learn_$now", name = SkillPhrase.plain(asked).take(60).replaceFirstChar { it.uppercase() }, humanize = false,
            steps = steps.mapIndexed { i, s -> mask(s, slots.params).copy(order = i + 1) },
            phrase = slots.phrase, params = slots.params, tokens = tokens,
        )
    }

    private fun red(s: SkillStep): Boolean = s.riskTier == RiskTier.RED.key || RiskGuard.cardNumber(s.text) ||
        listOf(s.targetText, s.targetText + " " + s.resourceId.substringAfterLast("/")).any { RiskGuard.classify(it, null, RiskConfig()) == RiskTier.RED }

    /** Tìm lại nút lúc chạy lại: chỉ nhận khi đúng chữ hoặc đúng mã, không đoán gần giống. Nhiều nút như nhau thì lấy nút gần chỗ cũ nhất. */
    fun find(nodes: List<UiNode>, step: SkillStep, w: Int, h: Int): UiNode? {
        val all = if (step.type == "input") nodes.filter { it.editable } else nodes
        fun title(n: UiNode) = n.title.trim().take(MAX_LABEL)
        val id = all.filter { step.resourceId.isNotEmpty() && it.resId == step.resourceId }
        val tries = listOf(
            id.filter { title(it).equals(step.targetText, true) },
            if (step.targetText.isEmpty() || step.type == "input") emptyList() else all.filter { title(it).equals(step.targetText, true) },
            // Ô nhập đổi chữ theo nội dung đang có; nút có số đếm ("Giỏ hàng, 3") cũng vậy.
            if (id.size == 1) id else emptyList(),
            if (step.type == "input" && all.size == 1) all else emptyList(),
        )
        return tries.firstOrNull { it.isNotEmpty() }?.minByOrNull { hypot(it.cx.toDouble() / w - step.xRatio, it.cy.toDouble() / h - step.yRatio) }
    }
}
