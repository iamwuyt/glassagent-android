import Foundation

/// Kết quả của một tác vụ chỉ cần tính toán hoặc ghi sổ. App lo phần đụng tới máy: mở link, chép, đặt lời nhắc, hiện màu.
public struct Said: Equatable, Sendable {
    public struct Reminder: Equatable, Sendable {
        public let label: String
        public let at: Date
        /// Số giây giữa hai lần nhắc, 0 là một lần.
        public var every = 0
        /// Ngày trong tháng, 0 là không lặp theo tháng.
        public var month = 0
    }

    public var text: String
    public var open: String?
    /// Tên ứng dụng cần mở.
    public var app: String?
    public var copy: String?
    public var colors: [[Int]] = []
    public var remind: Reminder?
    /// Tệp chữ cần lưu: tên và nội dung.
    public var file: (name: String, body: String)?

    public init(_ text: String, open: String? = nil, app: String? = nil, copy: String? = nil, colors: [[Int]] = [], remind: Reminder? = nil, file: (name: String, body: String)? = nil) {
        self.text = text
        self.open = open
        self.app = app
        self.copy = copy
        self.colors = colors
        self.remind = remind
        self.file = file
    }

    public static func == (a: Said, b: Said) -> Bool {
        a.text == b.text && a.open == b.open && a.app == b.app && a.copy == b.copy && a.colors == b.colors && a.remind == b.remind && a.file?.name == b.file?.name && a.file?.body == b.file?.body
    }
}

/// Những gì một tác vụ cần biết về máy lúc chạy.
public struct LocalDesk {
    public let now: Date
    public let cal: Calendar
    public let rules: LocalActions
    /// Đọc đoạn vừa copy, chỉ gọi khi cần vì iPhone hỏi người dùng mỗi lần đọc.
    public let clip: () throws -> String
    /// Hủy các lời nhắc có nhãn này, trả về số mục đã hủy.
    public let drop: (String) -> Int

    public init(now: Date, cal: Calendar = .local, rules: LocalActions, clip: @escaping () throws -> String, drop: @escaping (String) -> Int) {
        self.now = now
        self.cal = cal
        self.rules = rules
        self.clip = clip
        self.drop = drop
    }

    var today: String { LocalClock.stamp(now, cal) }
    var day: Date { cal.startOfDay(for: now) }
    /// Thứ trong tuần, thứ Hai là 1, Chủ nhật là 7.
    var weekday: Int { (cal.component(.weekday, from: now) + 5) % 7 + 1 }

    func clock(_ d: Date) -> String {
        let c = cal.dateComponents([.hour, .minute], from: d)
        return String(format: "%02d:%02d", c.hour!, c.minute!)
    }

    func short(_ d: Date) -> String { "\(cal.component(.day, from: d))/\(cal.component(.month, from: d))" }

    func full(_ d: Date, padded: Bool = false) -> String {
        let c = cal.dateComponents([.year, .month, .day], from: d)
        return padded ? String(format: "%02d/%02d/%d", c.day!, c.month!, c.year!) : "\(c.day!)/\(c.month!)/\(c.year!)"
    }

    func at(_ hour: Int, on d: Date) -> Date { cal.date(bySettingHour: hour, minute: 0, second: 0, of: d)! }
}

/// Các hàm dùng chung cho tác vụ chỉ cần dữ liệu trong rules.json. Cùng cách làm với common.py (PC) và CommonActions.kt (Android).
public enum LocalCommon {
    private static let hole = try! NSRegularExpression(pattern: #"\{([^{}]+)\}"#)
    private static let maxClip = 1500

    /// Chữ trong link: chỉ giữ nguyên chữ cái không dấu, số và bốn ký hiệu an toàn.
    public static func coded(_ s: String) -> String { LocalText.toUrl(s) }

    /// Điền {text}, {q}, {time}, {len}, {clip}. Khi `link`, chữ trong ngoặc nhọn mà không phải tên thông số là chữ cần mã hóa cho link.
    public static func fill(_ template: String, _ m: LocalMatch, link: Bool = false, clip: () throws -> String) rethrows -> String {
        let s = template as NSString
        var out = "", last = 0
        for g in hole.matches(in: template, range: NSRange(location: 0, length: s.length)) {
            out += s.substring(with: NSRange(location: last, length: g.range.location - last))
            last = g.range.location + g.range.length
            let name = s.substring(with: g.range(at: 1)), value: String
            switch name {
            case "len": value = m.args["sec"].flatMap { Int($0) }.map(LocalClock.spokenLength) ?? ""
            case "clip": value = String(try clip().trimmed.prefix(maxClip))
            default: value = m.args[name] ?? (link ? name : s.substring(with: g.range))
            }
            out += link ? coded(value) : value
        }
        return out + s.substring(from: last)
    }

    /// Mở link hoặc khung soạn email viết sẵn trong luật.
    public static func open(_ m: LocalMatch, clip: () throws -> String) rethrows -> Said {
        Said(try fill(m.data["say"] ?? "Đã mở \(m.name).", m, clip: clip), open: try fill(m.data["open"] ?? "", m, link: true, clip: clip))
    }

    /// Các câu lệnh làm ngay của `do`, cách nhau bằng dấu chấm phẩy.
    public static func steps(_ m: LocalMatch, clip: () throws -> String) rethrows -> [String] {
        try (m.data["do"] ?? "").components(separatedBy: ";").map(\.trimmed).filter { !$0.isEmpty }.map { try fill($0, m, clip: clip) }
    }

    /// Hãng và mã vận đơn trong đoạn vừa copy. Hãng rỗng khi mã có dạng chung.
    public static func parcel(_ copied: String, _ carriers: [(name: String, code: NSRegularExpression)]) -> (name: String, code: String)? {
        let words = copied.components(separatedBy: CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789.").inverted)
            .map { $0.trimmingCharacters(in: CharacterSet(charactersIn: ".")).uppercased() }.filter { $0.count > 1 }
        for c in carriers {
            if let w = words.first(where: { c.code.firstMatch(in: $0, range: NSRange($0.startIndex..., in: $0)) != nil }) { return (c.name, w) }
        }
        return nil
    }

    /// Tua hoặc xem giờ: hai mốc trống giữa các việc trong lịch, từ `minutes` phút trở lên.
    public static func gaps(_ busy: [(from: Date, to: Date)], from: Date, to: Date, minutes: Double = 30) -> [(from: Date, to: Date)] {
        var out: [(from: Date, to: Date)] = [], at = from
        for b in busy.sorted(by: { $0.from < $1.from }) {
            if b.from > at { out.append((at, min(b.from, to))) }
            at = max(at, b.to)
            if at >= to { break }
        }
        if at < to { out.append((at, to)) }
        return out.filter { $0.to.timeIntervalSince($0.from) >= minutes * 60 }
    }

    /// Mốc 15 phút gần nhất sắp tới.
    public static func nextSlot(_ now: Date, _ cal: Calendar = .local) -> Date {
        let whole = cal.dateInterval(of: .minute, for: now)!.start
        return whole.addingTimeInterval(Double(15 - cal.component(.minute, from: now) % 15) * 60)
    }

    /// Một dòng CSV, ô nào có dấu phẩy, ngoặc kép hoặc xuống dòng thì bọc lại.
    public static func csvRow(_ cells: [String]) -> String {
        cells.map { c in c.unicodeScalars.contains { ",\"\r\n".unicodeScalars.contains($0) } ? "\"" + c.replacingOccurrences(of: "\"", with: "\"\"") + "\"" : c }.joined(separator: ",") + "\r\n"
    }

    /// Đọc CSV có ô bọc ngoặc kép.
    public static func csvRows(_ text: String) -> [[String]] {
        var rows: [[String]] = [], row: [String] = [], cell = "", quoted = false
        let all = Array(text.unicodeScalars)
        var i = 0
        func endRow() {
            row.append(cell)
            cell = ""
            if row.contains(where: { !$0.isEmpty }) { rows.append(row) }
            row = []
        }
        while i < all.count {
            let c = all[i]
            i += 1
            if quoted, c == "\"", i < all.count, all[i] == "\"" {
                cell.unicodeScalars.append(c)
                i += 1
            } else if c == "\"", quoted || cell.isEmpty {
                quoted.toggle()
            } else if quoted {
                cell.unicodeScalars.append(c)
            } else if c == "," {
                row.append(cell)
                cell = ""
            } else if c == "\n" {
                endRow()
            } else if c != "\r" {
                cell.unicodeScalars.append(c)
            }
        }
        endRow()
        return rows
    }
}

/// Sửa đoạn vừa copy và tính nhanh. Cùng câu chữ với lines.py (PC) và LineActions.kt (Android).
public enum LocalLines {
    private static let ready = "sẵn sàng để dán:"

    /// nil: không thuộc nhóm này.
    public static func run(_ m: LocalMatch, _ d: LocalDesk) throws -> Said? {
        func n(_ key: String) -> Double { Double(m.args[key] ?? "") ?? 0 }
        func whole(_ key: String) -> Int { max(-1_000_000, min(1_000_000_000, Int(n(key)))) }
        func money(_ key: String) -> Int { Int(m.args[key] ?? "") ?? 0 }
        func pull(_ what: String, _ find: (String) -> String) throws -> Said {
            let found = find(try d.clip())
            guard !found.isEmpty else { throw DayBook.Problem(text: "Đoạn vừa copy không có \(what) nào.") }
            return Said("Đã lọc ra \(found.components(separatedBy: "\n").count) \(what), \(ready)\n\(LocalText.short(found))", copy: found)
        }
        func swap(_ done: String, _ same: String, _ change: (String) -> String) throws -> Said {
            let old = try d.clip(), new = change(old)
            return new == old ? Said(same) : Said("\(done), \(ready)\n\(LocalText.short(new))", copy: new)
        }
        switch m.act {
        case "223":
            let said = d.full(d.now, padded: true) + (m.op == "time" ? " " + d.clock(d.now) : "")
            return Said("Đã chép \(said), sẵn sàng để dán.", copy: said)
        case "241": return try pull("địa chỉ email", LocalText.emails)
        case "242": return try pull("số điện thoại", LocalText.phones)
        case "243": return try pull("link", LocalText.allLinks)
        case "244":
            return m.op == "slug" ? try swap("Đã đổi thành tên không dấu", "Đoạn vừa copy đã là tên không dấu rồi.", LocalText.slug)
                : try swap("Đã bỏ dấu", "Đoạn vừa copy không có dấu nào.", LocalText.noTone)
        case "245": return try swap("Đã gộp thành một dòng", "Đoạn vừa copy chỉ có một dòng.", LocalText.oneLine)
        case "246": return try swap("Đã đánh số từng dòng", "Các dòng đã có số thứ tự rồi.", LocalText.numberLines)
        case "247":
            let words = m.args["text"] ?? "", end = m.op == "end"
            return try swap("Đã thêm \"\(words)\" vào \(end ? "cuối" : "đầu") mỗi dòng", "Đoạn vừa copy không có dòng nào.") { LocalText.aroundLines($0, words, end: end) }
        case "250": return try swap("Đã bỏ thẻ HTML", "Đoạn vừa copy không có thẻ HTML nào.", LocalText.noHtml)
        case "255":
            let said = m.op == "hex" ? m.args["hex"] ?? "" : m.op == "rgb" ? ["x", "y", "z"].map { m.args[$0] ?? "" }.joined(separator: ", ") : try d.clip()
            guard let found = LocalSums.readColor(said) else { throw DayBook.Problem(text: "Mình không đọc được mã màu này. Mã đúng có dạng #1A73E8 hoặc rgb(26, 115, 232).") }
            return Said(LocalSums.color(found).joined(separator: "\n"), colors: [found])
        case "256":
            let x = max(1, whole("x")), y = max(1, whole("y"))
            return Said(m.op == "of" ? LocalSums.frame(x, y) : LocalSums.side(x, y, whole("z"), m.op))
        case "257": return Said(m.op == "margin" ? LocalSums.margin(money("vnd"), money("vndb")) : LocalSums.price(money("vnd"), n("n")))
        case "258":
            let found = LocalText.numbers(try d.clip())
            guard !found.isEmpty else { throw DayBook.Problem(text: "Đoạn vừa copy không có số nào.") }
            return Said(LocalSums.column(found))
        case "259":
            guard let amount = m.op == "clip" ? LocalMath.money(try d.clip().trimmed) : money("vnd"), amount != 0 else { throw DayBook.Problem(text: "Đoạn vừa copy không phải một số tiền.") }
            let said = LocalText.moneyWords(amount)
            return Said("\(LocalSums.dong(Double(amount))): \(said). Đã chép vào clipboard.", copy: said)
        case "277":
            let h = d.cal.component(.hour, from: d.now)
            let part = h < 11 ? "buổi sáng" : h < 13 ? "buổi trưa" : h < 18 ? "buổi chiều" : "buổi tối"
            return Said("Đã chép \"Chào \(part) anh/chị,\", sẵn sàng để dán vào email.", copy: "Chào \(part) anh/chị,\n\n")
        case "289": return theirTime(m, d)
        case "334":
            let rate = n("x"), months = n("y")
            guard (0...200).contains(rate), (1...600).contains(months) else { throw DayBook.Problem(text: "Lãi suất từ 0 đến 200% một năm, thời hạn từ 1 đến 600 tháng nhé.") }
            return Said(m.op == "save" ? LocalSums.saving(money("vnd"), rate, months) : LocalSums.loan(money("vnd"), rate, months))
        case "344":
            guard let said = LocalSums.perUnit(money("vnd"), n("x"), m.args["q"] ?? "", money("vndb"), n("y"), m.args["more"] ?? "") else {
                throw DayBook.Problem(text: "Một gói tính theo cân, một gói tính theo lít nên không so được.")
            }
            return Said(said)
        case "346":
            guard let p = LocalCommon.parcel(try d.clip(), d.rules.carriers) else { throw DayBook.Problem(text: "Đoạn vừa copy không có mã vận đơn nào.") }
            return Said("Đã mở trang tra cứu mã \(p.code)" + (p.name.isEmpty ? "." : ", có vẻ là của \(p.name)."), open: google(["tra cứu vận đơn", p.name, p.code].filter { !$0.isEmpty }.joined(separator: " ")))
        case "355":
            let km = n("x"), speed = n("y")
            guard km > 0, speed > 0 else { throw DayBook.Problem(text: "Quãng đường và tốc độ phải lớn hơn 0.") }
            guard km / speed <= 7 * 24 else { throw DayBook.Problem(text: "Quãng đường này đi mất hơn một tuần, bạn xem lại hai con số giúp mình nhé.") }
            let minutes = LocalSums.travel(km, speed)
            return Said("\(LocalMath.pretty(km)) km với tốc độ \(LocalMath.pretty(speed)) km/h hết khoảng \(LocalClock.spokenLength(minutes * 60)). "
                + "Đi bây giờ thì tới lúc \(LocalClock.spokenTime(d.now.addingTimeInterval(Double(minutes * 60)), now: d.now, d.cal)).")
        case "364":
            let kilos = n("y")
            guard (10...400).contains(kilos) else { throw DayBook.Problem(text: "Cân nặng cần từ 10 đến 400 kg.") }
            if m.op == "water" { return Said(LocalSums.waterNeed(kilos)) }
            // "1m65" hoặc "1m7"
            let tall = n("x") + (m.args["z"].map { (Double($0) ?? 0) / ($0.count == 2 ? 100 : 10) } ?? 0)
            let meters = ((tall >= 3 ? tall / 100 : tall) * 1000).rounded() / 1000
            guard (0.5...2.5).contains(meters) else { throw DayBook.Problem(text: "Chiều cao cần từ 50 cm đến 2,5 m.") }
            return Said(LocalSums.bmi(meters, kilos))
        case "367":
            let tail = "Mình tính 15 phút để chìm vào giấc ngủ."
            if m.op == "now" {
                let c = d.cal.dateComponents([.hour, .minute], from: d.now)
                return Said("Đi ngủ bây giờ thì nên dậy lúc \(LocalSums.cycles(c.hour! * 60 + c.minute!, wake: false)). \(tail)")
            }
            let t = (m.args["time"] ?? "").components(separatedBy: ":").compactMap { Int($0) }
            guard t.count == 2 else { return nil }
            return Said("Muốn dậy lúc \(String(format: "%02d:%02d", t[0], t[1])), bạn nên đi ngủ lúc \(LocalSums.cycles(t[0] * 60 + t[1], wake: true)). \(tail)")
        case "376":
            guard let said = LocalSums.gpa(try d.clip()) else { throw DayBook.Problem(text: "Mình chưa đọc được bảng điểm vừa copy. Mỗi dòng một môn, cuối dòng là số tín chỉ và điểm, ví dụ: \"Toán 3 8,5\".") }
            return Said(said)
        case "424":
            guard let a = LocalSums.readColor(m.args["hex"] ?? ""), let b = LocalSums.readColor(m.args["hexb"] ?? "") else { throw DayBook.Problem(text: "Mình cần hai mã màu dạng #1A73E8.") }
            return Said(LocalSums.contrast(a, b), colors: [a, b])
        case "444":
            if m.op == "dice" { return Said("Xúc xắc ra mặt \(Int.random(in: 1...6)).") }
            if m.op == "coin" { return Said("Đồng xu ra mặt \(Bool.random() ? "sấp" : "ngửa").") }
            let ends = [m.args["x"].flatMap(Double.init) ?? 1, m.args["y"].flatMap(Double.init) ?? 100].map { max(-1e15, min(1e15, $0.rounded(.towardZero))) }.sorted()
            return Said("Số ngẫu nhiên từ \(LocalMath.pretty(ends[0])) đến \(LocalMath.pretty(ends[1])): \(LocalMath.pretty(Double(Int.random(in: Int(ends[0])...Int(ends[1])))))")
        default: return nil
        }
    }

    static func google(_ words: String) -> String { "https://www.google.com/search?q=" + LocalCommon.coded(words) }

    private static func theirTime(_ m: LocalMatch, _ d: LocalDesk) -> Said? {
        let t = (m.args["time"] ?? "").components(separatedBy: ":").compactMap { Int($0) }
        guard t.count == 2, let zone = m.args["zone"].flatMap(TimeZone.init(identifier:)), let home = TimeZone(identifier: "Asia/Ho_Chi_Minh") else { return nil }
        var there = Calendar(identifier: .gregorian), here = there
        there.timeZone = zone
        here.timeZone = home
        guard let at = there.date(bySettingHour: t[0], minute: t[1], second: 0, of: there.startOfDay(for: d.now)) else { return nil }
        let a = LocalClock.stamp(at, there), b = LocalClock.stamp(at, here), c = here.dateComponents([.hour, .minute], from: at)
        return Said(String(format: "%02d:%02d", t[0], t[1]) + " ở \(m.args["place"] ?? "") là " + String(format: "%02d:%02d", c.hour!, c.minute!) + (b < a ? " hôm trước" : b > a ? " hôm sau" : "") + " ở Việt Nam.")
    }
}
