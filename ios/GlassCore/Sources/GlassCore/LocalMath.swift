import Foundation

/// Đọc số tiếng Việt, tính biểu thức và đổi đơn vị. Cùng cách tính với calc.py (PC) và LocalMath.kt (Android).
public enum LocalMath {
    private static let digits: [String: Int] = [
        "khong": 0, "mot": 1, "hai": 2, "ba": 3, "bon": 4, "tu": 4, "nam": 5, "lam": 5, "nham": 5, "sau": 6, "bay": 7, "tam": 8, "chin": 9,
    ]
    private static let limit = 1e15

    /// Chữ thường, bỏ dấu.
    public static func fold(_ text: String) -> String {
        let plain = text.lowercased().replacingOccurrences(of: "đ", with: "d").decomposedStringWithCanonicalMapping
        return String(String.UnicodeScalarView(plain.unicodeScalars.filter { $0.properties.generalCategory != .nonspacingMark }))
    }

    /// "25", "1,5", "hai mươi lăm", "nửa" thành số. Số viết bằng chữ chỉ tới hàng trăm.
    static func number(_ text: String) -> Double? {
        let t = fold(text).trimmed
        guard let first = t.first else { return nil }
        if first.isNumber { return Double(t.replacingOccurrences(of: ",", with: ".")) }
        if t == "nua" { return 0.5 }
        var total = 0
        var last: Int?
        for word in t.components(separatedBy: " ") {
            if let d = digits[word] {
                last = (last ?? 0) * 10 + d
            } else if word == "muoi" { // "mười" và "mươi"
                total += last.map { $0 * 10 } ?? 10
                last = nil
            } else if word == "tram" {
                total += (last == 0 ? 1 : last ?? 1) * 100
                last = nil
            } else if word != "linh" && word != "le" {
                return nil
            }
        }
        return Double(total + (last ?? 0))
    }

    /// Số gọn cho máy đọc: 50, 1.5.
    static func plain(_ value: Double) -> String {
        var s = String(format: "%.6f", locale: Locale(identifier: "en_US_POSIX"), value)
        while s.hasSuffix("0") { s.removeLast() }
        if s.hasSuffix(".") { s.removeLast() }
        return s == "-0" || s.isEmpty ? "0" : s
    }

    /// Số kiểu Việt Nam cho người đọc: 1.437,5.
    public static func pretty(_ value: Double) -> String {
        let parts = plain(value).components(separatedBy: ".")
        var whole = Array(parts[0])
        let minus = whole.first == "-"
        if minus { whole.removeFirst() }
        var out = ""
        for (i, c) in whole.enumerated() {
            if i > 0, (whole.count - i) % 3 == 0 { out.append(".") }
            out.append(c)
        }
        return (minus ? "-" : "") + out + (parts.count > 1 ? "," + parts[1] : "")
    }

    private static func whole(_ text: String, _ pattern: String) -> Bool {
        text.range(of: "^(?:" + pattern + ")$", options: .regularExpression) != nil
    }

    /// Số viết bằng chữ số, hiểu cả 1.250.000, 1.250,5 và 1250.5.
    static func written(_ text: String) -> Double? {
        if whole(text, #"[1-9][0-9]{0,2}(?:\.[0-9]{3})+(?:,[0-9]+)?"#) {
            return Double(text.replacingOccurrences(of: ".", with: "").replacingOccurrences(of: ",", with: "."))
        }
        if whole(text, #"[1-9][0-9]{0,2}(?:,[0-9]{3})+(?:\.[0-9]+)?"#) { return Double(text.replacingOccurrences(of: ",", with: "")) }
        return whole(text, "[0-9]+(?:[.,][0-9]+)?") ? Double(text.replacingOccurrences(of: ",", with: ".")) : nil
    }

    private static let money = try! NSRegularExpression(pattern: "^([0-9][0-9.,]*) ?(nghin|ngan|trieu|tr|ty|ti|k|cu)?(?: ?([0-9]{1,3}))?(?: ?(?:dong|d|vnd))?$")

    /// Số tiền: "35k", "1 triệu 2", "2tr500", "85.000đ".
    static func money(_ text: String) -> Int? {
        let t = fold(text).trimmed
        guard let m = money.firstMatch(in: t, range: NSRange(t.startIndex..., in: t)) else { return nil }
        func part(_ i: Int) -> String { Range(m.range(at: i), in: t).map { String(t[$0]) } ?? "" }
        var count = part(1)
        while let c = count.last, ".,".contains(c) { count.removeLast() }
        let unit = part(2), tail = part(3)
        guard let amount = written(count), tail.isEmpty || !unit.isEmpty else { return nil }
        let scale = unit.isEmpty ? 1 : ["nghin", "ngan", "k"].contains(unit) ? 1e3 : ["ty", "ti"].contains(unit) ? 1e9 : 1e6
        let total = amount * scale + (Double(tail) ?? 0) * scale / pow(10, Double(tail.count))
        return (1...limit).contains(total) ? Int(total.rounded()) : nil
    }

    static func vnd(_ amount: Double) -> String { pretty(amount.rounded()) + "đ" }

    private static let words = [
        ("phan tram", "%"), ("cong", "+"), ("tru", "-"), ("nhan", "*"), ("chia", "/"), ("mu", "^"), ("cua", "*"),
        ("trieu", "M"), ("nghin", "N"), ("ngan", "N"), ("ty", "T"), ("ti", "T"), ("k", "N"), ("x", "*"), ("×", "*"), ("÷", "/"), (":", "/"),
    ]
    private static let scale = ["M": 1e6, "N": 1e3, "T": 1e9]

    private static func tokens(_ text: String) -> [String]? {
        var t = fold(text)
        for (word, sign) in words { t = t.replacingOccurrences(of: word, with: " \(sign) ") }
        var out: [String] = []
        for c in t {
            let isDigit = "0123456789".contains(c)
            if let last = out.last, last != " ", "0123456789".contains(last.first!), isDigit || c == "." || c == "," {
                out[out.count - 1].append(c)
            } else if isDigit || "-+*/^()%MNT ".contains(c) {
                out.append(String(c))
            } else { return nil }
        }
        out.removeAll { $0 == " " }
        return out.isEmpty ? nil : out
    }

    private struct Broken: Error {}

    /// Cộng trừ nhân chia, lũy thừa, ngoặc và phần trăm (200 + 10% là 220). Chỉ là số học, không chạy mã.
    private struct Parser {
        let tokens: [String]
        var at = 0
        var operators = 0
        var depth = 0

        init(_ tokens: [String]) { self.tokens = tokens }

        var peek: String { at < tokens.count ? tokens[at] : "" }

        mutating func take() -> String {
            defer { at += 1 }
            return peek
        }

        mutating func sum() throws -> (Double, Bool) {
            var (value, percent) = try product()
            while peek == "+" || peek == "-" {
                let sign: Double = take() == "+" ? 1 : -1
                operators += 1
                let right = try product()
                value += sign * (right.1 ? value * right.0 : right.0)
                percent = false
            }
            return (value, percent)
        }

        mutating func product() throws -> (Double, Bool) {
            var (value, percent) = try power()
            while peek == "*" || peek == "/" {
                let divide = take() == "/"
                operators += 1
                let right = try power().0
                if divide && right == 0 { throw Broken() }
                value = divide ? value / right : value * right
                percent = false
            }
            return (value, percent)
        }

        mutating func power() throws -> (Double, Bool) {
            if peek == "-" {
                _ = take()
                let (v, p) = try power()
                return (-v, p)
            }
            let (value, percent) = try atom()
            guard peek == "^" else { return (value, percent) }
            _ = take()
            operators += 1
            let out = pow(value, try power().0)
            guard out.isFinite else { throw Broken() }
            return (out, false)
        }

        mutating func atom() throws -> (Double, Bool) {
            var value: Double
            if peek == "(" {
                depth += 1
                if depth > 20 { throw Broken() }
                _ = take()
                value = try sum().0
                if take() != ")" { throw Broken() }
            } else {
                guard let n = LocalMath.written(take()) else { throw Broken() }
                value = n
            }
            while let k = LocalMath.scale[peek] {
                value *= k
                _ = take()
            }
            guard peek == "%" else { return (value, false) }
            _ = take()
            operators += 1
            return (value / 100, true)
        }
    }

    /// Kết quả đã viết kiểu Việt Nam, hoặc nil nếu đây không phải một phép tính trọn vẹn.
    public static func calculate(_ text: String) -> String? {
        guard let list = tokens(text) else { return nil }
        var parser = Parser(list)
        guard let value = try? parser.sum().0, parser.at == list.count, parser.operators > 0, abs(value) < limit else { return nil }
        return pretty(value)
    }

    /// "25/12", "2-9", "24/7" và số điện thoại có gạch không phải phép tính, trừ khi người dùng nói rõ là tính.
    static func looksLikeDate(_ text: String) -> Bool { whole(text.trimmed, #"[0-9]+(?:[-/:][0-9]+)+|[0-9.,]+%|[-+][0-9 ]+"#) }

    /// Tên đơn vị nói hoặc viết thành (loại, ký hiệu).
    private static func unit(_ name: String, _ units: [String: [String: Double]], _ names: [String: String]) -> (String, String)? {
        let low = name.trimmed.lowercased()
        for candidate in [low, fold(low)] {
            let symbol = names[candidate] ?? names.first { fold($0.key) == candidate }?.value ?? candidate
            for (kind, table) in units {
                if let known = table.keys.first(where: { fold($0) == fold(symbol) }) { return (kind, known) }
            }
        }
        return nil
    }

    /// "5 km" sang "m" thành "5 km = 5.000 m".
    static func convert(_ value: Double, _ source: String, _ target: String, units: [String: [String: Double]], names: [String: String]) -> String? {
        guard let (kind, from) = unit(source, units, names), let (kindTo, to) = unit(target, units, names), kind == kindTo, from != to else { return nil }
        let out: Double
        if kind == "temp" {
            let kelvin = from == "°C" ? value + 273.15 : from == "°F" ? (value - 32) * 5 / 9 + 273.15 : value
            out = to == "°C" ? kelvin - 273.15 : to == "°F" ? (kelvin - 273.15) * 9 / 5 + 32 : kelvin
        } else {
            out = value * units[kind]![from]! / units[kind]![to]!
        }
        guard abs(out) < limit else { return nil }
        // Kết quả rất nhỏ thì giữ 6 chữ số lẻ, còn lại 4 chữ số là đủ đọc.
        let shown = abs(out) >= 0.01 ? Double(String(format: "%.4f", locale: Locale(identifier: "en_US_POSIX"), out)) ?? out : out
        return "\(pretty(value)) \(from) = \(pretty(shown)) \(to)"
    }
}
