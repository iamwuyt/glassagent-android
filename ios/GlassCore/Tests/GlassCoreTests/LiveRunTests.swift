import Foundation
import XCTest
@testable import GlassCore

final class LiveRunTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_000)

    private func progress(_ json: String) throws -> CommandProgress {
        guard case .status(_, _, _, let p) = BridgeMessage.parse(json) else { throw XCTSkip("không đọc được gói") }
        return p
    }

    func testReadsWhatThePCSends() throws {
        let p = try progress(#"{"type":"cmd_status","payload":{"cmdId":"c","state":"approval","message":"Bấm Đăng","step":3,"action":"Mở trang","remaining":200,"limit":300,"ask":"q1","control":true}}"#)
        XCTAssertEqual(p, CommandProgress(step: 3, action: "Mở trang", remaining: 200, limit: 300, ask: "q1", control: true))
        XCTAssertEqual(try progress(#"{"type":"cmd_status","payload":{"cmdId":"c","state":"running","message":""}}"#), CommandProgress())
    }

    func testClockRunsOnlyWhileThePCWorks() {
        var r = LiveRun(id: "c", prompt: "Mở Chrome", device: "PC", started: now)
        XCTAssertEqual(r.card().title, "Đang gửi lệnh")
        r.apply(.running, "", CommandProgress(remaining: 240, limit: 300), now: now)
        XCTAssertEqual(r.card().endsAt, now.addingTimeInterval(240))
        XCTAssertEqual(r.card().startsAt, now.addingTimeInterval(-60))
        XCTAssertEqual(r.card().line, "Mở Chrome")
        r.apply(.paused, "", CommandProgress(step: 2, action: "Bấm Tìm", remaining: 230, limit: 300, control: true), now: now)
        let c = r.card()
        XCTAssertNil(c.endsAt)
        XCTAssertEqual([c.title, c.line, c.stepText, c.leftText], ["Đã tạm dừng", "Bấm Tìm", "Bước 2", "3:50"])
        r.apply(.paused, "Mất mạng. Có mạng lại là Lumi tự làm tiếp.", CommandProgress(step: 2, control: true), now: now)
        XCTAssertEqual(r.card().line, "Mất mạng. Có mạng lại là Lumi tự làm tiếp.")
        XCTAssertEqual(r.card().mood, .pause)
    }

    func testLumiShowsWhyThePCStopped() throws {
        var r = LiveRun(id: "c", prompt: "Chuyển khoản", device: "PC", started: now)
        r.apply(.paused, "Trang này cần mật khẩu.", try progress(#"{"type":"cmd_status","payload":{"cmdId":"c","state":"paused","guard":"red","control":true}}"#), now: now)
        XCTAssertEqual(r.card().mood, .redLock)
        XCTAssertTrue(r.card().held)
        r.apply(.paused, "Pin dưới 20%.", CommandProgress(control: true, guarded: "smart_stop"), now: now)
        XCTAssertEqual(r.card().mood, .freeze)
        r.apply(.running, "", CommandProgress(control: true), now: now)
        XCTAssertEqual(r.card().mood, .agentTimer)
    }

    /// Khoảng thời gian đảo ngược sẽ làm sập giao diện.
    func testStrangeNumbersNeverMakeABackwardsRange() {
        for (left, limit) in [(0, 0), (300, 0), (300, 10), (0, 300), (10, -5)] {
            var r = LiveRun(id: "c", prompt: "x", device: "PC", started: now)
            r.apply(.running, "", CommandProgress(remaining: left, limit: limit), now: now)
            XCTAssertLessThanOrEqual(r.startsAt!, r.endsAt!)
        }
    }

    func testAsksOnlyWhenThePCAllowsIt() {
        var r = LiveRun(id: "c", prompt: "Đăng bài", device: "PC", started: now)
        r.apply(.approval, "Bấm Đăng", CommandProgress(ask: "q1", control: true), now: now)
        XCTAssertEqual(r.card().ask, "q1")
        XCTAssertEqual(r.card(online: false).ask, "")
        XCTAssertEqual(r.card(online: false).phase, .offline)
        r.apply(.approval, "PC hết lượt", CommandProgress(control: true), now: now) // không phải câu hỏi duyệt
        XCTAssertEqual(r.card().ask, "")
        XCTAssertEqual(r.card().title, "Đang chờ trên máy đó")
        r.apply(.approval, "Bấm Đăng", CommandProgress(ask: "q2"), now: now) // chưa mã hóa
        XCTAssertEqual(r.card().ask, "")
        r.apply(.running, "", CommandProgress(control: true), now: now)
        XCTAssertEqual(r.ask, "")
    }

    func testFinishedCardAndLongLines() {
        var r = LiveRun(id: "c", prompt: "Đăng bài", device: "PC", started: now)
        r.apply(.done, String(repeating: "dài ", count: 100), CommandProgress(), now: now)
        let c = r.card(online: false)
        XCTAssertEqual(c.phase, .done)
        XCTAssertLessThanOrEqual(c.line.count, LiveRun.maxLine)
        XCTAssertFalse(c.control)
    }

    func testTheOneAskingComesFirst() {
        var a = LiveRun(id: "a", prompt: "", device: "PC"), b = LiveRun(id: "b", prompt: "", device: "Pixel")
        b.apply(.running, "", CommandProgress())
        XCTAssertEqual(LiveRun.front([a, b])?.id, "b")
        a.apply(.approval, "", CommandProgress())
        XCTAssertEqual(LiveRun.front([a, b])?.id, "a")
        XCTAssertNil(LiveRun.front([]))
    }

    func testRunSurvivesARestart() throws {
        var r = LiveRun(id: "c", prompt: "Mở Chrome", device: "PC", started: now)
        r.apply(.approval, "Bấm Đăng", CommandProgress(step: 4, remaining: 90, limit: 300, ask: "q", control: true), now: now)
        XCTAssertEqual(try JSONDecoder().decode(LiveRun.self, from: JSONEncoder().encode(r)), r)
    }

    func testSplashStops() {
        XCTAssertEqual([0, SplashPose.lumi, SplashPose.title, SplashPose.ready, 5000].map { (SplashPose.bar($0) * 100).rounded() }, [8, 42, 78, 100, 100])
        XCTAssertEqual(SplashPose.fade(SplashPose.ready), 1)
        XCTAssertEqual(SplashPose.fade(SplashPose.end), 0)
    }
}
