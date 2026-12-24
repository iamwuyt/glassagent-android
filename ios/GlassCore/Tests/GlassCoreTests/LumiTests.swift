import XCTest
@testable import GlassCore

final class LumiTests: XCTestCase {
    private func run(_ m: LumiMotion, from: Double, to: Double, _ mood: LumiMood? = nil) {
        for t in stride(from: from, through: to, by: 0.016) { m.step(t, forced: mood) }
    }

    func testFaceChangesOnlyWhileEyesAreClosed() {
        let m = LumiMotion(start: 0) { 0 }
        m.step(0)
        XCTAssertEqual(m.frame.mood, .happy)
        m.step(1, forced: .ask)
        m.step(1.08, forced: .ask)
        XCTAssertEqual(m.frame.mood, .happy)
        XCTAssertLessThan(m.frame.lidY, 0.4)
        m.step(1.096, forced: .ask)
        XCTAssertEqual(m.frame.mood, .ask)
        XCTAssertLessThan(m.frame.lidY, 0.15)
        m.step(1.3, forced: .ask)
        XCTAssertEqual(m.frame.lidY, 1)
    }

    func testIdleFacesFollowTheChainsThenLumiSleepsAndWakes() {
        let m = LumiMotion(start: 0) { 0 }
        var seen: [Int] = []
        for t in stride(from: 0, through: 60, by: 0.016) {
            m.step(t)
            if let f = m.frame.face, !seen.contains(f) { seen.append(f) }
        }
        XCTAssertEqual(Array(seen.prefix(8)), LumiFaces.chains[1])
        XCTAssertGreaterThan(seen.count, 12)
        let late = LumiMotion.sleepAfter + 1
        run(m, from: 60.016, to: late)
        XCTAssertTrue(m.asleep)
        XCTAssertNil(m.frame.face)
        m.wake(late)
        run(m, from: late + 0.016, to: late + 1)
        XCTAssertNotNil(m.frame.face)
    }

    func testWorkingLumiNeverLooksSleepy() {
        let m = LumiMotion(start: 0) { 0.99 }
        for t in stride(from: 0, through: 400, by: 0.016) {
            m.step(t, forced: .agentTimer)
            if t > 0.3, let f = m.frame.face { XCTAssertFalse(LumiFaces.chains[0].contains(f)) }
        }
    }

    func testSquashSettlesAndRingNeverJumps() {
        let m = LumiMotion(start: 0) { 0.5 }
        var flow = 0.0
        for (i, t) in stride(from: 0, through: 20, by: 0.016).enumerated() {
            if i == 250 { m.kick() }
            m.step(t, forced: (5...6).contains(t) ? .voice : nil)
            XCTAssert(abs(m.frame.squash) <= 0.3 && (0...0.08).contains(m.frame.flow - flow))
            flow = m.frame.flow
        }
        XCTAssertLessThan(abs(m.frame.squash), 0.05)
    }

    /// Xong việc, cảnh báo và chạm vào thì nảy rõ hơn đổi nét thường, rồi về yên.
    func testLumiBouncesForNewsAndTaps() {
        func peak(_ mood: LumiMood, tap: Bool = false) -> Double {
            let m = LumiMotion(start: 0) { 0.5 }
            for t in stride(from: 0, through: 2, by: 0.016) { m.step(t, forced: .voice) }
            if tap { m.kick() }
            var top = 0.0
            for t in stride(from: 2.016, through: 5, by: 0.016) {
                m.step(t, forced: mood)
                top = max(top, abs(m.frame.squash))
            }
            XCTAssertLessThan(abs(m.frame.squash), 0.005, "\(mood)")
            return top
        }
        let calm = peak(.think)
        for mood in LumiFaces.loud { XCTAssertGreaterThan(peak(mood), calm * 2, "\(mood)") }
        XCTAssertGreaterThan(peak(.voice, tap: true), calm * 2)
    }

    func testTones() {
        XCTAssertEqual(LumiMood.redLock.tone, .crimson)
        XCTAssertEqual(LumiMood.ask.tone, .amber)
        XCTAssertEqual(LumiMood.think.tone, .prism)
    }

    // Bảng do bản PC xuất ra; lệch nghĩa là ba app không còn vẽ giống nhau.
    private func table(_ name: String) throws -> Any {
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../..").standardizedFileURL
        return try JSONSerialization.jsonObject(with: Data(contentsOf: root.appendingPathComponent("lumi-doi-chieu/\(name).json")))
    }

    private func numbers(_ v: Any?) -> [Double] { (v as? [NSNumber])?.map(\.doubleValue) ?? [] }
    private func number(_ o: JSONObject, _ k: String) -> Double { (o[k] as? NSNumber)?.doubleValue ?? .nan }

    private func same(_ a: [Double], _ b: [Double], _ note: String) {
        XCTAssertEqual(a.count, b.count, note)
        for (x, y) in zip(a, b) { XCTAssertEqual(x, y, accuracy: 1e-4, note) }
    }

    func testFacesMatchThePcTable() throws {
        let o = try XCTUnwrap(table("faces") as? JSONObject)
        XCTAssertEqual((o["chains"] as? [Any])?.map { numbers($0).map(Int.init) }, LumiFaces.chains)
        for l in o.list("lids") {
            let lid = LumiFaces.lid(at: number(l, "ms"))
            same([lid.x, lid.y], [number(l, "x"), number(l, "y")], "mí mắt")
        }
        let poses = o.list("poses")
        XCTAssertEqual(poses.count, LumiFaces.count * 3)
        for p in poses {
            let face = p.int("face"), t = number(p, "t"), note = "nét \(face)"
            same([LumiFaces.sway(face, t)], [number(p, "sway")], note)
            let want = p.list("items"), got = LumiFaces.items(face, t, open: number(p, "open"), sym: number(p, "sym"))
            XCTAssertEqual(got.map { $0.kind.rawValue + $0.ink.rawValue + $0.text }, want.map { $0.str("k") + $0.str("c") + $0.str("s") }, note)
            for (g, w) in zip(got, want) { same(g.n + [g.alpha], numbers(w["n"]) + [number(w, "a")], note) }
        }
    }

    func testLanSceneMatchesThePcTable() throws {
        let rows = try XCTUnwrap(table("lanScene") as? [JSONObject])
        XCTAssertFalse(rows.isEmpty)
        for r in rows {
            let s = LanScene.at(r.int("count"), number(r, "e")), note = "\(r.int("count")) máy"
            same([s.beam, s.beamY], [number(r, "beam"), number(r, "beamY")], note)
            XCTAssertEqual(s.linked, r.bool("linked"))
            let want = r.list("lumis")
            XCTAssertEqual(s.lumis.count, want.count)
            for (l, w) in zip(s.lumis, want) {
                same([l.x, l.y, l.size, Double(l.face), l.rot, l.sx, l.sy, l.labelY], ["x", "y", "size", "face", "rot", "sx", "sy", "labelY"].map { number(w, $0) }, note)
            }
        }
    }

    func testShortTime() {
        let now = Date(timeIntervalSince1970: 1_000_000)
        let seconds: [Double] = [-5, 59, 840, 7_200, 108_000, 259_200]
        let said = seconds.map { ShortTime.ago(now.addingTimeInterval(-$0), now: now) }
        XCTAssertEqual(said, ["Mới đây", "Mới đây", "14 phút", "2 giờ", "Hôm qua", "3 ngày"])
    }

    func testGreetingsAreShortAndNameTheUser() {
        let all = [Greetings.morning, Greetings.afternoon, Greetings.evening, Greetings.night]
        XCTAssertEqual(all.map(\.count), [8, 8, 7, 7])
        for g in all.joined() { XCTAssertTrue(g.contains("{name}") && Greetings.fill(g, name: "Quýt").count <= 30, g) }
    }

    func testGreetings() {
        XCTAssertEqual(Greetings.pick(name: "An", hour: 9, seed: 0), "Chào buổi sáng, An")
        XCTAssertEqual(Greetings.pick(name: " ", hour: 20, seed: 0), "Chào buổi tối, Quýt")
        XCTAssertEqual((0..<24).filter { Greetings.list(DaySlot(hour: $0)) == Greetings.night }, [0, 1, 2, 3, 4, 22, 23])
        for h in 0..<24 { XCTAssertFalse(Greetings.pick(name: "An", hour: h, seed: -7).contains("{name}")) }
    }

    func testJumpChangesTheFaceOnRequest() {
        let m = LumiMotion(start: 0)
        for i in 1...40 {
            let before = m.frame.face, now = Double(i)
            m.jump(now, rest: false)
            for k in 0..<30 { m.step(now + Double(k) / 60) }
            XCTAssertNotEqual(m.frame.face, before)
        }
        m.jump(50, rest: true)
        for k in 0..<30 { m.step(50 + Double(k) / 60) }
        XCTAssertEqual(m.frame.face, 18)
    }
}
