import Foundation

/// Các phép tính trả lời thành câu, không đụng tới máy. Cùng cách tính với sums.py (PC) và LocalSums.kt (Android), đối chiếu bằng
/// mục "sums" của local_phrases.json.
public enum LocalSums {
    private static func pretty(_ v: Double) -> String { LocalMath.pretty(v) }
    private static func half(_ v: Double) -> Double { (v + 0.5).rounded(.down) }
    private static func tenth(_ v: Double) -> String { pretty(half(v * 10) / 10) }
    public static func dong(_ amount: Double) -> String { pretty(half(amount)) + "đ" }

    /// Lãi, biên lợi nhuận (trên giá bán) và mức cộng thêm (trên giá vốn).
    public static func margin(_ cost: Int, _ sold: Int) -> String {
        let gain = Double(sold - cost), head = "Vốn \(dong(Double(cost))) bán \(dong(Double(sold)))"
        return gain < 0 ? "\(head) là lỗ \(dong(-gain))."
            : "\(head): lãi \(dong(gain)), biên lợi nhuận \(tenth(gain * 100 / Double(sold)))% giá bán, bằng \(tenth(gain * 100 / Double(cost)))% giá vốn."
    }

    /// Giá bán để lãi `percent` phần trăm, theo cả hai cách người bán hàng hay tính.
    public static func price(_ cost: Int, _ percent: Double) -> String {
        let c = Double(cost), said = "Vốn \(dong(c)): lãi \(pretty(percent))% trên giá vốn thì bán \(dong(c * (1 + percent / 100)))"
        return said + (percent < 100 ? ", biên \(pretty(percent))% trên giá bán thì bán \(dong(c / (1 - percent / 100)))." : ".")
    }

    public static func saving(_ amount: Int, _ rate: Double, _ months: Double) -> String {
        let a = Double(amount), gain = a * rate / 100 * months / 12
        return "Gửi \(dong(a)), lãi \(pretty(rate))% một năm trong \(pretty(months)) tháng: lãi \(dong(gain)), cuối kỳ nhận \(dong(a + gain)). Mình tính lãi trả cuối kỳ."
    }

    public static func loan(_ amount: Int, _ rate: Double, _ months: Double) -> String {
        let a = Double(amount), monthly = rate / 1200
        let each = monthly > 0 ? a * monthly / (1 - pow(1 + monthly, -months)) : a / months
        return "Góp \(dong(a)), lãi \(pretty(rate))% một năm trong \(pretty(months)) tháng: mỗi tháng trả \(dong(each)), "
            + "tổng tiền lãi \(dong(each * months - a)). Mình tính theo dư nợ giảm dần, trả đều hằng tháng, chưa gồm phí."
    }

    private static let packs: [String: (name: String, scale: Double)] = [
        "kg": ("kg", 1), "g": ("kg", 1000), "gam": ("kg", 1000), "lít": ("lít", 1), "lit": ("lít", 1), "l": ("lít", 1), "ml": ("lít", 1000),
    ]

    /// So giá hai gói hàng theo kg hoặc lít. nil nếu một bên cân, một bên đong.
    public static func perUnit(_ cost: Int, _ size: Double, _ unit: String, _ costB: Int, _ sizeB: Double, _ unitB: String) -> String? {
        guard let u = packs[unit], let v = packs[unitB], u.name == v.name, size > 0, sizeB > 0 else { return nil }
        let a = Double(cost) * u.scale / size, b = Double(costB) * v.scale / sizeB
        let first = "\(pretty(size)) \(unit)", second = "\(pretty(sizeB)) \(unitB)", high = max(a, b), gap = high - min(a, b)
        let both = "Gói \(first): \(dong(a)) mỗi \(u.name).\nGói \(second): \(dong(b)) mỗi \(v.name).\n"
        return both + (gap < 0.5 ? "Hai gói có giá như nhau." : "Gói \(a < b ? first : second) rẻ hơn \(tenth(gap * 100 / high))%.")
    }

    private static let known: [(Int, Int)] = [(9, 16), (3, 4), (4, 5), (1, 1), (4, 3), (3, 2), (16, 10), (16, 9), (21, 9)]

    /// Tỷ lệ rút gọn của khung hình, kèm tỷ lệ quen thuộc gần nhất.
    public static func frame(_ wide: Int, _ high: Int) -> String {
        var step = wide, rest = high
        while rest != 0 { (step, rest) = (rest, step % rest) }
        let exact = "\(wide / step):\(high / step)", shape = Double(wide) / Double(high)
        let (w, h) = known.min { abs(Double($0.0) / Double($0.1) - shape) < abs(Double($1.0) / Double($1.1) - shape) }!
        let close = abs(Double(w) / Double(h) / shape - 1) < 0.03
        return "\(wide) x \(high) có tỷ lệ \(exact)" + (exact != "\(w):\(h)" && close && step < min(wide, high) ? ", gần với \(w):\(h)." : ".")
    }

    /// Cạnh còn lại của khung có tỷ lệ cho trước.
    public static func side(_ ratioWide: Int, _ ratioHigh: Int, _ edge: Int, _ want: String) -> String {
        let tall = want == "high", w = Double(ratioWide), h = Double(ratioHigh)
        let other = tall ? Double(edge) * h / w : Double(edge) * w / h
        return "Khung \(ratioWide):\(ratioHigh) \(tall ? "rộng" : "cao") \(edge)px thì \(tall ? "cao" : "rộng") \(Int(half(other)))px."
    }

    public static func hex(_ rgb: [Int]) -> String { "#" + rgb.map { String(format: "%02X", $0) }.joined() }

    /// [HEX, RGB, HSL] của một màu.
    public static func color(_ rgb: [Int]) -> [String] {
        let c = rgb.map { Double($0) / 255 }, high = c.max()!, low = c.min()!, light = (high + low) / 2, span = high - low
        let full = span == 0 ? 0 : span / (light <= 0.5 ? high + low : 2 - high - low)
        var hue = span == 0 ? 0 : c[0] == high ? (c[1] - c[2]) / span : c[1] == high ? 2 + (c[2] - c[0]) / span : 4 + (c[0] - c[1]) / span
        hue = hue / 6 - (hue / 6).rounded(.down)
        return [hex(rgb), "rgb(\(rgb.map(String.init).joined(separator: ", ")))", "hsl(\(Int(half(hue * 360)) % 360), \(Int(half(full * 100)))%, \(Int(half(light * 100)))%)"]
    }

    private static let hexCode = try! NSRegularExpression(pattern: "^#?([0-9A-Fa-f]{6}|[0-9A-Fa-f]{3})$")
    private static let rgbCode = try! NSRegularExpression(pattern: #"^(?:rgba?\()?\s*([0-9]{1,3})[ ,]+([0-9]{1,3})[ ,]+([0-9]{1,3})(?:[ ,/]+[0-9.]+%?)?\s*\)?$"#)

    /// Màu viết dạng #1A73E8, 1A73E8, #FFF hoặc rgb(26, 115, 232).
    public static func readColor(_ text: String) -> [Int]? {
        let t = text.trimmed, all = NSRange(t.startIndex..., in: t)
        if let m = hexCode.firstMatch(in: t, range: all), let r = Range(m.range(at: 1), in: t) {
            let code = t[r].count == 6 ? String(t[r]) : t[r].map { "\($0)\($0)" }.joined()
            return Int(code, radix: 16).map { [$0 >> 16, $0 >> 8 & 255, $0 & 255] }
        }
        guard let m = rgbCode.firstMatch(in: t, range: all) else { return nil }
        let rgb = (1...3).compactMap { Range(m.range(at: $0), in: t).flatMap { Int(t[$0]) } }
        return rgb.count == 3 && rgb.max()! <= 255 ? rgb : nil
    }

    /// Tổng, trung bình, nhỏ nhất và lớn nhất của các số vừa copy.
    public static func column(_ found: [Double]) -> String {
        let sum = found.reduce(0, +), mean = sum / Double(found.count)
        func cut(_ v: Double, _ scale: Double) -> String { pretty((v * scale).rounded(.toNearestOrEven) / scale) }
        return "\(found.count) số, tổng \(cut(sum, 10_000)), trung bình \(cut(mean, 100)), nhỏ nhất \(pretty(found.min() ?? 0)), lớn nhất \(pretty(found.max() ?? 0))."
    }

    /// Nhóm chi tiêu của một khoản, dò theo từ khóa dài nhất nằm trọn trong tên khoản.
    public static func group(of what: String, _ groups: [String: [String]]) -> String {
        let low = " " + what.lowercased().replacingOccurrences(of: #"[^\p{L}\p{M}\p{N}_]+"#, with: " ", options: .regularExpression).trimmed + " "
        let found = groups.compactMap { name, words in words.filter { low.contains(" \($0) ") }.map(\.count).max().map { (name, $0) } }
        return found.max { $0.1 < $1.1 || $0.1 == $1.1 && $0.0 > $1.0 }?.0 ?? "Khác"
    }

    /// Số phút đi hết quãng đường, làm tròn lên.
    public static func travel(_ km: Double, _ speed: Double) -> Int { Int(((km / speed * 60 * 1e6).rounded() / 1e6).rounded(.up)) }

    /// Chỉ số khối cơ thể, theo ngưỡng cho người châu Á.
    public static func bmi(_ meters: Double, _ kilos: Double) -> String {
        let value = half(kilos / (meters * meters) * 10) / 10
        let name = value < 18.5 ? "hơi gầy" : value < 23 ? "cân đối" : value < 25 ? "thừa cân" : "béo phì"
        return "BMI \(pretty(value)), mức \(name) theo ngưỡng cho người châu Á. Cao \(pretty(meters)) m thì cân nặng hợp lý khoảng \(tenth(18.5 * meters * meters)) đến \(tenth(22.9 * meters * meters)) kg."
    }

    /// Lượng nước mỗi ngày, 30 đến 35 ml cho mỗi kg.
    public static func waterNeed(_ kilos: Double) -> String {
        let low = kilos * 0.03, high = kilos * 0.035
        return "Người \(pretty(kilos)) kg nên uống khoảng \(tenth(low)) đến \(tenth(high)) lít nước mỗi ngày, cỡ \(Int(half(low * 4))) đến \(Int(half(high * 4))) cốc 250 ml. "
            + "Trời nóng hoặc tập nặng thì uống thêm."
    }

    /// Các mốc ngủ đủ 6, 5, 4 chu kỳ. `wake`: `minute` là giờ thức dậy, tính ngược về giờ đi ngủ.
    public static func cycles(_ minute: Int, wake: Bool) -> String {
        let cycle = 90, fallAsleep = 15
        let found = (wake ? [6, 5, 4] : [4, 5, 6]).map { count in
            let length = count * cycle + fallAsleep, at = ((wake ? minute - length : minute + length) % 1440 + 1440) % 1440
            return String(format: "%02d:%02d", at / 60, at % 60) + " (\(pretty(Double(count) * 1.5)) tiếng)"
        }
        return found.dropLast().joined(separator: ", ") + " hoặc \(found.last!)"
    }

    /// Số ngày liền nhau tính tới hôm nay. Hôm nay chưa điểm danh thì chuỗi tính tới hôm qua vẫn còn.
    public static func streak(_ days: [String], today: String) -> Int {
        let done = Set(days), cal = Calendar.local
        guard var at = LocalClock.date(today, cal) else { return 0 }
        func back() { at = cal.date(byAdding: .day, value: -1, to: at)! }
        if !done.contains(today) { back() }
        var count = 0
        while done.contains(LocalClock.stamp(at, cal)) {
            count += 1
            back()
        }
        return count
    }

    /// Độ tương phản WCAG 2 của hai màu và chỗ dùng được.
    public static func contrast(_ first: [Int], _ second: [Int]) -> String {
        func light(_ rgb: [Int]) -> Double {
            let c = rgb.map { v -> Double in
                let x = Double(v) / 255
                return x <= 0.04045 ? x / 12.92 : pow((x + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]
        }
        let a = light(first), b = light(second)
        let ratio = ((max(a, b) + 0.05) / (min(a, b) + 0.05) * 100).rounded(.down) / 100 // cắt bớt chứ không làm tròn, để 4,499 không thành đạt
        let grade = ratio >= 7 ? "đạt AAA, đọc tốt ở mọi cỡ chữ" : ratio >= 4.5 ? "đạt AA, đọc được ở cỡ chữ thường"
            : ratio >= 3 ? "chỉ đạt cho chữ lớn từ 24px hoặc biểu tượng" : "chưa đạt, chữ sẽ khó đọc"
        return "\(hex(first)) và \(hex(second)) tương phản \(pretty(ratio)):1, \(grade)."
    }

    private static let maxCredit = 30.0
    private static let letters: [String: Double] = ["A+": 4, "A": 4, "A-": 3.7, "B+": 3.5, "B": 3, "B-": 2.7, "C+": 2.5, "C": 2, "C-": 1.7, "D+": 1.5, "D": 1, "F": 0]

    /// Điểm trung bình theo tín chỉ. Mỗi dòng một môn, cuối dòng là tín chỉ và điểm (số hoặc A, B+...), cột nào trước cũng được.
    public static func gpa(_ text: String) -> String? {
        var rows = text.components(separatedBy: .newlines).map { line -> [String] in
            var found: [String] = []
            for raw in line.trimmed.trimmingCharacters(in: CharacterSet(charactersIn: "|;")).split(whereSeparator: { $0.isWhitespace || "|;:".contains($0) }).reversed() {
                let part = raw.uppercased().replacingOccurrences(of: ",", with: ".")
                let letter = letters[part] != nil && !found.contains { letters[$0] != nil }
                if found.count == 2 || !letter && part.range(of: #"^[0-9]{1,2}(?:\.[0-9]{1,2})?$"#, options: .regularExpression) == nil { break }
                found.insert(part, at: 0)
            }
            return found
        }
        func lettered(_ row: [String]) -> Bool { row.contains { letters[$0] != nil } }
        let byLetter = rows.contains(where: lettered)
        if byLetter {
            rows = rows.filter(lettered).map { row in row.filter { letters[$0] == nil } + row.filter { letters[$0] != nil } }
        } else if rows.contains(where: { $0.count == 2 }) {
            rows = rows.filter { $0.count == 2 }
            // Điểm đứng trước tín chỉ.
            if rows.contains(where: { $0[0].contains(".") }), !rows.contains(where: { $0[1].contains(".") }) { rows = rows.map { $0.reversed() } }
        }
        let marks = rows.filter { !$0.isEmpty }.map { row in
            (credit: row.count == 2 ? Double(row[0]) ?? 0 : 1, mark: byLetter ? letters[row.last!] ?? 0 : Double(row.last!) ?? 0)
        }
        guard !marks.isEmpty, marks.allSatisfy({ $0.mark <= 10 && $0.credit > 0 && $0.credit <= maxCredit && $0.credit == $0.credit.rounded() }) else { return nil }
        let credits = marks.reduce(0) { $0 + $1.credit }
        let average = pretty(half(marks.reduce(0) { $0 + $1.credit * $1.mark } / credits * 100) / 100)
        let counted = "\(marks.count) môn, " + (rows.contains { $0.count == 2 } ? "\(pretty(credits)) tín chỉ" : "tính các môn như nhau")
        return "Điểm trung bình \(average)\(byLetter ? " hệ 4" : "") (\(counted))."
    }

    /// Phần trăm làm tròn, kiểu Python để khớp với PC.
    public static func percent(_ part: Double, _ whole: Double) -> Int { Int((part * 100 / whole).rounded(.toNearestOrEven)) }
}
