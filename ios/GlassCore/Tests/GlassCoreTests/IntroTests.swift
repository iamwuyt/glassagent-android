import Foundation
import XCTest
@testable import GlassCore

final class IntroTests: XCTestCase {
    private let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../..").standardizedFileURL
    private func read(_ path: String) throws -> Data { try Data(contentsOf: root.appendingPathComponent(path)) }

    func testFiveIntrosWithRealSoundsAndOrderedLines() throws {
        let intros = try LumiScript.intros(json: read("lumi/intros.json"))
        let sounds = try SoundCatalog(json: read("sounds/catalog.json"))
        XCTAssertEqual(intros.map(\.id), ["minimal", "dynamic", "cute", "cinematic", "interactive"])
        for i in intros {
            XCTAssert((6.5...8.5).contains(i.sec))
            XCTAssert(sounds.tracks.contains { $0.id == i.track }, i.track)
            XCTAssertEqual(i.beats.first?.at, 0)
            XCTAssertEqual(i.beats.map(\.at), i.beats.map(\.at).sorted())
            for b in i.beats { XCTAssert(sounds.sfx.contains { $0.id == b.sfx }, b.sfx) }
        }
    }

    func testLumiMovesSmoothlyAndStaysInFrame() throws {
        for i in try LumiScript.intros(json: read("lumi/intros.json")) {
            var before: IntroPose?
            for n in 0...Int(i.sec * 60) {
                let p = IntroPose.at(i.id, Double(n) / 60)
                XCTAssert((0.3...1.2).contains(p.scaleX) && (0.3...1.2).contains(p.scaleY) && abs(p.y) <= 45)
                XCTAssert((0...1).contains(p.eyes) && (0...1).contains(p.arc))
                if let b = before { XCTAssert(abs(p.scaleY - b.scaleY) < 0.04 && abs(p.y - b.y) < 6, "\(i.id) giật ở khung \(n)") }
                before = p
            }
        }
    }

    func testNeverRepeatsTheLastIntro() throws {
        let intros = try LumiScript.intros(json: read("lumi/intros.json"))
        for last in intros { for r in [0, 0.3, 0.6, 0.999] { XCTAssertNotEqual(LumiScript.pick(intros, last: last.id, random: r)?.id, last.id) } }
        XCTAssertEqual(LumiScript.pick(intros, last: "", random: 0)?.id, "minimal")
        XCTAssertNil(LumiScript.pick([], last: ""))
    }

    func testEightStepsPointAtRealButtons() throws {
        let steps = try LumiScript.tour(json: read("lumi/tour.json"))
        let sounds = try SoundCatalog(json: read("sounds/catalog.json"))
        XCTAssertEqual(steps.count, 8)
        let code = try ["RootView", "Composer"].map { try String(contentsOf: root.appendingPathComponent("ios/App/Views/\($0).swift"), encoding: .utf8) }.joined()
        for s in steps {
            XCTAssert(sounds.sfx.contains { $0.id == s.sfx }, s.sfx)
            if let t = s.target { XCTAssert(code.contains("tourSpot(\"\(t)\")"), t) }
            XCTAssertFalse((s.title + s.body + s.tip).contains("&"))
        }
    }

    /// Số đo lấy từ bản PC (introPose.mjs), để ba app chuyển động giống hệt nhau.
    func testMovesExactlyLikeThePcVersion() {
        let rows = """
        minimal 0.7 0.858501 0.858501 0 0 0 0.65601 1 2.2 0.55 0
        minimal 2.5 1 1 0 0 0 1 1 3.8 0.8 0
        minimal 4.3 1.02 1.02 0 0 0.389711 1 1 4.2 0.85 0
        minimal 6 1 1 0 0 0 1 1 3.6 0.78 0
        dynamic 0.6 0.924554 0.924554 0 0 0 0.828532 1 4.4 1.45 0.859392
        dynamic 2.4 1.02673 1.02673 0 0 0 1 1 4.2 1.5 0.888381
        dynamic 4.2 1.019151 1.019151 0 0 0 1 1 4 1.35 0.784
        dynamic 6 1 1 0 0 0 1 1 3.6 1 0
        cute 0.4 0.951873 1.050561 13.02237 0 0 0.998628 1 4.6 1.15 0
        cute 2.6 1 1 -1.700432 0.074819 0.557742 1 1 4.5 1 0
        cute 4.7 0.990117 1.009982 -7.440867 0 0 1 1 4.6 1.1 0
        cute 6.9 1 1 -2.293595 0.033323 0 1 1 4.2 0.92 0
        cinematic 1 0.975657 0.975657 0 0 0 0 0.837716 2 0.65 0
        cinematic 3 1 1 0 0 0 0.875 1 4.4 0.9 0
        cinematic 5.5 1.03 1.03 0 0 0 1 1 4.8 1.3 0
        cinematic 7.5 1 1 0 0 0 1 1 3.8 0.85 0
        interactive 0.9 0.965 0.965 0 0 0 0.875 1 3 0.6 0
        interactive 3 1 1 0 0 0 1 1 4.5 0.9 0
        interactive 5 1 1 0 0 0 1 1 4.8 1 0
        """
        for row in rows.split(separator: "\n") {
            let cells = row.split(separator: " ")
            let p = IntroPose.at(String(cells[0]), Double(cells[1])!)
            let mine = [p.scaleX, p.scaleY, p.y, p.tilt, p.gaze, p.eyes, p.arc, p.wobble, p.speed, p.pulse]
            for (want, got) in zip(cells.dropFirst(2), mine) { XCTAssertEqual(Double(want)!, got, accuracy: 1e-5, String(row)) }
        }
    }
}
