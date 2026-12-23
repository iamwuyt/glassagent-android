import XCTest
@testable import GlassCore

final class ContextPackerTests: XCTestCase {
    private let long = "Hôm nay mình muốn kể lại chuyến đi Đà Lạt cùng cả nhà, có nhiều chỗ đẹp và món ngon. "

    private func talk(_ n: Int, _ size: Int) -> [ChatTurn] {
        (1...n).flatMap { [ChatTurn(.user, "Câu hỏi số \($0)."), ChatTurn(.assistant, ("Trả lời số \($0). " + String(repeating: long, count: size)).trimmed)] }
    }

    private func sent(_ system: String, _ turns: [ChatTurn]) -> Int { ContextPacker.size(system: system, turns) + ContextPacker.output }

    func testEstimateMatchesPcAndAndroid() throws {
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../..")
        let data = try Data(contentsOf: root.appendingPathComponent("lumi-doi-chieu/tokens.json"))
        let rows = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [JSONObject])
        XCTAssertGreaterThanOrEqual(rows.count, 5)
        for r in rows { XCTAssertEqual(TokenBudget.estimate(r.str("text")), r["estimate"] as? Int, r.str("text")) }
        XCTAssertEqual(TokenBudget.estimate(""), 0)
    }

    func testCutFits() {
        let text = "ĐẦU " + String(repeating: long + "😀", count: 60) + "CUỐI"
        for limit in [1, 20, 60, 333] {
            for ends in [false, true] { XCTAssertLessThanOrEqual(TokenBudget.estimate(TokenBudget.cut(text, limit, ends: ends)), limit) }
        }
        let both = TokenBudget.cut(text, 200, ends: true)
        XCTAssertTrue(both.hasPrefix("ĐẦU") && both.hasSuffix("CUỐI"))
        XCTAssertEqual(TokenBudget.cut("ngắn", 100), "ngắn")
    }

    func testTwentyLongTurnsStayUnderBudget() {
        let system = ContextPacker.chatSystem()
        for provider in Providers.all {
            for size in [1, 10, 80] {
                let out = ContextPacker.fit(system: system, talk(20, size) + [ChatTurn(.user, "Câu mới nhất")], provider: provider)
                XCTAssertLessThanOrEqual(sent(system, out), ContextPacker.total, "\(provider) \(size)")
                XCTAssertEqual(out.last?.text, "Câu mới nhất")
                XCTAssertEqual(out.first?.role, .user)
            }
        }
    }

    func testThreeLatestTurnsVerbatimOlderSummarized() {
        let turns = talk(6, 2)
        let out = ContextPacker.fit(system: "S", turns + [ChatTurn(.user, "Tiếp đi")], provider: "groq")
        XCTAssertEqual(out.count, 7)
        XCTAssertEqual(Array(out[1..<6]), Array(turns.suffix(5)))
        XCTAssertTrue(out[0].text.hasPrefix("(Tóm tắt phần trò chuyện trước"))
        XCTAssertTrue(out[0].text.contains("Câu hỏi số 3.") && out[0].text.hasSuffix("Câu hỏi số 4."))
        let short = [ChatTurn(.user, "a"), ChatTurn(.assistant, "b"), ChatTurn(.user, "c")]
        XCTAssertEqual(ContextPacker.fit(system: "S", short, provider: "groq"), short)
    }

    func testLongPasteCutOnlyForSmallWindow() {
        let paste = "ĐẦU " + String(repeating: long, count: 500) + "CUỐI"
        let turns = talk(2, 1) + [ChatTurn(.user, paste)]
        let groq = ContextPacker.fit(system: "S", turns, provider: "groq")
        XCTAssertLessThanOrEqual(sent("S", groq), ContextPacker.total)
        XCTAssertTrue(groq.last!.text.hasSuffix("CUỐI"))
        XCTAssertEqual(ContextPacker.fit(system: "S", turns, provider: "gemini").last?.text, paste)
    }

    func testChatSystemKnowsTheTime() {
        let text = ContextPacker.chatSystem(now: Date(timeIntervalSince1970: 1_798_000_000), zone: TimeZone(identifier: "Asia/Ho_Chi_Minh")!)
        XCTAssertTrue(text.hasPrefix("Bạn là Lumi, trợ lý AI của GlassAgent."))
        XCTAssertTrue(text.contains("Bây giờ: 11:26 trưa, thứ Tư ngày 23/12/2026. Máy: iPhone."), text)
    }
}
