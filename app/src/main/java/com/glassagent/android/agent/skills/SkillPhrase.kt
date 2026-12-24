package com.glassagent.android.agent.skills

import com.glassagent.android.agent.local.LocalActionRegistry
import com.glassagent.android.agent.local.LocalActionRouter
import com.glassagent.android.agent.local.LocalMath.fold
import com.glassagent.android.data.Skill
import java.text.Normalizer
import java.util.Locale

/**
 * Câu gọi của Kĩ Năng Lumi đã học: câu người dùng từng nhờ, chỗ thay đổi viết là {{tên}}, ví dụ "Tìm {{từ khóa}} trên Shopee".
 * Cùng quy tắc với backend/skills/skill_store.py, đối chiếu bằng lumi-doi-chieu/ky-nang.json.
 */
object SkillPhrase {
    val SLOT = Regex("\\{\\{\\s*([^{}]+?)\\s*\\}\\}")

    /** Ít chữ cố định hơn thì câu nào cũng khớp. */
    const val MIN_FIXED_WORDS = 2
    private const val GAP = "[^\\p{L}\\p{N}_]+"
    private val touching = Regex("\\}\\}\\s*\\{\\{")

    /** Bộ luật thay cho bộ đọc từ app, dùng khi kiểm thử. */
    @Volatile
    internal var rules: LocalActionRouter? = null
    private val router: LocalActionRouter get() = rules ?: LocalActionRegistry.router

    /** Câu nhờ sau khi bỏ dấu câu và lời đưa đẩy ("Lumi ơi", "giúp mình với"). */
    fun plain(text: String): String {
        val said = LocalActionRouter.clean(text)
        return router.bare(said, false).ifEmpty { said }
    }

    private fun fixed(phrase: String): List<String> = phrase.split(SLOT).map { plain(it).lowercase(Locale.ROOT) }

    fun fixedWords(phrase: String): Int = fixed(phrase).sumOf { p -> p.split(" ").count { it.isNotEmpty() } }

    /** Hai câu gọi chỉ khác tên chỗ thay đổi thì coi là một. */
    fun skeleton(phrase: String): String = fixed(phrase).joinToString("|")

    fun touches(phrase: String): Boolean = touching.containsMatchIn(phrase)

    fun fill(text: String, values: Map<String, String>): String = SLOT.replace(text) { values[it.groupValues[1]] ?: it.value }

    /** Kĩ Năng với giá trị của lần chạy này; giá trị nào thiếu thì lấy ví dụ lúc học. */
    fun fill(skill: Skill, values: Map<String, String>): Skill {
        val all = skill.params.toMap() + values
        return skill.copy(steps = skill.steps.map { it.copy(text = fill(it.text, all), targetText = fill(it.targetText, all)) })
    }

    fun example(skill: Skill): String = fill(skill.phrase, skill.params.toMap())

    private fun pattern(phrase: String, bare: Boolean): Pair<Regex, List<String>> {
        val names = SLOT.findAll(phrase).map { it.groupValues[1] }.toList()
        val out = ArrayList<String>()
        phrase.split(SLOT).forEachIndexed { i, part ->
            if (i > 0) out += "(.+?)"
            val words = LocalActionRouter.clean(part).split(" ").filter { it.isNotEmpty() }
            if (words.isNotEmpty()) out += words.joinToString("\\s+") { Regex.escape(if (bare) fold(it) else it) }
        }
        return Regex(out.joinToString("\\s+"), RegexOption.IGNORE_CASE) to names
    }

    /** Lấy lại phần người dùng gõ, còn nguyên dấu câu ("Chúc ngủ ngon!"). */
    private fun asTyped(value: String, raw: String, last: Boolean): String {
        val found = Regex(value.split(" ").joinToString(GAP) { Regex.escape(it) }, RegexOption.IGNORE_CASE).find(raw) ?: return value
        val tail = if (last) Regex("^[!?…)]+").find(raw.substring(found.range.last + 1))?.value.orEmpty() else ""
        return found.value + tail
    }

    /** Giá trị của từng chỗ thay đổi nếu câu nhờ khớp trọn câu gọi, null nếu không khớp. */
    fun read(phrase: String, prompt: String): Map<String, String>? {
        val raw = Normalizer.normalize(prompt, Normalizer.Form.NFC)
        for (said in listOf(LocalActionRouter.clean(prompt), plain(prompt)).distinct()) for (bare in listOf(false, true)) {
            if (bare && fold(said) != said.lowercase(Locale.ROOT)) continue // gõ có dấu thì phải khớp đúng dấu
            val (pattern, names) = pattern(phrase, bare)
            val found = pattern.matchEntire(if (bare) fold(said) else said) ?: continue
            return names.mapIndexed { i, n -> n to asTyped(said.substring(found.groups[i + 1]!!.range), raw, i == names.lastIndex) }.toMap()
        }
        return null
    }

    /** Kĩ Năng đã học đang bật khớp trọn câu nhờ; nhiều cái cùng khớp thì lấy cái có nhiều chữ cố định nhất. */
    fun match(prompt: String, skills: List<Skill>): Pair<Skill, Map<String, String>>? =
        skills.filter { it.enabled && it.phrase.isNotEmpty() }.mapNotNull { s -> read(s.phrase, prompt)?.let { s to it } }
            .maxByOrNull { fixedWords(it.first.phrase) }

    /** Sửa câu gọi: trả về câu đã gọn, hoặc báo [IllegalArgumentException] kèm lý do cho người dùng. */
    fun checked(skill: Skill, text: String, others: List<Skill>): String {
        val phrase = SLOT.replace(text.replace(Regex("\\s+"), " ")) { "{{${it.groupValues[1]}}}" }.trim().take(300)
        val names = SLOT.findAll(phrase).map { it.groupValues[1] }.toList()
        val known = skill.params.map { it.first }
        require(names.all { it in known } && names.toSet().size == names.size) {
            if (known.isEmpty()) "Kĩ Năng này không có chỗ nào thay đổi được." else "Chỗ thay đổi phải giữ đúng tên: " + known.joinToString { "{{$it}}" }
        }
        require(!touches(phrase)) { "Hai chỗ thay đổi cần có chữ ở giữa để Lumi phân biệt." }
        require(fixedWords(phrase) >= MIN_FIXED_WORDS) { "Câu gọi cần ít nhất hai chữ cố định." }
        require(router.match(fill(phrase, skill.params.toMap())) == null) { "Câu này Lumi đã làm được ngay tại máy, bạn đặt câu khác nhé." }
        others.firstOrNull { it.id != skill.id && it.phrase.isNotEmpty() && skeleton(it.phrase) == skeleton(phrase) }
            ?.let { throw IllegalArgumentException("Câu gọi này trùng với Kĩ Năng “${it.name}”.") }
        return phrase
    }
}
