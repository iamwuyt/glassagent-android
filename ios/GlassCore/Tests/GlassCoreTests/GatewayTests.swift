import XCTest
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
@testable import GlassCore

/// Máy chủ AI giả: trả lời theo key và nội dung, ghi lại mọi lượt gọi.
final class FakeAI: @unchecked Sendable {
    struct Call { let host: String; let key: String; let path: String; let body: JSONObject }
    private let lock = NSLock()
    private var log: [Call] = []
    private var time = 1000.0
    var respond: (Call) -> (Int, JSONObject, [String: String]) = { _ in (200, FakeAI.openAI("ok"), [:]) }

    var calls: [Call] { lock.withLock { log } }
    var now: Double { lock.withLock { time } }

    static func openAI(_ text: String) -> JSONObject { ["choices": [["message": ["content": text]]]] }
    static func gemini(_ text: String) -> JSONObject { ["candidates": [["content": ["parts": [["text": "nghĩ", "thought": true], ["text": text]]]]]] }

    func gateway(_ config: KeyConfig) -> LlmGateway {
        LlmGateway(config: config, send: { req in
            func h(_ name: String) -> String? { req.value(forHTTPHeaderField: name) }
            let key = h("x-goog-api-key") ?? h("x-api-key") ?? (h("Authorization") ?? "").replacingOccurrences(of: "Bearer ", with: "")
            let call = Call(host: req.url!.host!, key: key, path: req.url!.path, body: req.httpBody.flatMap(Json.object) ?? [:])
            let (code, body, headers) = self.lock.withLock { () -> (Int, JSONObject, [String: String]) in
                self.log.append(call)
                return self.respond(call)
            }
            return (Json.data(body), code, headers)
        }, clock: { self.now }, sleep: { s in self.lock.withLock { self.time += s } })
    }
}

final class GatewayTests: XCTestCase {
    private func ask(_ g: LlmGateway, _ text: String = "chào", model: String = "", branch: Int? = nil) async throws -> Reply {
        try await g.complete(preferred: model, ChatRequest(turns: [ChatTurn(.user, text)], system: "S"), branch: branch)
    }

    func testQuotaMovesToNextKeyAndRemembers() async throws {
        let ai = FakeAI()
        ai.respond = { $0.key == "g1" ? (429, ["error": ["message": "Rate limit, try again in 40s"]], [:]) : (200, FakeAI.openAI("xin chào"), [:]) }
        let g = ai.gateway(KeyConfig(keys: ["groq": ["g1", "g2"]]))
        let r = try await ask(g)
        XCTAssertEqual(r.text, "xin chào")
        XCTAssertEqual(ai.calls.map(\.key), ["g1", "g2"])
        _ = try await ask(g)
        XCTAssertEqual(ai.calls.last?.key, "g2")
        XCTAssertEqual(ai.calls.count, 3)
        let h = await g.health[KeyRef(provider: "groq", key: "g1").id]
        XCTAssertEqual(h?.status, .quota)
        XCTAssertEqual(h?.cooldownUntil, 1040)
    }

    func testRetiredModelIsReplaced() async throws {
        let ai = FakeAI()
        ai.respond = { c in
            if c.path.hasSuffix("/models") { return (200, ["models": [["name": "models/gemini-9-flash", "supportedGenerationMethods": ["generateContent"]]]], [:]) }
            return c.path.contains("gemini-9-flash") ? (200, FakeAI.gemini("được"), [:]) : (404, ["error": ["message": "not found"]], [:])
        }
        let g = ai.gateway(KeyConfig(keys: ["gemini": ["k"]]))
        let r = try await ask(g, model: "gemini-helium")
        XCTAssertEqual(r.text, "được")
        XCTAssertEqual(r.model, "gemini-9-flash")
    }

    func testRpmLimitWaitsInsteadOfFailing() async throws {
        let ai = FakeAI()
        let ref = KeyRef(provider: "groq", key: "g1").ref
        let g = ai.gateway(KeyConfig(keys: ["groq": ["g1"]], roleMode: true, coordinatorRef: ref, coordinatorRpm: 2))
        for _ in 0..<3 { _ = try await ask(g) }
        XCTAssertEqual(ai.calls.count, 3)
        XCTAssertGreaterThanOrEqual(ai.now, 1061)
    }

    func testWrongKeyExplainsAndNoKeyThrows() async throws {
        let ai = FakeAI()
        ai.respond = { _ in (401, ["error": ["message": "Invalid API Key"]], [:]) }
        do {
            _ = try await ask(ai.gateway(KeyConfig(keys: ["groq": ["g1"]])))
            XCTFail("phải báo lỗi")
        } catch { XCTAssertTrue(friendly(error).contains("Key sai"), friendly(error)) }
        do {
            _ = try await ask(ai.gateway(KeyConfig()))
            XCTFail("phải báo lỗi")
        } catch { XCTAssertTrue(error is NoKeyError) }
    }

    func testImagesOnlyGoToVisionProviders() async throws {
        let ai = FakeAI()
        ai.respond = { _ in (200, FakeAI.gemini("một con mèo"), [:]) }
        let g = ai.gateway(KeyConfig(keys: ["groq": ["g1"], "gemini": ["k"]]))
        let r = try await g.complete(preferred: "openai/gpt-oss-120b", ChatRequest(turns: [ChatTurn(.user, "ảnh gì", images: ["QUJD"])]))
        XCTAssertEqual(r.text, "một con mèo")
        XCTAssertEqual(ai.calls.map(\.key), ["k"])
    }

    func testTurnsAreNormalized() {
        let t = ChatTurn.normalize([ChatTurn(.assistant, "chào"), ChatTurn(.user, "a"), ChatTurn(.user, " b "), ChatTurn(.assistant, "")])
        XCTAssertEqual(t, [ChatTurn(.user, "a\n\nb")])
    }

    private func roles() -> KeyConfig {
        KeyConfig(keys: ["gemini": ["A"], "groq": ["g1", "g2"]], roleMode: true, coordinatorRef: KeyRef(provider: "gemini", key: "A").ref)
    }

    func testOrchestratorSplitsToSubAgentsAndMerges() async throws {
        let ai = FakeAI()
        let plan = #"```json{"parts":[{"title":"Hà Nội","task":"Kể về Hà Nội"},{"title":"Huế","task":"Kể về Huế"}]}```"#
        ai.respond = { c in
            guard c.key == "A" else { return (200, FakeAI.openAI("phần của \(c.key)"), [:]) }
            let text = Json.string(c.body)
            return (200, FakeAI.gemini(text.contains("bạn là Điều phối") ? plan : (text.contains("phần của g1") && text.contains("phần của g2") ? "đã gộp" : "thiếu")), [:])
        }
        let last = Box<[SubTask]>([])
        let r = try await Orchestrator(gateway: ai.gateway(roles())).run(preferred: "", turns: [ChatTurn(.user, "So sánh Hà Nội và Huế")]) { last.value = $0 }
        XCTAssertEqual(r.text, "đã gộp")
        XCTAssertEqual(ai.calls.map(\.key).sorted(), ["A", "A", "g1", "g2"])
        XCTAssertEqual(last.value.map(\.state), [.done, .done])
        XCTAssertTrue(last.value[0].by.hasPrefix("Groq"))
    }

    func testOrchestratorSimpleQuestionUsesOnlyCoordinator() async throws {
        let ai = FakeAI()
        ai.respond = { c in (200, FakeAI.gemini(Json.string(c.body).contains("bạn là Điều phối") ? #"{"parts":[]}"# : "2"), [:]) }
        let r = try await Orchestrator(gateway: ai.gateway(roles())).run(preferred: "", turns: [ChatTurn(.user, "1+1?")]) { _ in XCTFail("không được chia") }
        XCTAssertEqual(r.text, "2")
        XCTAssertEqual(ai.calls.map(\.key), ["A", "A"])
    }

    func testOrchestratorStaysUnderBudgetAndAsksForJson() async throws {
        let ai = FakeAI()
        let long = String(repeating: "Nội dung rất dài của phần này. ", count: 600)
        let plan = #"{"parts":[{"title":"A","task":"Việc A"},{"title":"B","task":"Việc B"}]}"#
        ai.respond = { c in
            guard c.key == "A" else { return (200, FakeAI.openAI(c.key + " " + long), [:]) }
            return (200, FakeAI.gemini(Json.string(c.body).contains("bạn là Điều phối") ? plan : "đã gộp"), [:])
        }
        var turns = (1...20).flatMap { [ChatTurn(.user, "hỏi \($0)"), ChatTurn(.assistant, "đáp \($0) " + long)] }
        turns.append(ChatTurn(.user, "So sánh A và B"))
        let r = try await Orchestrator(gateway: ai.gateway(roles())).run(preferred: "", turns: turns) { _ in }
        XCTAssertEqual(r.text, "đã gộp")
        XCTAssertEqual(ai.calls.count, 4)
        for c in ai.calls {
            XCTAssertLessThanOrEqual(TokenBudget.estimate(texts(c.body)) + ContextPacker.output, ContextPacker.total + 50)
            XCTAssertTrue(texts(c.body).contains("Bạn là Lumi, trợ lý AI của GlassAgent."))
        }
        XCTAssertEqual(ai.calls[0].body.obj("generationConfig")?.str("responseMimeType"), "application/json")
        XCTAssertTrue(ai.calls.dropFirst().allSatisfy { $0.body["generationConfig"] == nil && $0.body["response_format"] == nil })
        // Lượt gộp thấy cả hai phần và câu hỏi gốc.
        let merge = texts(ai.calls[3].body)
        XCTAssertTrue(merge.contains("g1 Nội dung") && merge.contains("g2 Nội dung") && merge.contains("So sánh A và B"))
    }

    /// Mọi chữ gửi đi trong một lượt gọi.
    private func texts(_ o: Any) -> String {
        if let s = o as? String { return s }
        if let a = o as? [Any] { return a.map(texts).joined(separator: "\n") }
        guard let d = o as? JSONObject else { return "" }
        return d.filter { ["contents", "messages", "parts", "systemInstruction", "text", "content", "system"].contains($0.key) }.map { texts($0.value) }.joined(separator: "\n")
    }

    func testRejectedJsonModeAsksOnceMoreWithoutIt() async throws {
        let bad: [(Int, JSONObject, [String: String])] = [
            (400, ["error": ["message": "Failed to generate JSON", "code": "json_validate_failed"]], [:]),
            (400, ["error": ["message": "response_format is not supported by this model"]], [:]),
            (200, FakeAI.openAI(""), [:]),
        ]
        for first in bad {
            let ai = FakeAI()
            ai.respond = { $0.body["response_format"] != nil ? first : (200, FakeAI.openAI("{}"), [:]) }
            let request = ChatRequest(turns: [ChatTurn(.user, "chào")], system: "S", json: true)
            let r = try await ai.gateway(KeyConfig(keys: ["groq": ["g1"]])).complete(preferred: "openai/gpt-oss-120b", request)
            XCTAssertEqual(r.text, "{}")
            XCTAssertEqual(ai.calls.count, 2)
        }
    }

    func testClaudeAndGeminiSearchDoNotUseJsonMode() async throws {
        let ai = FakeAI()
        ai.respond = { c in (200, c.host.contains("anthropic") ? ["content": [["type": "text", "text": "{}"]]] : FakeAI.gemini("{}"), [:]) }
        for p in ["anthropic", "gemini"] {
            let request = ChatRequest(turns: [ChatTurn(.user, "chào")], web: true, json: true)
            _ = try await ai.gateway(KeyConfig(keys: [p: ["k"]])).complete(preferred: "", request)
        }
        XCTAssertEqual(ai.calls.count, 2)
        XCTAssertTrue(ai.calls.allSatisfy { $0.body["generationConfig"] == nil && $0.body["response_format"] == nil })
    }
}

final class Box<T>: @unchecked Sendable {
    private let lock = NSLock()
    private var v: T
    init(_ v: T) { self.v = v }
    var value: T { get { lock.withLock { v } } set { lock.withLock { v = newValue } } }
}
