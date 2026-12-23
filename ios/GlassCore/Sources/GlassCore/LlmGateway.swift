import Foundation

public struct KeyTestResult: Sendable, Equatable {
    public let ok: Bool
    public let message: String
    public let models: [String]
}

/// Cửa duy nhất để gọi AI: chọn key theo vai, đếm số lần gọi mỗi phút, đổi key khi lỗi.
public actor LlmGateway {
    private let send: HTTPSend
    private let clock: @Sendable () -> Double
    private let sleep: @Sendable (Double) async throws -> Void
    private var limiter = RateLimiter()
    private var modelLists: [String: [String]] = [:]

    public private(set) var config: KeyConfig
    public private(set) var health: [String: KeyHealth] = [:]
    /// Báo cho giao diện khi trạng thái key đổi.
    private var onHealth: (@Sendable ([String: KeyHealth]) -> Void)?

    public init(
        config: KeyConfig = KeyConfig(),
        send: @escaping HTTPSend = Http.live,
        clock: @escaping @Sendable () -> Double = { Date().timeIntervalSince1970 },
        sleep: @escaping @Sendable (Double) async throws -> Void = { try await Task.sleep(nanoseconds: UInt64($0 * 1e9)) }
    ) {
        self.config = config
        self.send = send
        self.clock = clock
        self.sleep = sleep
    }

    public func update(config: KeyConfig) { self.config = config }

    public func observeHealth(_ f: @escaping @Sendable ([String: KeyHealth]) -> Void) {
        onHealth = f
        f(health)
    }

    private func setHealth(_ id: String, _ change: (inout KeyHealth) -> Void) {
        change(&health[id, default: KeyHealth()])
        onHealth?(health)
    }

    /// Chọn key đầu tiên (trong nhóm khỏe nhất) còn lượt gọi và giữ 1 lượt; mọi key đều đủ số lần thì chờ.
    /// Chờ từng nhịp ngắn để bấm Dừng hoặc đổi giới hạn có tác dụng ngay.
    private func acquire(_ keys: [KeyRef]) async throws -> Int {
        while true {
            try Task.checkCancellation()
            let now = clock()
            let ranks = keys.map { health[$0.id]?.rank(now) ?? 0 }
            let best = keys.indices.filter { ranks[$0] == ranks.min() }
            var soonest = Double.infinity
            for i in best {
                let rpm = config.rpm(for: keys[i])
                if limiter.tryTake(keys[i].id, rpm: rpm, now: now) { return i }
                soonest = min(soonest, limiter.wait(keys[i].id, rpm: rpm, now: now))
            }
            try await sleep(min(max(soonest, 0.05), 0.5))
        }
    }

    /// Gọi 1 key. Máy chủ bận hoặc quá giờ thì gửi lại 1 lần; model bị khai tử thì đổi sang model còn sống.
    private func call(_ a: Attempt, _ request: ChatRequest) async throws -> (Reply, String) {
        var request = request
        if request.fit { request.turns = ContextPacker.fit(system: request.system, request.turns, provider: a.provider) }
        // Claude không có chế độ JSON kiểu này, chỉ nhắc trong prompt. Gemini không dùng JSON chung với tìm web.
        if a.provider == "anthropic" || (a.provider == "gemini" && request.web) { request.json = false }

        /// Model không có chế độ JSON, báo JSON hỏng hoặc trả về rỗng thì hỏi lại 1 lần không dùng chế độ này.
        func once(_ model: String) async throws -> Reply {
            do {
                let reply = try await ChatClients.chat(send, provider: a.provider, key: a.key.key, model: model, request: request)
                if !request.json || reply.text != ChatClients.empty { return reply }
            } catch let e as ApiError where request.json && e.isJsonModeRejected {}
            request.json = false
            _ = try await acquire([a.key])
            return try await ChatClients.chat(send, provider: a.provider, key: a.key.key, model: model, request: request)
        }
        do {
            return (try await once(a.model), a.model)
        } catch let e as ApiError where e.isModelMissing {
            let ids = try await models(of: a.key)
            guard let alt = LiveModels.pick(a.provider, from: ids, broken: a.model) else { throw e }
            _ = try await acquire([a.key])
            return (try await once(alt), alt)
        } catch let e where (e as? ApiError)?.isBusy == true || (e as? URLError)?.code == .timedOut {
            try await sleep(1.5)
            _ = try await acquire([a.key])
            return (try await once(a.model), a.model)
        }
    }

    public func models(of key: KeyRef, refresh: Bool = false) async throws -> [String] {
        if !refresh, let l = modelLists[key.id] { return l }
        let l = try await LiveModels.fetch(send, provider: key.provider, key: key.key)
        modelLists[key.id] = l
        return l
    }

    /// `branch` khác nil: nhánh song song thứ mấy của Agent, được gọi bằng key Sub-Agent riêng.
    public func complete(preferred: String, _ request: ChatRequest, branch: Int? = nil) async throws -> Reply {
        let needsVision = request.turns.contains { !$0.images.isEmpty }
        var reasons: [String] = [], causes: [AllKeysFailedError.Cause] = []
        for round in 0..<2 {
            var pending = KeyRouter.plan(preferred: preferred, config: config, health: health, branch: branch, now: clock())
                .filter { !needsVision || Providers.vision.contains($0.provider) }
            if pending.isEmpty {
                throw config.allKeys.isEmpty ? NoKeyError() as Error
                    : ApiError(code: 0, detail: "Đọc ảnh cần key Gemini hoặc Claude. Thêm key trong Cài đặt, mục API Key.")
            }
            let ids = pending.map(\.key.id)
            reasons = []
            causes = []
            var onlyTransient = true
            while !pending.isEmpty {
                let a = pending.remove(at: try await acquire(pending.map(\.key)))
                let t0 = clock()
                do {
                    var (reply, model) = try await call(a, request)
                    let ms = Int((clock() - t0) * 1000)
                    setHealth(a.key.id) { $0.succeeded(model: model, latencyMs: ms) }
                    reply.provider = a.provider
                    reply.model = model
                    reply.role = a.role
                    return reply
                } catch is CancellationError {
                    throw CancellationError()
                } catch let e as URLError where e.code == .cancelled {
                    throw CancellationError()
                } catch {
                    let now = clock()
                    setHealth(a.key.id) { $0.failed(error, now: now) }
                    let api = error as? ApiError
                    if !(api.map { ($0.isQuota || $0.isBusy) && $0.code != 402 } ?? false) { onlyTransient = false }
                    causes.append(.init(provider: a.provider, error: error))
                    reasons.append("\(Providers.label(a.provider)) \(a.key.masked)\(a.role == KeyRouter.plain ? "" : " (\(a.role))"): \(friendly(error))")
                }
            }
            // Mọi key chỉ hết hạn mức ngắn thì chờ rồi thử lại 1 vòng.
            let soonest = (ids.compactMap { health[$0]?.cooldownUntil }.min() ?? 0) - clock()
            if round == 1 || !onlyTransient || soonest > 20 { break }
            try await sleep(max(soonest, 0.5))
        }
        throw AllKeysFailedError(reasons: reasons, causes: causes)
    }

    /// Tạo ảnh. Key Gemini được chọn và giữ lượt như khi trò chuyện; các nguồn miễn phí không cần key.
    public func image(selected: String, prompt: String, ratio: String, style: String, reference: Data?) async throws -> MadeImage {
        // Theo đúng phân vai key; key Điều phối là hãng khác thì vẫn dùng được key Gemini còn lại.
        var keys = KeyRouter.plan(preferred: "gemini", config: config, health: health, now: clock()).map(\.key).filter { $0.provider == "gemini" }
        if keys.isEmpty { keys = config.allKeys.filter { $0.provider == "gemini" } }
        return try await ImageMaker.make(
            send, selected: selected, prompt: prompt, ratio: ratio, style: style, hasReference: reference != nil, sleep: sleep,
            gemini: keys.isEmpty ? nil : { [send, keys] model, full in
                let key = keys[try await self.acquire(keys)]
                do {
                    return try await ImageMaker.gemini(send, key: key.key, model: model, prompt: full, ratio: ratio, reference: reference)
                } catch {
                    self.imageFailed(key, error)
                    throw error
                }
            }
        )
    }

    private func imageFailed(_ key: KeyRef, _ error: Error) {
        // Key miễn phí không vẽ được ảnh nhưng vẫn trò chuyện được, nên chỉ ghi lại khi key sai.
        if (error as? ApiError)?.isAuth == true {
            let now = clock()
            setHealth(key.id) { $0.failed(error, now: now) }
        }
    }

    /// Kiểm tra key: tải danh sách model thật, rồi gửi 1 câu ngắn.
    public func test(_ key: KeyRef) async -> KeyTestResult {
        let t0 = clock()
        do {
            let ids = try await models(of: key, refresh: true)
            guard let model = LiveModels.pick(key.provider, from: ids) else {
                throw ApiError(code: 0, detail: "Key này không có model trò chuyện nào")
            }
            let request = ChatRequest(turns: [ChatTurn(.user, "Ping. Reply with only OK.")])
            _ = try await acquire([key])
            _ = try await call(Attempt(provider: key.provider, model: model, key: key, role: KeyRouter.plain), request)
            let ms = Int((clock() - t0) * 1000)
            setHealth(key.id) { $0.succeeded(model: model, latencyMs: ms) }
            return KeyTestResult(ok: true, message: "Kết nối thành công · \(ms) ms · \(model)", models: ids.filter(LiveModels.isChat))
        } catch {
            let now = clock()
            setHealth(key.id) { $0.failed(error, now: now) }
            return KeyTestResult(ok: false, message: friendly(error), models: [])
        }
    }
}
