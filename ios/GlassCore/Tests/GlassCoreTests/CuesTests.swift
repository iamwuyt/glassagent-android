import Foundation
import XCTest
@testable import GlassCore

final class CuesTests: XCTestCase {
    /// Gốc repo, tính từ tệp này.
    private let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../..").standardizedFileURL
    private var folder: URL { root.appendingPathComponent("sounds") }

    private func catalog() throws -> SoundCatalog { try SoundCatalog(json: Data(contentsOf: folder.appendingPathComponent("catalog.json"))) }

    func testEverySoundHasItsFiles() throws {
        let c = try catalog()
        XCTAssertEqual(c.sfx.count, 40)
        XCTAssertEqual(c.tracks.count, 10)
        let names = c.sfx.flatMap { s in ["glass", "water", "minimal"].map { "\($0)_\(s.id)" } } + c.tracks.map { "track_\($0.id)" }
        XCTAssertEqual(names.filter { !FileManager.default.fileExists(atPath: folder.appendingPathComponent($0 + ".m4a").path) }, [])
        XCTAssertEqual(Set(c.sfx.map(\.group)), Set(SoundCatalog.groups.map(\.0)))
    }

    /// Gõ sai tên thì app chỉ im lặng, nên bắt lỗi ở đây.
    func testAppOnlyAsksForSoundsThatExist() throws {
        let c = try catalog()
        let app = root.appendingPathComponent("ios/App")
        let files = FileManager.default.enumerator(atPath: app.path)?.compactMap { $0 as? String }.filter { $0.hasSuffix(".swift") } ?? []
        let code = try files.map { try String(contentsOf: app.appendingPathComponent($0), encoding: .utf8) }.joined()
        func asked(_ call: String) -> Set<String> {
            Set(code.components(separatedBy: call + "(\"").dropFirst().map { String($0.prefix { $0 != "\"" }) })
        }
        let sfx = asked("sounds.sfx"), tracks = asked("sounds.track")
        XCTAssertGreaterThan(sfx.count, 8)
        XCTAssertEqual(sfx.subtracting(c.sfx.map(\.id)), [])
        XCTAssertEqual(tracks.subtracting(c.tracks.map(\.id)), [])
    }

    func testLongerRunsGetABiggerCelebration() {
        XCTAssertEqual(Cue.finished(after: 59), .sfx("done"))
        XCTAssertEqual(Cue.finished(after: 60), .sfx("celebrate_long"))
        XCTAssertEqual(Cue.finished(after: 300), .track("sunset"))
    }

    func testCommandAndPokeCues() throws {
        XCTAssertEqual(Cue.command(.approval), .sfx("ask"))
        XCTAssertNil(Cue.command(.running))
        XCTAssertEqual(Cue.poke(5), Cue.poke(1))
        XCTAssertNotEqual(Cue.poke(0), Cue.poke(1))
    }
}
