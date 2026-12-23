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

    /// Một dòng ngắn để nhắc lại đoạn chữ trong câu trả lời.
    public static func short(_ text: String, _ limit: Int = 160) -> String {
        let line = text.components(separatedBy: .whitespacesAndNewlines).filter { !$0.isEmpty }.joined(separator: " ")
        return line.count <= limit ? line : line.prefix(limit - 1) + "…"
    }
}
