import XCTest
@testable import GlassCore

/// Phần tính toán của các tác vụ 201 đến 500 trên iPhone.
final class LocalKitTests: XCTestCase {
    /// `ios/` của repo.
    private static let home = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()

    /// Mỗi luật phải trỏ tới một hàm có thật, nếu không người dùng chỉ nhận được "iPhone chưa làm được việc này".
    func testEveryRuleHasAHandler() throws {
        let rules = try Data(contentsOf: Self.home.deletingLastPathComponent().appendingPathComponent("local-actions/rules.json"))
        let actions = try XCTUnwrap(LocalActions(json: rules))
        let label = try NSRegularExpression(pattern: #"^\s*case ("[0-9a-z]+"(?:, "[0-9a-z]+")*)"#, options: .anchorsMatchLines), one = try NSRegularExpression(pattern: #""([0-9a-z]+)""#)
        // "100" là hoàn tác, LocalRunner xử lý riêng trước khi chọn hàm.
        var known: Set<String> = ["100"]
        for dir in ["App/Model", "GlassCore/Sources/GlassCore"] {
            let folder = Self.home.appendingPathComponent(dir)
            for file in try FileManager.default.contentsOfDirectory(atPath: folder.path) where file.hasSuffix(".swift") {
                let code = try String(contentsOf: folder.appendingPathComponent(file), encoding: .utf8) as NSString
                for m in label.matches(in: code as String, range: NSRange(location: 0, length: code.length)) {
                    let row = code.substring(with: m.range(at: 1)) as NSString
                    known.formUnion(one.matches(in: row as String, range: NSRange(location: 0, length: row.length)).map { row.substring(with: $0.range(at: 1)) })
                }
            }
        }
        XCTAssertEqual(actions.acts.map { $0[0] }.filter { !known.contains($0) }.sorted(), [])
    }

    func testContacts() {
        let all = [Contact(name: "Anh Tuấn", phone: "0901"), Contact(name: "Tuân Kho", phone: "0902"), Contact(name: "Mẹ", phone: "0903"), Contact(name: "Mẹ", phone: "09 03"), Contact(name: "Mẹ Lan", phone: "0904")]
        XCTAssertEqual(Contact.matching(all, "mẹ").map(\.phone), ["0903"], "đúng cả tên thì không lẫn Mẹ Lan, số trùng chỉ kể một lần")
        XCTAssertEqual(Contact.matching(all, "tuấn").map(\.name), ["Anh Tuấn"])
        XCTAssertEqual(Contact.matching(all, "tuan").map(\.name), ["Anh Tuấn", "Tuân Kho"])
        XCTAssertEqual(Contact.matching(all, "Bình"), [])
    }

    func testLinks() {
        XCTAssertEqual(LocalLinks.meeting(in: "Phòng 3. Tài liệu https://example.com/a, họp ở https://us02web.zoom.us/j/123?pwd=a nhé"), "https://us02web.zoom.us/j/123?pwd=a")
        XCTAssertNil(LocalLinks.meeting(in: "https://zoom.us.xau.com/j/1 https://meet.google.com.xau.vn/a"))
        for ok in ["http://192.168.1.20:8123/api/webhook/den", "http://homeassistant.local:8123/x", "https://hook.example.com/a", "http://172.20.0.4/a"] { XCTAssertNil(LocalLinks.hookProblem(ok), ok) }
        for bad in ["http://example.com/a", "http://8.8.8.8/a", "http://192.168.1.1.example.com/", "file:///etc", "den-ban", "http://172.40.0.1/"] { XCTAssertNotNil(LocalLinks.hookProblem(bad), bad) }
    }

    func testWakePacket() throws {
        let p = try XCTUnwrap(WakeLan.packet("a0:B1:c2:D3:e4:F5"))
        XCTAssertEqual(p.count, 102)
        XCTAssertEqual([UInt8](p.prefix(12)), [255, 255, 255, 255, 255, 255, 0xA0, 0xB1, 0xC2, 0xD3, 0xE4, 0xF5])
        XCTAssertEqual([UInt8](p.suffix(6)), [0xA0, 0xB1, 0xC2, 0xD3, 0xE4, 0xF5])
        for bad in ["", "a0:b1:c2:d3:e4", "a0b1c2d3e4f5", "a0:b1:c2:d3:e4:zz"] { XCTAssertNil(WakeLan.packet(bad), bad) }
    }

    /// Trang giấy bị tối dần về một phía: nền phải thành trắng, nét chữ phải thành đen.
    func testScanFlattensShadow() {
        let w = 200, h = 120
        var page = (0..<w * h).map { UInt8(120 + $0 % w / 2) }
        for x in 20..<180 { page[60 * w + x] -= 100 }
        let out = Pixels.scanned(page, w, h)
        XCTAssertTrue((0..<w).allSatisfy { out[20 * w + $0] > 245 })
        XCTAssertTrue((20..<180).allSatisfy { out[60 * w + $0] < 140 })
        XCTAssertEqual(Pixels.scanned([1, 2, 3], 2, 2), [1, 2, 3], "số điểm không khớp thì trả lại nguyên")
    }

    func testPalette() {
        let red: [UInt8] = [250, 10, 10, 255], near: [UInt8] = [220, 20, 10, 255], blue: [UInt8] = [10, 20, 240, 255]
        let found = Pixels.palette((0..<60).flatMap { _ in red } + (0..<30).flatMap { _ in blue } + (0..<10).flatMap { _ in near })
        XCTAssertEqual(found.map(Pixels.code), ["#FA0A0A", "#0A14F0"], "đỏ gần giống thì không kể hai lần")
    }

    func testStretch() throws {
        let moves = ["Cúi đầu", "Ngửa đầu"]
        XCTAssertEqual(Calm.stretch(at: 1, moves: moves, each: 15)?.label, "Chuẩn bị")
        let second = try XCTUnwrap(Calm.stretch(at: 5 + 15 + 3, moves: moves, each: 15))
        XCTAssertEqual([second.label, "\(second.left)", "\(second.round)"], ["Ngửa đầu", "12", "2"])
        XCTAssertNil(Calm.stretch(at: 5 + 30, moves: moves, each: 15))
    }

    func testEarTestKeepsSidesApart() {
        let s = Tones.sides(), middle = s.count / 4 * 2
        XCTAssertTrue(stride(from: 1, to: middle, by: 2).allSatisfy { s[$0] == 0 }, "nửa đầu chỉ có tiếng ở bên trái")
        XCTAssertTrue(stride(from: middle, to: s.count, by: 2).allSatisfy { s[$0] == 0 }, "nửa sau chỉ có tiếng ở bên phải")
        XCTAssertEqual([UInt8](Tones.wav(s, channels: 2)[22..<24]), [2, 0])
        XCTAssertEqual(Tones.beat(120).count, Tones.rate / 2)
    }
}
