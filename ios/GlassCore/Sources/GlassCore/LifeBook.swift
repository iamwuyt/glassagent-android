import Foundation

/// Phần sổ tay của các tác vụ 201 đến 500: đồ lưu một lần, thu chi, thói quen, ngày thi, quán ăn trưa.
/// Cùng câu chữ với purse.py, habits.py, study.py (PC) và PurseActions.kt, HabitActions.kt, StudyActions.kt (Android).
public extension DayBook {
    private static let maxText = 2000, maxKept = 50, maxNights = 60, maxHabits = 30, maxDays = 400, maxPlaces = 50
    private static let bills = [
        "điện": "tiền điện", "nước": "tiền nước", "internet": "tiền Internet", "mạng": "tiền Internet", "nhà": "tiền nhà", "điện nước": "tiền điện nước",
        "học phí": "học phí", "thẻ tín dụng": "thẻ tín dụng",
    ]
    private static let currency = [
        "USD": "đô la Mỹ", "EUR": "euro", "JPY": "yên Nhật", "CNY": "nhân dân tệ", "KRW": "won Hàn", "GBP": "bảng Anh", "THB": "baht Thái", "SGD": "đô Singapore",
    ]
    private static let noTrip = "Đủ đồ rồi, chúc bạn đi vui.", funOver = "Hết giờ giải trí, cho mắt nghỉ thôi"

    /// nil: không thuộc nhóm này.
    mutating func run(_ m: LocalMatch, _ d: LocalDesk) throws -> Said? {
        func n(_ key: String) -> Double { Double(m.args[key] ?? "") ?? 0 }
        func money(_ key: String) -> Int { Int(m.args[key] ?? "") ?? 0 }
        let text = m.args["text"] ?? "", seconds = Int(m.args["sec"] ?? "") ?? 0
        switch m.act {
        case "161", "162", "165", "167", "168": return Said(try apply(m, now: d.now, d.cal))
        case "saved": return m.data["how"] == "image" ? nil : try saved(m, d)
        case "331": return income(m, d)
        case "333": return byGroup(d)
        case "335": return try monthlyBill(m, d)
        case "336": return try exchange(m, d)
        case "337": return try weeklyBudget(m, d)
        case "338": return export(d)
        case "340": return dropLast(m.op)
        case "343": return try packing(m.op, text, d.rules.trip)
        case "348":
            let days = n("x")
            guard days == days.rounded(), (1...3650).contains(days) else { throw Problem(text: "Bạn chọn từ 1 đến 3650 ngày nhé.") }
            let at = d.at(9, on: d.cal.date(byAdding: .day, value: Int(days), to: d.day)!)
            return Said("\(LocalClock.spokenTime(at, now: d.now, d.cal)) mình nhắc bạn kiểm tra \(text).", remind: .init(label: "Kiểm tra \(text)", at: at))
        case "350":
            guard !buy.isEmpty else { return Said("Danh sách cần mua đang trống.") }
            return Said("Đã chép \(buy.count) món cần mua, sẵn sàng để dán.", copy: "Cần mua:\n" + buy.map { "- \($0)" }.joined(separator: "\n"))
        case "358":
            let due = LocalClock.at(m.args, now: d.now, guess: true, d.cal), at = due.addingTimeInterval(-Double(seconds))
            guard at > d.now else {
                throw Problem(text: "Cuộc hẹn lúc \(LocalClock.spokenTime(due, now: d.now, d.cal)), trước đó \(LocalClock.spokenLength(seconds)) thì đã tới giờ rồi, bạn đi luôn nhé.")
            }
            return Said("\(LocalClock.spokenTime(at, now: d.now, d.cal)) mình nhắc bạn xuất phát, kịp giờ hẹn \(d.clock(due)).", remind: .init(label: "Xuất phát cho kịp giờ hẹn \(d.clock(due))", at: at))
        case "362":
            let gone = d.drop("Uống \(text)")
            if m.op == "off" { return Said(gone > 0 ? "Đã tắt lời nhắc uống \(text)." : "Hiện không có lời nhắc uống \(text) nào.") }
            let at = LocalClock.at(m.args, now: d.now, d.cal)
            return Said("Mỗi ngày lúc \(d.clock(at)) mình nhắc bạn uống \(text), bắt đầu từ \(LocalClock.spokenTime(at, now: d.now, d.cal)).", remind: .init(label: "Uống \(text)", at: at, every: 86_400))
        case "363": return try sleepLog(m.op, seconds, d)
        case "368": return try exercise(m, d)
        case "370": return try habit(m.op, text, d)
        case "374": return try bookPage(m, d)
        case "377": return try examDay(m, d)
        case "445": return try eatOut(m.op, text, d.rules.lunch)
        case "447":
            _ = d.drop(Self.funOver)
            return Said("Bạn thoải mái \(LocalClock.spokenLength(seconds)) nhé, hết giờ mình báo.", remind: .init(label: Self.funOver, at: d.now.addingTimeInterval(Double(seconds))))
        default: return nil
        }
    }

    /// Cất một mẩu chữ dưới một tên, rỗng là bỏ.
    mutating func keep(_ key: String, _ value: String) { texts[key] = value.isEmpty ? nil : value }

    // MARK: Lưu một lần, dùng lại nhiều lần

    /// Câu nhắc khi chưa lưu món này.
    static func missing(_ m: LocalMatch) -> Problem {
        Problem(text: "Bạn chưa lưu \(m.data["name"] ?? m.name)." + (m.data["hint"].map { " Bạn gõ một lần, ví dụ: \"\($0)\"." } ?? ""))
    }

    private mutating func saved(_ m: LocalMatch, _ d: LocalDesk) throws -> Said {
        let key = m.data["key"] ?? m.id, name = m.data["name"] ?? m.name, how = m.data["how"] ?? "copy"
        if m.op == "save" {
            let value = String((m.args["clip"] != nil ? try d.clip() : m.args["text"] ?? "").trimmed.prefix(Self.maxText))
            if how == "open", value.range(of: "^https?://.", options: [.regularExpression, .caseInsensitive]) == nil { throw Problem(text: "Mình chỉ lưu link bắt đầu bằng http:// hoặc https://.") }
            if m.data["many"] != nil {
                let items = Array(((lists[key] ?? []) + [value]).suffix(Self.maxKept))
                lists[key] = items
                return Said("Đã ghi \(value). Bảng \(name) có \(items.count) dòng.")
            }
            keep(key, value)
            return Said("Đã lưu \(name): \(LocalText.short(value)). Nội dung chỉ nằm trên máy này.")
        }
        if how == "show" {
            guard let items = lists[key], !items.isEmpty else { throw Self.missing(m) }
            return Said("\(Self.upper(name)):\n" + Self.listed(items))
        }
        guard let value = texts[key] else { throw Self.missing(m) }
        switch how {
        case "open": return Said("Đã mở \(name).", open: value)
        case "mail": return Said("Đã mở khung soạn email gửi \(value).", open: "mailto:" + (value.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? ""))
        case "app": return Said("Đã mở \(value).", app: value)
        default: return Said("Đã chép \(name), sẵn sàng để dán:\n\(LocalText.short(value))", copy: value)
        }
    }

    private static func upper(_ s: String) -> String { s.prefix(1).uppercased() + s.dropFirst() }

    // MARK: Thu chi

    private static func total(_ rows: [Spent], _ prefix: String) -> Int { rows.filter { $0.day.hasPrefix(prefix) }.reduce(0) { $0 + $1.vnd } }
    private static func dong(_ n: Int) -> String { LocalMath.vnd(Double(n)) }

    private mutating func income(_ m: LocalMatch, _ d: LocalDesk) -> Said {
        let month = String(d.today.prefix(7))
        if m.op == "view" {
            let got = Self.total(earned, month), out = Self.total(spent, month)
            return Said("Tháng này bạn thu \(Self.dong(got)), chi \(Self.dong(out)), " + (got >= out ? "còn dư \(Self.dong(got - out))." : "chi nhiều hơn thu \(Self.dong(out - got))."))
        }
        let what = Self.label(m.args["text"], "Thu nhập"), amount = Int(m.args["vnd"] ?? "") ?? 0
        earned = Array((earned + [Spent(day: d.today, time: d.clock(d.now), what: what, vnd: amount)]).suffix(Self.maxRows))
        return Said("Đã ghi khoản thu \(what): \(Self.dong(amount)). Tháng này đã thu \(Self.dong(Self.total(earned, month))).")
    }

    private func byGroup(_ d: LocalDesk) -> Said {
        let rows = spent.filter { $0.day.hasPrefix(d.today.prefix(7)) }
        guard !rows.isEmpty else { return Said("Tháng này chưa ghi khoản chi nào.") }
        let whole = rows.reduce(0) { $0 + $1.vnd }
        var groups: [(name: String, sum: Int)] = [] // giữ thứ tự gặp trước để hai nhóm bằng tiền không đổi chỗ
        for r in rows {
            let name = LocalSums.group(of: r.what, d.rules.spend)
            if let i = groups.firstIndex(where: { $0.name == name }) { groups[i].sum += r.vnd } else { groups.append((name, r.vnd)) }
        }
        let sorted = groups.enumerated().sorted { ($1.element.sum, $0.offset) < ($0.element.sum, $1.offset) }.map(\.element)
        return Said("Tháng này đã chi \(Self.dong(whole)):\n" + Self.listed(sorted.map { "\($0.name): \(Self.dong($0.sum)) (\(LocalSums.percent(Double($0.sum), Double(max(1, whole))))%)" }))
    }

    private func monthlyBill(_ m: LocalMatch, _ d: LocalDesk) throws -> Said {
        let said = LocalMath.fold(m.args["text"] ?? ""), what = Self.bills.first { LocalMath.fold($0.key) == said }?.value ?? m.args["text"] ?? "", label = "Đóng \(what)"
        let day = Double(m.args["x"] ?? "") ?? 0
        if m.op != "off", day != day.rounded() || !(1...31).contains(day) { throw Problem(text: "Ngày trong tháng từ 1 đến 31 nhé.") }
        let gone = d.drop(label)
        if m.op == "off" { return Said(gone > 0 ? "Đã bỏ lời nhắc đóng \(what) hằng tháng." : "Hiện không có lời nhắc đóng \(what) nào.") }
        let at = LocalClock.monthly(Int(day), hour: 9, minute: 0, now: d.now, d.cal)
        return Said("9 giờ sáng ngày \(Int(day)) hằng tháng mình nhắc bạn đóng \(what), lần tới là \(LocalClock.spokenTime(at, now: d.now, d.cal))."
            + (day > 28 ? " Tháng thiếu ngày thì mình nhắc vào ngày cuối tháng." : ""), remind: .init(label: label, at: at, month: Int(day)))
    }

    private mutating func exchange(_ m: LocalMatch, _ d: LocalDesk) throws -> Said {
        if m.op == "view" {
            guard rates.isEmpty else { return Said("Tỷ giá bạn đã lưu:\n" + Self.listed(rates.sorted { $0.key < $1.key }.map { "1 \($0.key) = \(LocalMath.pretty($0.value.vnd))đ (lưu ngày \($0.value.day))" })) }
            return Said("Bạn chưa lưu tỷ giá nào nên mình mở trang tra cứu. Lưu một lần, ví dụ: \"lưu tỷ giá USD là 26.300\", lần sau mình đổi ngay không cần mạng.", open: LocalLines.google("tỷ giá ngoại tệ hôm nay"))
        }
        let code = m.args["cur"] ?? "", amount = Double(m.args["x"] ?? "") ?? 0
        if m.op == "save" {
            guard amount > 0, amount < 1e6 else { throw Problem(text: "Tỷ giá là số tiền Việt cho một đơn vị ngoại tệ, ví dụ: \"lưu tỷ giá USD là 26.300\".") }
            rates[code] = Rate(vnd: amount, day: d.full(d.now, padded: true))
            return Said("Đã lưu 1 \(code) = \(LocalMath.pretty(amount))đ.")
        }
        guard let rate = rates[code] else {
            return Said("Bạn chưa lưu tỷ giá \(Self.currency[code] ?? code) nên mình mở trang tra cứu. Muốn mình đổi ngay thì gõ một lần: \"lưu tỷ giá \(code) là\" rồi tới con số.",
                        open: LocalLines.google("\(LocalMath.plain(amount)) \(code) to VND"))
        }
        return Said("\(LocalMath.pretty(amount)) \(code) = \(LocalMath.vnd(amount * rate.vnd)), theo tỷ giá \(LocalMath.pretty(rate.vnd))đ bạn lưu ngày \(rate.day).")
    }

    private mutating func weeklyBudget(_ m: LocalMatch, _ d: LocalDesk) throws -> Said {
        let monday = LocalClock.stamp(d.cal.date(byAdding: .day, value: 1 - d.weekday, to: d.day)!, d.cal)
        let out = spent.filter { $0.day >= monday && $0.day <= d.today }.reduce(0) { $0 + $1.vnd }
        if m.op == "save" {
            budget = Int(m.args["vnd"] ?? "") ?? 0
            return Said("Đã đặt ngân sách mỗi tuần \(Self.dong(budget)). Tuần này đã chi \(Self.dong(out)).")
        }
        guard budget > 0 else { throw Problem(text: "Bạn chưa đặt ngân sách tuần. Bạn gõ một lần, ví dụ: \"đặt ngân sách tuần 2 triệu\".") }
        if out > budget { return Said("Tuần này đã chi \(Self.dong(out)), vượt ngân sách \(Self.dong(out - budget)).") }
        let left = 8 - d.weekday
        return Said("Tuần này đã chi \(Self.dong(out)), bằng \(LocalSums.percent(Double(out), Double(budget)))% ngân sách \(Self.dong(budget)). "
            + "Còn \(Self.dong(budget - out)) cho \(left) ngày, mỗi ngày khoảng \(LocalMath.vnd(Double(budget - out) / Double(left))).")
    }

    private func export(_ d: LocalDesk) -> Said {
        let month = String(d.today.prefix(7))
        let rows = (spent.map { ("Chi", $0) } + earned.map { ("Thu", $0) }).filter { $0.1.day.hasPrefix(month) }.sorted { $0.1.day + $0.1.time < $1.1.day + $1.1.time }
        guard !rows.isEmpty else { return Said("Tháng này chưa ghi khoản thu chi nào.") }
        // Ký tự BOM ở đầu để Excel và Google Sheets đọc đúng dấu tiếng Việt.
        let body = "\u{FEFF}" + LocalCommon.csvRow(["Ngày", "Giờ", "Loại", "Nội dung", "Nhóm", "Số tiền"])
            + rows.map { kind, r in LocalCommon.csvRow([r.day, r.time, kind, r.what, kind == "Chi" ? LocalSums.group(of: r.what, d.rules.spend) : "", String(r.vnd)]) }.joined()
        return Said("Đã xuất \(rows.count) khoản thu chi tháng này ra", file: ("Thu chi \(month).csv", body))
    }

    private mutating func dropLast(_ op: String) -> Said {
        func when(_ rows: [Spent]) -> String { rows.last.map { $0.day + $0.time } ?? "" }
        let out = op == "out" || op != "in" && when(spent) >= when(earned)
        guard let gone = (out ? spent : earned).last else { return Said("Sổ chưa có khoản nào như vậy.") }
        if out { spent.removeLast() } else { earned.removeLast() }
        return Said("Đã xóa khoản \(out ? "chi" : "thu") gần nhất: \(gone.what), \(Self.dong(gone.vnd)).")
    }

    private mutating func packing(_ op: String, _ text: String, _ sample: [String]) throws -> Said {
        var items = trip.isEmpty ? sample.map { Packed(text: $0) } : trip
        switch op {
        case "add":
            if items.contains(where: { LocalMath.fold($0.text) == LocalMath.fold(text) }) { return Said("\(text) đã có trong danh sách rồi.") }
            guard items.count < Self.maxList else { throw Problem(text: "Danh sách đã có \(Self.maxList) món, bạn xóa bớt nhé.") }
            items.append(Packed(text: text))
            trip = items
            return Said("Đã thêm \(text). Danh sách đồ có \(items.count) món.")
        case "done":
            guard let i = Self.find(items.map(\.text), text) else { throw Problem(text: "Danh sách đồ không có \(text).") }
            items[i].done = true
            trip = items
            let left = items.filter { !$0.done }.map(\.text)
            return Said("Đã xếp \(items[i].text). " + (left.isEmpty ? Self.noTrip : "Còn thiếu: \(left.joined(separator: ", "))."))
        case "reset":
            trip = items.map { Packed(text: $0.text) }
            return Said("Đã bỏ tích cả \(items.count) món để dùng cho chuyến sau.")
        default:
            return Said("Đồ đi công tác:\n" + Self.listed(items.map { $0.text + ($0.done ? " (đã xếp)" : "") }) + "\nNói \"đã xếp điện thoại vào vali\" để tích.")
        }
    }

    // MARK: Sức khỏe, thói quen, học hành

    private mutating func sleepLog(_ op: String, _ seconds: Int, _ d: LocalDesk) throws -> Said {
        if op == "add" {
            guard (600...20 * 3600).contains(seconds) else { throw Problem(text: "Một đêm ngủ từ 10 phút tới 20 tiếng, bạn xem lại con số giúp mình nhé.") }
            nights = Array((nights.filter { $0.day != d.today } + [Night(day: d.today, sec: seconds)]).sorted { $0.day < $1.day }.suffix(Self.maxNights))
            return Said("Đã ghi đêm qua ngủ \(LocalClock.spokenLength(seconds))." + (seconds < 7 * 3600 ? " Người lớn nên ngủ từ 7 tiếng." : ""))
        }
        let week = nights.suffix(7)
        guard !week.isEmpty else { throw Problem(text: "Bạn chưa ghi đêm nào. Ví dụ: \"tối qua ngủ 7 tiếng\".") }
        let average = week.reduce(0) { $0 + $1.sec } / week.count / 60 * 60
        return Said("\(week.count) đêm gần nhất, trung bình \(LocalClock.spokenLength(average)):\n"
            + week.map { "\(LocalClock.date($0.day, d.cal).map(d.short) ?? $0.day): \(LocalClock.spokenLength($0.sec))" }.joined(separator: "\n"))
    }

    /// Đếm số lần tập trong ngày, qua ngày mới thì đếm lại từ đầu.
    private mutating func exercise(_ m: LocalMatch, _ d: LocalDesk) throws -> Said {
        var now = reps.day == d.today ? reps : Reps(day: d.today)
        if m.op == "view" || m.op == "reset" {
            guard !now.names.isEmpty else { return Said("Hôm nay bạn chưa đếm lần tập nào. Ví dụ: \"thêm 15 cái hít đất\".") }
            if m.op == "reset" {
                reps = Reps()
                return Said("Đã đưa bộ đếm tập về 0.")
            }
            return Said("Hôm nay bạn đã tập: " + zip(now.names, now.counts).map { "\($1) cái \($0)" }.joined(separator: ", ") + ".")
        }
        let n = Double(m.args["n"] ?? "") ?? 0, name = (m.args["text"] ?? "").lowercased()
        guard (1...1000).contains(n) else { throw Problem(text: "Mỗi lần đếm từ 1 đến 1000 cái nhé.") }
        let i = now.names.firstIndex(of: name) ?? now.names.count
        if i == now.names.count {
            now.names.append(name)
            now.counts.append(0)
        }
        now.counts[i] += Int(n)
        reps = now
        return Said("Thêm \(Int(n)) cái \(name), hôm nay được \(now.counts[i]) cái.")
    }

    private mutating func habit(_ op: String, _ said: String, _ d: LocalDesk) throws -> Said {
        func streak(_ h: Habit) -> Int { LocalSums.streak(h.days, today: d.today) }
        if op == "view" {
            guard !habits.isEmpty else { throw Problem(text: "Bạn chưa có thói quen nào. Mỗi ngày nói một lần, ví dụ: \"điểm danh thói quen đọc sách\".") }
            return Said("Chuỗi ngày của bạn:\n" + Self.listed(habits.map { "\($0.name): \(streak($0)) ngày liền" + ($0.days.contains(d.today) ? "" : ", hôm nay chưa điểm danh") }))
        }
        let wanted = String(said.trimmed.prefix(60)), at = habits.firstIndex { LocalMath.fold($0.name) == LocalMath.fold(wanted) }
        if op == "off" {
            guard let at else { throw Problem(text: "Không có thói quen \"\(wanted)\".") }
            return Said("Đã xóa thói quen \"\(habits.remove(at: at).name)\".")
        }
        guard at != nil || habits.count < Self.maxHabits else { throw Problem(text: "Đã có \(Self.maxHabits) thói quen, bạn xóa bớt rồi thêm tiếp nhé.") }
        var mine = at.map { habits[$0] } ?? Habit(name: wanted)
        if mine.days.contains(d.today) { return Said("Hôm nay bạn đã điểm danh \"\(mine.name)\" rồi, chuỗi đang là \(streak(mine)) ngày.") }
        mine.days = Array((mine.days + [d.today]).suffix(Self.maxDays))
        if let at { habits[at] = mine } else { habits.append(mine) }
        return Said("Đã điểm danh \"\(mine.name)\", " + (streak(mine) > 1 ? "\(streak(mine)) ngày liền." : "ngày đầu tiên của chuỗi."))
    }

    private mutating func bookPage(_ m: LocalMatch, _ d: LocalDesk) throws -> Said {
        if m.op == "view" {
            guard page.page > 0 else { throw Problem(text: "Bạn chưa lưu trang nào. Ví dụ: \"lưu trang sách 120\".") }
            let day = page.day.split(separator: "-")
            return Said("Bạn đang đọc tới trang \(page.page)" + (page.book.isEmpty ? "" : " của \(page.book)") + (day.count == 3 ? ", lưu ngày \(day[2])/\(day[1])." : "."))
        }
        let name = String((m.args["text"] ?? "").trimmed.prefix(120))
        page = Page(page: Int(m.args["first"] ?? "") ?? 0, book: name.isEmpty ? page.book : name, day: d.today)
        return Said("Đã nhớ trang \(page.page)" + (page.book.isEmpty ? "." : " của \(page.book)."))
    }

    private mutating func examDay(_ m: LocalMatch, _ d: LocalDesk) throws -> Said {
        func left(_ day: Date) -> Int { d.cal.dateComponents([.day], from: d.day, to: day).day ?? 0 }
        if m.op == "save" {
            guard let day = LocalClock.targetDay(m.args["date"] ?? "", today: d.now, tet: d.rules.tet, d.cal) else { throw Problem(text: "Ngày này không có trong lịch.") }
            guard left(day) >= 0 else { throw Problem(text: "Ngày \(d.full(day)) đã qua rồi.") }
            let name = (m.args["text"] ?? "").lowercased()
            exam[name] = LocalClock.stamp(day, d.cal)
            return Said("Đã lưu \(name) \(d.full(day)), " + (left(day) > 0 ? "còn \(left(day)) ngày nữa." : "chính là hôm nay."))
        }
        let ahead = exam.filter { $0.value >= d.today }.sorted { ($0.value, $0.key) < ($1.value, $1.key) }.compactMap { name, day in LocalClock.date(day, d.cal).map { (name, $0) } }
        guard !ahead.isEmpty else { throw Problem(text: "Bạn chưa lưu ngày nào sắp tới. Ví dụ: \"ngày thi là 15/6\" hoặc \"hạn nộp bài là 20/1\".") }
        let lines = ahead.map { name, day in Self.upper("\(name) \(d.short(day)): ") + (left(day) > 0 ? "còn \(left(day)) ngày" : "hôm nay") }
        return Said(lines.count == 1 ? lines[0] + "." : lines.joined(separator: "\n"))
    }

    private mutating func eatOut(_ op: String, _ said: String, _ sample: [String]) throws -> Said {
        let mine = lists["lunch"] ?? []
        if op == "pick" {
            let from = mine.isEmpty ? sample : mine
            return Said("Hay là \(from.randomElement() ?? "cơm tấm")?" + (mine.isEmpty ? " Thêm quán quen của bạn bằng câu \"thêm cơm tấm Cô Ba vào quán ăn trưa\"." : ""))
        }
        if op == "view" {
            guard !mine.isEmpty else { throw Problem(text: "Danh sách quán ăn trưa đang trống. Ví dụ: \"thêm cơm tấm Cô Ba vào quán ăn trưa\".") }
            return Said("Quán ăn trưa của bạn:\n" + Self.listed(mine))
        }
        let name = String(said.trimmed.prefix(80))
        if op == "off" {
            guard let i = Self.find(mine, name) else { throw Problem(text: "Không thấy \"\(name)\" trong quán ăn trưa.") }
            lists["lunch"]?.remove(at: i)
            return Said("Đã bỏ \(mine[i]) khỏi quán ăn trưa.")
        }
        if mine.contains(where: { LocalMath.fold($0) == LocalMath.fold(name) }) { return Said("\(name) đã có trong danh sách rồi.") }
        let new = Array((mine + [name]).suffix(Self.maxPlaces))
        lists["lunch"] = new
        return Said("Đã thêm \(name), giờ có \(new.count) quán.")
    }
}
