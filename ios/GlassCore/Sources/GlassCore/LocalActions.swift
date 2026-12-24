import Foundation

/// Một câu đã nhận ra: tác vụ nào, làm gì (`op`) và với thông số nào.
public struct LocalMatch: Equatable, Sendable {
    public let id: String
    public let name: String
    public let tier: String
    public var op = ""
    public var args: [String: String] = [:]
    /// Phần dành cho các hàm dùng chung, xem LocalCommon.
    public var data: [String: String] = [:]
    /// Việc nhờ máy khác trong mạng LAN làm.
    public var lan = false
    /// Câu mẫu đã điền thông số, để Lumi hỏi lại. {time} còn để trống vì tùy lúc đó là mấy giờ, xem `LocalGuess.label`.
    public var eg = ""
    /// Lý do nên hỏi lại dù câu nói rõ ràng: state (đổi trạng thái máy), wipe (dọn, xóa), lan (điều khiển máy khác).
    public var risk = ""

    public init(id: String, name: String, tier: String, op: String = "", args: [String: String] = [:], data: [String: String] = [:], lan: Bool = false, eg: String = "", risk: String = "") {
        self.id = id
        self.name = name
        self.tier = tier
        self.op = op
        self.args = args
        self.data = data
        self.lan = lan
        self.eg = eg
        self.risk = risk
    }

    /// Hàm sẽ chạy: tác vụ có sẵn mà luật trỏ tới, một hàm dùng chung, hoặc hàm riêng của tác vụ.
    public var act: String {
        data["as"] ?? (data["do"] != nil || data["then"] != nil ? "do" : data["open"] != nil ? "open" : data["say"] != nil ? "say" : id)
    }

    /// Các hàm dùng chung cho nhiều tác vụ.
    public static let shared: Set<String> = ["open", "say", "do", "saved"]

    /// Cùng câu lệnh nhưng mang mã của tác vụ sẽ chạy, cho luật trỏ sang tác vụ có sẵn. Tên giữ nguyên để danh sách hoàn tác đúng lời người dùng.
    public var turned: LocalMatch {
        Self.shared.contains(act) || act == id ? self : LocalMatch(id: act, name: name, tier: tier, op: op, args: args, data: data, lan: lan, eg: eg, risk: risk)
    }
}

/// Nhận ra câu lệnh làm được ngay tại máy, không cần hỏi AI. Luật nằm trong local-actions/rules.json, dùng chung nguyên văn cho
/// PC, Android và iPhone; mỗi luật phải khớp TRỌN câu nên câu phủ định, câu hỏi và câu nhiều việc tự rơi về AI.
/// Câu có dấu so với luật có dấu, câu gõ không dấu so với luật đã bỏ dấu.
public final class LocalActions: @unchecked Sendable {
    public static let label = "Cục bộ · 0 token"
    static let maxLength = 120
    /// Gợi ý khi vừa copy một link, hoặc một đoạn chữ thường.
    public static let copiedLink = [(label: "Mở link", say: "mở link vừa copy"), (label: "Tạo mã QR", say: "tạo mã qr"), (label: "Xóa mã theo dõi", say: "xóa mã theo dõi khỏi link")]
    public static let copiedText = [(label: "Bỏ định dạng", say: "bỏ định dạng"), (label: "Xóa dòng trống", say: "xóa dòng trống"), (label: "Đếm từ", say: "đếm từ")]

    private struct Rule {
        let id, name, tier, op, eg, risk: String
        let lan: Bool
        let fixed, data: [String: String]
        let re: NSRegularExpression
        let groups: [String]
    }

    /// Bộ mẫu cho câu có dấu hoặc không dấu.
    private struct Book {
        let before, after, again, textTail, notApp, other, asks: NSRegularExpression
        let site: [NSRegularExpression]
        let rules: [Rule]
        /// Câu trả lời cho câu hỏi của Lumi.
        let answers: [(kind: LocalGuess.Answer, re: NSRegularExpression)]
        /// Câu thiếu thông số, kèm vài câu đủ thông số để người dùng chọn.
        let missing: [(re: NSRegularExpression, tries: [String])]
    }

    private let data: JSONObject
    private let platform: String
    private let macros: [String: String]
    private let units: [String: [String: Double]]
    private let unitNames: [String: String]
    private let zones: [String: [String]]
    private let days: [String: [String]]
    private let spots: [String: [String]]
    private let link: NSRegularExpression
    private var books: [Bool: Book] = [:]
    private let lock = NSLock()
    private var guesser: LocalGuesser?
    private let guessLock = NSLock()
    /// Từ khiến một câu lạ không được đoán (đừng, không, và...), và từ của những lệnh không được đoán bừa (tắt, xóa...).
    let guards, heavy: [String]
    /// Các mùng 1 Tết sắp tới, dạng 2027-02-06.
    public let tet: [String]
    /// Ký hiệu tiền và các cách gọi, ví dụ USD: đô, đô la.
    public let fx: [String: [String]]
    /// Nhóm chi tiêu và từ khóa của từng nhóm.
    public let spend: [String: [String]]
    public let stretch, lunch, trip: [String]
    /// (hãng, mẫu mã vận đơn), mẫu chặt đứng trước.
    public let carriers: [(name: String, code: NSRegularExpression)]
    /// Tầng an toàn của từng tác vụ có trên máy này.
    public let tiers: [String: String]
    /// Tên của mọi tác vụ, kể cả tác vụ chỉ có trên máy khác.
    public let names: [String: String]

    public init?(json: Data, platform: String = "ios") {
        guard let o = Json.object(json), let m = o["macros"] as? [String: String],
              let u = try? NSRegularExpression(pattern: "^(?:" + o.str("url") + ")$", options: .caseInsensitive) else { return nil }
        data = o
        self.platform = platform
        macros = m
        link = u
        units = (o.obj("units") ?? [:]).compactMapValues { ($0 as? [String: NSNumber])?.mapValues(\.doubleValue) }
        unitNames = o["unit_names"] as? [String: String] ?? [:]
        zones = o["zones"] as? [String: [String]] ?? [:]
        days = o["days"] as? [String: [String]] ?? [:]
        spots = o["spots"] as? [String: [String]] ?? [:]
        tet = o.strings("tet")
        fx = o["fx"] as? [String: [String]] ?? [:]
        spend = o["spend"] as? [String: [String]] ?? [:]
        (guards, heavy) = (o.strings("guard"), o.strings("heavy"))
        (stretch, lunch, trip) = (o.strings("stretch"), o.strings("lunch"), o.strings("trip"))
        carriers = (o["carriers"] as? [[String]] ?? []).compactMap { row in
            row.count == 2 ? (try? NSRegularExpression(pattern: "^(?:" + row[1] + ")$")).map { (row[0], $0) } : nil
        }
        tiers = Dictionary(uniqueKeysWithValues: o.list("actions").filter { $0.strings("on").contains(platform) }.map { ($0.str("id"), $0.str("tier")) })
        names = Dictionary(uniqueKeysWithValues: o.list("actions").map { ($0.str("id"), $0.str("name")) })
    }

    /// Hàm mà các luật của máy này trỏ tới, kèm tầng an toàn, để kiểm thử biết mã nào còn thiếu hàm.
    var acts: Set<[String]> {
        Set(book(false).rules.map { [LocalMatch(id: $0.id, name: $0.name, tier: $0.tier, data: $0.data).act, $0.tier] } + ["59", "138"].map { [$0, tiers[$0] ?? ""] })
    }

    /// Bốn gợi ý: cho đoạn vừa copy trước (`copied`), rồi theo giờ trong ngày, cuối cùng tùy đang nối máy tính hay không.
    public func chips(hour: Int, linked: Bool, copied: [(label: String, say: String)] = []) -> [(label: String, say: String)] {
        guard let mine = data.obj("chips")?.obj(platform) else { return [] }
        let part = (5...11).contains(hour) ? "morning" : (12...17).contains(hour) ? "afternoon" : "evening"
        let rows = (mine[part] as? [[String]] ?? []) + [mine.strings(linked ? "linked" : "alone")]
        return Array((copied + rows.filter { $0.count == 2 }.map { (label: $0[0], say: $0[1]) }).prefix(4))
    }

    // MARK: Dựng mẫu

    private static let platforms: Set<String> = ["pc", "android", "ios"]
    /// Phần dữ liệu của luật, dành cho các hàm dùng chung.
    private static let dataKeys: Set<String> = ["as", "do", "then", "open", "say", "key", "name", "how", "many", "raw", "here", "hint"]

    /// Tách phần dữ liệu cho hàm dùng chung và phần thông số. Mục trùng tên nền tảng thì chỉ nền tảng đó dùng, chuỗi rỗng nghĩa là bỏ khóa đó.
    private func split(_ action: JSONObject, _ rule: JSONObject) -> (data: [String: String], fixed: [String: String]) {
        let parts = [action.obj("data"), rule.obj("set")].compactMap { $0 }
        var all: [String: String] = [:]
        for o in parts + parts.compactMap({ $0.obj(platform) }) {
            for (k, v) in o where !Self.platforms.contains(k) { all[k] = v as? String }
        }
        return (all.filter { Self.dataKeys.contains($0.key) && !$0.value.isEmpty }, all.filter { !Self.dataKeys.contains($0.key) })
    }

    private func compile(_ pattern: String, _ plain: Bool) -> NSRegularExpression {
        var p = pattern
        for _ in 0..<4 {
            for (name, value) in macros { p = p.replacingOccurrences(of: "{\(name)}", with: value) }
        }
        // Luật hỏng là lỗi của tệp trong app, LocalActionsTests bắt được trước khi phát hành.
        return try! NSRegularExpression(pattern: plain ? LocalMath.fold(p) : p, options: .caseInsensitive)
    }

    private func book(_ plain: Bool) -> Book {
        lock.lock()
        defer { lock.unlock() }
        if let b = books[plain] { return b }
        func word(_ s: String) -> NSRegularExpression { compile("(?:^| )" + s + "(?: |$)", plain) }
        var rules: [Rule] = []
        for a in data.list("actions") where a.strings("on").contains(platform) {
            for r in a.list("rules") where r["on"] == nil || r.strings("on").contains(platform) {
                let re = compile("^(?:" + r.str("re") + ")$", plain) // neo hai đầu: phải khớp trọn câu
                let names = Self.groupName.matches(in: re.pattern, range: NSRange(re.pattern.startIndex..., in: re.pattern)).compactMap { m in
                    Range(m.range(at: 1), in: re.pattern).map { String(re.pattern[$0]) }
                }
                let own = split(a, r)
                rules.append(Rule(id: a.str("id"), name: a.str("name"), tier: a.str("tier"), op: r.str("op"), eg: r.str("eg"), risk: r.str("risk"), lan: a.bool("lan"), fixed: own.fixed, data: own.data, re: re, groups: names))
            }
        }
        let b = Book(
            before: compile("^" + data.str("before") + " ", plain), after: compile(" " + data.str("after") + "$", plain), again: word(data.str("repeat")),
            textTail: compile(data.str("text_tail"), plain), notApp: word(data.str("not_app")), other: word(data.obj("other")?.str(platform) ?? "$^"),
            asks: compile("^(?:" + data.str("asks") + ")$", plain), site: data.strings("site").map { compile("^(?:" + $0 + ")$", plain) }, rules: rules,
            answers: [LocalGuess.Answer.ai, .no, .yes].map { ($0, compile("^(?:" + (data.obj("answers")?.str($0.rawValue) ?? "$^") + ")$", plain)) },
            missing: data.list("missing").map { (compile("^(?:" + $0.str("re") + ")$", plain), $0.strings("try")) }
        )
        books[plain] = b
        return b
    }

    private static let groupName = try! NSRegularExpression(pattern: #"\(\?<([a-z]+)>"#)

    // "khoá" và "khóa" là một chữ, chỉ khác cách đặt dấu.
    private static let tones: [(NSRegularExpression, String)] = {
        let pairs = ["oà òa oá óa oả ỏa oã õa oạ ọa", "oè òe oé óe oẻ ỏe oẽ õe oẹ ọe", "uỳ ùy uý úy uỷ ủy uỹ ũy uỵ ụy"].joined(separator: " ").components(separatedBy: " ")
        return stride(from: 0, to: pairs.count, by: 2).map { i in
            (try! NSRegularExpression(pattern: "(?<![qQ])" + pairs[i].precomposedStringWithCanonicalMapping + #"(?!\p{L})"#), pairs[i + 1].precomposedStringWithCanonicalMapping)
        }
    }()

    private static func toned(_ text: String) -> String { tones.reduce(text) { replace($0, $1.0, $1.1) } }

    /// Bỏ dấu câu, giữ dấu chấm, phẩy, hai chấm nằm giữa hai chữ số.
    static func clean(_ text: String) -> String {
        var t = toned(text.precomposedStringWithCanonicalMapping)
        for p in [#"[!?;"“”…]+"#, "(?<![0-9])[.,:]+|[.,:]+(?![0-9])", #"[\s\u00A0]+"#] {
            t = t.replacingOccurrences(of: p, with: " ", options: .regularExpression)
        }
        return t.trimmed
    }

    private static func replace(_ s: String, _ re: NSRegularExpression, _ with: String = "") -> String {
        re.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: with)
    }

    private static func found(_ re: NSRegularExpression, in s: String) -> Bool {
        re.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) != nil
    }

    // MARK: Nhận câu

    private static let links = try! NSRegularExpression(pattern: #"https?://\S+|[\p{L}\p{N}_.+-]+@[\p{L}\p{N}_-]+(?:\.[\p{L}\p{N}_-]+)+"#, options: .caseInsensitive)
    private static let linkMark = "httpslink", mailMark = "a@b"

    /// Câu gõ không dấu, so với bộ luật đã bỏ dấu.
    static func unmarked(_ said: String) -> Bool { LocalMath.fold(said) == said.lowercased() }

    /// Tác vụ tại máy khớp với câu này, hoặc nil để chuyển cho AI.
    public func match(_ text: String) -> LocalMatch? { matches(text, most: 1).first }

    /// Như `match` nhưng kèm độ tin cậy và tối đa hai lệnh gần nghĩa. `near`: đoán cả câu chưa luật nào khớp trọn.
    public func guess(_ text: String, near: Bool = true, habits: PersonalHabits? = nil, now: Date = Date(), _ cal: Calendar = .local) -> LocalGuess? {
        guessLock.lock()
        let g = guesser ?? LocalGuesser(self)
        guesser = g
        guessLock.unlock()
        return g.guess(text, self, near: near, habits: habits, now: now, cal)
    }

    /// Dựng sẵn bộ luật và bộ câu mẫu ở luồng nền, để câu lệnh đầu tiên không bị khựng.
    public func warmUp() {
        for s in ["tắt tiếng", "tat tieng"] { _ = guess(s) }
    }

    /// "Đúng rồi", "hủy" hoặc "hỏi AI"; nil khi nói câu khác.
    public func answer(_ text: String) -> LocalGuess.Answer? {
        let said = Self.clean(text), book = book(Self.unmarked(said))
        for s in shortened(said, book) where !s.isEmpty {
            if let a = book.answers.first(where: { Self.found($0.re, in: s) }) { return a.kind }
        }
        return nil
    }

    /// Mọi tác vụ có luật khớp trọn câu, theo thứ tự ưu tiên.
    func matches(_ text: String, most: Int = .max) -> [LocalMatch] {
        // Xét trước khi bỏ dấu câu, vì đường dẫn có dấu ? và dấu chấm.
        let whole = text.precomposedStringWithCanonicalMapping.trimmed
        if let url = Self.first(link, in: whole) { return fixed("59", "url", ["url": url], "mở " + url) }
        if let site = site(whole) { return fixed("138", "", ["site": site], "kiểm tra trang \(site) còn sống không") }
        // `clean` bỏ dấu chấm và hai chấm nên cất link, địa chỉ email đi trước.
        let kept = Self.links.firstMatch(in: whole, range: NSRange(whole.startIndex..., in: whole)).flatMap { Range($0.range, in: whole) }.map { String(whole[$0]) }
        let short = kept.map { whole.replacingOccurrences(of: $0, with: $0.contains("@") && !$0.contains("://") ? Self.mailMark : Self.linkMark) } ?? whole
        guard short.count <= Self.maxLength, !short.contains(where: \.isNewline) else { return [] }
        let said = Self.clean(short)
        func back(_ s: String) -> String { kept.map { s.replacingOccurrences(of: Self.mailMark, with: $0).replacingOccurrences(of: Self.linkMark, with: $0) } ?? s }
        return tried(said, plain: Self.unmarked(said), most: most).map { m in
            var m = m
            m.args = m.args.mapValues(back)
            m.eg = back(m.eg)
            return withCommas(m, whole)
        }
    }

    /// Thử cả câu gốc trước, vì "giúp", "cho tôi" đôi khi thuộc về nội dung cần nhắc.
    func tried(_ said: String, plain: Bool, most: Int) -> [LocalMatch] {
        let book = book(plain)
        for s in shortened(said, book) where !s.isEmpty {
            let found = find(s, book, most)
            if !found.isEmpty { return found }
        }
        return []
    }

    /// Câu gốc, rồi câu đã bỏ từng lượt lời đưa đẩy ở đầu và cuối.
    private func shortened(_ said: String, _ book: Book) -> [String] {
        var all = [said]
        while true {
            let shorter = Self.replace(Self.replace(all[all.count - 1], book.before), book.after)
            if shorter == all[all.count - 1] { return all }
            all.append(shorter)
        }
    }

    /// Bỏ mọi lời đưa đẩy ở đầu và cuối câu.
    func bare(_ said: String) -> String { shortened(said, book(Self.unmarked(said))).last! }

    func elsewhere(_ said: String) -> Bool { Self.found(book(Self.unmarked(said)).other, in: said) }

    /// Câu thiếu thông số, như "hẹn giờ": vài lệnh đủ thông số để người dùng chọn.
    func missing(_ said: String) -> [LocalMatch] {
        let bare = bare(said)
        return Array(book(Self.unmarked(said)).missing.filter { Self.found($0.re, in: bare) }.flatMap(\.tries).compactMap(match).prefix(3))
    }

    /// Câu mẫu của các luật không cần thông số.
    var examples: [(id: String, op: String, eg: String)] { book(false).rules.filter { !$0.eg.contains("{") }.map { ($0.id, $0.op, $0.eg) } }

    private func fixed(_ id: String, _ op: String, _ args: [String: String], _ eg: String) -> [LocalMatch] {
        tiers[id].map { [LocalMatch(id: id, name: names[id] ?? "", tier: $0, op: op, args: args, eg: eg)] } ?? []
    }

    /// Điền thông số đã hiểu vào câu mẫu.
    private static func told(_ eg: String, _ g: [String: String], _ args: [String: String]) -> String {
        var out = eg
        for m in macro.matches(in: eg, range: NSRange(eg.startIndex..., in: eg)).reversed() {
            guard let all = Range(m.range, in: eg), let name = Range(m.range(at: 1), in: eg) else { continue }
            let k = String(eg[name]), value: String?
            switch k {
            case "time": continue
            case "clock": value = args["time"]
            case "len": value = args["sec"].flatMap(Int.init).map(LocalClock.spokenLength)
            case "text", "app": value = args[k] ?? g[k]
            default: value = g[k]
            }
            // Đi từ cuối lên đầu nên các vị trí phía trước vẫn đúng.
            out.replaceSubrange(all, with: value ?? "")
        }
        return out
    }

    private static let macro = try! NSRegularExpression(pattern: #"\{([a-z]+)\}"#)

    /// Nhóm bắt đầu tiên của mẫu khớp.
    private static func first(_ re: NSRegularExpression, in s: String) -> String? {
        re.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)).flatMap { Range($0.range(at: 1), in: s) }.map { String(s[$0]) }
    }

    /// Tên miền trong câu "kiểm tra trang a.vn có sống không", nil nếu câu nói việc khác.
    private func site(_ whole: String) -> String? {
        var raw = whole
        while let c = raw.last, "?!. ".contains(c) { raw.removeLast() }
        guard raw.count <= Self.maxLength else { return nil }
        for re in book(Self.unmarked(raw)).site {
            if let name = Self.first(re, in: raw)?.lowercased(), name.range(of: #"\.[a-z]{2,}(?:/|$)"#, options: .regularExpression) != nil { return name }
        }
        return nil
    }

    /// Nội dung là danh sách, mỗi món cách nhau bằng dấu phẩy.
    private static let lists: Set<String> = ["167"]
    /// "Việc hôm nay thế nào" là câu hỏi, không phải việc cần ghi.
    private static let askable: Set<String> = ["167", "168"]

    /// Trả lại dấu phẩy mà `clean` đã bỏ, để tách được "sữa, trứng" thành hai món.
    private func withCommas(_ m: LocalMatch, _ raw: String) -> LocalMatch {
        guard let text = m.args["text"] else { return m }
        let whole = m.data["raw"] != nil // chữ ký, ghi chú: giữ nguyên mọi dấu câu người dùng đã gõ
        guard whole || Self.lists.contains(m.id) && raw.contains(",") else { return m }
        let pattern = text.components(separatedBy: " ").map(NSRegularExpression.escapedPattern).joined(separator: whole ? #"[\s.,:!?;"“”…]+"# : #"[\s,]+"#)
        let kept = whole ? Self.toned(raw) : Self.clean(raw.replacingOccurrences(of: ", ", with: " 0,0 ")).replacingOccurrences(of: " 0,0 ", with: ", ")
        guard let r = kept.range(of: pattern, options: .regularExpression) else { return m }
        var out = m
        out.args["text"] = String(kept[r])
        return out
    }

    private func find(_ said: String, _ book: Book, _ most: Int) -> [LocalMatch] {
        var found: [LocalMatch] = []
        let all = NSRange(said.startIndex..., in: said)
        for rule in book.rules {
            guard let m = rule.re.firstMatch(in: said, range: all) else { continue }
            var g: [String: String] = [:]
            for name in rule.groups {
                if let r = Range(m.range(withName: name), in: said), !r.isEmpty { g[name] = String(said[r]) }
            }
            // Câu nhắc tới máy khác thì không làm trên máy này, trừ khi chữ đó nằm trong nội dung cần nhắc.
            if !rule.lan, rule.data["here"] == nil, Self.found(book.other, in: g["text"].map { said.replacingOccurrences(of: $0, with: " ") } ?? said) { return found }
            guard let args = args(rule, g, book) else { continue }
            var out = rule.fixed
            out["sure"] = nil
            found.append(LocalMatch(id: rule.id, name: rule.name, tier: rule.tier, op: rule.op, args: out.merging(args) { $1 }, data: rule.data, lan: rule.lan, eg: Self.told(rule.eg, g, args), risk: rule.risk))
            if found.count == most { break }
        }
        return found
    }

    private func lookup(_ name: String, _ table: [String: [String]]) -> (String, String)? {
        let low = LocalMath.fold(name)
        for (key, names) in table {
            if let spoken = names.first(where: { LocalMath.fold($0) == low }) { return (key, spoken) }
        }
        return nil
    }

    private static let dayPattern = try! NSRegularExpression(pattern: "^([0-9]{1,2})(?:[/-]| thang )([0-9]{1,2})(?:(?:[/-]| nam )([0-9]{4}))?$")

    private func day(_ said: String) -> String? {
        let text = LocalMath.fold(said).replacingOccurrences(of: "^(?:ngay|le) ", with: "", options: .regularExpression)
        if let known = lookup(text, days) ?? lookup("ngay " + text, days) { return known.0 }
        guard let m = Self.dayPattern.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)) else { return nil }
        let p = (1...3).compactMap { Range(m.range(at: $0), in: text).flatMap { Int(text[$0]) } }
        return (1...31).contains(p[0]) && (1...12).contains(p[1]) ? p.map(String.init).joined(separator: "/") : nil
    }

    /// Đổi các đoạn bắt được thành thông số. nil: đoạn bắt được không hợp lệ, coi như luật không khớp.
    private func args(_ rule: Rule, _ g: [String: String], _ book: Book) -> [String: String]? {
        var out: [String: String] = [:]
        if let s = g["n"] {
            guard let n = LocalMath.number(s), n <= 100 else { return nil }
            out["n"] = LocalMath.plain(n)
        }
        for k in ["px", "stamp"] { if let s = g[k] { out[k] = s } }
        for k in ["first", "last", "port", "work", "rest"] {
            guard let s = g[k] else { continue }
            guard let n = LocalMath.number(s), n == n.rounded(), (1...65535).contains(n) else { return nil }
            out[k] = String(Int(n))
        }
        for k in ["cut", "end"] {
            guard let s = g[k] else { continue }
            guard let at = LocalClock.mark(s) else { return nil }
            out[k] = LocalMath.plain(at)
        }
        for k in ["vnd", "vndb"] {
            guard let s = g[k] else { continue }
            guard let n = LocalMath.money(s) else { return nil }
            out[k] = String(n)
        }
        for k in ["x", "y", "z"] {
            guard var s = g[k] else { continue }
            let written = s.first?.isNumber == true
            while written, let c = s.last, ".,".contains(c) { s.removeLast() }
            guard let n = written ? LocalMath.written(s) : LocalMath.number(s) else { return nil }
            out[k] = LocalMath.plain(n)
        }
        for k in ["hex", "hexb"] {
            guard let code = g[k]?.drop(while: { $0 == "#" }).uppercased() else { continue }
            out[k] = code.count == 6 ? code : code.map { "\($0)\($0)" }.joined()
        }
        if let s = g["cur"].map(LocalMath.fold) { out["cur"] = fx.first { $0.value.contains { LocalMath.fold($0) == s } }?.key }
        if let s = g["spot"] {
            guard let spot = lookup(s, spots) else { return nil }
            out["spot"] = spot.0
        }
        if g["a"] != nil {
            guard let s = LocalClock.duration(g) else { return nil }
            out["sec"] = String(s)
        }
        if g["h"] != nil {
            guard let t = LocalClock.timeOfDay(g) else { return nil }
            out.merge(t) { $1 }
        }
        if let s = g["text"] {
            if rule.id == "283", Self.found(book.again, in: s) { return nil }
            let text = Self.replace(s, book.textTail).trimmed
            if text.isEmpty || Self.askable.contains(rule.id) && Self.found(book.asks, in: text) { return nil }
            out["text"] = text
        }
        if let s = g["place"] {
            guard let zone = lookup(s, zones) else { return nil }
            out["zone"] = zone.0
            out["place"] = zone.1
        }
        if let s = g["when"] {
            guard let d = day(s) else { return nil }
            out["date"] = d
        }
        if let s = g["tel"] {
            let tel = s.filter { "+0123456789".contains($0) }
            guard tel.drop(while: { $0 == "+" }).count >= 3 else { return nil }
            out["tel"] = tel
        }
        for k in ["q", "more"] { if let s = g[k] { out[k] = s.lowercased() } }
        if let s = g["expr"] {
            if rule.op == "calc", rule.fixed["sure"] == nil, LocalMath.looksLikeDate(s) { return nil }
            guard let value = LocalMath.calculate(s) else { return nil }
            out["expr"] = s.trimmed
            out["out"] = value
        }
        if let s = g["v"], let from = g["from"], let to = g["to"] {
            let digits = String(s.drop { $0 == "-" })
            guard let n = digits.first?.isNumber == true ? LocalMath.written(digits) : LocalMath.number(digits),
                  let text = LocalMath.convert(s.hasPrefix("-") ? -n : n, from, to, units: units, names: unitNames) else { return nil }
            out["out"] = text
        }
        if var name = g["app"] {
            while true {
                let shorter = Self.replace(name, book.after)
                if shorter == name { break }
                name = shorter
            }
            if Self.found(book.notApp, in: name) { return nil }
            out["app"] = name
        }
        return out
    }
}
