package com.glassagent.android.assist

import com.glassagent.android.agent.RiskGuard
import com.glassagent.android.agent.SkillGuide
import com.glassagent.android.agent.local.LocalActionRegistry
import com.glassagent.android.agent.local.LocalActionRouter
import com.glassagent.android.agent.local.LocalGuess
import com.glassagent.android.agent.local.PersonalHabits
import com.glassagent.android.agent.skills.SkillPhrase
import com.glassagent.android.data.Skill
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/** Việc cần làm sau khi nghe xong 1 câu. */
sealed class VoiceIntent {
    /** Dừng tác vụ đang chạy. */
    object Stop : VoiceIntent()

    /** Nhờ PC làm (câu có "trên máy tính", "trên PC"). */
    data class Pc(val command: String) : VoiceIntent()

    /**
     * Chạy đúng 1 lượt một Kĩ Năng đã cài. [detail] là phần thông tin nói kèm, chỉ có với quy trình viết bằng lời;
     * [values] là chỗ thay đổi trong câu gọi của Kĩ Năng Lumi tự học.
     */
    data class RunSkill(val skillId: String, val detail: String = "", val values: Map<String, String> = emptyMap()) : VoiceIntent()

    /** Chỉ mở một ứng dụng, không cần hỏi AI. */
    data class OpenApp(val name: String) : VoiceIntent()

    /** Agent tự thao tác trên màn hình để đạt mục tiêu. */
    data class Do(val goal: String) : VoiceIntent()

    /** Trả lời bằng lời, không thao tác gì. */
    data class Answer(val text: String) : VoiceIntent()
}

/** Hiểu câu lệnh nói: câu đơn giản xử lý ngay trên máy, câu còn lại nhờ AI phân loại. Logic thuần, có VoiceRouterTest. */
object VoiceRouter {
    private val stopWords = setOf(
        "dừng", "dừng lại", "dừng ngay", "thôi", "hủy", "huỷ", "hủy đi", "huỷ đi", "thôi dừng lại", "stop", "không cần nữa",
    )
    private val polite = Regex("^(?:(?:hãy|làm ơn|nhờ bạn|bạn|giúp (?:tôi|mình|em|anh|chị)|cho (?:tôi|mình|em|anh|chị))\\s+)+")
    private val tail = Regex("(?:\\s+(?:đi|nhé|nha|với|lên|ngay|giúp (?:tôi|mình|em)|cho (?:tôi|mình|em)))+$")
    private val pc = Regex("(?:^|\\s)(?:ở |trên |bằng )(?:máy tính|pc|laptop|máy pc)(?=$|\\s|,)")
    private val skillHead = Regex("^(?:chạy|thực hiện|làm|mở|bật)?\\s*(?:kĩ năng|kỹ năng|quy trình|kịch bản)\\s+")
    private val openHead = Regex("^(?:mở|vào|khởi động)\\s+(?:ứng dụng\\s+|app\\s+|phần mềm\\s+)?(.+)$")

    /** Có các từ này thì là yêu cầu nhiều bước, không phải chỉ mở ứng dụng. */
    private val moreWork = setOf(
        "và", "rồi", "để", "tìm", "nhắn", "gọi", "xem", "phát", "nghe", "gửi", "đăng", "sau", "chọn", "bấm", "trong", "của", "nhóm", "trang", "bài", "video",
    )

    fun clean(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFC).lowercase(Locale.ROOT)
            .replace(Regex("[.,!?;:\"“”]+"), " ").replace(Regex("\\s+"), " ").trim()

    /** Phân loại không cần mạng; null = cần hỏi AI. */
    fun local(heard: String, skills: List<Skill>): VoiceIntent? {
        val low = clean(heard)
        if (low in stopWords) return VoiceIntent.Stop
        val t = low.replace(polite, "").replace(tail, "").trim()
        if (t in stopWords) return VoiceIntent.Stop
        if (pc.containsMatchIn(" $t")) {
            val cmd = pc.replace(" $t", " ").replace(Regex("\\s+"), " ").trim()
            if (cmd.isNotEmpty()) return VoiceIntent.Pc(cmd)
        }
        SkillPhrase.match(heard, skills)?.let { (s, values) -> return VoiceIntent.RunSkill(s.id, values = values) }
        matchSkill(t, skills)?.let { return VoiceIntent.RunSkill(it.id) }
        matchWithDetail(t, heard, skills)?.let { return it }
        val app = openHead.find(t)?.groupValues?.get(1)?.trim()
        if (app != null) {
            val words = app.split(" ")
            if (words.size <= 4 && words.none { it in moreWork }) return VoiceIntent.OpenApp(app)
        }
        return null
    }

    /**
     * Việc làm được ngay tại máy (0 token), xét trước khi gọi AI. Lệnh dừng, lệnh cho PC và Kĩ Năng người dùng tự đặt được ưu tiên hơn;
     * quy trình có sẵn thì không, vì chúng phải nhờ AI thao tác từng bước. [near]: đoán cả câu chưa luật nào khớp trọn.
     */
    fun instant(
        heard: String, skills: List<Skill>, near: Boolean = false, router: LocalActionRouter = LocalActionRegistry.router, habits: PersonalHabits? = null,
    ): LocalGuess? {
        val g = router.guess(heard, near = near, habits = habits) ?: return null
        val other = local(heard, skills)
        val m = g.best
        return g.takeIf {
            when (other) {
                null -> true
                is VoiceIntent.Stop -> false
                // "Mở trang này trên máy tính" là việc nối hai máy, chính điện thoại lo được.
                is VoiceIntent.Pc -> g.exact && m.lan
                is VoiceIntent.RunSkill -> {
                    val s = skills.first { it.id == other.skillId }
                    // Lệnh chỉ đoán thì nhường quy trình có sẵn, trừ khi quy trình đó cũng đang thiếu thông tin như "hẹn giờ".
                    s.guide.isNotEmpty() && m.id != "171" && (g.exact || SkillGuide.missingDetail(s, other.detail))
                }
                else -> g.exact
            }
        }
    }

    /** Khớp nguyên tên hoặc từ khóa của Kĩ Năng (bỏ qua dấu), có hay không có chữ "chạy Kĩ Năng" đứng trước đều được. */
    fun matchSkill(text: String, skills: List<Skill>): Skill? {
        val forms = listOf(text, text.replace(skillHead, ""), text.removePrefix("chạy "))
            .map { RiskGuard.normalize(it).trim() }.filter { it.isNotEmpty() }.toSet()
        return skills.filter { it.enabled }.firstOrNull { s ->
            (listOf(s.name, s.trigger) + triggers(s)).map { RiskGuard.normalize(clean(it)).trim() }.any { it.isNotEmpty() && it in forms }
        }
    }

    /** Một Kĩ Năng có thể có nhiều từ khóa, cách nhau dấu phẩy. */
    fun triggers(s: Skill): List<String> = s.trigger.split(",").map { clean(it) }.filter { it.isNotEmpty() }

    /** Câu bắt đầu bằng từ khóa rồi tới thông tin, ví dụ "đặt báo thức 6 giờ sáng". Giữ dấu khi so để khỏi nhầm; từ khóa dài nhất thắng. */
    private fun matchWithDetail(t: String, heard: String, skills: List<Skill>): VoiceIntent.RunSkill? {
        val (s, trig) = skills.filter { it.enabled && SkillGuide.takesDetail(it) }
            .flatMap { s -> triggers(s).map { s to it } }
            .filter { (_, trig) -> t.startsWith("$trig ") }
            .maxByOrNull { it.second.length } ?: return null
        // Lấy phần còn lại từ câu gốc để giữ chữ hoa và giờ kiểu 6:30.
        val nfc = Normalizer.normalize(heard, Normalizer.Form.NFC)
        val at = Regex(trig.split(" ").joinToString("[\\s.,!?;:]+") { Regex.escape(it) }, RegexOption.IGNORE_CASE).find(nfc)
        val rest = at?.let { nfc.substring(it.range.last + 1).trim(' ', '.', ',', '!', '?', ';', ':') }
        return VoiceIntent.RunSkill(s.id, rest?.ifEmpty { null } ?: t.removePrefix("$trig ").trim())
    }

    /** Kĩ Năng của người dùng, cộng vài quy trình có sẵn gần với câu nói nhất, để lời gọi AI không dài. */
    fun shortlist(heard: String, skills: List<Skill>): List<Skill> {
        val words = RiskGuard.normalize(clean(heard)).split(" ").filter { it.length >= 2 }.toSet()
        // Kĩ Năng tự học có chỗ thay đổi thì chỉ gọi bằng đúng câu của nó, AI chọn hộ sẽ chạy nhầm nội dung cũ.
        val (library, own) = skills.filter { it.enabled && it.params.isEmpty() }.partition { it.guide.isNotEmpty() }
        val texts = library.associateWith { s -> RiskGuard.normalize(clean(s.name + " " + s.trigger)).split(" ").toSet() }
        // Từ hiếm ("mưa") đáng giá hơn từ gặp ở nhiều quy trình ("có", "không").
        val weight = words.associateWith { w -> texts.values.count { w in it }.let { if (it == 0) 0.0 else 1.0 / it } }
        val near = library.map { s -> s to texts.getValue(s).sumOf { weight[it] ?: 0.0 } }
            .filter { it.second > 0 }.sortedByDescending { it.second }.take(15).map { it.first }
        return own.take(30) + near
    }

    fun system(now: String, skills: List<Skill>, heard: String = ""): String {
        val list = shortlist(heard, skills)
            .joinToString("\n") { "- id=${it.id}; tên=${it.name}" + if (it.trigger.isNotBlank()) "; từ khóa=${it.trigger}" else "" }
        return "Bạn là Lumi, trợ lý AI của GlassAgent trên điện thoại Android, nói tiếng Việt tự nhiên, xưng \"Lumi\". Câu người dùng được nhận diện từ giọng nói nên có thể sai chính tả nhẹ. " +
            "Bây giờ là $now. Chỉ trả về MỘT đối tượng JSON: {\"kind\":\"answer|do|skill\",\"text\":\"...\",\"skill\":\"id\"}.\n" +
            "- answer: câu hỏi hoặc trò chuyện trả lời được ngay; text là câu trả lời ngắn (tối đa 3 câu) để đọc thành tiếng, không dùng markdown hay emoji.\n" +
            "- do: cần thao tác trên điện thoại (mở ứng dụng, tìm, nhắn tin, chỉnh cài đặt, đọc màn hình đang mở...); text là mục tiêu viết lại rõ ràng, giữ nguyên tên riêng và nội dung cần nhập.\n" +
            "- skill: chỉ khi yêu cầu đúng là một Kĩ Năng dưới đây; điền id vào skill, text là thông tin cụ thể trong câu nói (giờ, tên, nội dung, nơi đến), không có thì để trống.\n" +
            "Không bịa thông tin thời gian thực mà bạn không có; nếu xem được bằng cách mở ứng dụng thì chọn do.\n" +
            (if (list.isEmpty()) "Chưa có Kĩ Năng nào." else "Kĩ Năng đã cài:\n$list")
    }

    /** Đọc câu trả lời của AI. Không phải JSON thì coi là lời đáp, không bao giờ tự thao tác. */
    fun parse(raw: String, heard: String, skills: List<Skill>): VoiceIntent {
        val a = raw.indexOf('{')
        val b = raw.lastIndexOf('}')
        val o = if (a >= 0 && b > a) try {
            JSONObject(raw.substring(a, b + 1))
        } catch (_: Exception) {
            null
        } else null
        if (o == null) return VoiceIntent.Answer(forSpeech(raw).ifEmpty { "Mình chưa hiểu, bạn nói lại giúp nhé." })
        val text = o.optString("text", "").trim()
        return when (o.optString("kind", "").lowercase(Locale.ROOT)) {
            "do" -> VoiceIntent.Do(goal(heard, text))
            "skill" -> {
                val s = skills.firstOrNull { it.enabled && it.id == o.optString("skill", "") }
                if (s != null) VoiceIntent.RunSkill(s.id, if (s.guide.isEmpty()) "" else text) else VoiceIntent.Do(goal(heard, text))
            }
            else -> VoiceIntent.Answer(forSpeech(text).ifEmpty { "Mình chưa hiểu, bạn nói lại giúp nhé." })
        }
    }

    /** Luôn giữ nguyên câu người dùng nói, phần AI viết lại chỉ để làm rõ. */
    private fun goal(heard: String, rewritten: String): String =
        if (rewritten.isEmpty() || clean(rewritten) == clean(heard)) heard else "$heard (hiểu là: $rewritten)"

    fun followUpGoal(goal: String, question: String, answer: String): String =
        "$goal\nBạn đã hỏi: $question\nNgười dùng trả lời: $answer"

    /** Bỏ ký hiệu markdown để đọc thành tiếng cho tự nhiên. */
    fun forSpeech(s: String): String = s
        .replace(Regex("```[\\s\\S]*?```"), " ")
        .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
        .replace(Regex("https?://\\S+"), " ")
        .replace(Regex("[*_#`>|]+"), " ")
        .replace(Regex("\\s+"), " ").trim()
}
