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
    /// Số lượt đã dùng và model đang nghỉ của từng key Gemini, Groq, OpenRouter.
    private var quota = ModelQuota()
    /// Nơi lưu số lượt để tắt mở app không quên.
    private var onQuota: (@Sendable (Data) -> Void)?
    /// Model miễn phí OpenRouter đang có, theo lần tải gần nhất.
    private var liveFree: [String] = []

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

    /// Nạp lại số lượt đã lưu và danh sách model OpenRouter đã tải, rồi báo mỗi khi số lượt đổi.
    public func remember(_ saved: Data?, liveFree: [String], onChange: @escaping @Sendable (Data) -> Void) {
        quota.load(saved)
        self.liveFree = liveFree
        onQuota = onChange
    }

    private func setQuota(_ change: (inout ModelQuota, Double) -> Void) {
        let now = clock()
        change(&quota, now)
        onQuota?(quota.snapshot(now))
    }

    private func setHealth(_ id: String, _ change: (inout KeyHealth) -> Void) {
        change(&health[id, default: KeyHealth()])
        onHealth?(health)
    }

    /// Số giây model của lần thử này còn phải nghỉ theo lời hãng.
    private func resting(_ a: Attempt) -> Double {
        guard ModelQuota.rotates(a.provider) else { return 0 }
        let now = clock(), rest = quota.blocked(a.key.ref, a.model, now)
        return a.web ? max(rest, quota.blocked(a.key.ref, a.model + ModelQuota.search, now)) : rest
    }

    /// Như `resting`, cộng thêm giới hạn mỗi phút của bảng miễn phí. Groq báo hết token thì nói rõ phải chờ bao lâu và
    /// không trừ lượt, nên với Groq bảng chỉ dùng để chọn model, không bắt người dùng chờ (`firm`).
    private func modelWait(_ a: Attempt, _ tokens: Int, firm: Bool = false) -> Double {
        guard ModelQuota.rotates(a.provider) else { return 0 }
        // Còn phải nghỉ lâu mà vẫn được đưa vào đây nghĩa là không còn lựa chọn nào khác: gọi luôn để nhận đúng lỗi.
        let rest = resting(a) <= ModelQuota.maxWait ? resting(a) : 0
        return a.picked || firm && a.provider == "groq" ? rest : max(rest, quota.minuteWait(a.key.ref, a.model, tokens, clock()))
    }

    /// Chọn lần thử đầu tiên (trong nhóm key khỏe nhất) còn lượt gọi và giữ 1 lượt; tất cả đều đủ số lần thì chờ.
    /// Chờ từng nhịp ngắn để bấm Dừng hoặc đổi giới hạn có tác dụng ngay.
    private func acquire(_ tries: [Attempt], _ sizes: (String) -> Int = { _ in 0 }) async throws -> Int {
        while true {
            try Task.checkCancellation()
            let now = clock()
            let ranks = tries.map { health[$0.key.id]?.rank(now) ?? 0 }
            let best = tries.indices.filter { ranks[$0] == ranks.min() }
            func wait(_ i: Int, firm: Bool = false) -> Double { modelWait(tries[i], sizes(tries[i].provider), firm: firm) }
            let full = best.filter { wait($0) > 0 && wait($0, firm: true) <= 0 }.sorted { (wait($0), $0) < (wait($1), $1) }
            for i in best.filter({ wait($0) <= 0 }) + full {
                let a = tries[i]
                guard limiter.tryTake(a.key.id, rpm: config.rpm(for: a.key), now: now) else { continue }
                if ModelQuota.rotates(a.provider) && !a.model.isEmpty { quota.note(a.key.ref, a.model, sizes(a.provider), now) }
                return i
            }
            let soonest = best.map { max(wait($0, firm: true), limiter.wait(tries[$0].key.id, rpm: config.rpm(for: tries[$0].key), now: now)) }.min() ?? 0
            try await sleep(min(max(soonest, 0.05), 0.5))
        }
    }

    /// Gọi 1 key. Máy chủ bận hoặc quá giờ thì gửi lại 1 lần; model bị khai tử thì đổi sang model còn sống.
    /// `hasNext`: còn model khác trên cùng key để chuyển sang, nên gặp lỗi thì báo ngay thay vì thử lại.
    private func call(_ a: Attempt, _ request: ChatRequest, hasNext: Bool = false) async throws -> (Reply, String) {
        var request = request
        if request.fit { request.turns = ContextPacker.fit(system: request.system, request.turns, provider: a.provider) }
        if a.provider == "gemini" { request.web = a.web }
        // Claude không có chế độ JSON kiểu này, chỉ nhắc trong prompt. Gemini không dùng JSON chung với tìm web.
        if a.provider == "anthropic" || (a.provider == "gemini" && request.web) { request.json = false }
        // Lượt gửi lại trên đúng model này không phải xếp hàng theo bảng miễn phí nữa.
        var again = a
        again.picked = true
        let size = ContextPacker.size(system: request.system, request.turns)

        /// Model không có chế độ JSON, báo JSON hỏng hoặc trả về rỗng thì hỏi lại 1 lần không dùng chế độ này.
        func once(_ model: String) async throws -> Reply {
            do {
                let reply = try await ChatClients.chat(send, provider: a.provider, key: a.key.key, model: model, request: request)
                if !request.json || reply.text != ChatClients.empty { return reply }
            } catch let e as ApiError where request.json && e.isJsonModeRejected {}
            request.json = false
            _ = try await acquire([again]) { _ in size }
            return try await ChatClients.chat(send, provider: a.provider, key: a.key.key, model: model, request: request)
        }
        do {
            return (try await once(a.model), a.model)
        } catch let e as ApiError where e.isModelMissing && !hasNext {
            let ids = try await models(of: a.key)
            guard let alt = LiveModels.pick(a.provider, from: ids, broken: a.model) else { throw e }
            again.model = alt
            _ = try await acquire([again]) { _ in size }
            return (try await once(alt), alt)
        } catch let e where !hasNext && ((e as? ApiError)?.isBusy == true || (e as? URLError)?.code == .timedOut) {
            try await sleep(1.5)
            _ = try await acquire([again]) { _ in size }
            return (try await once(a.model), a.model)
        }
    }

    public func models(of key: KeyRef, refresh: Bool = false) async throws -> [String] {
        if !refresh, let l = modelLists[key.id] { return l }
        let l = try await LiveModels.fetch(send, provider: key.provider, key: key.key)
        modelLists[key.id] = l
        if key.provider == "openrouter" { liveFree = l }
        return l
    }

    /// `branch` khác nil: nhánh song song thứ mấy của Agent, được gọi bằng key Sub-Agent riêng.
    ///
    /// Key Gemini, Groq, OpenRouter thử lần lượt nhiều model (`KeyRouter.spread`): model nào hết lượt thì chỉ model đó nghỉ.
    public func complete(preferred: String, _ request: ChatRequest, branch: Int? = nil) async throws -> Reply {
        let image = request.turns.contains { !$0.images.isEmpty }
        func size(_ p: String) -> Int {
            ContextPacker.size(system: request.system, request.fit ? ContextPacker.fit(system: request.system, request.turns, provider: p) : request.turns)
        }
        let wide = size("gemini"), small = size("groq")
        let sizes = { (p: String) in ContextPacker.isSmallWindow(p) ? small : wide }
        var reasons: [String] = [], causes: [AllKeysFailedError.Cause] = []
        for round in 0..<2 {
            // Model hết lượt ngắn của các hãng tự xoay đã được chờ và thử lại ngay trong vòng đầu.
            let keys = KeyRouter.plan(preferred: preferred, config: config, health: health, branch: branch, now: clock())
                .filter { round == 0 || !ModelQuota.rotates($0.provider) }
            let plan = KeyRouter.spread(
                keys, kind: request.work, sizes: sizes, web: request.web, image: image, rotate: config.autoRotate, live: liveFree,
                spent: { quota.spent($0.ref, $1, clock()) }
            )
            if plan.isEmpty {
                if round > 0 { break }
                throw config.allKeys.isEmpty ? NoKeyError() as Error
                    : ApiError(code: 0, detail: "Đọc ảnh cần model đọc được ảnh của Gemini, Claude, Groq hoặc OpenRouter. Chọn Tự xoay model hoặc thêm key trong Cài đặt.")
            }
            // Lỗi của các hãng tự xoay ở vòng đầu vẫn giữ lại vì vòng sau không gọi chúng nữa.
            let kept = causes.indices.filter { ModelQuota.rotates(causes[$0].provider) }
            (reasons, causes) = (kept.map { reasons[$0] }, kept.map { causes[$0] })
            var onlyTransient = true
            var again: [String: Int] = [:]
            var pending = plan.filter { resting($0) <= ModelQuota.maxWait }
            if pending.isEmpty { pending = [plan[0]] }
            while !pending.isEmpty {
                let a = pending.remove(at: try await acquire(pending, sizes))
                let t0 = clock()
                do {
                    let hasNext = ModelQuota.rotates(a.provider) && pending.contains { $0.key == a.key }
                    var (reply, model) = try await call(a, request, hasNext: hasNext)
                    let ms = Int((clock() - t0) * 1000)
                    if ModelQuota.rotates(a.provider) { setQuota { $0.succeeded(a.key.ref, model, $1) } }
                    setHealth(a.key.id) { $0.succeeded(model: model, latencyMs: ms) }
                    if !request.json && !a.web && plan.contains(where: \.web) { reply.text += Self.noSearch }
                    reply.provider = a.provider
                    reply.model = model
                    reply.role = a.role
                    return reply
                } catch is CancellationError {
                    throw CancellationError()
                } catch let e as URLError where e.code == .cancelled {
                    throw CancellationError()
                } catch {
                    var error = error
                    if ModelQuota.rotates(a.provider) {
                        again["\(a.key.ref)|\(a.model)|\(a.web)", default: 0] += 1
                        error = modelFailed(a, error, times: again["\(a.key.ref)|\(a.model)|\(a.web)"] ?? 1, &pending)
                    } else {
                        let now = clock(), cause = error
                        setHealth(a.key.id) { $0.failed(cause, now: now) }
                    }
                    let api = error as? ApiError
                    if !(api.map { ($0.isQuota || $0.isBusy) && $0.code != 402 } ?? false) { onlyTransient = false }
                    causes.append(.init(provider: a.provider, error: error))
                    reasons.append("\(Providers.label(a.provider)) \(a.key.masked)\(a.role == KeyRouter.plain ? "" : " (\(a.role))"): \(friendly(error))")
                }
            }
            // Mọi key chỉ hết hạn mức ngắn thì chờ rồi thử lại 1 vòng.
            let others = plan.filter { !ModelQuota.rotates($0.provider) }
            let soonest = (others.compactMap { health[$0.key.id]?.cooldownUntil }.min() ?? 0) - clock()
            if round == 1 || !onlyTransient || others.isEmpty || soonest > 20 { break }
            try await sleep(max(soonest, 0.5))
        }
        // Một key thử nhiều model thì chỉ cần nói lý do một lần.
        var seen = Set<String>()
        throw AllKeysFailedError(reasons: reasons.filter { seen.insert($0).inserted }, causes: causes)
    }

    private static let noSearch = "\n\n(Đang hết lượt tìm Google nên Lumi trả lời theo hiểu biết sẵn có.)"

    /// Một lần gọi lỗi: cho đúng model đó nghỉ, bỏ các lần thử chắc chắn cũng lỗi, xếp lại lần thử chỉ phải chờ ngắn.
    /// Trả về lỗi kèm đúng thời gian phải chờ của model đó.
    private func modelFailed(_ a: Attempt, _ error: Error, times: Int, _ pending: inout [Attempt]) -> Error {
        let id = a.key.id, ref = a.key.ref, now = clock()
        func dropKey() {
            setHealth(id) { $0.failed(error, now: now) }
            pending.removeAll { $0.key == a.key }
        }
        guard var e = error as? ApiError else {
            // Mất mạng thì model nào của key cũng vậy; quá giờ thì chỉ đáng thử loại model khác.
            if (error as? URLError)?.code != .timedOut { dropKey() } else { dropTier(a, &pending) }
            return error
        }
        if e.isAuth || e.code == 402 && a.provider != "openrouter" { // OpenRouter báo 402 theo từng model
            dropKey()
        } else if ModelQuota.isTooLarge(e.body) {
            pending.removeAll { $0.key == a.key }
        } else if e.isQuota {
            let told = ModelQuota.retrySec(e.body) == nil ? e.body + (e.retryAfter.map { " retry in \($0)s" } ?? "") : e.body
            setQuota { a.web ? $0.hitSearch(ref, a.model, told, $1) : $0.hitLimit(ref, a.model, told, $1) }
            let rest = resting(a)
            e.retryAfter = rest
            if times < 3 && rest <= ModelQuota.maxWait { pending.append(a) }
            // Hết lượt tìm Google hoặc hết lượt của tài khoản OpenRouter là hết cho nhiều model cùng lúc.
            pending = pending.filter { $0.key != a.key || resting($0) <= ModelQuota.maxWait }
            let out = a.picked && !a.web && !config.autoRotate ? rest : quota.keyOut(ref, now)
            setHealth(id) { h in
                h.lastError = out > ModelQuota.maxWait ? friendly(e) : "\(a.model) đang hết lượt, đã chuyển model khác."
                if out > ModelQuota.maxWait { (h.status, h.cooldownUntil) = (.quota, now + out) }
            }
        } else if e.isBusy {
            setQuota { $0.block(ref, a.model, for: ModelQuota.busy, $1) }
            if times < 2 { pending.append(a) }
        } else if e.code == 404 || a.provider != "gemini" && e.isModelMissing {
            setQuota { $0.blockUntilTomorrow(ref, a.model, $1) } // key này không có model đó
        } else {
            if a.web && e.code == 400 { setQuota { $0.blockUntilTomorrow(ref, a.model + ModelQuota.search, $1) } }
            setHealth(id) { $0.failed(error, now: now) }
            dropTier(a, &pending)
        }
        return e
    }

    private func dropTier(_ a: Attempt, _ pending: inout [Attempt]) {
        let tier = ModelQuota.tier(a.provider, a.model)
        pending.removeAll { $0.key == a.key && $0.web == a.web && ModelQuota.tier($0.provider, $0.model) == tier }
    }

    /// Tạo ảnh. Key Gemini được chọn và giữ lượt như khi trò chuyện; các nguồn miễn phí không cần key.
    public func image(selected: String, prompt: String, ratio: String, style: String, reference: Data?) async throws -> MadeImage {
        // Theo đúng phân vai key; key Điều phối là hãng khác thì vẫn dùng được key Gemini còn lại.
        var keys = KeyRouter.plan(preferred: "gemini", config: config, health: health, now: clock()).map(\.key).filter { $0.provider == "gemini" }
        if keys.isEmpty { keys = config.allKeys.filter { $0.provider == "gemini" } }
        return try await ImageMaker.make(
            send, selected: selected, prompt: prompt, ratio: ratio, style: style, hasReference: reference != nil, sleep: sleep,
            gemini: keys.isEmpty ? nil : { [send, keys] model, full in
                let key = keys[try await self.acquire(keys.map { Attempt(provider: $0.provider, model: "", key: $0, role: KeyRouter.plain) })]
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
        setQuota { quota, _ in quota.forgetBlocks(key.ref) } // người dùng muốn thử lại ngay
        do {
            let ids = try await models(of: key, refresh: true)
            guard var model = LiveModels.pick(key.provider, from: ids) else {
                throw ApiError(code: 0, detail: "Key này không có model trò chuyện nào")
            }
            let request = ChatRequest(turns: [ChatTurn(.user, "Ping. Reply with only OK.")])
            func ping() async throws {
                let a = Attempt(provider: key.provider, model: model, key: key, role: KeyRouter.plain)
                _ = try await acquire([a])
                _ = try await call(a, request)
            }
            do {
                try await ping()
            } catch let e as ApiError where ModelQuota.rotates(key.provider) && e.isQuota && !e.isAuth {
                // Các hãng này tính lượt theo từng model, nên một model hết lượt chưa phải là key hết lượt.
                let tried = model
                guard let other = LiveModels.pick(key.provider, from: ids.filter { $0 != tried }) else { throw e }
                model = other
                try await ping()
            }
            let ms = Int((clock() - t0) * 1000), used = model
            setHealth(key.id) { $0.succeeded(model: used, latencyMs: ms) }
            return KeyTestResult(ok: true, message: "Kết nối thành công · \(ms) ms · \(used)", models: ids.filter(LiveModels.isChat))
        } catch {
            let now = clock()
            setHealth(key.id) { $0.failed(error, now: now) }
            return KeyTestResult(ok: false, message: friendly(error), models: [])
        }
    }
}
