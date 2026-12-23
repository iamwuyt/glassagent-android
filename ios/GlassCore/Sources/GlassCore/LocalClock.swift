import Foundation

/// Giờ và ngày nói bằng tiếng Việt. Cùng cách tính với clock.py (PC) và LocalClock.kt (Android).
public enum LocalClock {
    private static let seconds = ["tieng dong ho": 3600, "tieng": 3600, "gio": 3600, "h": 3600, "phut": 60, "p": 60, "giay": 1, "s": 1]
    private static let weekdays = ["Chủ nhật", "Thứ hai", "Thứ ba", "Thứ tư", "Thứ năm", "Thứ sáu", "Thứ bảy"]

    public static func weekday(_ d: Date, _ cal: Calendar = .local) -> String { weekdays[cal.component(.weekday, from: d) - 1] }

    /// Số giây của "1 tiếng 30 phút", "2 tiếng rưỡi", "nửa tiếng".
    static func duration(_ g: [String: String]) -> Int? {
        guard let first = LocalMath.number(g["a"] ?? ""), let size = seconds[LocalMath.fold(g["ua"] ?? "")] else { return nil }
        var total = first * Double(size)
        if g["aruoi"] != nil { total += Double(size) / 2 }
        if let b = g["b"] {
            guard let more = LocalMath.number(b), size != 1 else { return nil }
            total += more * (g["ub"].flatMap { seconds[LocalMath.fold($0)] }.map(Double.init) ?? Double(size) / 60)
        }
        let out = Int(min(total, 1e6) + 0.5)
        return (1...86_400).contains(out) ? out : nil
    }

    private static let markPart = try! NSRegularExpression(pattern: "[0-9]+(?:[.,][0-9]+)?|phut|giay|p|s")

    /// Mốc trong video, tính bằng giây: "giây 15", "1:20", "1 phút 10 giây", "2,5".
    static func mark(_ said: String) -> Double? {
        let text = LocalMath.fold(said).replacingOccurrences(of: " thu ", with: " ")
        if text.contains(":") {
            return text.components(separatedBy: ":").reduce(Double?.some(0)) { total, part in total.flatMap { t in Int(part.trimmed).map { t * 60 + Double($0) } } }
        }
        var parts = markPart.matches(in: text, range: NSRange(text.startIndex..., in: text)).compactMap { Range($0.range, in: text).map { String(text[$0]) } }
        // "phút 1 giây 20": đơn vị đứng trước số.
        if let first = parts.first?.first, !first.isNumber {
            parts = stride(from: 0, to: parts.count - 1, by: 2).flatMap { [parts[$0 + 1], parts[$0]] }
        }
        var total = 0.0, count: Double?, found = false
        for part in parts + ["giay"] {
            if part.first!.isNumber { count = Double(part.replacingOccurrences(of: ",", with: ".")) } else if let c = count {
                total += c * (part.hasPrefix("p") ? 60 : 1)
                count = nil
                found = true
            }
        }
        return found ? total : nil
    }

    /// ["time": "18:30", "day": "1", "vague": "1"]: day là số ngày kể từ hôm nay, vague là chưa rõ sáng hay chiều.
    static func timeOfDay(_ g: [String: String]) -> [String: String]? {
        guard let hour = LocalMath.number(g["h"] ?? "") else { return nil }
        guard let minute = g["ruoi"] != nil ? 30 : g["m"] != nil ? LocalMath.number(g["m"]!) : 0 else { return nil }
        guard hour == hour.rounded(), minute == minute.rounded(), hour <= 24, minute <= 59 else { return nil }
        var h = Int(hour), m = Int(minute)
        let part = LocalMath.fold(g["buoi"] ?? g["buoia"] ?? "").replacingOccurrences(of: "buoi ", with: "")
        var day: Int?
        switch LocalMath.fold(g["ngay"] ?? g["ngaya"] ?? g["ngayb"] ?? "") {
        case "": day = nil
        case "hom nay", "nay": day = 0
        case "mai", "ngay mai": day = 1
        default: day = 2
        }
        let night = part == "dem" || part == "khuya"
        if part == "sang", h == 12 {
            h = 0
        } else if (part == "trua" && h <= 2) || ((part == "chieu" || part == "toi") && h < 12) || (night && (6..<12).contains(h)) {
            h += 12
        } else if part == "toi" || night, h == 12 {
            h = 24
        }
        if let k = g["kem"] {
            guard let less = LocalMath.number(k), (1...59).contains(less), m == 0 else { return nil }
            h = h == 0 ? 23 : h - 1
            m = 60 - Int(less)
        }
        if h == 24 { // "12 giờ đêm nay" là 0 giờ của ngày hôm sau
            h = 0
            day = day.map { $0 + 1 }
        }
        var out = ["time": String(format: "%02d:%02d", h, m)]
        if let day { out["day"] = String(day) }
        if part.isEmpty, (1...11).contains(h) { out["vague"] = "1" }
        return out
    }

    /// Thời điểm gần nhất đúng với giờ đã nói. `guess`: "3 giờ" chưa rõ sáng hay chiều thì lấy lần tới gần nhất.
    public static func at(_ args: [String: String], now: Date, guess: Bool = false, _ cal: Calendar = .local) -> Date {
        let t = (args["time"] ?? "0:0").components(separatedBy: ":").compactMap { Int($0) }
        let vague = args["vague"] != nil
        func on(_ days: Int, _ extra: Int = 0) -> Date {
            var c = cal.dateComponents([.year, .month, .day], from: now)
            c.day = c.day! + days
            c.hour = t[0] + extra
            c.minute = t[1]
            return cal.date(from: c) ?? now
        }
        let day = args["day"].flatMap { Int($0) }
        let at = on(day ?? 0)
        if at > now { return at }
        if vague, day != nil || guess, on(day ?? 0, 12) > now { return on(day ?? 0, 12) }
        return on((day ?? 0) + 1, vague && day != nil ? 12 : 0)
    }

    /// Ngày sắp tới của "tet", "25/12" hoặc "2/9/2027".
    public static func targetDay(_ name: String, today: Date, tet: [String], _ cal: Calendar = .local) -> Date? {
        let start = cal.startOfDay(for: today)
        func date(_ y: Int, _ m: Int, _ d: Int) -> Date? {
            let c = DateComponents(year: y, month: m, day: d)
            guard let out = cal.date(from: c), cal.component(.day, from: out) == d else { return nil } // 31/2 không có thật
            return out
        }
        if name == "tet" {
            return tet.compactMap { s in
                let p = s.components(separatedBy: "-").compactMap { Int($0) }
                return p.count == 3 ? date(p[0], p[1], p[2]) : nil
            }.first { $0 >= start }
        }
        let p = name.components(separatedBy: "/").compactMap { Int($0) }
        if p.count == 3 { return date(p[2], p[1], p[0]) }
        guard p.count == 2 else { return nil }
        let year = cal.component(.year, from: today)
        guard let day = date(year, p[1], p[0]) else { return nil }
        return day >= start ? day : date(year + 1, p[1], p[0])
    }

    /// "2026-12-23", dùng làm khóa của ngày.
    public static func stamp(_ d: Date, _ cal: Calendar = .local) -> String {
        let c = cal.dateComponents([.year, .month, .day], from: d)
        return String(format: "%04d-%02d-%02d", c.year!, c.month!, c.day!)
    }

    /// Đầu ngày của "2026-12-23".
    public static func date(_ stamp: String, _ cal: Calendar = .local) -> Date? {
        let p = stamp.split(separator: "-").compactMap { Int($0) }
        return p.count == 3 ? cal.date(from: DateComponents(year: p[0], month: p[1], day: p[2])) : nil
    }

    /// Lần tới sau `now` của ngày `day` hằng tháng, đúng `hour` giờ `minute` phút. Tháng thiếu ngày thì lấy ngày cuối tháng.
    public static func monthly(_ day: Int, hour: Int, minute: Int, now: Date, _ cal: Calendar = .local) -> Date {
        var c = cal.dateComponents([.year, .month], from: now)
        while true {
            let first = cal.date(from: c)!, last = cal.range(of: .day, in: .month, for: first)!.count
            let at = cal.date(from: DateComponents(year: c.year, month: c.month, day: min(day, last), hour: hour, minute: minute))!
            if at > now { return at }
            c = cal.dateComponents([.year, .month], from: cal.date(byAdding: .month, value: 1, to: first)!)
        }
    }

    /// Lần tới sau `now` lúc `hour` giờ `minute` phút, của các ngày trong tuần `days` (thứ hai là 0). Rỗng là mọi ngày.
    public static func daily(hour: Int, minute: Int, now: Date, days: Set<Int> = [], _ cal: Calendar = .local) -> Date {
        for n in 0...7 {
            let day = cal.date(byAdding: .day, value: n, to: cal.startOfDay(for: now))!
            let at = cal.date(bySettingHour: hour, minute: minute, second: 0, of: day)!
            if at > now, days.isEmpty || days.contains((cal.component(.weekday, from: day) + 5) % 7) { return at }
        }
        return now
    }

    /// 1500 thành "25 phút", 5400 thành "1 giờ 30 phút".
    public static func spokenLength(_ s: Int) -> String {
        let parts = [(s / 3600, "giờ"), (s / 60 % 60, "phút"), (s % 60, "giây")].filter { $0.0 > 0 }.map { "\($0.0) \($0.1)" }
        return parts.isEmpty ? "0 giây" : parts.joined(separator: " ")
    }

    /// "06:30 ngày mai".
    public static func spokenTime(_ at: Date, now: Date, _ cal: Calendar = .local) -> String {
        let c = cal.dateComponents([.hour, .minute, .day, .month], from: at)
        let days = cal.dateComponents([.day], from: cal.startOfDay(for: now), to: cal.startOfDay(for: at)).day ?? 0
        let day = days == 0 ? "hôm nay" : days == 1 ? "ngày mai" : "\(weekday(at, cal).lowercased()) \(c.day!)/\(c.month!)"
        return String(format: "%02d:%02d ", c.hour!, c.minute!) + day
    }
}

public extension Calendar {
    /// Dương lịch theo múi giờ của máy, dù người dùng chọn lịch khác trong Cài đặt.
    static var local: Calendar { Calendar(identifier: .gregorian) }
}
