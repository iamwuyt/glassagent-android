import XCTest
@testable import GlassCore

/// Chạy với cầu nối PC thật qua ios/scripts/test_bridge.py; bỏ qua khi chạy test thường.
final class IntegrationTests: XCTestCase {
    private final class Phone: @unchecked Sendable {
        let events = Box<[LinkEvent]>([])
        var link: PcLink!

        init(_ key: String) {
            link = PcLink(device: DeviceInfo(key: key, name: "iPhone thử", osVersion: "26.0", caps: ["agent", "files", "keys", "clipboard"])) { [events] e in
                events.value += [e]
            }
        }

        var messages: [BridgeMessage] { events.value.compactMap { if case .message(let m) = $0 { return m } else { return nil } } }
        var states: [LinkState] { events.value.compactMap { if case .state(let s) = $0 { return s } else { return nil } } }

        func until(_ what: String, _ seconds: Double = 10, _ test: () -> Bool) async throws {
            let end = Date().addingTimeInterval(seconds)
            while !test() {
                if Date() > end { throw ApiError(code: 0, detail: "Chờ quá lâu: \(what). Trạng thái: \(states), gói: \(messages.suffix(5))") }
                try await Task.sleep(nanoseconds: 20_000_000)
            }
        }

        func result(_ id: String) async throws -> String {
            var text = ""
            try await until("kết quả \(id)") {
                for case .status(id, let s, let m, _) in messages where s.finished { text = "\(s.rawValue): \(m)" }
                return !text.isEmpty
            }
            return text
        }

        func order(_ prompt: String, to: String = "pc") async throws -> String {
            let id = UUID().uuidString
            await link.send("agent_dispatch", to: to, ["cmdId": id, "prompt": prompt])
            return try await result(id)
        }
    }

    private var env: [String: String] { ProcessInfo.processInfo.environment }

    private func pairing() throws -> Pairing {
        guard let raw = env["GLASS_PAIRING"] else { throw XCTSkip("Cần chạy qua scripts/test_bridge.py") }
        return try XCTUnwrap(Pairing.parse(raw))
    }

    func testPinWithRealPC() async throws {
        guard let pin = env["GLASS_PIN"], let port = env["GLASS_PORT"].flatMap({ Int($0) }) else { throw XCTSkip("PC này chưa có ghép bằng mã PIN") }
        func redeem(_ code: String) async throws -> Pairing { try await PinPairing.redeem(host: "127.0.0.1", port: port, pin: code, deviceName: "iPhone thử") }
        do {
            _ = try await redeem(pin == "000000" ? "000001" : "000000")
            XCTFail("Mã sai mà vẫn ghép được")
        } catch let e as PinError { XCTAssertTrue(e.message.contains("PIN"), e.message) }
        let p = try await redeem(pin)
        XCTAssertEqual(p.fp, try pairing().fp)
        do {
            _ = try await redeem(pin)
            XCTFail("Mỗi mã chỉ dùng một lần")
        } catch is PinError {}
    }

    /// Duyệt một thao tác của PC ngay trên iPhone.
    func testApprovalWithRealPC() async throws {
        guard env["GLASS_CONTROL"] != nil else { throw XCTSkip("PC này chưa cho điều khiển từ xa") }
        let phone = Phone("iphone-duyet-1234")
        await phone.link.connect(try pairing())
        try await phone.until("nối") { phone.states.last?.isOnline == true }
        var run = LiveRun(id: "duyet-1", prompt: "xin duyệt", device: "PC")
        await phone.link.send("agent_dispatch", to: "pc", ["cmdId": run.id, "prompt": run.prompt])
        try await phone.until("câu hỏi duyệt") {
            for case .status("duyet-1", .approval, let m, let p) in phone.messages { run.apply(.approval, m, p) }
            return !run.card().ask.isEmpty
        }
        XCTAssertEqual([run.card().line, run.card().stepText, run.card().leftText], ["Bấm Đăng", "Bước 2", "3:20"])
        await phone.link.send("cmd_control", to: "pc", ["cmdId": run.id, "action": RunAction.allow.rawValue, "ask": run.ask])
        let answer = try await phone.result(run.id)
        XCTAssertEqual(answer, "done: PC nhận: s1 allow")
        await phone.link.disconnect()
    }

    func testEverythingWithRealPC() async throws {
        // Bắt đầu bằng mã QR kiểu cũ (không có dấu chứng chỉ): app phải tự chuyển sang TLS.
        var p = try pairing()
        let secure = p
        p.fp = nil
        p.tlsPort = nil
        p.hosts = ["127.0.0.1:hỏng", "127.0.0.1"]
        let phone = Phone("iphone-thu-1234")
        await phone.link.connect(p)
        try await phone.until("TLS") { phone.states.last == .online(host: "127.0.0.1", secure: true) }
        let saved = await phone.link.pairing
        XCTAssertEqual(saved?.fp, secure.fp)
        XCTAssertEqual(saved?.hosts.first, "127.0.0.1")

        // Thấy cả PC lẫn Android, ra lệnh cho từng máy và nhận kết quả.
        var android = ""
        try await phone.until("Android") {
            for case .peers(let l) in phone.messages { android = l.first { $0.platform == "android" }?.id ?? "" }
            return !android.isEmpty
        }
        let fromPC = try await phone.order("mở Chrome")
        XCTAssertEqual(fromPC, "done: PC xong: mở Chrome")
        let fromAndroid = try await phone.order("mở YouTube", to: android)
        XCTAssertEqual(fromAndroid, "done: Android xong: mở YouTube")
        await phone.link.send("skill_list_request", to: android)
        try await phone.until("Kĩ Năng") { phone.messages.contains(.skills(from: android, [RemoteSkill(id: "sk_1", name: "Điểm danh")])) }

        // Máy không tồn tại: có báo lỗi, không im lặng.
        await phone.link.send("agent_dispatch", to: "khongco123", ["cmdId": "lac", "prompt": "x"])
        try await phone.until("route_error") { phone.messages.contains { if case .routeError(_, "lac", _) = $0 { return true } else { return false } } }

        // Android ra lệnh cho iPhone, iPhone trả kết quả.
        await phone.link.send("agent_dispatch", to: android, ["cmdId": "vong", "prompt": "ra lệnh lại cho iPhone"])
        try await phone.until("lệnh từ Android") { phone.messages.contains(.command(id: "tu-android", prompt: "nhắc uống nước", from: android, fromName: "Android giả")) }
        await phone.link.send("cmd_status", to: android, ["cmdId": "tu-android", "state": "done", "message": "đã nhắc"])
        try await phone.until("Android nhận kết quả") { phone.messages.contains(.clipboard(text: "iPhone báo done: đã nhắc", fromName: "Android giả")) }

        // API key.
        await phone.link.send("key_sync_request", ["from": "ios"])
        try await phone.until("key") { phone.messages.contains { if case .keys("pc", let k, nil, _) = $0 { return k.first?.key == "gsk_tu_pc" } else { return false } } }

        // Chuyển tệp hai chiều.
        let base = await phone.link.baseURL, device = await phone.link.deviceId
        let http = FileLink(base: try XCTUnwrap(base), token: secure.token, deviceId: device, fingerprint: secure.fp)
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let mine = dir.appendingPathComponent("a.mov")
        let bytes = Data((0..<3_000_000).map { UInt8(truncatingIfNeeded: $0 &* 31) })
        try bytes.write(to: mine)
        let moved = Box<Int64>(0)
        let name = try await http.upload(mine, id: UUID().uuidString, name: "Kỳ nghỉ & a+b.mov") { moved.value = $0 }
        XCTAssertEqual(name, "Kỳ nghỉ & a+b.mov")
        XCTAssertEqual(moved.value, 3_000_000)
        let received = try Data(contentsOf: URL(fileURLWithPath: env["GLASS_RECEIVED"]!).appendingPathComponent(name))
        XCTAssertEqual(received, bytes)
        do {
            try await http.upload(mine, id: UUID().uuidString, name: "x.exe")
            XCTFail("PC phải từ chối tệp không phải ảnh, video")
        } catch { XCTAssertEqual((error as? ApiError)?.code, 415, "\(error)") }

        _ = try await phone.order("gửi tệp")
        var push: FilePush?
        try await phone.until("file_push") {
            for case .filePush(let f) in phone.messages { push = f }
            return push != nil
        }
        let f = try XCTUnwrap(push)
        await http.status(f.id, "waiting")
        // Giả lập đứt giữa chừng: đã có sẵn một phần tệp, phải tải tiếp đúng chỗ.
        let whole = dir.appendingPathComponent("b.png"), part = dir.appendingPathComponent("c.png")
        try await http.download(id: f.id, size: f.size, to: whole)
        let data = try Data(contentsOf: whole)
        XCTAssertEqual(Hash.sha256(data).map { String(format: "%02x", $0) }.joined(), env["GLASS_FILE_SHA"])
        try data.prefix(2_500_001).write(to: part)
        try await http.download(id: f.id, size: f.size, to: part)
        XCTAssertEqual(try Data(contentsOf: part), data)
        await http.status(f.id, "done")

        // Rớt mạng khi lệnh đang chạy: tự nối lại và vẫn nhận được kết quả.
        let cut = try await phone.order("ngắt mạng")
        XCTAssertEqual(cut, "done: PC xong: ngắt mạng")
        XCTAssertTrue(phone.states.contains { if case .retrying = $0 { return true } else { return false } })
        let again = await phone.link.deviceId
        XCTAssertEqual(again, device)
        await phone.link.disconnect()
        XCTAssertEqual(phone.states.last, .off)
    }

    func testRefusesWrongCertificateAndWrongToken() async throws {
        var p = try pairing()
        p.fp = String(repeating: "A", count: 43)
        let phone = Phone("iphone-thu-sai-chung-chi")
        await phone.link.connect(p)
        try await phone.until("từ chối chứng chỉ lạ", 15) { if case .retrying = phone.states.last { return true } else { return false } }
        XCTAssertFalse(phone.states.contains(where: \.isOnline))
        await phone.link.disconnect()

        var q = try pairing()
        q.token = "sai"
        let other = Phone("iphone-thu-sai-ma-ghep")
        await other.link.connect(q)
        try await other.until("sai mã", 15) { if case .stopped = other.states.last { return true } else { return false } }
        await other.link.disconnect()
    }
}
