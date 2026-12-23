import XCTest
@testable import GlassCore

/// Tác vụ chạy tại máy, không tốn token AI. Câu mẫu dùng chung với PC và Android (lumi-doi-chieu/local_phrases.json).
final class LocalActionsTests: XCTestCase {
    private static func file(_ path: String) -> Data {
        try! Data(contentsOf: URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../" + path))
    }

    private static let shared = LocalActions(json: file("local-actions/rules.json"))!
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
        let all = (1...200).map { String(format: "%02d", $0) }
        XCTAssertTrue(Set(all).isSubset(of: actions.names.keys))
        // Đúng những việc iPhone làm được, theo cột "on" trong rules.json.
        let core = (Array(1...10) + Array(31...38) + Array(41...51) + [59, 61, 62, 66, 68, 69] + Array(71...94) + [96, 97, 99, 100]).map { String(format: "%02d", $0) }
        let second = ([101, 107, 110, 121, 124, 126, 127, 129, 131, 134, 137, 138, 139, 142, 144, 145, 146, 151] + Array(153...158) + Array(160...173) + [175, 179] + Array(181...200)).map(String.init)
        XCTAssertEqual(Set(core + second + ["283"]), Set(actions.tiers.keys))
        XCTAssertEqual(Set(actions.tiers.filter { $0.value == "orange" }.keys), ["79", "84", "86", "139", "184"])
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
            default: XCTAssertEqual(row.str("do"), "suggest")
            }
        }
        XCTAssertEqual(LocalText.short("a\n b", 5), "a b")
        XCTAssertEqual(LocalText.short("abcdef", 4), "abc…")
    }

    func testRouterOrder() {
        func quick(_ s: String) -> VoiceIntent? { VoiceRouter.local(s, actions: actions) }
        XCTAssertEqual(quick("Dừng lại!"), .stop)
        XCTAssertEqual(quick("Mở chrome trên máy tính"), .remote(.pc, command: "Mở chrome"))
        guard case .local(let mute) = quick("Tắt tiếng trên máy tính") else { return XCTFail("loa máy tính phải là lệnh tại máy") }
        XCTAssertEqual([mute.id, mute.op], ["182", "mute"])
        guard case .local(let m) = quick("Mở Zalo giúp mình") else { return XCTFail("mở ứng dụng quen phải chạy tại máy") }
        XCTAssertEqual(m.id, "171")
        // Việc liên máy có lệnh sẵn thì chạy tại chỗ, không chuyển cho AI của máy tính.
        guard case .local(let lock) = quick("Khóa máy tính") else { return XCTFail("khóa máy tính phải là lệnh tại máy") }
        XCTAssertEqual([lock.id, lock.tier], ["79", "orange"])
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
