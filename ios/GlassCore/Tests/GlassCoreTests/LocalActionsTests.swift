import XCTest
@testable import GlassCore

/// Tác vụ chạy tại máy, không tốn token AI. Câu mẫu dùng chung với PC và Android (lumi-doi-chieu/local_phrases.json).
final class LocalActionsTests: XCTestCase {
    private static func file(_ path: String) -> Data {
        try! Data(contentsOf: URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../" + path))
    }

    static let shared = LocalActions(json: file("local-actions/rules.json"))!
    private static let data = Json.object(file("lumi-doi-chieu/local_phrases.json"))!
    private var actions: LocalActions { Self.shared }
    private var data: JSONObject { Self.data }

    func testUnderstandsNaturalSentences() {
        let mine = data.list("say").filter { $0["on"] == nil || $0.strings("on").contains("ios") }
        XCTAssertGreaterThanOrEqual(mine.count, 40)
        for c in mine {
            let say = c.str("say"), m = actions.match(say)
            XCTAssertEqual(m?.id, c.str("id"), say)
            XCTAssertEqual(m?.op, c.str("op"), say)
            XCTAssertEqual(m?.args, c["args"] as? [String: String] ?? [:], say)
        }
    }

    func testLeavesTheRestToAi() {
        XCTAssertGreaterThanOrEqual(data.strings("ai").count, 15)
        for t in data.strings("ai") + ["tắt tiếng\nrồi gửi mail", "mở chrome trên máy tính", "mở zalo " + String(repeating: "a", count: 200)] {
            XCTAssertNil(actions.match(t), t)
        }
    }

    // MARK: Lumi hỏi lại

    /// Cùng bảng điểm với PC và Android: một câu nói thì ba app hỏi lại giống nhau.
    func testGuessesLikeThePc() {
        var cal = Calendar.local
        cal.timeZone = TimeZone(identifier: "Asia/Ho_Chi_Minh")!
        let now = VoiceRouter.formatter(cal.timeZone).date(from: data.str("now"))!
        XCTAssertGreaterThanOrEqual(data.list("guess").count, 30)
        for c in data.list("guess") {
            let say = c.str("say"), g = actions.guess(say, now: now, cal)
            let got = g.map { g in ["\(g.confidence)", g.exact ? "1" : "0"] + ([g.best] + g.others).map { LocalGuess.label($0, now: now, cal) } }
            XCTAssertEqual(got, (c["ios"] as? [Any])?.map { "\($0)" }, say)
        }
        for c in data.list("say") where c["on"] == nil || c.strings("on").contains("ios") {
            let g = actions.guess(c.str("say"), now: now, cal)
            XCTAssertEqual(g?.best.id, c.str("id"), c.str("say"))
            XCTAssertTrue(g?.exact == true && g?.question(now: now, cal).contains("{") == false, c.str("say"))
        }
        for t in data.strings("ai") { XCTAssertNil(actions.guess(t, now: now, cal), t) }
    }

    func testUnderstandsSpokenAnswers() {
        for row in data["answers"] as! [[String]] { XCTAssertEqual(actions.answer(row[0])?.rawValue ?? "", row[1], row[0]) }
    }

    func testThreeModes() {
        func asks(_ s: String) -> [Bool] { LocalGuess.Mode.allCases.map { actions.guess(s)!.mustAsk($0) } } // auto, always, off
        XCTAssertEqual(asks("hẹn giờ 5 phút"), [false, true, false])
        XCTAssertEqual(asks("hen gio 5 phut"), [true, true, false])
        XCTAssertEqual(asks("đặt báo thức 6 giờ"), [true, true, false])
        XCTAssertEqual(asks("tắt wifi"), [true, true, false])
        XCTAssertEqual(asks("hẹn giờ"), [true, true, true]) // lệnh chỉ đoán thì không bao giờ tự chạy
        // Tầng Cam đã có thẻ xin phép riêng, không hỏi hai lần khi câu rõ ràng.
        XCTAssertEqual(asks("khóa máy tính"), [false, false, false])
    }

    func testHalfSaidCommandsOfferThreeChoices() {
        let g = VoiceRouter.instant("hẹn giờ", actions, near: true)
        XCTAssertEqual(g.map { ([$0.best] + $0.others).map { $0.args["sec"] } }, ["300", "600", "1800"])
        XCTAssertNil(VoiceRouter.instant("hẹn giờ", actions))
        XCTAssertEqual(VoiceRouter.local("hẹn giờ trên máy tính", actions: actions, near: true), .remote(.pc, command: "hẹn giờ"))
    }

    func testNeverHangs() {
        func times(_ s: String, _ n: Int) -> String { String(repeating: s, count: n) }
        for t in ["nhắc tôi " + times("a ", 55), times("1+", 59), times("không một ", 12), times("cho tôi ", 15), times("cứ mỗi một hai ba ", 6)] {
            let start = Date()
            _ = actions.match(t)
            XCTAssertLessThan(Date().timeIntervalSince(start), 1.5, t)
        }
    }

    func testMathAndClockMatchThePc() {
        for row in data["math"] as! [[Any]] { XCTAssertEqual(LocalMath.calculate(row[0] as! String), row[1] as? String, "\(row[0])") }
        var cal = Calendar.local
        cal.timeZone = TimeZone(identifier: "Asia/Ho_Chi_Minh")!
        let f = VoiceRouter.formatter(cal.timeZone)
        let now = f.date(from: data.str("now"))!
        for c in data.list("clock") {
            XCTAssertEqual(LocalClock.at(c["args"] as! [String: String], now: now, guess: c.bool("guess"), cal), f.date(from: String(c.str("at").prefix(16))), "\(c)")
        }
        XCTAssertEqual(LocalClock.spokenLength(5400), "1 giờ 30 phút")
        XCTAssertEqual(LocalClock.spokenTime(f.date(from: "2026-12-24T06:30")!, now: now, cal), "06:30 ngày mai")
        XCTAssertEqual(LocalClock.targetDay("tet", today: now, tet: actions.tet, cal), f.date(from: "2027-02-06T00:00"))
        XCTAssertNil(LocalClock.targetDay("31/2", today: now, tet: [], cal))
    }

    func testCoreActionsAndTiers() {
        let all = (1...500).map { String(format: "%02d", $0) }
        XCTAssertTrue(Set(all).isSubset(of: actions.names.keys))
        // Cột "on" của rules.json là danh sách việc iPhone làm được; những con số chốt ở đây để không việc nào lặng lẽ biến mất.
        XCTAssertEqual(Set((1...500).map { String(format: "%02d", $0) }), Set(actions.names.keys))
        XCTAssertEqual(Set(actions.tiers.values), ["green", "orange"])
        XCTAssertEqual(actions.tiers.count, 291)
    }

    func testUndoFollowsTheSharedRules() {
        var u = UndoList<String>()
        XCTAssertFalse(u.take().ok)
        u.push("Đổi giao diện", "a")
        u.push("Xem giờ", nil)
        var r = u.take()
        XCTAssertEqual(r.text, "Việc vừa rồi (Xem giờ) không hoàn tác được. Nói \"hoàn tác\" lần nữa nếu bạn muốn trả lại việc trước đó: Đổi giao diện.")
        XCTAssertNil(r.back)
        XCTAssertEqual(u.take().back, "a")
        // Cả chuỗi việc là một lần hoàn tác, trả lại theo thứ tự ngược.
        let start = u.mark
        u.push("Độ sáng", "1")
        u.push("Không làm phiền", nil)
        u.push("Hẹn giờ", "2")
        u.merge(since: start, "Chế độ đêm") { $0.joined() }
        r = u.take()
        XCTAssertEqual(r.back, "21")
        XCTAssertEqual(r.text, "Đã hoàn tác: Chế độ đêm.")
        XCTAssertFalse(u.take().ok)
        for i in 1...30 { u.push("\(i)", "\(i)") }
        XCTAssertEqual((1...25).filter { _ in u.take().ok }.count, 20)
    }

    func testEveryChipRunsWithoutAi() {
        for hour in 0..<24 {
            let chips = actions.chips(hour: hour, linked: false)
            XCTAssertEqual(chips.count, 4)
            for c in chips { XCTAssertNotNil(actions.match(c.say), c.say) }
        }
        XCTAssertEqual(actions.chips(hour: 9, linked: true).last?.say, "gửi clipboard sang máy tính")
        for c in LocalActions.copiedLink + LocalActions.copiedText { XCTAssertNotNil(actions.match(c.say), c.say) }
        XCTAssertEqual(actions.chips(hour: 9, linked: true, copied: LocalActions.copiedLink).map(\.label), ["Mở link", "Tạo mã QR", "Xóa mã theo dõi", "Bắt đầu ngày mới"])
    }

    func testTextToolsMatchThePc() {
        for row in data.list("text") {
            let give = row.str("in")
            switch row.str("do") {
            case "plain": XCTAssertEqual(LocalText.plain(give), row.str("out"))
            case "upper", "lower", "title": XCTAssertEqual(LocalText.recase(give, row.str("do")), row.str("out"))
            case "tidy": XCTAssertEqual(LocalText.tidy(give), row.str("out"))
            case "ampersand": XCTAssertEqual(LocalText.ampersand(give), row.str("out"))
            case "clean_links": XCTAssertEqual(LocalText.cleanLinks(give), row.str("out"))
            case "links": XCTAssertEqual(LocalText.links(give), row.strings("out"))
            case "count":
                let c = LocalText.count(give)
                XCTAssertEqual([c.words, c.chars, c.solid, c.lines], row["out"] as? [Int], give)
            case "sort", "sort_down": XCTAssertEqual(LocalText.sortLines(give, down: row.str("do") == "sort_down"), row.str("out"))
            case "unique": XCTAssertEqual(LocalText.uniqueLines(give), row.str("out"))
            case "pretty_json", "small_json": XCTAssertEqual(LocalText.json(give, pretty: row.str("do") == "pretty_json"), row["out"] as? String, give)
            case "small_css": XCTAssertEqual(LocalText.smallCss(give), row.str("out"))
            case "to_base64": XCTAssertEqual(LocalText.toBase64(give), row.str("out"))
            case "from_base64": XCTAssertEqual(LocalText.fromBase64(give), row["out"] as? String, give)
            case "to_url": XCTAssertEqual(LocalText.toUrl(give), row.str("out"))
            case "from_url": XCTAssertEqual(LocalText.fromUrl(give), row["out"] as? String, give)
            case "unix": XCTAssertEqual(LocalText.unixSeconds(give), (row["out"] as? NSNumber)?.doubleValue, give)
            case "emails": XCTAssertEqual(LocalText.emails(give), row.str("out"))
            case "phones": XCTAssertEqual(LocalText.phones(give), row.str("out"))
            case "all_links": XCTAssertEqual(LocalText.allLinks(give), row.str("out"))
            case "no_tone": XCTAssertEqual(LocalText.noTone(give), row.str("out"))
            case "slug": XCTAssertEqual(LocalText.slug(give), row.str("out"))
            case "one_line": XCTAssertEqual(LocalText.oneLine(give), row.str("out"))
            case "number_lines": XCTAssertEqual(LocalText.numberLines(give), row.str("out"))
            case "no_html": XCTAssertEqual(LocalText.noHtml(give), row.str("out"))
            case "numbers": XCTAssertEqual(LocalText.numbers(give), (row["out"] as? [NSNumber])?.map(\.doubleValue), give)
            default: XCTAssertEqual(row.str("do"), "suggest")
            }
        }
        XCTAssertEqual(LocalText.short("a\n b", 5), "a b")
        XCTAssertEqual(LocalText.short("abcdef", 4), "abc…")
    }

    func testSumsMatchThePc() throws {
        for row in data.list("sums") {
            let give = row["in"] as! [Any]
            func n(_ i: Int) -> Int { (give[i] as! NSNumber).intValue }
            func d(_ i: Int) -> Double { (give[i] as! NSNumber).doubleValue }
            func t(_ i: Int) -> String { give[i] as! String }
            let out: Any?
            switch row.str("do") {
            case "margin": out = LocalSums.margin(n(0), n(1))
            case "price": out = LocalSums.price(n(0), d(1))
            case "saving": out = LocalSums.saving(n(0), d(1), d(2))
            case "loan": out = LocalSums.loan(n(0), d(1), d(2))
            case "per_unit": out = LocalSums.perUnit(n(0), d(1), t(2), n(3), d(4), t(5))
            case "frame": out = LocalSums.frame(n(0), n(1))
            case "side": out = LocalSums.side(n(0), n(1), n(2), t(3))
            case "color": out = LocalSums.color([n(0), n(1), n(2)])
            case "read_color": out = LocalSums.readColor(t(0))
            case "column": out = LocalSums.column((give[0] as! [NSNumber]).map(\.doubleValue))
            case "travel": out = LocalSums.travel(d(0), d(1))
            case "bmi": out = LocalSums.bmi(d(0), d(1))
            case "water_need": out = LocalSums.waterNeed(d(0))
            case "cycles": out = LocalSums.cycles(n(0), wake: (give[1] as! NSNumber).boolValue)
            case "streak": out = LocalSums.streak(give[0] as! [String], today: t(1))
            case "contrast": out = LocalSums.contrast(give[0] as! [Int], give[1] as! [Int])
            case "gpa": out = LocalSums.gpa(t(0))
            case "money_words": out = LocalText.moneyWords(n(0))
            case "around_lines": out = LocalText.aroundLines(t(0), t(1), end: (give[2] as! NSNumber).boolValue)
            case "group_of": out = LocalSums.group(of: t(0), actions.spend)
            default: return XCTFail(row.str("do"))
            }
            /// Trên máy Mac, mảng đọc từ JSON in ra không có dấu nháy, nên so từng phần tử.
            func text(_ v: Any?) -> String {
                guard let v, !(v is NSNull) else { return "nil" }
                return (v as? [Any]).map { "[" + $0.map(text).joined(separator: ", ") + "]" } ?? "\(v)"
            }
            XCTAssertEqual(text(out), text(row["out"]), "\(row)")
        }
    }

    func testMonthlyAndDailyTimes() {
        var cal = Calendar.local
        cal.timeZone = TimeZone(identifier: "Asia/Ho_Chi_Minh")!
        let f = VoiceRouter.formatter(cal.timeZone)
        func at(_ s: String) -> Date { f.date(from: s)! }
        XCTAssertEqual(LocalClock.monthly(31, hour: 9, minute: 0, now: at("2027-01-31T09:00"), cal), at("2027-02-28T09:00"))
        XCTAssertEqual(LocalClock.monthly(5, hour: 9, minute: 0, now: at("2026-12-23T09:00"), cal), at("2027-01-05T09:00"))
        XCTAssertEqual(LocalClock.daily(hour: 9, minute: 0, now: at("2026-12-23T09:00"), cal), at("2026-12-24T09:00"))
        XCTAssertEqual(LocalClock.daily(hour: 9, minute: 0, now: at("2026-12-26T08:00"), days: [0, 1, 2, 3, 4], cal), at("2026-12-28T09:00"))
    }

    func testRouterOrder() {
        func quick(_ s: String) -> VoiceIntent? { VoiceRouter.local(s, actions: actions) }
        XCTAssertEqual(quick("Dừng lại!"), .stop)
        XCTAssertEqual(quick("Mở chrome trên máy tính"), .remote(.pc, command: "Mở chrome"))
        guard case .local(let mute) = quick("Tắt tiếng trên máy tính") else { return XCTFail("loa máy tính phải là lệnh tại máy") }
        XCTAssertEqual([mute.best.id, mute.best.op], ["182", "mute"])
        guard case .local(let m) = quick("Mở Zalo giúp mình") else { return XCTFail("mở ứng dụng quen phải chạy tại máy") }
        XCTAssertEqual(m.best.id, "171")
        // Việc liên máy có lệnh sẵn thì chạy tại chỗ, không chuyển cho AI của máy tính.
        guard case .local(let lock) = quick("Khóa máy tính") else { return XCTFail("khóa máy tính phải là lệnh tại máy") }
        XCTAssertEqual([lock.best.id, lock.best.tier], ["79", "orange"])
        XCTAssertNil(quick("Mở Quả Dưa Hấu"))
        XCTAssertNil(quick("Mở Zalo nhắn cho mẹ"))
    }

    /// Việc Apple không cho làm trực tiếp phải có phím tắt kèm hướng dẫn.
    func testShortcutsCoverWhatAppleLimits() {
        let limited: [(String, String, [String: String])] = [
            ("01", "set", ["n": "50"]), ("02", "on", [:]), ("04", "on", [:]), ("04", "off", [:]), ("05", "on", ["what": "wifi"]), ("05", "off", ["what": "bluetooth"]),
            ("06", "", [:]), ("10", "on", [:]), ("61", "play", [:]), ("61", "pause", [:]), ("62", "next", [:]), ("62", "prev", [:]), ("87", "on", [:]), ("88", "", [:]),
            ("137", "on", [:]), ("151", "off", [:]), ("154", "on", [:]), ("179", "on", [:]), ("179", "off", [:]),
        ]
        var names = Set<String>()
        for (id, op, args) in limited {
            let s = AppleShortcut.of(LocalMatch(id: id, name: "", tier: "green", op: op, args: args))
            XCTAssertNotNil(s, id + op)
            XCTAssertEqual(s?.steps.count, 3)
            names.insert(s?.name ?? "")
        }
        XCTAssertEqual(names.count, limited.count - 1) // âm lượng và tắt tiếng dùng chung một phím tắt
        let url = AppleShortcut.of(LocalMatch(id: "01", name: "", tier: "green", op: "set"))!.url(input: "50").absoluteString
        XCTAssertTrue(url.hasPrefix("shortcuts://x-callback-url/run-shortcut?name=Lumi%20"), url)
        XCTAssertTrue(url.contains("&input=text&text=50"))
        XCTAssertTrue(names.isSubset(of: AppleShortcut.all.map(\.name)))
        XCTAssertEqual(Set(AppleShortcut.all.map(\.name)).count, AppleShortcut.all.count)
        XCTAssertNil(AppleShortcut.of(LocalMatch(id: "47", name: "", tier: "green")))
    }

    private func say(_ book: inout DayBook, _ said: String, _ now: String = "2026-12-23T09:05") throws -> String {
        let m = try XCTUnwrap(actions.match(said), said)
        var cal = Calendar.local
        cal.timeZone = TimeZone(identifier: "Asia/Ho_Chi_Minh")!
        return try book.apply(m, now: VoiceRouter.formatter(cal.timeZone).date(from: now)!, cal)
    }

    func testDayBook() throws {
        var b = DayBook()
        XCTAssertEqual(try say(&b, "uống một cốc nước"), "Hôm nay bạn đã uống 1 cốc nước, còn 7 cốc nữa là đủ 8.")
        XCTAssertEqual(try say(&b, "hôm nay uống mấy cốc nước rồi", "2026-12-24T08:00"), "Hôm nay bạn chưa ghi cốc nước nào.")
        XCTAssertEqual(try say(&b, "ghi chi 50k ăn trưa"), "Đã ghi ăn trưa: 50.000đ. Hôm nay đã chi 50.000đ, cả tháng 50.000đ.")
        XCTAssertEqual(try say(&b, "ghi chi 1tr2 sửa xe", "2026-12-25T10:00"), "Đã ghi sửa xe: 1.200.000đ. Hôm nay đã chi 1.200.000đ, cả tháng 1.250.000đ.")
        XCTAssertEqual(try say(&b, "tháng này tiêu bao nhiêu", "2027-01-02T10:00"), "Tháng này chưa ghi khoản chi nào.")
        XCTAssertEqual(try say(&b, "thêm sữa, bánh mì vào danh sách mua"), "Đã thêm sữa, bánh mì. Danh sách cần mua có 2 món.")
        XCTAssertEqual(try say(&b, "đã mua sữa"), "Đã gạch sữa. Còn 1 món.")
        XCTAssertThrowsError(try say(&b, "đã mua trứng")) { XCTAssertEqual(($0 as? DayBook.Problem)?.text, "Danh sách cần mua không có trứng.") }
        XCTAssertEqual(try say(&b, "xem danh sách mua"), "Cần mua:\n1. bánh mì")
        _ = try say(&b, "ghi nháp quay video xe rùa")
        XCTAssertEqual(try say(&b, "xem hộp nháp"), "1 ý mới nhất trong Hộp nháp:\n23/12/2026 09:05: quay video xe rùa")
        XCTAssertEqual(try JSONDecoder().decode(DayBook.self, from: JSONEncoder().encode(b)), b)

        XCTAssertEqual(try DayBook.bill(XCTUnwrap(actions.match("chia tiền 500k cho 3 người"))), "500.000đ chia 3 người, mỗi người 166.667đ. Làm tròn thì mỗi người 167.000đ.")
        var cal = Calendar.local
        cal.timeZone = TimeZone(identifier: "Asia/Ho_Chi_Minh")!
        XCTAssertTrue(DayBook.workdays(cal.date(from: DateComponents(year: 2026, month: 12, day: 23))!, cal).hasPrefix("Tháng 12 còn 7 ngày làm việc, tính cả hôm nay."))
    }

    func testPasswords() {
        let all = (0..<50).map { _ in DayBook.password() }
        XCTAssertEqual(Set(all).count, 50)
        for p in all {
            XCTAssertEqual(p.count, 16)
            XCTAssertTrue(p.contains(where: \.isLowercase) && p.contains(where: \.isUppercase) && p.contains(where: \.isNumber) && p.contains { !$0.isLetter && !$0.isNumber }, p)
        }
    }

    func testCalmMatchesThePc() {
        func breath(_ s: Double) -> String { Calm.breath(at: s).map { "\($0.round) \($0.label) \($0.left)" } ?? "hết" }
        XCTAssertEqual([0, 3.9, 4, 10.9, 11, 18.9, 19, 56.9, 57].map(breath), ["1 Hít vào 4", "1 Hít vào 1", "1 Giữ hơi 7", "1 Giữ hơi 1", "1 Thở ra 8", "1 Thở ra 1", "2 Hít vào 4", "3 Thở ra 1", "hết"])
        func train(_ s: Double) -> String { Calm.workout(at: s, work: 30, rest: 15, rounds: 2).map { "\($0.label) \($0.round) \($0.left)" } ?? "hết" }
        XCTAssertEqual([0, 5, 34.5, 35, 50, 79.9, 80].map(train), ["Chuẩn bị 1 5", "Tập 1 30", "Tập 1 1", "Nghỉ 1 15", "Tập 2 30", "Tập 2 1", "hết"])
        for kind in ["rain", "white"] {
            let s = Tones.noise(kind)
            XCTAssertEqual(s.count, Tones.rate * 6)
            XCTAssertLessThan(abs(s[0] - s[s.count - 1]), 0.2) // chỗ nối vòng lặp không kêu tách
        }
        XCTAssertEqual(Tones.wav([0, 1, -1]).count, 50)
        XCTAssertGreaterThan(Tones.chime().max() ?? 0, 0.2)
    }
}
