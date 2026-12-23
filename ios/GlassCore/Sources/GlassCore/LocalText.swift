import Foundation

/// Sửa đoạn chữ vừa copy. PC (text.py) và Android (LocalText.kt) dùng cùng quy tắc, đối chiếu bằng local_phrases.json.
public enum LocalText {
    public struct Count: Equatable, Sendable {
        public let words, chars, solid, lines: Int
    }

    private static func regex(_ p: String) -> NSRegularExpression { try! NSRegularExpression(pattern: p, options: .caseInsensitive) }

    private static let url = regex(#"https?://[^\s\u00A0<>"']+"#)
    private static let trackers: Set<String> = [
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "yclid", "ttclid", "twclid", "igshid", "igsh", "mibextid", "srsltid",
        "mc_cid", "mc_eid", "_ga", "_gl", "_hsenc", "_hsmi", "ref_src", "ref_url", "vero_id", "oly_enc_id", "spm", "scm",
    ]
    /// Nơi "si" chỉ là mã người chia sẻ.
    private static let shareId = regex(#"^https?://(?:[a-z0-9-]+\.)*(?:youtube\.com|youtu\.be|spotify\.com)/"#)
    private static let amp = regex(#"(https?://\S+)|[ \t]*(?:&(?:amp;)?)+[ \t]*"#)

    /// Thay từng đoạn khớp bằng kết quả của `change`.
    private static func rewrite(_ text: String, _ re: NSRegularExpression, _ change: (NSTextCheckingResult, String, NSString) -> String) -> String {
        let s = text as NSString
        var out = "", at = 0
        for m in re.matches(in: text, range: NSRange(location: 0, length: s.length)) {
            out += s.substring(with: NSRange(location: at, length: m.range.location - at)) + change(m, s.substring(with: m.range), s)
            at = m.range.location + m.range.length
        }
        return out + s.substring(from: at)
    }

    private static func lines(_ text: String) -> [String] {
        text.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n").components(separatedBy: "\n")
    }

    /// Chữ thuần: bỏ ký tự vô hình mà trang web và Word hay chèn.
    public static func plain(_ text: String) -> String {
        var out = String.UnicodeScalarView()
        for c in text.unicodeScalars {
            switch c.value {
            case 0xA0, 0x202F: out.append(" ")
            case 0x200B, 0x2060, 0xFEFF, 0xAD: break
            default: out.append(c)
            }
        }
        return String(out)
    }

    public static func recase(_ text: String, _ op: String) -> String {
        if op == "upper" { return text.uppercased() }
        if op == "lower" { return text.lowercased() }
        var fresh = true, out = ""
        for c in text {
            out += !c.isLetter ? String(c) : fresh ? c.uppercased() : c.lowercased()
            fresh = c.isWhitespace || fresh && !c.isLetter && !c.isNumber
        }
        return out
    }

    /// Bỏ dòng trống, gộp khoảng trắng thừa.
    public static func tidy(_ text: String) -> String {
        lines(plain(text)).map { $0.replacingOccurrences(of: "[ \t]+", with: " ", options: .regularExpression).trimmed }.filter { !$0.isEmpty }.joined(separator: "\n")
    }

    public static func count(_ text: String) -> Count {
        let t = lines(text.precomposedStringWithCanonicalMapping).joined(separator: "\n")
        let words = t.components(separatedBy: .whitespacesAndNewlines).filter { $0.contains { $0.isLetter || $0.isNumber } }
        let solid = t.unicodeScalars.filter { !$0.properties.isWhitespace }.count
        var rows = t.components(separatedBy: "\n")
        while rows.count > 1, rows.last == "" { rows.removeLast() }
        return Count(words: words.count, chars: t.unicodeScalars.filter { $0 != "\n" }.count, solid: solid, lines: rows.count)
    }

    /// Đổi "&" thành "và", không đụng tới link.
    public static func ampersand(_ text: String) -> String {
        text.components(separatedBy: "\n").map { line in
            rewrite(line, amp) { m, found, whole in
                if m.range(at: 1).location != NSNotFound { return found }
                return (m.range.location == 0 ? "" : " ") + "và" + (m.range.location + m.range.length == whole.length ? "" : " ")
            }
        }.joined(separator: "\n")
    }

    public static func links(_ text: String) -> [String] {
        let s = text as NSString
        return url.matches(in: text, range: NSRange(location: 0, length: s.length)).map { m in
            var link = s.substring(with: m.range)
            while let last = link.last, ".,;:!?)]}".contains(last) { link.removeLast() }
            return link
        }
    }

    /// Bỏ tham số theo dõi khỏi mọi link trong đoạn, giữ nguyên phần còn lại.
    public static func cleanLinks(_ text: String) -> String {
        rewrite(text, url) { _, found, _ in
            let cut = found.firstIndex(of: "#") ?? found.endIndex
            let anchor = found[cut...], link = found[..<cut]
            guard let mark = link.firstIndex(of: "?") else { return found }
            let page = String(link[..<mark])
            let shares = shareId.firstMatch(in: page, range: NSRange(page.startIndex..., in: page)) != nil
            let keep = link[link.index(after: mark)...].split(separator: "&", omittingEmptySubsequences: false).filter { part in
                let name = part.prefix { $0 != "=" }.lowercased()
                return !(name.hasPrefix("utm_") || trackers.contains(name) || name == "si" && shares)
            }.joined(separator: "&")
            return page + (keep.isEmpty ? "" : "?" + keep) + anchor
        }
    }

    // MARK: Dòng

    private static let alphabet: [Character: Int] = Dictionary(uniqueKeysWithValues: "aăâbcdđeêfghijklmnoôơpqrstuưvwxyz".enumerated().map { ($0.element, $0.offset) })
    private static let tones: [UInt32] = [0x300, 0x309, 0x303, 0x301, 0x323] // huyền, hỏi, ngã, sắc, nặng

    /// Khóa xếp theo bảng chữ cái tiếng Việt: so chữ trước, giống nhau hết mới so dấu.
    private static func order(_ line: String) -> [[Int]] {
        var letters: [Int] = [], marks: [Int] = []
        for c in line.trimmed.lowercased().precomposedStringWithCanonicalMapping {
            let parts = String(c).decomposedStringWithCanonicalMapping.unicodeScalars
            let bare = String(String.UnicodeScalarView(parts.filter { !tones.contains($0.value) })).precomposedStringWithCanonicalMapping
            let base = bare.first ?? c, code = Int(base.unicodeScalars.first!.value)
            letters.append(alphabet[base].map { 1000 + $0 } ?? (code < 1000 ? code : 2000 + code))
            marks.append(parts.lazy.compactMap { tones.firstIndex(of: $0.value) }.first.map { $0 + 1 } ?? 0)
        }
        return [letters, marks]
    }

    public static func sortLines(_ text: String, down: Bool = false) -> String {
        let rows = lines(text).filter { !$0.trimmed.isEmpty }.enumerated().map { (i: $0.offset, line: $0.element, key: order($0.element)) }
        return rows.sorted { a, b in
            for k in 0...1 where a.key[k] != b.key[k] {
                return down ? b.key[k].lexicographicallyPrecedes(a.key[k]) : a.key[k].lexicographicallyPrecedes(b.key[k])
            }
            return a.i < b.i
        }.map(\.line).joined(separator: "\n")
    }

    /// Giữ lần gặp đầu tiên của mỗi dòng; dòng trống để nguyên.
    public static func uniqueLines(_ text: String) -> String {
        var seen = Set<String>()
        return lines(text).filter { $0.trimmed.isEmpty || seen.insert($0.trimmed).inserted }.joined(separator: "\n")
    }

    // MARK: Mã

    private static let jsonPart = try! NSRegularExpression(pattern: #""(?:[^"\\]|\\.)*"|[\[\]{},:]|[^\s\[\]{},:"]+"#)
    private static let plainValue = try! NSRegularExpression(pattern: #"^(?:-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][-+]?[0-9]+)?|true|false|null)$"#)

    /// Xếp lại khoảng trắng của JSON, giữ nguyên thứ tự khóa và cách viết số. nil nếu không phải JSON.
    public static func json(_ text: String, pretty: Bool) -> String? {
        var body = text.trimmed
        if body.unicodeScalars.first?.value == 0xFEFF { body.unicodeScalars.removeFirst() }
        guard (try? JSONSerialization.jsonObject(with: Data(body.utf8), options: .fragmentsAllowed)) != nil else { return nil }
        let s = body as NSString
        let tokens = jsonPart.matches(in: body, range: NSRange(location: 0, length: s.length)).map { s.substring(with: $0.range) }
        // Bộ đọc của Apple nhận vài thứ không đúng chuẩn như dấu phẩy thừa.
        for (i, t) in tokens.enumerated() {
            if t == ",", i + 1 >= tokens.count || ["]", "}", ","].contains(tokens[i + 1]) { return nil }
            if !"\"[]{},:".contains(t.first!), plainValue.firstMatch(in: t, range: NSRange(t.startIndex..., in: t)) == nil { return nil }
        }
        guard pretty else { return tokens.joined() }
        var out = "", depth = 0
        func line() -> String { "\n" + String(repeating: "  ", count: depth) }
        for (i, t) in tokens.enumerated() {
            if t == "[" || t == "{", i + 1 < tokens.count, tokens[i + 1] != "]", tokens[i + 1] != "}" {
                depth += 1
                out += t + line()
            } else if t == "]" || t == "}", tokens[i - 1] != "[", tokens[i - 1] != "{" {
                depth -= 1
                out += line() + t
            } else { out += t == "," ? "," + line() : t == ":" ? ": " : t }
        }
        return out
    }

    private static let quoted = try! NSRegularExpression(pattern: #""(?:[^"\\]|\\.)*"|'(?:[^'\\]|\\.)*'"#)

    /// Bỏ chú thích và khoảng trắng thừa của CSS, không đụng tới chữ trong dấu nháy.
    public static func smallCss(_ text: String) -> String {
        let css = text.replacingOccurrences(of: #"/\*[\s\S]*?\*/"#, with: "", options: .regularExpression)
        func squeeze(_ s: String) -> String {
            [(#"\s+"#, " "), (#"\s*([{};,>])\s*"#, "$1"), (#":\s+"#, ":"), (";\\}", "}")].reduce(s) { $0.replacingOccurrences(of: $1.0, with: $1.1, options: .regularExpression) }
        }
        let s = css as NSString
        var out = "", at = 0
        for m in quoted.matches(in: css, range: NSRange(location: 0, length: s.length)) {
            out += squeeze(s.substring(with: NSRange(location: at, length: m.range.location - at))) + s.substring(with: m.range)
            at = m.range.location + m.range.length
        }
        return (out + squeeze(s.substring(from: at))).trimmed
    }

    public static func toBase64(_ text: String) -> String { Data(text.utf8).base64EncodedString() }

    /// nil nếu không phải Base64 của một đoạn chữ.
    public static func fromBase64(_ text: String) -> String? {
        var t = text.components(separatedBy: .whitespacesAndNewlines).joined().replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        while t.hasSuffix("=") { t.removeLast() }
        t += String(repeating: "=", count: (4 - t.utf8.count % 4) % 4)
        return Data(base64Encoded: t).flatMap { String(data: $0, encoding: .utf8) }
    }

    public static func toUrl(_ text: String) -> String {
        var ok = CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789")
        ok.insert(charactersIn: "-._~")
        return text.addingPercentEncoding(withAllowedCharacters: ok) ?? text
    }

    /// nil nếu mã hỏng.
    public static func fromUrl(_ text: String) -> String? {
        let raw = Array(text.utf8)
        var out: [UInt8] = [], i = 0
        while i < raw.count {
            if raw[i] == 0x25, i + 2 < raw.count, let hex = String(bytes: raw[(i + 1)...(i + 2)], encoding: .utf8), hex.allSatisfy(\.isHexDigit), let v = UInt8(hex, radix: 16) {
                out.append(v)
                i += 3
            } else {
                out.append(raw[i] == 0x2B ? 0x20 : raw[i])
                i += 1
            }
        }
        return String(bytes: out, encoding: .utf8)
    }

    /// Mốc Unix trong đoạn chữ, nhận cả giây lẫn mili giây.
    public static func unixSeconds(_ text: String) -> Double? {
        let t = text.trimmed
        guard t.range(of: #"^(?:[0-9]{9,10}|[0-9]{12,13})(?:\.[0-9]+)?$"#, options: .regularExpression) != nil else { return nil }
        let whole = t.prefix { $0 != "." }
        return Double(whole).map { whole.count > 10 ? $0 / 1000 : $0 }
    }

    // MARK: Lọc và xếp dòng

    private static let email = regex(#"[A-Z0-9._%+-]+@[A-Z0-9-]+(?:\.[A-Z0-9-]+)+"#)
    private static let phone = regex(#"(?<![0-9])(?:\+?84|0)(?:[ .()-]{0,2}[0-9]){9,10}(?![0-9])"#)
    private static let number = regex(#"(?<![\p{L}\p{N}_.,/])(-?)([0-9][0-9.,]*)(?![0-9.,]) ?(k|tr|triệu|đ|vnđ|vnd|%)?(?![\p{L}\p{N}_/])"#)

    private static func found(_ re: NSRegularExpression, _ text: String) -> [String] {
        let s = text as NSString
        return re.matches(in: text, range: NSRange(location: 0, length: s.length)).map { s.substring(with: $0.range) }
    }

    private static func once(_ items: [String]) -> String {
        var seen = Set<String>()
        return items.filter { seen.insert($0).inserted }.joined(separator: "\n")
    }

    public static func addresses(_ text: String) -> [String] { found(email, text).map { $0.trimmingCharacters(in: CharacterSet(charactersIn: ".-")).lowercased() } }
    public static func emails(_ text: String) -> String { once(addresses(text)) }

    /// Các link trong đoạn, mỗi link một dòng, không lặp.
    public static func allLinks(_ text: String) -> String { once(links(text)) }

    /// Số điện thoại Việt Nam, viết lại dạng 0901234567.
    public static func phones(_ text: String) -> String {
        once(found(phone, text).map { $0.filter { ("0"..."9").contains($0) } }.map { $0.hasPrefix("84") ? "0" + $0.dropFirst(2) : $0 }.filter { (10...11).contains($0.count) })
    }

    /// Bỏ dấu tiếng Việt, giữ chữ hoa, chữ thường.
    public static func noTone(_ text: String) -> String {
        let bare = text.replacingOccurrences(of: "đ", with: "d").replacingOccurrences(of: "Đ", with: "D").decomposedStringWithCanonicalMapping.unicodeScalars
        return String(String.UnicodeScalarView(bare.filter { !(0x300...0x36F).contains($0.value) })).precomposedStringWithCanonicalMapping
    }

    public static func slug(_ text: String) -> String {
        noTone(text).lowercased().replacingOccurrences(of: "[^a-z0-9]+", with: "-", options: .regularExpression).trimmingCharacters(in: CharacterSet(charactersIn: "-"))
    }

    private static func full(_ text: String) -> [String] { lines(text).map(\.trimmed).filter { !$0.isEmpty } }

    public static func oneLine(_ text: String) -> String {
        full(text).map { $0.replacingOccurrences(of: "[,;]+$", with: "", options: .regularExpression) }.joined(separator: ", ")
    }

    /// Đánh số các dòng có chữ. Dòng đã có số ở đầu thì đánh lại.
    public static func numberLines(_ text: String) -> String {
        full(text).enumerated().map { "\($0.offset + 1). " + $0.element.replacingOccurrences(of: "^[0-9]+[.)] +", with: "", options: .regularExpression) }.joined(separator: "\n")
    }

    public static func aroundLines(_ text: String, _ words: String, end: Bool) -> String {
        lines(text).map { $0.trimmed.isEmpty ? $0 : end ? "\($0) \(words)" : "\(words) \($0)" }.joined(separator: "\n")
    }

    private static let entities = ["lt": "<", "gt": ">", "quot": "\"", "apos": "'", "nbsp": " ", "copy": "©", "reg": "®", "hellip": "…", "ndash": "–", "mdash": "—", "bull": "•", "middot": "·", "laquo": "«", "raquo": "»", "ldquo": "“", "rdquo": "”", "lsquo": "‘", "rsquo": "’", "amp": "&"]
    private static let entity = regex("&(?:#([0-9]{1,7})|#x([0-9a-f]{1,6})|([a-z]{2,8}));")

    private static func decoded(_ text: String) -> String {
        rewrite(text, entity) { m, found, s in
            func part(_ i: Int) -> String? { m.range(at: i).location == NSNotFound ? nil : s.substring(with: m.range(at: i)) }
            let code = part(1).flatMap { UInt32($0) } ?? part(2).flatMap { UInt32($0, radix: 16) }
            return code.flatMap(Unicode.Scalar.init).map { String(Character($0)) } ?? part(3).flatMap { entities[$0.lowercased()] } ?? found
        }
    }

    /// Chữ trong một đoạn HTML, mỗi khối một dòng.
    public static func noHtml(_ text: String) -> String {
        let bare = [
            (#"(?i)<!--[\s\S]*?-->|<(script|style)\b[\s\S]*?</\1\s*>"#, ""), (#"\s+"#, " "),
            (#"(?i)<br\b[^>]*>|</(?:p|div|li|tr|h[1-6]|ul|ol|table|section|article)\s*>"#, "\n"), (#"(?i)</?[a-z][^>]*>"#, ""),
        ].reduce(text) { $0.replacingOccurrences(of: $1.0, with: $1.1, options: .regularExpression) }
        return tidy(decoded(bare))
    }

    /// Các số đứng riêng trong đoạn, hiểu cả 1.250.000đ, 1.250,5 và 45k.
    public static func numbers(_ text: String) -> [Double] {
        let s = text as NSString
        return number.matches(in: text, range: NSRange(location: 0, length: s.length)).compactMap { m in
            func part(_ i: Int) -> String { m.range(at: i).location == NSNotFound ? "" : s.substring(with: m.range(at: i)) }
            let unit = part(3).lowercased(), scale = unit == "k" ? 1e3 : unit == "tr" || unit == "triệu" ? 1e6 : 1
            return LocalMath.written(part(2).replacingOccurrences(of: "[.,]+$", with: "", options: .regularExpression)).map { (part(1).isEmpty ? $0 : -$0) * scale }
        }
    }

    // MARK: Đọc số

    private static let digits = ["không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín"]

    /// Đọc số dưới 1000. `full`: đứng sau một nhóm lớn hơn nên phải đọc cả "không trăm".
    private static func three(_ n: Int, full: Bool) -> [String] {
        let hundred = n / 100, ten = n / 10 % 10, one = n % 10
        var out = hundred > 0 || full ? [digits[hundred], "trăm"] : []
        if ten > 0 { out += ten == 1 ? ["mười"] : [digits[ten], "mươi"] } else if one > 0, !out.isEmpty { out.append("linh") }
        if one > 0 { out.append(one == 1 && ten > 1 ? "mốt" : one == 5 && ten > 0 ? "lăm" : digits[one]) }
        return out
    }

    private static func spoken(_ n: Int) -> [String] {
        var out = n >= 1_000_000_000 ? spoken(n / 1_000_000_000) + ["tỷ"] : []
        for (size, name) in [(1_000_000, "triệu"), (1000, "nghìn"), (1, "")] {
            let part = n % 1_000_000_000 / size % 1000
            if part > 0 { out += three(part, full: !out.isEmpty) + (name.isEmpty ? [] : [name]) }
        }
        return out
    }

    /// 1250000 thành "Một triệu hai trăm năm mươi nghìn đồng".
    public static func moneyWords(_ n: Int) -> String {
        let said = n == 0 ? "không" : spoken(n).joined(separator: " ")
        return said.prefix(1).uppercased() + said.dropFirst() + " đồng"
    }

    /// Một dòng ngắn để nhắc lại đoạn chữ trong câu trả lời.
    public static func short(_ text: String, _ limit: Int = 160) -> String {
        let line = text.components(separatedBy: .whitespacesAndNewlines).filter { !$0.isEmpty }.joined(separator: " ")
        return line.count <= limit ? line : line.prefix(limit - 1) + "…"
    }
}
