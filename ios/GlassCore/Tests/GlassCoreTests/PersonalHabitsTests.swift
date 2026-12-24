import XCTest
@testable import GlassCore

/// Lumi học thói quen nói: nhớ lựa chọn trên thẻ hỏi lại, nhớ câu để AI, xóa và hoàn tác, không bao giờ vượt Tầng Cam. Kèm Trung tâm Hướng dẫn.
final class PersonalHabitsTests: XCTestCase {
    private static func file(_ path: String) -> Data {
        try! Data(contentsOf: URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../" + path))
    }

    private let actions = LocalActionsTests.shared

    private func names(_ h: PersonalHabits) -> [String] { h.items.map { $0.said + ": " + h.name($0, actions) } }

    /// Cùng bảng với PC và Android.
    func testLearnsLikeThePc() {
        let data = Json.object(Self.file("lumi-doi-chieu/local_phrases.json"))!
        var cal = Calendar.local
        cal.timeZone = TimeZone(identifier: "Asia/Ho_Chi_Minh")!
        let now = VoiceRouter.formatter(cal.timeZone).date(from: data.str("now"))!
        XCTAssertGreaterThan(data.list("habits").count, 30)
        for c in data.list("habits") {
            let say = c.str("say"), pick = c.str("pick"), g = actions.guess(say, now: now, cal)
            let all = g.map { [$0.best] + $0.others } ?? [], at = pick == "run" ? 0 : Int(pick) ?? -1
            var h = PersonalHabits(), got: [String]?
            if pick == "ai" || all.indices.contains(at), h.learn(say, pick == "ai" ? nil : all[at], actions), let one = h.find(say) {
                got = [one.to, one.op, one.say]
                if let after = actions.guess(say, habits: h, now: now, cal) {
                    XCTAssertTrue(after.learned && after.confidence == 100, say)
                    got! += [LocalGuess.label(after.best, now: now, cal), after.mustAsk(.auto) ? "1" : "0", after.mustAsk(.always) ? "1" : "0"]
                }
            }
            XCTAssertEqual(got, (c["ios"] as? [Any])?.map { "\($0)" }, "\(say), \(pick)")
        }
    }

    func testRemembersCountsAndReplaces() {
        var h = PersonalHabits()
        let g = actions.guess("hẹn giờ")!
        h.learn("hẹn giờ", g.others[0], actions)
        h.used("Hẹn  giờ!")
        XCTAssertEqual(names(h), ["hẹn giờ: Hẹn giờ 10 phút"])
        XCTAssertEqual(h.items[0].count, 2)
        let after = actions.guess("hẹn giờ", habits: h)!
        XCTAssertEqual(LocalGuess.Mode.allCases.map(after.mustAsk), [false, true, false])
        h.learn("hẹn giờ", nil, actions)
        XCTAssertEqual(names(h), ["hẹn giờ: Hỏi AI"])
        XCTAssertEqual(h.items[0].count, 1)
    }

    /// Câu đã chọn để AI thì trợ lý cũng không tự mở ứng dụng.
    func testAskAiSkipsEveryShortcut() {
        var h = PersonalHabits()
        XCTAssertNotNil(VoiceRouter.local("mở youtube", actions: actions))
        h.learn("mở youtube", nil, actions)
        XCTAssertNil(actions.guess("mở youtube", habits: h))
        XCTAssertNil(VoiceRouter.instant("mở youtube", actions, near: true, habits: h))
        XCTAssertNil(VoiceRouter.local("mở youtube", actions: actions, near: true, habits: h))
        h.learn("dừng", nil, actions)
        XCTAssertEqual(VoiceRouter.local("dừng", actions: actions, habits: h), .stop)
    }

    func testForgetUndoClearAndSave() throws {
        var h = PersonalHabits()
        for t in ["câu một", "câu hai", "câu ba"] { h.learn(t, nil, actions) }
        let two = h.items[1], all = h
        h.forget("Câu hai")
        XCTAssertEqual(h.items.map(\.said), ["câu ba", "câu một"])
        h.restore(two, at: 1)
        XCTAssertEqual(h, all)
        XCTAssertEqual(try JSONDecoder().decode(PersonalHabits.self, from: JSONEncoder().encode(h)), all)
        h.clear()
        XCTAssertEqual(h, PersonalHabits())
        for i in 0..<PersonalHabits.most + 3 { h.learn("câu số \(i)", nil, actions) }
        XCTAssertEqual(h.items.count, PersonalHabits.most)
        XCTAssertNil(h.find("câu số 0"))
    }

    func testBrokenRowsAreSkipped() throws {
        let json = #"[1, {"said": "a"}, {"said": "", "to": "05", "op": "", "say": "", "count": 1}, {"said": "tat wifi", "to": "9999", "op": "", "say": "", "count": 1}]"#
        let h = try JSONDecoder().decode(PersonalHabits.self, from: Data(json.utf8))
        XCTAssertEqual(h.items.map(\.said), ["tat wifi"])
        XCTAssertEqual(actions.guess("tat wifi", habits: h), actions.guess("tat wifi")) // lệnh không còn thì hiểu như chưa học
        XCTAssertNil(try? JSONDecoder().decode(PersonalHabits.self, from: Data("{}".utf8)))
    }

    /// Thói quen chỉ giúp chọn đúng lệnh, tầng an toàn luôn đọc từ rules.json.
    func testOrangeStillAsksAndRedIsNeverLearned() {
        var h = PersonalHabits()
        let orange = actions.guess("khoa may tinh")!
        XCTAssertEqual(orange.best.tier, "orange")
        XCTAssertTrue(h.learn("khoa may tinh", orange.best, actions))
        let after = actions.guess("khoa may tinh", habits: h)!
        XCTAssertTrue(after.learned && after.best.tier == "orange")
        let red = LocalMatch(id: "05", name: "Đỏ", tier: "red", op: "off")
        XCTAssertFalse(h.learn("tắt wifi", red, actions))
        h.restore(Habit(said: "làm việc kia", to: orange.best.id, op: orange.best.op, say: "khóa máy tính"), at: 0)
        XCTAssertEqual(actions.guess("làm việc kia", habits: h)?.best.tier, "orange")
    }

    func testGuideIsCompleteAndEveryLinkIsKnown() throws {
        let raw = Self.file("lumi/guide.json"), guide = try LumiScript.guide(json: raw)
        XCTAssertEqual(guide.map(\.id), ["lumi", "quick", "call", "skills", "safety", "lan", "tips", "fix"])
        XCTAssertEqual(guide.map(\.mood), [.smile, .wink, .voice, .smile, .redLock, .happy, .curious, .ask])
        for u in String(decoding: raw, as: UTF8.self).unicodeScalars { XCTAssertFalse(u == "&" || u == "\u{2014}" || u == "\u{2013}" || (u.properties.isEmojiPresentation), "\(u)") }
        // Tên trang trong SettingsPage của app.
        let pages: Set = ["model", "skills", "mcp", "link", "look", "log", "access", "safety", "sound", "assistant", "habits", "keys", "bugs"]
        for s in guide {
            XCTAssertFalse(s.links.isEmpty, s.id)
            XCTAssertEqual(Set(s.links.map(\.to)).count, s.links.count, s.id)
            for l in s.links { XCTAssertTrue(pages.contains(l.to), l.to) }
            XCTAssertEqual(Set(s.blocks.map(\.title)).count, s.blocks.count, s.id)
            for b in s.blocks {
                XCTAssertFalse(b.text.isEmpty && b.rows.isEmpty && b.say.isEmpty, b.title)
                XCTAssertEqual(Set(b.rows.map(\.key)).count, b.rows.count, b.title)
                for say in b.say { XCTAssertNotNil(actions.match(say), say) }
            }
        }
    }
}
