import Foundation

/// Một API key của một hãng. `id` là mã băm ngắn, dùng để ghi trạng thái mà không lưu lại key.
public struct KeyRef: Hashable, Sendable {
    public let provider: String
    public let key: String
    public let id: String

    public init(provider: String, key: String) {
        self.provider = provider
        self.key = key
        id = Hash.sha256(Data(key.utf8)).prefix(5).map { String(format: "%02x", $0) }.joined()
    }

    public var ref: String { provider + ":" + id }
    public var masked: String { key.count <= 10 ? "••••" : key.prefix(4) + "••••" + key.suffix(4) }
}

public struct KeyHealth: Equatable, Sendable, Codable {
    public enum Status: String, Sendable, Codable { case unknown, ok, invalid, quota, busy, noCredit }

    public var status = Status.unknown
    public var cooldownUntil: Double = 0
    public var lastError = ""
    public var latencyMs = -1
    public var model = ""

    public init() {}

    /// 0 = dùng được, 1 = đang chờ hồi hạn mức, 2 = key hỏng.
    func rank(_ now: Double) -> Int { status == .invalid ? 2 : (cooldownUntil > now ? 1 : 0) }

    mutating func succeeded(model: String, latencyMs: Int) {
        self = KeyHealth()
        status = .ok
        self.model = model
        self.latencyMs = latencyMs
    }

    mutating func failed(_ error: Error, now: Double) {
        lastError = String(friendly(error).prefix(200))
        guard let e = error as? ApiError else { return }
        if e.isAuth {
            status = .invalid
        } else if e.code == 402 {
            status = .noCredit
            cooldownUntil = now + 30 * 60
        } else if e.isQuota {
            status = .quota
            cooldownUntil = now + min(max(e.retryAfter ?? 60, 1), 24 * 3600)
        } else if e.isBusy {
            status = .busy
            cooldownUntil = now + 15
        }
    }

    public func label(now: Double = Date().timeIntervalSince1970) -> String {
        if status == .invalid { return "Key sai" }
        if cooldownUntil > now {
            return status == .noCredit ? "Hết tiền" : "Chờ hạn mức \(Int((cooldownUntil - now).rounded(.up)))s"
        }
        switch status {
        case .ok: return "OK" + (latencyMs >= 0 ? " · \(latencyMs) ms" : "")
        case .busy: return "Máy chủ bận"
        default: return "Chưa kiểm tra"
        }
    }
}

/// Một ô Sub-Agent. `key` là "provider:id", để trống = tự lấy key còn trống. `rpm` = 0 là không giới hạn.
public struct SubAgentSlot: Codable, Equatable, Sendable {
    public var key: String
    public var model: String
    public var rpm: Int

    public init(key: String = "", model: String = "", rpm: Int = 0) {
        self.key = key
        self.model = model
        self.rpm = rpm
    }
}

/// Toàn bộ key và cài đặt Chế độ Key API tại một thời điểm.
public struct KeyConfig: Sendable, Equatable {
    public static let slotCount = 5
    public static let maxRpm = 10_000

    public var keys: [String: [String]]
    /// Bật: 1 key Điều phối, còn lại là Sub-Agent.
    public var roleMode: Bool
    public var coordinatorRef: String
    /// Tự chuyển sang key khác khi key đang dùng lỗi hoặc hết hạn mức.
    public var autoRotate: Bool
    public var coordinatorRpm: Int
    public var reserveRpm: Int
    public var subAgents: [SubAgentSlot]

    public init(
        keys: [String: [String]] = [:], roleMode: Bool = false, coordinatorRef: String = "", autoRotate: Bool = true,
        coordinatorRpm: Int = 0, reserveRpm: Int = 0, subAgents: [SubAgentSlot] = []
    ) {
        self.keys = keys
        self.roleMode = roleMode
        self.coordinatorRef = coordinatorRef
        self.autoRotate = autoRotate
        self.coordinatorRpm = coordinatorRpm
        self.reserveRpm = reserveRpm
        self.subAgents = subAgents
    }

    public var allKeys: [KeyRef] { Providers.all.flatMap { p in (keys[p] ?? []).map { KeyRef(provider: p, key: $0) } } }
    public var coordinator: KeyRef? { roleMode ? allKeys.first { $0.ref == coordinatorRef } : nil }

    public struct Filled: Equatable, Sendable {
        public let index: Int
        public let key: KeyRef
        public let slot: SubAgentSlot
    }

    /// Xếp key vào 5 ô (cùng quy tắc với backend/key_roles.py và ai/RateLimit.kt).
    /// Ô trỏ tới key đã xóa, trùng ô trước hoặc trùng key Điều phối được coi là "Tự động".
    public func assign() -> (filled: [Filled], reserves: [KeyRef]) {
        var free = allKeys.filter { $0.ref != coordinatorRef }
        func take(_ i: Int) -> KeyRef { free.remove(at: i) }
        let slots = (0..<Self.slotCount).map { $0 < subAgents.count ? subAgents[$0] : SubAgentSlot() }
        let chosen = slots.map { s in s.key.isEmpty ? nil : free.firstIndex { $0.ref == s.key }.map(take) }
        var filled: [Filled] = []
        for (i, s) in slots.enumerated() {
            let rpm = min(max(s.rpm, 0), Self.maxRpm)
            if let own = chosen[i] {
                filled.append(Filled(index: i, key: own, slot: SubAgentSlot(key: s.key, model: s.model.trimmed, rpm: rpm)))
            } else if !free.isEmpty {
                // Model gắn với hãng của key, nên ô "Tự động" không giữ model.
                filled.append(Filled(index: i, key: take(0), slot: SubAgentSlot(rpm: rpm)))
            }
        }
        return (filled, free)
    }

    /// Giới hạn số lần gọi mỗi phút của một key; 0 = không giới hạn.
    public func rpm(for key: KeyRef) -> Int {
        guard coordinator != nil else { return 0 }
        if key.ref == coordinatorRef { return coordinatorRpm }
        let a = assign()
        if let f = a.filled.first(where: { $0.key == key }) { return f.slot.rpm }
        return a.reserves.contains(key) ? reserveRpm : 0
    }
}

public struct Attempt: Equatable, Sendable {
    public let provider: String
    public var model: String
    public let key: KeyRef
    public let role: String
    /// Chặng thử, xem `ModelQuota.Step`.
    var stage = 0
    /// Model do người dùng tự chọn: không áp bảng miễn phí, chỉ nghỉ khi hãng báo.
    var picked = false
    /// Lần thử này có tìm Google.
    var web = false

    init(provider: String, model: String, key: KeyRef, role: String) {
        (self.provider, self.model, self.key, self.role) = (provider, model, key, role)
    }
}

public enum KeyRouter {
    public static let coordinator = "Điều phối"
    public static let subAgent = "Sub-Agent"
    public static let reserve = "Dự phòng"
    public static let plain = "Key"

    static func model(_ provider: String, preferred: String, health: KeyHealth?) -> String {
        if !preferred.isEmpty, Providers.providerOf(preferred) == provider { return preferred }
        if let auto = ModelQuota.auto[provider] { return auto }
        if let m = health?.model, !m.isEmpty { return m }
        return Providers.models(provider)[0].id
    }

    /// Thứ tự key cần thử cho một yêu cầu.
    ///
    /// Chế độ Key API: key Điều phối làm mọi việc; Sub-Agent chỉ được gọi cho nhánh song song (`branch`)
    /// hoặc khi Điều phối lỗi, hết hạn mức và "Tự xoay key" đang bật.
    /// Chế độ tắt: hãng của model đã chọn trước, rồi các hãng khác; nhánh song song thì xoay vòng các key.
    /// Key đang chờ hạn mức và key hỏng luôn bị đẩy xuống cuối.
    public static func plan(
        preferred: String, config: KeyConfig, health: [String: KeyHealth] = [:], branch: Int? = nil, now: Double
    ) -> [Attempt] {
        func attempt(_ k: KeyRef, _ role: String, _ model: String = "") -> Attempt {
            Attempt(provider: k.provider, model: model.isEmpty ? Self.model(k.provider, preferred: preferred, health: health[k.id]) : model, key: k, role: role)
        }
        var list: [Attempt]
        if let coord = config.coordinator {
            let head = attempt(coord, coordinator)
            let a = config.assign()
            let subs = a.filled.map { attempt($0.key, subAgent, $0.slot.model) }
            if let branch, !subs.isEmpty {
                let i = branch % subs.count
                list = Array(subs[i...] + subs[..<i]) + [head]
            } else {
                list = [head] + subs
            }
            list += a.reserves.map { attempt($0, reserve) }
        } else {
            let pref = Providers.providerOf(preferred)
            let order = Providers.all.sorted { a, b in a == pref && b != pref }
            list = order.flatMap { p in (config.keys[p] ?? []).map { attempt(KeyRef(provider: p, key: $0), plain) } }
            if let branch, !list.isEmpty {
                let i = branch % list.count
                list = Array(list[i...] + list[..<i])
            }
        }
        if !config.autoRotate { return Array(list.prefix(1)) }
        // Sắp xếp ổn định: giữ thứ tự trong cùng hạng.
        return list.enumerated()
            .map { ($0.offset, health[$0.element.key.id]?.rank(now) ?? 0, $0.element) }
            .sorted { ($0.1, $0.0) < ($1.1, $1.0) }.map { $0.2 }
    }

    /// Mỗi key Gemini, Groq, OpenRouter được thử lần lượt nhiều model theo loại việc, kể cả khi tắt đổi key. Model người
    /// dùng tự chọn đứng trước, trừ khi `ModelQuota.savesPicked`. Hết lượt tìm Google thì các lần thử không tìm web
    /// đứng cuối. `image`: có ảnh nên chỉ thử model đọc được ảnh. `live`: model miễn phí OpenRouter đang có.
    static func spread(
        _ plan: [Attempt], kind: ModelQuota.Work, sizes: (String) -> Int, web: Bool, image: Bool, live: [String],
        spent: (KeyRef, String) -> Int
    ) -> [Attempt] {
        var out: [Attempt] = []
        for a in plan {
            guard let auto = ModelQuota.auto[a.provider] else {
                if !image || ModelQuota.canSee(a.provider, a.model) { out.append(a) }
                continue
            }
            func add(_ model: String, _ stage: Int, picked: Bool, web: Bool) {
                var b = a
                (b.model, b.stage, b.picked, b.web) = (model, stage, picked, web)
                out.append(b)
            }
            let google = web && a.provider == "gemini", picked = a.model != auto && !ModelQuota.savesPicked(a.provider, kind, a.model)
            // Danh sách model miễn phí của OpenRouter đổi thường xuyên, nên bỏ model không còn trong danh sách đã tải.
            let only = a.provider == "openrouter" && !live.isEmpty ? Set(live + [ModelQuota.openRouterAny]) : nil
            for search in google ? [true, false] : [false] {
                let late = google && !search ? 3 : 0
                if picked && (!image || ModelQuota.canSee(a.provider, a.model)) { add(a.model, late, picked: true, web: search) }
                for s in ModelQuota.ladder(a.provider, kind, tokens: sizes(a.provider), web: search, image: image, spent: { spent(a.key, $0) })
                where !(picked && s.model == a.model) && only?.contains(s.model) != false {
                    add(s.model, late + s.stage, picked: false, web: search)
                }
            }
        }
        return out.enumerated().sorted { ($0.element.stage, $0.offset) < ($1.element.stage, $1.offset) }.map(\.element)
    }
}

/// Đếm số lần gọi của từng key: trong 60 giây bất kỳ không gửi quá mức đã đặt.
public struct RateLimiter {
    /// Cộng thêm 1 giây để bù độ trễ mạng tới máy chủ của hãng.
    static let window = 61.0
    private var sent: [String: [Double]] = [:]

    public init() {}

    private func recent(_ id: String, _ now: Double) -> [Double] {
        // Bỏ cả mốc ở tương lai: người dùng có thể chỉnh lùi giờ máy.
        (sent[id] ?? []).filter { $0 > now - Self.window && $0 <= now }
    }

    /// Số giây phải chờ trước khi được gửi thêm 1 lượt (0 = gửi ngay).
    public func wait(_ id: String, rpm: Int, now: Double) -> Double {
        let q = recent(id, now)
        return rpm <= 0 || q.count < rpm ? 0 : q[q.count - rpm] + Self.window - now
    }

    public mutating func tryTake(_ id: String, rpm: Int, now: Double) -> Bool {
        guard wait(id, rpm: rpm, now: now) <= 0 else { return false }
        sent[id] = recent(id, now) + [now]
        return true
    }
}
