import XCTest
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
@testable import GlassCore

/// Xoay model trong một key: đối chiếu với PC, Android và chạy với máy chủ Google, Groq, OpenRouter giả có đúng bảng giới hạn.
final class ModelQuotaTests: XCTestCase {
    private let shared: JSONObject = {
        let file = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../lumi-doi-chieu/model_quota.json").standardizedFileURL
        return (try? Data(contentsOf: file)).flatMap(Json.object) ?? [:]
    }()
    private static let gemini = ModelQuota.of("gemini")

    private static func at(_ text: String) -> Double { ISO8601DateFormatter().date(from: text)!.timeIntervalSince1970 }
    private static let start = at("2026-12-24T10:00:00Z")

    private func number(_ v: Any?) -> Double? { (v as? NSNumber)?.doubleValue }

    // MARK: Đối chiếu với PC và Android

    func testTableAndLadderMatchPc() throws {
        let rows = try XCTUnwrap(shared["models"] as? [[Any]])
        XCTAssertEqual(rows.count, ModelQuota.models.count)
        for (row, m) in zip(rows, ModelQuota.models) {
            XCTAssertEqual(row.prefix(3).map { $0 as? String }, [m.provider, m.id, m.tier])
            XCTAssertEqual(row[3...5].map { number($0) }, [Double(m.rpm), Double(m.tpm), Double(m.rpd)])
            XCTAssertEqual(row[6] as? Bool, m.vision, m.id)
        }
        let cases = shared.list("ladder")
        XCTAssertGreaterThan(cases.count, 12)
        for c in cases {
            let spent = c.obj("spent") ?? [:]
            let got = ModelQuota.ladder(
                c.str("provider"), ModelQuota.Work(rawValue: c.str("kind")) ?? .chat, tokens: Int(number(c["tokens"]) ?? 0),
                web: c.bool("web"), image: c.bool("image"), spent: { Int(self.number(spent[$0]) ?? 0) }
            )
            let want = try XCTUnwrap(c["want"] as? [[Any]]).map { ModelQuota.Step(model: $0[0] as! String, stage: Int(number($0[1])!)) }
            XCTAssertEqual(got, want, c.str("name"))
        }
    }

    func testChatDifficultyMatchesPc() throws {
        let cases = shared.list("chat")
        XCTAssertGreaterThan(cases.count, 12)
        for c in cases {
            let said = try XCTUnwrap(c["said"] as? [String])
            XCTAssertEqual(ModelQuota.chatKind(said, think: c.bool("think")).rawValue, c.str("want"), String((said.last ?? "").prefix(60)))
        }
    }

    func testErrorsAndMidnightMatchPc() throws {
        for e in shared.list("errors") {
            let body = e.str("body")
            XCTAssertEqual(ModelQuota.isDaily(body), e.bool("daily"), e.str("name"))
            XCTAssertEqual(ModelQuota.isSearchLimit(body), e.bool("search"), e.str("name"))
            XCTAssertEqual(ModelQuota.retrySec(body), number(e["retry"]), e.str("name"))
        }
        for row in try XCTUnwrap(shared["too_large"] as? [[Any]]) { XCTAssertEqual(ModelQuota.isTooLarge(row[0] as! String), row[1] as! Bool) }
        for n in shared.list("midnight") {
            XCTAssertEqual(ModelQuota.quotaDay(n.str("provider"), Self.at(n.str("now"))), n.str("day"))
            XCTAssertEqual(ModelQuota.nextMidnight(n.str("provider"), Self.at(n.str("now"))), Self.at(n.str("next")))
        }
    }

    func testWhoRestsAfterA429MatchesPc() {
        XCTAssertEqual(shared.list("hits").count, 11)
        for h in shared.list("hits") {
            var q = ModelQuota()
            let now = Self.at(h.str("now")), key = h.str("key")
            if h.bool("search") { q.hitSearch(key, h.str("model"), h.str("body"), now) } else { q.hitLimit(key, h.str("model"), h.str("body"), now) }
            for (m, sec) in h.obj("rest") ?? [:] { XCTAssertEqual(q.blocked(key, m, now), number(sec)!, accuracy: 0.001, "\(h.str("name")) \(m)") }
            XCTAssertEqual(q.keyOut(key, now), number(h["out"])!, accuracy: 0.001, h.str("name"))
        }
    }

    // MARK: Máy chủ giả

    /// Máy chủ Google giả: đếm lượt theo từng cặp key, model và từ chối khi quá bảng.
    private final class FakeGoogle: @unchecked Sendable {
        private let lock = NSLock()
        private var time = ModelQuotaTests.start
        var calls: [String] = [], refused: [String] = [], bodies: [JSONObject] = []
        var sent: [String: [Double]] = [:]
        var busy: Set<String> = [], missing: Set<String> = [], badKeys: Set<String> = []
        var searchOut = false
        /// Groq hoặc OpenRouter giả: nhận model và số lượt đã trả lời, trả về mã lỗi kèm câu báo lỗi.
        var limit: (String, Int) -> (Int, String)? = { _, _ in nil }

        var now: Double {
            get { lock.withLock { time } }
            set { lock.withLock { time = newValue } }
        }

        private func error(_ code: Int, _ message: String, _ quotaId: String = "", _ retry: String = "") -> (Int, JSONObject) {
            let details: [JSONObject] = quotaId.isEmpty ? [] : [["violations": [["quotaId": quotaId]]], ["retryDelay": retry]]
            return (code, ["error": ["code": code, "message": message, "details": details] as JSONObject])
        }

        private func answer(_ req: URLRequest) -> (Int, JSONObject) {
            let body = req.httpBody.flatMap(Json.object) ?? [:]
            bodies.append(body)
            guard req.url!.host!.contains("googleapis") else {
                let model = body.str("model")
                if let (code, text) = limit(model, calls.count) {
                    refused.append(model)
                    return error(code, text)
                }
                calls.append(model)
                return (200, FakeAI.openAI("từ " + model))
            }
            let key = req.value(forHTTPHeaderField: "x-goog-api-key") ?? ""
            let model = String(req.url!.path.components(separatedBy: "/models/")[1].prefix { $0 != ":" })
            calls.append(model)
            let id = key + "|" + model, log = sent[id] ?? []
            let quota = "You exceeded your current quota, please check your plan and billing details. " + String(repeating: "x", count: 400)
            if badKeys.contains(key) { return error(400, "API key not valid. Please pass a valid API key.") }
            if missing.contains(model) { return error(404, "models/\(model) is not found") }
            if busy.contains(model) { return error(503, "The model is overloaded.") }
            if searchOut && body["tools"] != nil {
                refused.append(model)
                return error(429, quota, "GroundingRequestsPerDayPerProject", "20s")
            }
            if let m = ModelQuotaTests.gemini.first(where: { $0.id == model }) {
                let day = log.filter { $0 > time - 86_400 }.count >= m.rpd
                if day || log.filter({ $0 > time - 60 }).count >= m.rpm {
                    refused.append(model)
                    return error(429, quota, "GenerateRequestsPer\(day ? "Day" : "Minute")PerProjectPerModel-FreeTier", day ? "20s" : "34s")
                }
            }
            sent[id] = log + [time]
            return (200, FakeAI.gemini("từ " + model))
        }

        func gateway(_ config: KeyConfig) -> LlmGateway {
            LlmGateway(config: config, send: { req in
                let (code, body) = self.lock.withLock { self.answer(req) }
                return (Json.data(body), code, [:])
            }, clock: { self.now }, sleep: { self.now += $0 })
        }

        func used(_ key: String, _ model: String, _ count: Int, ago: Double = 3600) { sent[key + "|" + model] = Array(repeating: now - ago, count: count) }
    }

    private func ask(
        _ g: LlmGateway, _ model: String = "gemini-auto", _ kind: ModelQuota.Work? = nil, json: Bool = false, web: Bool = false, images: [String] = []
    ) async throws -> Reply {
        try await g.complete(preferred: model, ChatRequest(turns: [ChatTurn(.user, "xin chào", images: images)], system: "sys", web: web, json: json, kind: kind))
    }

    private func one(rotate: Bool = true) -> KeyConfig { KeyConfig(keys: ["gemini": ["k1"]], autoRotate: rotate) }

    private func message(_ hit: String) -> String {
        let body = shared.list("hits").first { $0.str("name").contains(hit) }!.str("body")
        return Json.object(body)!.obj("error")!.str("message")
    }

    // MARK: Gemini

    func testOneFreeKeyRunsAWholeDayWithoutBeingRefused() async throws {
        let google = FakeGoogle(), g = google.gateway(one())
        for _ in 0..<400 {
            _ = try await ask(g, json: true)
            google.now += 3
        }
        for _ in 0..<60 {
            _ = try await ask(g, "gemini-auto", .deep)
            google.now += 3
        }
        XCTAssertEqual(google.refused, [])
        XCTAssertEqual(google.calls.count, 460)
        XCTAssertTrue(google.calls.suffix(60).allSatisfy { ModelQuota.tier("gemini", $0) == "strong" })
    }

    func testRefusedModelRestsAndTheKeyKeepsWorking() async throws {
        let google = FakeGoogle(), g = google.gateway(one())
        google.used("k1", "gemini-helium", 20)
        google.used("k1", "gemini-4-hydrogen", 5, ago: 30)
        let first = try await ask(g, "gemini-auto", .deep)
        XCTAssertEqual(first.model, "gemini-3.8-flash")
        XCTAssertEqual(google.calls, ["gemini-helium", "gemini-4-hydrogen", "gemini-3.8-flash"])
        let health = await g.health[KeyRef(provider: "gemini", key: "k1").id]
        XCTAssertEqual(health?.status, .ok)
        google.calls = []
        _ = try await ask(g, "gemini-auto", .deep) // không gọi hụt lần nữa
        google.now += 35
        _ = try await ask(g, "gemini-auto", .deep) // hết hạn chờ ngắn thì dùng lại
        google.now = Self.at("2026-12-25T10:00:00Z")
        _ = try await ask(g, "gemini-auto", .deep) // sang ngày mới
        XCTAssertEqual(google.calls, ["gemini-3.8-flash", "gemini-4-hydrogen", "gemini-helium"])
    }

    func testKeyIsOutOnlyWhenEveryModelIsOutAndComesBackAtMidnight() async throws {
        let google = FakeGoogle(), g = google.gateway(one()), midnight = Self.at("2026-12-25T08:00:00Z")
        for m in Self.gemini { google.used("k1", m.id, m.rpd) }
        do {
            _ = try await ask(g)
            XCTFail("phải báo hết lượt")
        } catch {
            let p = AiProblem.of(error, now: Date(timeIntervalSince1970: google.now))
            XCTAssertEqual(p.kind, .quota)
            XCTAssertEqual(p.retryAt?.timeIntervalSince1970 ?? 0, midnight, accuracy: 1)
            XCTAssertEqual((error as? AllKeysFailedError)?.reasons.count, 1)
        }
        XCTAssertEqual(google.calls.count, 10)
        let health = await g.health[KeyRef(provider: "gemini", key: "k1").id]
        XCTAssertEqual(health?.status, .quota)
        XCTAssertEqual(health?.cooldownUntil, midnight)
        google.now = Self.at("2026-12-25T10:00:00Z")
        let back = try await ask(g)
        XCTAssertEqual(back.model, "gemini-helium")
    }

    func testPickedModelGoesFirstAndModelsRotateWithoutTheKeySwitch() async throws {
        let google = FakeGoogle()
        google.used("k1", "gemini-3.6-flash", 20)
        let r = try await ask(google.gateway(one()), "gemini-3.6-flash")
        XCTAssertEqual([google.calls[0], r.model], ["gemini-3.6-flash", "gemini-helium"])
        google.calls = []
        let off = try await ask(google.gateway(one(rotate: false)), "gemini-3.6-flash")
        XCTAssertEqual([google.calls[0], off.model], ["gemini-3.6-flash", "gemini-helium"])
        let step = try await ask(google.gateway(one(rotate: false)), "gemini-4-hydrogen", .step)
        XCTAssertEqual(step.model, "gemini-3.5-flash-lite")
        google.used("k1", "gemini-helium", 20)
        let auto = try await ask(google.gateway(one(rotate: false)))
        XCTAssertEqual(auto.model, "gemini-4-hydrogen")
    }

    func testBusyOrMissingModelIsSkippedAtOnce() async throws {
        let google = FakeGoogle(), g = google.gateway(one()), started = google.now
        google.busy = ["gemini-helium"]
        google.missing = ["gemini-4-hydrogen"]
        let r = try await ask(g)
        XCTAssertEqual(r.model, "gemini-3.8-flash")
        XCTAssertEqual(google.now, started)
        google.calls = []
        google.busy = []
        google.now += 31
        _ = try await ask(g)
        XCTAssertEqual(google.calls, ["gemini-helium"])
    }

    func testBadKeyIsTriedOnceAndTheOtherKeyAnswers() async throws {
        let google = FakeGoogle(), g = google.gateway(KeyConfig(keys: ["gemini": ["k1", "k2"]]))
        google.badKeys = ["k1"]
        _ = try await ask(g)
        XCTAssertEqual(google.calls.count, 2)
        let health = await g.health[KeyRef(provider: "gemini", key: "k1").id]
        XCTAssertEqual(health?.status, .invalid)
    }

    func testSearchOutStillAnswersAndSaysSo() async throws {
        let google = FakeGoogle(), g = google.gateway(one())
        google.searchOut = true
        let r = try await ask(g, web: true)
        XCTAssertTrue(r.text.hasPrefix("từ gemini-helium") && r.text.contains("hết lượt tìm Google"), r.text)
        XCTAssertEqual(google.refused, ["gemini-2.5-flash-lite", "gemini-4-hydrogen"])
        google.calls = []
        _ = try await ask(g, web: true)
        XCTAssertEqual(google.calls.count, 1) // nhớ là hết lượt tìm, không hỏi lại
        google.searchOut = false
        let fresh = try await ask(google.gateway(one()), web: true)
        XCTAssertEqual(fresh.text, "từ gemini-2.5-flash-lite")
    }

    func testGemmaGetsThePromptInTheFirstMessageWithoutJsonMode() async throws {
        let google = FakeGoogle()
        _ = try await ask(google.gateway(one()), "gemma-4-31b-it", json: true)
        let b = try XCTUnwrap(google.bodies.last)
        let config = b.obj("generationConfig") ?? [:]
        XCTAssertTrue(b["systemInstruction"] == nil && config["responseMimeType"] == nil)
        XCTAssertEqual(config.obj("thinkingConfig")?.str("thinkingLevel"), "minimal")
        XCTAssertEqual(b.list("contents").first?.list("parts").first?.str("text"), "sys")
    }

    func testCountsSurviveRestart() async throws {
        let google = FakeGoogle(), saved = Box<Data>(Data())
        google.used("k1", "gemini-helium", 20)
        let g = google.gateway(one())
        await g.remember(nil, liveFree: []) { saved.value = $0 }
        _ = try await ask(g)
        XCTAssertFalse(String(decoding: saved.value, as: UTF8.self).contains("k1"), "không lưu key ra tệp")
        google.calls = []
        let again = google.gateway(one())
        await again.remember(saved.value, liveFree: []) { _ in }
        _ = try await ask(again)
        XCTAssertEqual(google.calls, ["gemini-4-hydrogen"])
        var broken = ModelQuota()
        broken.load(Data("{hỏng".utf8))
        XCTAssertEqual(broken.keyOut("gemini:x", google.now), 0)
    }

    func testKeyTestSparesTheStrongModelsAndSurvivesOneModelBeingOut() async throws {
        let ai = FakeAI()
        ai.respond = { c in
            if c.path.hasSuffix("/models") { return (200, ["models": Self.gemini.map { ["name": "models/" + $0.id] as JSONObject }], [:]) }
            return c.path.contains("3.5-flash-lite") ? (429, ["error": ["message": "quota"]], [:]) : (200, FakeAI.gemini("OK"), [:])
        }
        let r = await ai.gateway(one()).test(KeyRef(provider: "gemini", key: "k1"))
        XCTAssertTrue(r.ok, r.message)
        XCTAssertTrue(r.message.contains("gemini-3.1-flash-lite"), r.message)
    }

    // MARK: Groq và OpenRouter

    func testGroqKeyKeepsWorkingWhenOneModelIsOut() async throws {
        let ai = FakeGoogle(), out = message("Groq hết token trong ngày"), g = ai.gateway(KeyConfig(keys: ["groq": ["x1"]]))
        ai.limit = { m, _ in m == "openai/gpt-oss-120b" ? (429, out) : nil }
        for _ in 0..<3 { _ = try await ask(g) }
        XCTAssertEqual(ai.calls, Array(repeating: "qwen/qwen3.8-27b", count: 3))
        XCTAssertEqual(ai.refused, ["openai/gpt-oss-120b"])
    }

    func testGroqSpreadsABusyMinuteAndNeverMakesTheUserWait() async throws {
        let ai = FakeGoogle(), g = ai.gateway(KeyConfig(keys: ["groq": ["x1"]]))
        for _ in 0..<38 { _ = try await ask(g, json: true) }
        XCTAssertEqual(Set(ai.calls).count, 3)
        XCTAssertEqual(ai.now, Self.start)
    }

    func testGroqQuestionTooLongIsNotRepeatedOnEveryModel() async throws {
        let ai = FakeGoogle()
        let big = try XCTUnwrap((shared["too_large"] as? [[Any]])?[0][0] as? String), text = Json.object(big)!.obj("error")!.str("message")
        ai.limit = { _, _ in (413, text) }
        do {
            _ = try await ask(ai.gateway(KeyConfig(keys: ["groq": ["x1"]])))
            XCTFail("phải báo lỗi")
        } catch { XCTAssertEqual(ai.refused, ["openai/gpt-oss-120b"]) }
    }

    func testPictureGoesToAModelThatSees() async throws {
        let ai = FakeGoogle()
        let r = try await ask(ai.gateway(KeyConfig(keys: ["groq": ["x1"]])), "openai/gpt-oss-120b", images: ["QUJD"])
        XCTAssertEqual(r.model, "qwen/qwen3.8-27b")
        let parts = ai.bodies.last!.list("messages").last!.list("content")
        XCTAssertEqual(parts.last?.obj("image_url")?.str("url"), "data:image/jpeg;base64,QUJD")
        let o = try await ask(ai.gateway(KeyConfig(keys: ["openrouter": ["x1"]])), images: ["QUJD"])
        XCTAssertEqual(o.model, "nvidia/nemotron-3.5-super-vl:free")
        let off = try await ask(ai.gateway(KeyConfig(keys: ["groq": ["x1"]], autoRotate: false)), "openai/gpt-oss-120b", images: ["QUJD"])
        XCTAssertEqual(off.model, "qwen/qwen3.8-27b")
    }

    func testOpenRouterChangesAJammedModelAndStopsWhenTheAccountIsOut() async throws {
        let ai = FakeGoogle(), day = message("OpenRouter hết lượt trong ngày"), g = ai.gateway(KeyConfig(keys: ["openrouter": ["x1"]]))
        ai.limit = { m, done in
            if done >= 3 { return (429, day) }
            if m == "z-ai/glm-5.3:free" { return (404, "No endpoints found for z-ai/glm-5.3:free.") }
            return m.contains("ultra") ? (429, "Provider returned error: temporarily rate-limited upstream") : nil
        }
        for _ in 0..<3 { _ = try await ask(g) }
        XCTAssertEqual(ai.calls, Array(repeating: "nvidia/nemotron-3.5-super-vl:free", count: 3))
        XCTAssertEqual(ai.refused.count, 2)
        ai.refused = []
        do {
            _ = try await ask(g)
            XCTFail("phải báo hết lượt")
        } catch {
            XCTAssertEqual(ai.refused.count, 1) // hết lượt của cả tài khoản thì không gọi hụt từng model
            let health = await g.health[KeyRef(provider: "openrouter", key: "x1").id]
            XCTAssertEqual(health?.cooldownUntil, Self.at("2026-12-25T00:00:00Z"))
        }
    }

    func testOpenRouterOnlyOffersModelsStillListed() async throws {
        let ai = FakeGoogle(), g = ai.gateway(KeyConfig(keys: ["openrouter": ["x1"]]))
        await g.remember(nil, liveFree: ["google/gemma-4-31b-it:free"]) { _ in }
        let r = try await ask(g)
        XCTAssertEqual(r.model, "google/gemma-4-31b-it:free")
    }

    func testOpenRouterKeyAndModelsAreRecognised() {
        XCTAssertEqual(Providers.guess(key: "sk-or-v1-0123456789abcdef0123456789"), "openrouter")
        XCTAssertEqual(Providers.providerOf("z-ai/glm-5.3:free"), "openrouter")
        XCTAssertEqual(Providers.providerOf("ai-do/model-la:free"), "openrouter")
        XCTAssertEqual(Providers.providerOf("openai/gpt-oss-120b"), "groq")
        XCTAssertEqual(Providers.modelLabel("groq-auto"), "Tự xoay model")
    }
}
