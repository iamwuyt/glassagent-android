import Foundation

/// Một câu đã nhận ra: tác vụ nào, làm gì (`op`) và với thông số nào.
public struct LocalMatch: Equatable, Sendable {
    public let id: String
    public let name: String
    public let tier: String
    public var op = ""
    public var args: [String: String] = [:]
    /// Việc nhờ máy khác trong mạng LAN làm.
    public var lan = false

    public init(id: String, name: String, tier: String, op: String = "", args: [String: String] = [:], lan: Bool = false) {
        self.id = id
        self.name = name
        self.tier = tier
        self.op = op
        self.args = args
        self.lan = lan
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
        let id, name, tier, op: String
        let lan: Bool
        let fixed: [String: String]
        let re: NSRegularExpression
        let groups: [String]
    }

    /// Bộ mẫu cho câu có dấu hoặc không dấu.
    private struct Book {
        let before, after, again, textTail, notApp, other: NSRegularExpression
        let rules: [Rule]
    }

    private let data: JSONObject
    private let platform: String
    private let macros: [String: String]
    private let units: [String: [String: Double]]
    private let unitNames: [String: String]
    private let zones: [String: [String]]
    private let days: [String: [String]]
    private let link: NSRegularExpression
    private var books: [Bool: Book] = [:]
    private let lock = NSLock()
    /// Các mùng 1 Tết sắp tới, dạng 2027-02-06.
    public let tet: [String]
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
        tet = o.strings("tet")
        tiers = Dictionary(uniqueKeysWithValues: o.list("actions").filter { $0.strings("on").contains(platform) }.map { ($0.str("id"), $0.str("tier")) })
        names = Dictionary(uniqueKeysWithValues: o.list("actions").map { ($0.str("id"), $0.str("name")) })
    }

    /// Bốn gợi ý: cho đoạn vừa copy trước (`copied`), rồi theo giờ trong ngày, cuối cùng tùy đang nối máy tính hay không.
    public func chips(hour: Int, linked: Bool, copied: [(label: String, say: String)] = []) -> [(label: String, say: String)] {
        guard let mine = data.obj("chips")?.obj(platform) else { return [] }
        let part = (5...11).contains(hour) ? "morning" : (12...17).contains(hour) ? "afternoon" : "evening"
        let rows = (mine[part] as? [[String]] ?? []) + [mine.strings(linked ? "linked" : "alone")]
        return Array((copied + rows.filter { $0.count == 2 }.map { (label: $0[0], say: $0[1]) }).prefix(4))
    }

    // MARK: Dựng mẫu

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
                rules.append(Rule(id: a.str("id"), name: a.str("name"), tier: a.str("tier"), op: r.str("op"), lan: a.bool("lan"), fixed: r["set"] as? [String: String] ?? [:], re: re, groups: names))
            }
        }
        let b = Book(
            before: compile("^" + data.str("before") + " ", plain), after: compile(" " + data.str("after") + "$", plain), again: word(data.str("repeat")),
            textTail: compile(data.str("text_tail"), plain), notApp: word(data.str("not_app")), other: word(data.obj("other")?.str(platform) ?? "$^"), rules: rules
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

    /// Bỏ dấu câu, giữ dấu chấm, phẩy, hai chấm nằm giữa hai chữ số.
    static func clean(_ text: String) -> String {
        var t = text.precomposedStringWithCanonicalMapping
        for (re, good) in tones { t = replace(t, re, good) }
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

    /// Tác vụ tại máy khớp với câu này, hoặc nil để chuyển cho AI.
    public func match(_ text: String) -> LocalMatch? {
        // Xét trước khi bỏ dấu câu, vì đường dẫn có dấu ? và dấu chấm.
        let whole = text.precomposedStringWithCanonicalMapping.trimmed
        if let tier = tiers["59"], let m = link.firstMatch(in: whole, range: NSRange(whole.startIndex..., in: whole)), let r = Range(m.range(at: 1), in: whole) {
            return LocalMatch(id: "59", name: names["59"] ?? "", tier: tier, op: "url", args: ["url": String(whole[r])])
        }
        guard text.count <= Self.maxLength, !text.trimmed.contains(where: \.isNewline) else { return nil }
        var said = Self.clean(text)
        let book = book(LocalMath.fold(said) == said.lowercased())
        // Thử cả câu gốc trước, vì "giúp", "cho tôi" đôi khi thuộc về nội dung cần nhắc.
        while !said.isEmpty {
            if let m = find(said, book) { return m }
            let shorter = Self.replace(Self.replace(said, book.before), book.after)
            if shorter == said { return nil }
            said = shorter
        }
        return nil
    }

    private func find(_ said: String, _ book: Book) -> LocalMatch? {
        let all = NSRange(said.startIndex..., in: said)
        for rule in book.rules {
            guard let m = rule.re.firstMatch(in: said, range: all) else { continue }
            var g: [String: String] = [:]
            for name in rule.groups {
                if let r = Range(m.range(withName: name), in: said), !r.isEmpty { g[name] = String(said[r]) }
            }
            // Câu nhắc tới máy khác thì không làm trên máy này, trừ khi chữ đó nằm trong nội dung cần nhắc.
            if !rule.lan, Self.found(book.other, in: g["text"].map { said.replacingOccurrences(of: $0, with: " ") } ?? said) { return nil }
            guard let args = args(rule, g, book) else { continue }
            var out = rule.fixed
            out["sure"] = nil
            return LocalMatch(id: rule.id, name: rule.name, tier: rule.tier, op: rule.op, args: out.merging(args) { $1 }, lan: rule.lan)
        }
        return nil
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
        if let s = g["px"] { out["px"] = s }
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
            if text.isEmpty { return nil }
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
        if let s = g["q"] { out["q"] = s.lowercased() }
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
