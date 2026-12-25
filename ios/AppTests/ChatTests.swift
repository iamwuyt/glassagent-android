import SwiftUI
import XCTest
@testable import GlassAgent

/// Máy chủ AI giả đứng trước api.groq.com: trả lời lần lượt theo danh sách và nhớ từng câu hỏi đã nhận.
final class FakeAi: URLProtocol {
    private static let lock = NSLock()
    private static var answers: [(code: Int, body: String, wait: TimeInterval)] = []
    private static var heard: [String] = []

    static var asked: [String] { lock.withLock { heard } }

    static func reset() { lock.withLock { answers = []; heard = [] } }

    static func say(_ text: String, after wait: TimeInterval = 0) {
        let body = try! JSONSerialization.data(withJSONObject: ["choices": [["message": ["content": text]]]])
        lock.withLock { answers.append((200, String(decoding: body, as: UTF8.self), wait)) }
    }

    static func refuse(_ code: Int) { lock.withLock { answers.append((code, #"{"error":{"message":"từ chối"}}"#, 0)) } }

    override class func canInit(with request: URLRequest) -> Bool { request.url?.host == "api.groq.com" }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}

    override func startLoading() {
        let said = Self.body(of: request)
        let next = Self.lock.withLock {
            Self.heard.append(said)
            return Self.answers.isEmpty ? (code: 500, body: "{}", wait: 0) : Self.answers.removeFirst()
        }
        DispatchQueue.global().asyncAfter(deadline: .now() + next.wait) { [self] in
            let res = HTTPURLResponse(url: request.url!, statusCode: next.code, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
            client?.urlProtocol(self, didReceive: res, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data(next.body.utf8))
            client?.urlProtocolDidFinishLoading(self)
        }
    }

    /// URLSession chuyển phần thân thành luồng đọc trước khi đưa tới đây. JSON được đọc lại để chữ có dấu hiện đúng.
    private static func body(of r: URLRequest) -> String {
        var data = r.httpBody ?? Data()
        if let s = r.httpBodyStream {
            s.open()
            defer { s.close() }
            var part = [UInt8](repeating: 0, count: 4096)
            while case let n = s.read(&part, maxLength: part.count), n > 0 { data.append(part, count: n) }
        }
        guard let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any], let m = o["messages"] as? [[String: Any]] else { return "" }
        return m.map { "\($0["role"] ?? ""): \($0["content"] ?? "")" }.joined(separator: "\n")
    }
}

/// Đường đi của một tin nhắn trong app iPhone: gửi, AI trả lời, ghi đúng cuộc trò chuyện, báo lỗi và gửi lại.
/// Chạy trong app thật (mở với "-demo empty"), chỉ máy chủ AI là giả.
@MainActor
final class ChatTests: XCTestCase {
    private let app = AppModel.shared

    override func setUp() async throws {
        URLProtocol.registerClass(FakeAi.self)
        FakeAi.reset()
        forgetKeys()
        app.addKey("gsk_A", provider: "groq")
        app.conversations = []
        app.start(.chat)
        try await Task.sleep(for: .milliseconds(200)) // key mới được chuyển sang cổng AI ở nền
    }

    override func tearDown() async throws {
        forgetKeys()
        app.conversations = []
        app.start(.chat)
        URLProtocol.unregisterClass(FakeAi.self)
    }

    private func forgetKeys() { app.config.allKeys.forEach { app.removeKey($0) } }

    private func send(_ text: String) {
        app.draft = text
        app.send()
    }

    private func words(_ id: UUID) -> [String] {
        (app.conversations.first { $0.id == id }?.messages ?? []).map { ($0.fromUser ? "user: " : "ai: ") + $0.text }
    }

    private func until(_ what: String, _ ok: () -> Bool) async throws {
        for _ in 0..<600 {
            if ok() { return }
            try await Task.sleep(for: .milliseconds(50))
        }
        XCTFail("Chờ mãi không thấy: \(what)")
        throw CancellationError()
    }

    func testTheAnswerLandsInTheChatAndTheNextQuestionRemembersIt() async throws {
        let id = app.current.id
        FakeAi.say("Chào bạn, mình là Lumi.")
        send("Viết một đoạn giới thiệu về bản thân bạn")
        XCTAssertEqual(app.draft, "", "gửi xong thì ô nhập trống")
        try await until("câu trả lời") { words(id).count == 2 && !app.busy }
        XCTAssertEqual(words(id), ["user: Viết một đoạn giới thiệu về bản thân bạn", "ai: Chào bạn, mình là Lumi."])
        XCTAssertNil(app.problems[id])

        FakeAi.say("Đoạn ngắn hơn đây.")
        send("Rút gọn đoạn vừa rồi thành một câu")
        try await until("câu trả lời thứ hai") { words(id).count == 4 && !app.busy }
        XCTAssertEqual(words(id).last, "ai: Đoạn ngắn hơn đây.")
        XCTAssertEqual(FakeAi.asked.count, 2)
        XCTAssertTrue(FakeAi.asked[1].contains("mình là Lumi") && FakeAi.asked[1].contains("Rút gọn"), "câu sau phải kèm câu trước")
    }

    func testARefusedKeyShowsTheCardAndRetryAnswersWithoutTypingAgain() async throws {
        let id = app.current.id
        FakeAi.refuse(401)
        send("Viết ba ý tưởng bài đăng cho cửa hàng")
        try await until("thẻ báo lỗi") { app.problems[id] != nil && !app.busy }
        XCTAssertEqual(app.problems[id]?.problem.kind, .auth)
        XCTAssertEqual(words(id).count, 1)

        forgetKeys()
        app.addKey("gsk_B", provider: "groq")
        try await Task.sleep(for: .milliseconds(200))
        FakeAi.say("Đây là ba ý tưởng.")
        app.retry(id)
        try await until("trả lời sau khi gửi lại") { words(id).count == 2 && !app.busy }
        XCTAssertNil(app.problems[id], "trả lời được thì cất thẻ")
        XCTAssertEqual(words(id), ["user: Viết ba ý tưởng bài đăng cho cửa hàng", "ai: Đây là ba ý tưởng."])
    }

    func testAnAnswerGoesToTheChatThatAskedEvenAfterSwitching() async throws {
        let first = app.current.id
        FakeAi.say("Trả lời cho cuộc đầu.", after: 1.5)
        send("Viết một bài thơ ngắn về mùa thu")
        try await until("AI nhận câu đầu") { FakeAi.asked.count == 1 }
        app.start(.chat)
        XCTAssertFalse(app.busy, "cuộc mới không bị khóa theo cuộc cũ")
        try await until("cuộc đầu trả lời xong") { words(first).count == 2 }
        XCTAssertEqual(words(first).last, "ai: Trả lời cho cuộc đầu.")
        XCTAssertTrue(app.current.messages.isEmpty)
        try await until("chấm tin mới ở cuộc cũ") { app.unseen.contains(first) }
    }

    func testLocalCommandsNeverAskAi() async throws {
        let id = app.current.id
        send("200 + 10% bằng bao nhiêu")
        try await until("tính tại máy") { words(id).count == 2 }
        XCTAssertTrue(words(id)[1].contains("220"), words(id)[1])
        XCTAssertTrue(FakeAi.asked.isEmpty)
    }

    func testCodeModeKeepsThePageAndShowsTheRest() async throws {
        app.start(.code)
        let id = app.current.id
        FakeAi.say("Trang của bạn đây.\n```html\n<!DOCTYPE html><h1>Sương Sớm</h1>\n```")
        send("Viết trang giới thiệu quán cà phê")
        try await until("trang web") { app.current.html != nil && !app.busy }
        XCTAssertTrue(app.current.html?.contains("<h1>Sương Sớm</h1>") == true)
        XCTAssertEqual(words(id).last, "ai: Trang của bạn đây.")
    }

    /// Mở từng chế độ và từng trang Cài đặt. App sập hoặc trang trắng ở đâu thì bài này hỏng ở đó.
    func testEveryScreenDraws() async throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        for m in Mode.allCases {
            app.start(m)
            try await Task.sleep(for: .milliseconds(300))
        }
        let pages: [SettingsPage] = [
            .model, .keys, .roles, .link, .access, .safety, .assistant, .look, .wallpaper, .greetings, .sound, .skills, .mcp, .habits, .log, .guide, .bugs, .update,
        ]
        let bounds = scene.screen.bounds
        let blank = UIGraphicsImageRenderer(bounds: bounds).pngData { c in UIColor.white.setFill(); c.fill(bounds) }
        for p in pages {
            let window = UIWindow(windowScene: scene)
            window.rootViewController = UIHostingController(
                rootView: SettingsView(path: NavigationPath([p])).environment(app).environment(app.link).environment(app.assistant).environment(\.look, app.settings.look)
            )
            window.isHidden = false
            try await Task.sleep(for: .milliseconds(700))
            let shot = UIGraphicsImageRenderer(bounds: bounds).pngData { _ in window.drawHierarchy(in: bounds, afterScreenUpdates: true) }
            XCTAssertGreaterThan(shot.count, blank.count * 2, "Trang \(p.title) không vẽ ra gì")
            window.isHidden = true
        }
    }
}
