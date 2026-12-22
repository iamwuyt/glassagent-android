import XCTest
@testable import GlassCore

final class LumiTests: XCTestCase {
    private func run(_ b: LumiBrain, from: Double, to: Double, _ mood: LumiMood? = nil) {
        for t in stride(from: from, through: to, by: 0.016) { b.step(t, forced: mood) }
    }

    func testFaceChangesOnlyWhileEyesAreClosed() {
        let b = LumiBrain(start: 0) { 0 }
        b.step(0, forced: nil)
        XCTAssertEqual(b.shown, .happy)
        b.step(1, forced: .ask)
        b.step(1.05, forced: .ask)
        XCTAssertEqual(b.shown, .happy)
        XCTAssertGreaterThan(b.blink, 0.4)
        b.step(1.096, forced: .ask)
        XCTAssertEqual(b.shown, .ask)
        XCTAssertGreaterThan(b.blink, 0.9)
        b.step(1.3, forced: .ask)
        XCTAssertEqual(b.blink, 0)
    }

    func testIdleRotatesThenSleepsAndWakes() {
        let b = LumiBrain(start: 0) { 0 }
        run(b, from: 0, to: 7)
        XCTAssertEqual(b.shown, .blinkCalm)
        run(b, from: 7.016, to: LumiBrain.sleepAfter + 1)
        XCTAssertEqual(b.shown, .sleep)
        b.wake(LumiBrain.sleepAfter + 1)
        run(b, from: LumiBrain.sleepAfter + 1.016, to: LumiBrain.sleepAfter + 2)
        XCTAssertTrue(LumiBrain.idle.contains(b.shown))
    }

    func testTonesAndSpeed() {
        XCTAssertEqual(LumiMood.redLock.tone, .crimson)
        XCTAssertEqual(LumiMood.ask.tone, .amber)
        XCTAssertEqual(LumiMood.think.tone, .prism)
        XCTAssertEqual(LumiMood.happy.speed(hour: 23), 0.42)
        XCTAssertEqual(LumiMood.happy.speed(hour: 9), 0.65)
    }

    func testGreetings() {
        XCTAssertEqual(Greetings.pick(name: "An", hour: 9, seed: 0), "Chào buổi sáng An, hôm nay mình bắt đầu từ việc nào trước?")
        XCTAssertEqual(Greetings.pick(name: " ", hour: 20, seed: 0), "Chào buổi tối Quýt, cần Lumi phụ việc gì không?")
        XCTAssertEqual((0..<24).filter { Greetings.list(hour: $0) == Greetings.night }, [0, 1, 2, 3, 4, 22, 23])
        for h in 0..<24 { XCTAssertFalse(Greetings.pick(name: "An", hour: h, seed: -7).contains("{name}")) }
    }
}
