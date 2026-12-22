import XCTest
@testable import GlassCore

final class KeyTests: XCTestCase {
    private func config(_ keys: [String: [String]], coord: (String, String)? = nil, slots: [SubAgentSlot] = [], rotate: Bool = true) -> KeyConfig {
        KeyConfig(keys: keys, roleMode: coord != nil, coordinatorRef: coord.map { KeyRef(provider: $0.0, key: $0.1).ref } ?? "", autoRotate: rotate, subAgents: slots)
    }

    func testKeyIdMatchesAndroid() {
        // SHA-256("abc") = ba7816bf8f...
        XCTAssertEqual(KeyRef(provider: "groq", key: "abc").ref, "groq:ba7816bf8f")
        XCTAssertEqual(Pairing.fingerprint(Data("GlassAgent".utf8)), "Mxl0t6PBS2HtyDw2T9Ma0KhFbGJseEpVQuB54JrZcuY")
    }

    func testCoordinatorFirstThenSlotsThenReserves() {
        let groq = (1...7).map { "g\($0)" }
        let slot = SubAgentSlot(key: KeyRef(provider: "groq", key: "g5").ref, model: "qwen/qwen3.8-27b", rpm: 9)
        let c = config(["gemini": ["A"], "groq": groq], coord: ("gemini", "A"), slots: [SubAgentSlot(), slot])
        let plan = KeyRouter.plan(preferred: "gemini-helium", config: c, now: 0)
        XCTAssertEqual(plan.map(\.key.key), ["A", "g1", "g5", "g2", "g3", "g4", "g6", "g7"])
        XCTAssertEqual(plan[0].model, "gemini-helium")
        XCTAssertEqual(plan[2].model, "qwen/qwen3.8-27b")
        XCTAssertEqual(plan.map(\.role).suffix(2), ["Dự phòng", "Dự phòng"])
        XCTAssertEqual(c.rpm(for: KeyRef(provider: "groq", key: "g5")), 9)
    }

    func testBranchesUseDifferentKeys() {
        let c = config(["gemini": ["A"], "groq": ["g1", "g2", "g3"]], coord: ("gemini", "A"))
        let first = (0..<4).map { KeyRouter.plan(preferred: "", config: c, branch: $0, now: 0)[0].key.key }
        XCTAssertEqual(first, ["g1", "g2", "g3", "g1"])
        // Không có Sub-Agent nào thì Điều phối tự làm.
        XCTAssertEqual(KeyRouter.plan(preferred: "", config: config(["gemini": ["A"]], coord: ("gemini", "A")), branch: 2, now: 0).map(\.key.key), ["A"])
    }

    func testUnhealthyKeysGoLastAndNoRotateKeepsOne() {
        var bad = KeyHealth()
        bad.failed(ApiError(code: 401, detail: "bad"), now: 0)
        var tired = KeyHealth()
        tired.failed(ApiError(code: 429, detail: "slow", retryAfter: 30), now: 0)
        let h = [KeyRef(provider: "groq", key: "g1").id: bad, KeyRef(provider: "groq", key: "g2").id: tired]
        let keys = ["groq": ["g1", "g2", "g3"]]
        XCTAssertEqual(KeyRouter.plan(preferred: "", config: config(keys), health: h, now: 1).map(\.key.key), ["g3", "g2", "g1"])
        XCTAssertEqual(KeyRouter.plan(preferred: "", config: config(keys), health: h, now: 31).map(\.key.key), ["g2", "g3", "g1"])
        XCTAssertEqual(KeyRouter.plan(preferred: "", config: config(keys, rotate: false), now: 1).count, 1)
    }

    func testRateLimiterSlidingWindow() {
        var r = RateLimiter()
        XCTAssertTrue(r.tryTake("a", rpm: 2, now: 0))
        XCTAssertTrue(r.tryTake("a", rpm: 2, now: 10))
        XCTAssertFalse(r.tryTake("a", rpm: 2, now: 20))
        XCTAssertEqual(r.wait("a", rpm: 2, now: 20), 41)
        XCTAssertTrue(r.tryTake("a", rpm: 2, now: 61))
        XCTAssertTrue(r.tryTake("a", rpm: 0, now: 61))
    }

    func testKeyCleaningAndGuess() {
        XCTAssertEqual(Providers.clean(key: " Bearer gsk_abc\u{200B}\n"), "gsk_abc")
        XCTAssertEqual(Providers.guess(key: "gsk_x"), "groq")
        XCTAssertNil(Providers.guess(key: "sk-proj-abc"))
    }

    func testKeySyncOnlyAddsMissing() {
        let plan = KeySync.plan(
            [.init(provider: "Groq", key: " g1 "), .init(provider: "groq", key: "g2"), .init(provider: "groq", key: "g2"), .init(provider: "mistral", key: "m")],
            existing: ["groq": ["g1"]]
        )
        XCTAssertEqual(plan.add, [.init(provider: "groq", key: "g2")])
        XCTAssertEqual(plan.skipped, 2)
        XCTAssertEqual(plan.unsupported, ["mistral"])
    }
}
