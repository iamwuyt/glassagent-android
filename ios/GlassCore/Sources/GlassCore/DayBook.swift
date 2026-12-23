import Foundation

/// Sổ tay hằng ngày: nước, chi tiêu, danh sách mua, việc hôm nay và hộp nháp. Chỉ là dữ liệu và câu trả lời, không tự ghi tệp.
/// Cùng câu chữ với daily.py (PC) và DailyActions.kt (Android).
public struct DayBook: Codable, Equatable, Sendable {
    public struct Water: Codable, Equatable, Sendable { var day = "", n = 0 }
    public struct Todo: Codable, Equatable, Sendable { var text = "", day = "", done = false }
    public struct Spent: Codable, Equatable, Sendable { var day = "", time = "", what = "", vnd = 0 }
    public struct Rate: Codable, Equatable, Sendable { var vnd = 0.0, day = "" }
    public struct Packed: Codable, Equatable, Sendable { var text = "", done = false }
    public struct Night: Codable, Equatable, Sendable { var day = "", sec = 0 }
    public struct Reps: Codable, Equatable, Sendable { var day = "", names: [String] = [], counts: [Int] = [] }
    public struct Habit: Codable, Equatable, Sendable { var name = "", days: [String] = [] }
    public struct Page: Codable, Equatable, Sendable { var page = 0, book = "", day = "" }
    public struct Pdf: Codable, Equatable, Sendable {
        public var name: String, page: Int
        public init(name: String, page: Int) { (self.name, self.page) = (name, page) }
    }
    /// Lời giải thích vì sao không làm được.
    public struct Problem: Error, Equatable { public let text: String }

    private static let cups = 8
    static let maxList = 200, maxRows = 5000
    public static let ids: Set<String> = ["161", "162", "165", "167", "168"]

    var water = Water()
    var spent: [Spent] = []
    var drafts: [String] = []
    var buy: [String] = []
    var todo: [Todo] = []
    /// Đồ người dùng lưu một lần để dùng lại: chữ ký, link, tên tệp ảnh thẻ, chỗ đỗ xe.
    public internal(set) var texts: [String: String] = [:]
    var lists: [String: [String]] = [:]
    var earned: [Spent] = []
    var budget = 0
    var rates: [String: Rate] = [:]
    var trip: [Packed] = []
    var nights: [Night] = []
    var reps = Reps()
    var habits: [Habit] = []
    var exam: [String: String] = [:]
    var page = Page()
    public var pdf: Pdf?

    /// Danh sách cần mua, để ghim ra thông báo.
    public var shopping: [String] { buy }

    public init() {}

    static func listed(_ items: [String]) -> String { items.enumerated().map { "\($0.offset + 1). \($0.element)" }.joined(separator: "\n") }
    private static func stamp(_ now: Date, _ cal: Calendar) -> (day: String, time: String) {
        let c = cal.dateComponents([.year, .month, .day, .hour, .minute], from: now)
        return (String(format: "%04d-%02d-%02d", c.year!, c.month!, c.day!), String(format: "%02d:%02d", c.hour!, c.minute!))
    }

    /// Ghi hoặc xem một mục. Ném `Problem` khi không làm được.
    public mutating func apply(_ m: LocalMatch, now: Date, _ cal: Calendar = .local) throws -> String {
        let at = Self.stamp(now, cal), text = m.args["text"] ?? ""
        switch m.act {
        case "161": return drink(m.op, at.day)
        case "162": return spend(m, at)
        case "165": return note(m.op, text, at)
        case "167": return try shop(m.op, text)
        default: return try work(m.op, text, at.day)
        }
    }

    /// Trả các mục đã đổi giữa `old` và `new` về như `old`, không đụng tới mục khác được ghi sau đó.
    public func giving(back old: DayBook, changedTo new: DayBook) -> DayBook {
        func object(_ b: DayBook) -> [String: Any] { (try? JSONEncoder().encode(b)).flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] } ?? [:] }
        let (was, then) = (object(old), object(new))
        var now = object(self)
        for key in Set(was.keys).union(then.keys) where !((was[key] as? NSObject)?.isEqual(then[key]) ?? (then[key] == nil)) { now[key] = was[key] }
        return (try? JSONSerialization.data(withJSONObject: now)).flatMap { try? JSONDecoder().decode(DayBook.self, from: $0) } ?? old
    }

    private mutating func drink(_ op: String, _ day: String) -> String {
        var n = water.day == day ? water.n : 0
        if op != "view" {
            n = max(0, n + (op == "add" ? 1 : -1))
            water = Water(day: day, n: n)
        }
        if n == 0 { return "Hôm nay bạn chưa ghi cốc nước nào." }
        return "Hôm nay bạn đã uống \(n) cốc nước, " + (n < Self.cups ? "còn \(Self.cups - n) cốc nữa là đủ \(Self.cups)." : "đủ \(Self.cups) cốc rồi.")
    }

    private mutating func shop(_ op: String, _ text: String) throws -> String {
        switch op {
        case "add":
            var new = text.replacingOccurrences(of: " và ", with: ",").components(separatedBy: ",").map(\.trimmed).filter { !$0.isEmpty }
            if new.isEmpty { new = [text] }
            guard buy.count + new.count <= Self.maxList else { throw Problem(text: "Danh sách đã có \(Self.maxList) món, bạn xóa bớt nhé.") }
            let have = Set(buy.map(LocalMath.fold)), fresh = new.filter { !have.contains(LocalMath.fold($0)) }
            buy += fresh
            return fresh.isEmpty ? "\(text) đã có trong danh sách rồi." : "Đã thêm \(fresh.joined(separator: ", ")). Danh sách cần mua có \(buy.count) món."
        case "done":
            guard let i = Self.find(buy, text) else { throw Problem(text: "Danh sách cần mua không có \(text).") }
            let gone = buy.remove(at: i)
            return "Đã gạch \(gone). " + (buy.isEmpty ? "Bạn đã mua đủ rồi." : "Còn \(buy.count) món.")
        case "clear":
            let n = buy.count
            buy = []
            return n == 0 ? "Danh sách cần mua đang trống." : "Đã xóa \(n) món trong danh sách cần mua."
        default: return buy.isEmpty ? "Danh sách cần mua đang trống. Nói \"thêm sữa vào danh sách mua\" để ghi nhé." : "Cần mua:\n" + Self.listed(buy)
        }
    }

    private mutating func work(_ op: String, _ text: String, _ day: String) throws -> String {
        let items = todo.filter { !$0.done || $0.day == day } // việc xong hôm trước thì cất đi
        let open = items.filter { !$0.done }
        switch op {
        case "add":
            guard items.count < Self.maxList else { throw Problem(text: "Đã có \(Self.maxList) việc, bạn làm bớt nhé.") }
            todo = items + [Todo(text: text, day: day)]
            return "Đã ghi việc hôm nay: \(text). Còn \(open.count + 1) việc chưa xong."
        case "done":
            guard let i = items.firstIndex(where: { !$0.done }) else { throw Problem(text: "Không còn việc nào chưa xong.") }
            todo = items
            todo[i].done = true
            todo[i].day = day
            return "Đã xong: \(open[0].text). " + (open.count > 1 ? "Tiếp theo: \(open[1].text)." : "Hôm nay bạn làm hết việc rồi.")
        default:
            if items.isEmpty { return "Hôm nay chưa ghi việc nào. Nói \"việc hôm nay là gọi cho kho\" để ghi nhé." }
            let done = items.filter(\.done).map(\.text)
            return (open.isEmpty ? "Đã làm hết việc hôm nay." : "Việc hôm nay:\n" + Self.listed(open.map(\.text))) + (done.isEmpty ? "" : "\nĐã xong: \(done.joined(separator: ", ")).")
        }
    }

    private mutating func spend(_ m: LocalMatch, _ at: (day: String, time: String)) -> String {
        func sum(_ prefix: String) -> Int { spent.filter { $0.day.hasPrefix(prefix) }.reduce(0) { $0 + $1.vnd } }
        let month = String(at.day.prefix(7))
        guard m.op == "add" else {
            let total = m.op == "day" ? sum(at.day) : sum(month), when = m.op == "day" ? "Hôm nay" : "Tháng này"
            return total > 0 ? "\(when) bạn đã chi \(LocalMath.vnd(Double(total)))." : "\(when) chưa ghi khoản chi nào."
        }
        if spent.count >= Self.maxRows { spent.removeFirst() }
        let what = Self.label(m.args["text"], "Chi tiêu"), amount = Int(m.args["vnd"] ?? "") ?? 0
        spent.append(Spent(day: at.day, time: at.time, what: what, vnd: amount))
        return "Đã ghi \(what): \(LocalMath.vnd(Double(amount))). Hôm nay đã chi \(LocalMath.vnd(Double(sum(at.day)))), cả tháng \(LocalMath.vnd(Double(sum(month))))."
    }

    /// Ghi chú của khoản tiền, bỏ ký tự làm bảng tính hiểu nhầm là công thức.
    static func label(_ said: String?, _ fallback: String) -> String {
        let s = String((said ?? "").drop { "=+-@ ".contains($0) }.prefix(200))
        return s.isEmpty ? fallback : s
    }

    /// Vị trí của món được nhắc tới: đúng tên trước, rồi tới tên chứa nhau.
    static func find(_ names: [String], _ said: String) -> Int? {
        let want = LocalMath.fold(said), all = names.map(LocalMath.fold)
        return all.firstIndex(of: want) ?? all.firstIndex { $0.contains(want) || want.contains($0) }
    }

    private mutating func note(_ op: String, _ text: String, _ at: (day: String, time: String)) -> String {
        if op == "add" {
            let d = at.day.components(separatedBy: "-")
            drafts = Array((drafts + ["\(d[2])/\(d[1])/\(d[0]) \(at.time): \(text)"]).suffix(Self.maxRows))
            return "Đã ghi vào Hộp nháp: \(text)"
        }
        if drafts.isEmpty { return "Hộp nháp đang trống. Nói \"ghi nháp\" rồi tới ý của bạn nhé." }
        return "\(min(10, drafts.count)) ý mới nhất trong Hộp nháp:\n" + drafts.suffix(10).reversed().joined(separator: "\n")
    }

    // MARK: Tính nhanh

    /// Chia tiền, giảm giá, thêm phần trăm.
    public static func bill(_ m: LocalMatch) throws -> String {
        let total = Int(m.args["vnd"] ?? "") ?? 0, n = Double(m.args["n"] ?? "") ?? 0
        if m.op == "split" {
            guard n >= 2, n == n.rounded() else { throw Problem(text: "Cần ít nhất hai người để chia.") }
            let people = Int(n), each = total / people, up = (total + people - 1) / people
            let round = total % people != 0 || each % 1000 != 0 ? " Làm tròn thì mỗi người \(LocalMath.vnd(Double((up + 999) / 1000 * 1000)))." : ""
            return "\(LocalMath.vnd(Double(total))) chia \(people) người, mỗi người \(LocalMath.vnd(Double(total) / n)).\(round)"
        }
        let part = Double(total) * n / 100, less = m.op == "less"
        let head = "\(LocalMath.vnd(Double(total))) \(less ? "giảm" : "thêm") \(LocalMath.pretty(n))%"
        return less ? "\(head) còn \(LocalMath.vnd(Double(total) - part)), bớt được \(LocalMath.vnd(part))." : "\(head) là \(LocalMath.vnd(Double(total) + part)), phần thêm \(LocalMath.vnd(part))."
    }

    public static func workdays(_ today: Date, _ cal: Calendar = .local) -> String {
        let c = cal.dateComponents([.year, .month, .day], from: today)
        let last = cal.range(of: .day, in: .month, for: today)?.count ?? c.day!
        func works(_ day: Int) -> Bool {
            cal.date(from: DateComponents(year: c.year, month: c.month, day: day)).map { (2...6).contains(cal.component(.weekday, from: $0)) } ?? false
        }
        let count = (c.day!...last).filter(works).count
        return "Tháng \(c.month!) còn \(count) ngày làm việc\(works(c.day!) ? ", tính cả hôm nay" : ""). Mình tính từ thứ Hai đến thứ Sáu, chưa trừ ngày lễ."
    }

    /// 16 ký tự có đủ chữ hoa, chữ thường, số và ký hiệu, bỏ các ký tự dễ nhìn nhầm.
    public static func password() -> String {
        var dice = SystemRandomNumberGenerator() // bộ sinh số ngẫu nhiên an toàn của hệ điều hành
        let kinds = ["abcdefghijkmnpqrstuvwxyz", "ABCDEFGHJKLMNPQRSTUVWXYZ", "23456789", "!@#$%&*-_=+?"].map(Array.init)
        let any = kinds.flatMap { $0 }
        let out = kinds.map { $0.randomElement(using: &dice)! } + (0..<12).map { _ in any.randomElement(using: &dice)! }
        return String(out.shuffled(using: &dice))
    }
}
