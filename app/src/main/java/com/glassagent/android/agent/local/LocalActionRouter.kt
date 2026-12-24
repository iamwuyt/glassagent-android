package com.glassagent.android.agent.local

import com.glassagent.android.agent.local.LocalMath.fold
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.time.LocalDateTime
import java.util.Locale
import java.util.regex.Pattern

/** Một câu đã nhận ra: tác vụ nào, làm gì ([op]) và với thông số nào. [data]: phần dành cho các hàm dùng chung, xem CommonActions. */
data class LocalMatch(
    val id: String, val name: String, val tier: String, val op: String = "", val args: Map<String, String> = emptyMap(),
    val data: Map<String, String> = emptyMap(),
    /** Việc nhờ máy khác trong mạng LAN làm. */
    val lan: Boolean = false,
    /** Câu mẫu đã điền thông số, để Lumi hỏi lại. {time} còn để trống vì tùy lúc đó là mấy giờ, xem [LocalGuesser.label]. */
    val eg: String = "",
    /** Lý do nên hỏi lại dù câu nói rõ ràng: state (đổi trạng thái máy), wipe (dọn, xóa), lan (điều khiển máy khác). */
    val risk: String = "",
) {
    /** Hàm sẽ chạy: tác vụ có sẵn mà luật trỏ tới, một hàm dùng chung, hoặc hàm riêng của tác vụ. */
    val act: String
        get() = data["as"] ?: when {
            "do" in data || "then" in data -> "do"
            "open" in data -> "open"
            "say" in data -> "say"
            else -> id
        }
}

/**
 * Nhận ra câu lệnh làm được ngay tại máy, không cần hỏi AI. Luật nằm trong local-actions/rules.json, dùng chung nguyên văn cho
 * PC, Android và iPhone; mỗi luật phải khớp TRỌN câu nên câu phủ định, câu hỏi và câu nhiều việc tự rơi về AI.
 * Câu có dấu so với luật có dấu, câu gõ không dấu so với luật đã bỏ dấu.
 */
class LocalActionRouter(json: String, private val platform: String = "android") {
    private class Rule(
        val id: String, val name: String, val tier: String, val lan: Boolean, val op: String, val fixed: Map<String, String>, val data: Map<String, String>, re: Pattern,
        val eg: String, val risk: String,
    ) {
        val pattern: Pattern = re
        val groups: List<String> = GROUP.findAll(re.pattern()).map { it.groupValues[1] }.toList()
    }

    private val data = JSONObject(json)
    private val macros = strings(data.getJSONObject("macros"))
    private val units = data.getJSONObject("units").let { o -> o.keys().asSequence().associateWith { k -> numbers(o.getJSONObject(k)) } }
    private val unitNames = strings(data.getJSONObject("unit_names"))
    private val url = Regex(data.getString("url"), RegexOption.IGNORE_CASE)
    private val zones = lists(data.getJSONObject("zones"))
    private val days = lists(data.getJSONObject("days"))
    private val spots = lists(data.getJSONObject("spots"))

    /** Ký hiệu tiền và các cách gọi, ví dụ USD: đô, đô la. */
    val fx = lists(data.getJSONObject("fx"))

    /** Nhóm chi tiêu và từ khóa của từng nhóm. */
    val spend = lists(data.getJSONObject("spend"))
    val stretch: List<String> = list(data.getJSONArray("stretch"))
    val lunch: List<String> = list(data.getJSONArray("lunch"))
    val trip: List<String> = list(data.getJSONArray("trip"))

    /** (hãng, mẫu mã vận đơn), mẫu chặt đứng trước. */
    val carriers: List<Pair<String, Regex>> = data.getJSONArray("carriers").let { a -> (0 until a.length()).map { a.getJSONArray(it) }.map { it.getString(0) to Regex(it.getString(1)) } }

    /** Các mùng 1 Tết sắp tới, dạng 2027-02-06. */
    val tet: List<String> = list(data.getJSONArray("tet"))

    /** Bộ mẫu cho câu có dấu hoặc không dấu, chỉ dựng khi cần. */
    private inner class Book(plain: Boolean) {
        val before = compile("^" + data.getString("before") + " ", plain)
        val after = compile(" " + data.getString("after") + "$", plain)
        val repeat = compile("(?:^| )" + data.getString("repeat") + "(?: |$)", plain)
        val textTail = compile(data.getString("text_tail"), plain)
        val notApp = compile("(?:^| )" + data.getString("not_app") + "(?: |$)", plain)
        val other = compile("(?:^| )" + data.getJSONObject("other").getString(platform) + "(?: |$)", plain)
        val asks = compile(data.getString("asks"), plain)
        val site = list(data.getJSONArray("site")).map { compile(it, plain) }
        val rules: List<Rule> = objects(data.getJSONArray("actions")).filter { here(it) }.flatMap { a ->
            objects(a.getJSONArray("rules")).filter { !it.has("on") || here(it) }.map { r ->
                val (kept, fixed) = split(a, r)
                Rule(a.getString("id"), a.getString("name"), a.getString("tier"), a.optBoolean("lan"), r.optString("op"), fixed, kept, compile(r.getString("re"), plain), r.getString("eg"), r.optString("risk"))
            }
        }
    }

    private val marked by lazy { Book(false) }
    private val unmarked by lazy { Book(true) }

    /** Tầng an toàn của từng tác vụ có trên máy này. */
    val tiers: Map<String, String> = objects(data.getJSONArray("actions")).filter { here(it) }.associate { it.getString("id") to it.getString("tier") }

    /** Hàm mà các luật của máy này trỏ tới, kèm tầng an toàn, để kiểm thử biết mã nào còn thiếu hàm. */
    internal val acts: Set<Pair<String, String>> by lazy {
        marked.rules.map { LocalMatch(it.id, it.name, it.tier, data = it.data).act to it.tier }.toSet() + listOf("59", "138").map { it to tiers.getValue(it) }
    }

    val names: Map<String, String> = objects(data.getJSONArray("actions")).associate { it.getString("id") to it.getString("name") }

    /** Bốn gợi ý: cho đoạn vừa copy trước ([copied]), rồi theo giờ trong ngày, cuối cùng tùy đang nối máy tính hay không. (nhãn, câu lệnh). */
    fun chips(hour: Int, linked: Boolean, copied: List<Pair<String, String>> = emptyList()): List<Pair<String, String>> {
        val mine = data.getJSONObject("chips").getJSONObject(platform)
        val part = when (hour) {
            in 5..11 -> "morning"
            in 12..17 -> "afternoon"
            else -> "evening"
        }
        val list = mine.getJSONArray(part)
        val usual = (0 until list.length()).map { list.getJSONArray(it) } + mine.getJSONArray(if (linked) "linked" else "alone")
        return (copied + usual.map { it.getString(0) to it.getString(1) }).take(4)
    }

    private fun here(o: JSONObject) = platform in list(o.getJSONArray("on"))

    /** Tách phần dữ liệu cho hàm dùng chung và phần thông số. Mục trùng tên nền tảng thì chỉ nền tảng đó dùng, chuỗi rỗng nghĩa là bỏ khóa đó. */
    private fun split(action: JSONObject, rule: JSONObject): Pair<Map<String, String>, Map<String, String>> {
        val parts = listOfNotNull(action.optJSONObject("data"), rule.optJSONObject("set"))
        val all = LinkedHashMap<String, String>()
        for (o in parts) o.keys().asSequence().filter { it !in PLATFORMS }.forEach { all[it] = o.getString(it) }
        for (o in parts.mapNotNull { it.optJSONObject(platform) }) o.keys().forEach { all[it] = o.getString(it) }
        val (kept, fixed) = all.entries.partition { it.key in DATA }
        return kept.filter { it.value.isNotEmpty() }.associate { it.toPair() } to fixed.associate { it.toPair() }
    }

    private fun compile(pattern: String, plain: Boolean): Pattern {
        var p = pattern
        repeat(4) { p = MACRO.replace(p) { m -> macros.getValue(m.groupValues[1]) } }
        return Pattern.compile(if (plain) fold(p) else p, Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE)
    }

    private val guesser by lazy { LocalGuesser(this) }

    /** Từ khiến một câu lạ không được đoán (đừng, không, và...), và từ của những lệnh không được đoán bừa (tắt, xóa...). */
    internal val guard: List<String> = list(data.getJSONArray("guard"))
    internal val heavy: List<String> = list(data.getJSONArray("heavy"))
    private val gaps = listOf(false, true).associateWith { plain -> lazy { objects(data.getJSONArray("missing")).map { compile(it.getString("re"), plain) to list(it.getJSONArray("try")) } } }
    private val answers = listOf(false, true).associateWith { plain -> lazy { data.getJSONObject("answers").let { o -> listOf("ai", "no", "yes").map { it to compile(o.getString(it), plain) } } } }

    internal fun missing(plain: Boolean) = gaps.getValue(plain).value

    /** (tác vụ, op, câu mẫu) của các luật không cần thông số. */
    internal fun examples(): List<Triple<String, String, String>> = marked.rules.filter { '{' !in it.eg }.map { Triple(it.id, it.op, it.eg) }

    internal fun elsewhere(said: String, plain: Boolean) = book(plain).other.matcher(said).find()

    /** Bỏ mọi lời đưa đẩy ở đầu và cuối câu. */
    internal fun bare(said: String, plain: Boolean): String = generateSequence(said) { shorter(it, book(plain)) }.last()

    /** Bỏ một lượt lời đưa đẩy, null khi không còn gì để bỏ. */
    private fun shorter(said: String, book: Book): String? =
        book.after.matcher(book.before.matcher(said).replaceAll("")).replaceAll("").takeIf { it != said }

    private fun book(plain: Boolean) = if (plain) unmarked else marked

    /** Như [match] nhưng kèm độ tin cậy và tối đa hai lệnh gần nghĩa. [near]: đoán cả câu chưa luật nào khớp trọn. */
    fun guess(text: String, now: LocalDateTime = LocalDateTime.now(), near: Boolean = true, habits: PersonalHabits? = null): LocalGuess? =
        guesser.guess(text, now, near, habits)

    /** Câu trả lời bằng lời cho câu hỏi của Lumi: "yes", "no", "ai", hoặc rỗng khi không rõ. */
    fun answer(text: String): String {
        val said = clean(text)
        val plain = unmarked(said)
        return generateSequence(said) { shorter(it, book(plain)) }.filter { it.isNotEmpty() }
            .firstNotNullOfOrNull { s -> answers.getValue(plain).value.firstOrNull { it.second.matcher(s).matches() }?.first }.orEmpty()
    }

    /** Tác vụ tại máy khớp với câu này, hoặc null để chuyển cho AI. */
    fun match(text: String): LocalMatch? = matches(text, 1).firstOrNull()

    /** Mọi tác vụ có luật khớp trọn câu, theo thứ tự ưu tiên. */
    internal fun matches(text: String, most: Int = Int.MAX_VALUE): List<LocalMatch> {
        // Xét trước khi bỏ dấu câu, vì đường dẫn có dấu ? và dấu chấm.
        val raw = Normalizer.normalize(text, Normalizer.Form.NFC).trim()
        url.matchEntire(raw)?.let { return listOf(fixed("59", "url", mapOf("url" to it.groupValues[1]), "mở " + it.groupValues[1])) }
        site(raw.trimEnd('?', '!', '.', ' '))?.let { return listOf(fixed("138", "", mapOf("site" to it), "kiểm tra trang $it còn sống không")) }
        // [clean] bỏ dấu chấm và hai chấm nên cất link, địa chỉ email đi trước.
        val link = LINK.find(raw)?.value
        val short = if (link == null) text else text.replace(link, if ('@' in link && "://" !in link) MAIL_MARK else LINK_MARK)
        if (short.length > MAX_LENGTH || '\n' in short.trim()) return emptyList()
        val said = clean(short)
        fun back(s: String) = if (link == null) s else s.replace(MAIL_MARK, link).replace(LINK_MARK, link)
        return tried(said, unmarked(said), most).map { m -> withCommas(m.copy(args = m.args.mapValues { back(it.value) }, eg = back(m.eg)), raw) }
    }

    /** Thử cả câu gốc trước, vì "giúp", "cho tôi" đôi khi thuộc về nội dung cần nhắc. */
    internal fun tried(said: String, plain: Boolean, most: Int = Int.MAX_VALUE): List<LocalMatch> =
        generateSequence(said) { shorter(it, book(plain)) }.filter { it.isNotEmpty() }.map { find(it, book(plain), most) }.firstOrNull { it.isNotEmpty() }.orEmpty()

    private fun fixed(id: String, op: String, args: Map<String, String>, eg: String) = LocalMatch(id, names.getValue(id), tiers.getValue(id), op, args, eg = eg)

    /** Tên miền trong câu "kiểm tra trang a.vn có sống không", null nếu câu nói việc khác. */
    private fun site(raw: String): String? {
        if (raw.length > MAX_LENGTH) return null
        val book = book(unmarked(raw))
        return book.site.firstNotNullOfOrNull { p -> p.matcher(raw).takeIf { it.matches() }?.group(1)?.lowercase(Locale.ROOT)?.takeIf { DOMAIN.containsMatchIn(it) } }
    }

    /** Trả lại dấu phẩy mà [clean] đã bỏ, để tách được "sữa, trứng" thành hai món. */
    private fun withCommas(m: LocalMatch, raw: String): LocalMatch {
        val text = m.args["text"]
        if ("raw" in m.data && text != null) { // chữ ký, ghi chú: giữ nguyên mọi dấu câu người dùng đã gõ
            val spoken = Regex(text.split(Regex("\\s+")).joinToString("[\\s.,:!?;\"“”…]+") { Regex.escape(it) }).find(tones(raw))?.value ?: return m
            return m.copy(args = m.args + ("text" to spoken))
        }
        if (m.id !in LISTS || text == null || ',' !in raw) return m
        val spoken = Regex(text.split(Regex("\\s+")).joinToString("[\\s,]+") { Regex.escape(it) })
            .find(clean(raw.replace(", ", " 0,0 ")).replace(" 0,0 ", ", "))?.value ?: return m
        return m.copy(args = m.args + ("text" to spoken))
    }

    private fun find(said: String, book: Book, most: Int): List<LocalMatch> {
        val out = ArrayList<LocalMatch>()
        for (rule in book.rules) {
            val m = rule.pattern.matcher(said)
            if (!m.matches()) continue
            val g = rule.groups.mapNotNull { k -> m.group(k)?.takeIf { it.isNotEmpty() }?.let { k to it } }.toMap()
            // Câu nhắc tới máy khác thì không làm trên máy này, trừ khi chữ đó nằm trong nội dung cần nhắc.
            if (!rule.lan && "here" !in rule.data && book.other.matcher(g["text"]?.let { said.replace(it, " ") } ?: said).find()) return out
            val args = args(rule, g, book) ?: continue
            out += LocalMatch(rule.id, rule.name, rule.tier, rule.op, rule.fixed - "sure" + args, rule.data, rule.lan, told(rule.eg, g, args), rule.risk)
            if (out.size == most) break
        }
        return out
    }

    /** Điền thông số đã hiểu vào câu mẫu. */
    private fun told(eg: String, g: Map<String, String>, args: Map<String, String>): String = MACRO.replace(eg) { m ->
        when (val k = m.groupValues[1]) {
            "time" -> m.value
            "clock" -> args["time"].orEmpty()
            "len" -> args["sec"]?.let { LocalClock.spokenLength(it.toInt()) }.orEmpty()
            "text", "app" -> args[k] ?: g[k].orEmpty()
            else -> g[k].orEmpty()
        }
    }

    private fun lookup(name: String, table: Map<String, List<String>>): Pair<String, String>? {
        val low = fold(name)
        for ((key, names) in table) names.firstOrNull { fold(it) == low }?.let { return key to it }
        return null
    }

    private fun day(said: String): String? {
        val text = fold(said).replace(Regex("^(?:ngay|le) "), "")
        (lookup(text, days) ?: lookup("ngay $text", days))?.let { return it.first }
        val p = DAY.matchEntire(text)?.groupValues?.drop(1)?.filter { it.isNotEmpty() }?.map { it.toInt() } ?: return null
        return if (p[0] in 1..31 && p[1] in 1..12) p.joinToString("/") else null
    }

    /** Đổi các đoạn bắt được thành thông số. null: đoạn bắt được không hợp lệ, coi như luật không khớp. */
    private fun args(rule: Rule, g: Map<String, String>, book: Book): Map<String, String>? {
        val out = LinkedHashMap<String, String>()
        g["n"]?.let {
            val n = LocalMath.number(it)
            if (n == null || n > 100) return null
            out["n"] = LocalMath.plain(n)
        }
        for (k in listOf("px", "stamp")) g[k]?.let { out[k] = it }
        for (k in listOf("first", "last", "port", "work", "rest")) g[k]?.let {
            val whole = LocalMath.number(it)
            if (whole == null || whole % 1 != 0.0 || whole < 1 || whole > 65535) return null
            out[k] = whole.toInt().toString()
        }
        for (k in listOf("cut", "end")) g[k]?.let { out[k] = LocalMath.plain(LocalClock.mark(it) ?: return null) }
        for (k in listOf("vnd", "vndb")) g[k]?.let { out[k] = (LocalMath.money(it) ?: return null).toString() }
        for (k in listOf("x", "y", "z")) g[k]?.let { out[k] = LocalMath.plain((if (it[0].isDigit()) LocalMath.written(it.trimEnd('.', ',')) else LocalMath.number(it)) ?: return null) }
        for (k in listOf("hex", "hexb")) g[k]?.let {
            val code = it.trimStart('#').uppercase()
            out[k] = if (code.length == 6) code else code.map { c -> "$c$c" }.joinToString("")
        }
        g["spot"]?.let { out["spot"] = (lookup(it, spots) ?: return null).first }
        if ("a" in g) out["sec"] = (LocalClock.duration(g) ?: return null).toString()
        if ("h" in g) out += LocalClock.timeOfDay(g) ?: return null
        g["text"]?.let {
            if (rule.id == "283" && book.repeat.matcher(it).find()) return null
            out["text"] = book.textTail.matcher(it).replaceAll("").trim().ifEmpty { return null }
            if (rule.id in ASKABLE && book.asks.matcher(out.getValue("text")).matches()) return null
        }
        g["cur"]?.let { said -> out["cur"] = fx.entries.first { (_, names) -> names.any { fold(it) == fold(said) } }.key }
        g["place"]?.let {
            val zone = lookup(it, zones) ?: return null
            out["zone"] = zone.first
            out["place"] = zone.second
        }
        g["when"]?.let { out["date"] = day(it) ?: return null }
        g["tel"]?.let {
            val tel = it.filter { c -> c in '0'..'9' || c == '+' }
            if (tel.trimStart('+').length < 3) return null
            out["tel"] = tel
        }
        for (k in listOf("q", "more")) g[k]?.let { out[k] = it.lowercase(Locale.ROOT) }
        g["expr"]?.let {
            if (rule.op == "calc" && "sure" !in rule.fixed && LocalMath.looksLikeDate(it)) return null
            val value = LocalMath.calculate(it) ?: return null
            out["expr"] = it.trim()
            out["out"] = value
        }
        g["v"]?.let {
            val digits = it.trimStart('-')
            val amount = (if (digits[0].isDigit()) LocalMath.written(digits) else LocalMath.number(digits)) ?: return null
            out["out"] = LocalMath.convert(if (it.startsWith("-")) -amount else amount, g.getValue("from"), g.getValue("to"), units, unitNames) ?: return null
        }
        g["app"]?.let {
            var name = it
            while (true) name = book.after.matcher(name).replaceAll("").takeIf { s -> s != name } ?: break
            if (book.notApp.matcher(name).find()) return null
            out["app"] = name
        }
        return out
    }

    companion object {
        const val MAX_LENGTH = 120

        private val PLATFORMS = setOf("pc", "android", "ios")

        /** Phần dữ liệu của luật, dành cho các hàm dùng chung. */
        private val DATA = setOf("as", "do", "then", "open", "say", "key", "name", "how", "many", "raw", "here", "hint")
        private val LINK = Regex("https?://\\S+|[\\p{L}\\p{N}_.+-]+@[\\p{L}\\p{N}_-]+(?:\\.[\\p{L}\\p{N}_-]+)+", RegexOption.IGNORE_CASE)
        private const val LINK_MARK = "httpslink"
        private const val MAIL_MARK = "a@b"

        /** Nội dung là danh sách, mỗi món cách nhau bằng dấu phẩy. */
        private val LISTS = setOf("167")

        /** "Việc hôm nay thế nào" là câu hỏi, không phải việc cần ghi. */
        private val ASKABLE = setOf("167", "168")
        private val DOMAIN = Regex("\\.[a-z]{2,}(?:/|$)")
        private val GROUP = Regex("\\(\\?<([a-z]+)>")
        private val MACRO = Regex("\\{([a-z]+)\\}")
        private val DAY = Regex("([0-9]{1,2})(?:[/-]| thang )([0-9]{1,2})(?:(?:[/-]| nam )([0-9]{4}))?")

        // "khoá" và "khóa" là một chữ, chỉ khác cách đặt dấu.
        private val TONES = listOf("oà òa oá óa oả ỏa oã õa oạ ọa", "oè òe oé óe oẻ ỏe oẽ õe oẹ ọe", "uỳ ùy uý úy uỷ ủy uỹ ũy uỵ ụy")
            .flatMap { it.split(" ").chunked(2) }.associate { it[0] to it[1] }
        private val TONE = Regex("(?<![qQ])(?:" + TONES.keys.joinToString("|") + ")(?!\\p{L})")

        /** Câu gõ không dấu. */
        internal fun unmarked(said: String) = fold(said) == said.lowercase(Locale.ROOT)

        private fun tones(text: String) = text.replace(TONE) { TONES.getValue(it.value) }

        /** Bỏ dấu câu, giữ dấu chấm, phẩy, hai chấm nằm giữa hai chữ số. */
        fun clean(text: String): String = tones(Normalizer.normalize(text, Normalizer.Form.NFC))
            .replace(Regex("[!?;\"“”…]+"), " ")
            .replace(Regex("(?<![0-9])[.,:]+|[.,:]+(?![0-9])"), " ")
            .replace(Regex("[\\s\\u00A0]+"), " ").trim()

        private fun list(a: JSONArray) = (0 until a.length()).map { a.getString(it) }
        private fun objects(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }
        private fun strings(o: JSONObject) = o.keys().asSequence().associateWith { o.getString(it) }
        private fun numbers(o: JSONObject) = o.keys().asSequence().associateWith { o.getDouble(it) }
        private fun lists(o: JSONObject) = o.keys().asSequence().associateWith { list(o.getJSONArray(it)) }
    }
}
