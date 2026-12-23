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
        for t in data.strings("ai") + ["tắt tiếng\nrồi gửi mail", "tắt tiếng máy tính", "mở zalo " + String(repeating: "a", count: 200)] {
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
        let core = (Array(1...10) + Array(41...50) + Array(81...90)).map { String(format: "%02d", $0) }
        XCTAssertTrue(Set(core).isSubset(of: actions.tiers.keys))
        XCTAssertEqual(Set(actions.tiers.filter { $0.value == "orange" }.keys), ["84", "86"])
    }

    func testEveryChipRunsWithoutAi() {
        for hour in 0..<24 {
            let chips = actions.chips(hour: hour, linked: false)
            XCTAssertEqual(chips.count, 4)
            for c in chips { XCTAssertNotNil(actions.match(c.say), c.say) }
        }
        XCTAssertEqual(actions.chips(hour: 9, linked: true).last?.say, "tắt tiếng")
    }

    func testRouterOrder() {
        func quick(_ s: String) -> VoiceIntent? { VoiceRouter.local(s, actions: actions) }
        XCTAssertEqual(quick("Dừng lại!"), .stop)
        XCTAssertEqual(quick("Tắt tiếng trên máy tính"), .remote(.pc, command: "Tắt tiếng"))
        guard case .local(let m) = quick("Mở Zalo giúp mình") else { return XCTFail("mở ứng dụng quen phải chạy tại máy") }
        XCTAssertEqual(m.id, "171")
        XCTAssertNil(quick("Mở Quả Dưa Hấu"))
        XCTAssertNil(quick("Mở Zalo nhắn cho mẹ"))
    }

    /// Việc Apple không cho làm trực tiếp phải có phím tắt kèm hướng dẫn.
    func testShortcutsCoverWhatAppleLimits() {
        let limited: [(String, String, [String: String])] = [
            ("01", "set", ["n": "50"]), ("02", "on", [:]), ("04", "on", [:]), ("04", "off", [:]), ("05", "on", ["what": "wifi"]), ("05", "off", ["what": "bluetooth"]),
            ("06", "", [:]), ("10", "on", [:]), ("61", "play", [:]), ("61", "pause", [:]), ("62", "next", [:]), ("62", "prev", [:]), ("87", "on", [:]), ("88", "", [:]),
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
}
