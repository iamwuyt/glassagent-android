import Foundation

/// Xoay giữa các model trong cùng một key miễn phí (Gemini, Groq, OpenRouter) để công việc không bị ngắt quãng.
///
/// Gemini và Groq tính hạn mức riêng cho từng model, nên một model hết lượt thì key vẫn còn dùng được bằng model khác.
/// OpenRouter tính chung mọi model miễn phí của tài khoản, nên đổi model chỉ giúp khi model đó đang nghẽn ở hãng gốc.
/// - Bảng `models`: Gemini chép từ các ảnh Quýt gửi ngày 24/12/2026, Groq từ https://console.groq.com/docs/rate-limits,
///   OpenRouter từ https://openrouter.ai/docs/api_reference/limits.
/// - Gemini: việc khó dùng model mạnh trước, từng bước của Agent dùng Flash-Lite trước, việc vặt dùng Gemma trước.
///   Groq và OpenRouter có số lượt như nhau ở mọi model nên luôn dùng model tốt trước, trừ việc vặt.
/// - Trò chuyện đi từ model nhẹ lên mạnh theo độ khó của câu (Quýt chọn): câu dễ (`quick`) Gemma, câu vừa (`mid`) Flash-Lite,
///   câu khó hoặc bật suy nghĩ kĩ (`hard`) theo `hardOrder`. Groq là 20B, Qwen, 120B. `chatKind` đoán độ khó ngay tại máy.
/// - Lượt đếm tại máy chỉ để chọn model còn chỗ. Hãng báo hết thì tin hãng: nghỉ đúng thời gian được báo, hoặc tới lúc
///   sang ngày mới (Gemini: 0 giờ theo giờ Thái Bình Dương, OpenRouter: 0 giờ UTC).
///
/// `key` trong tệp này luôn là `KeyRef.ref`, dạng "hãng:mã key".
/// Quy tắc giống hệt backend/model_quota.py (PC) và ai/ModelQuota.kt (Android); ba bên cùng thử với lumi-doi-chieu/model_quota.json.
public struct ModelQuota: Sendable {
    struct FreeModel: Sendable {
        let provider: String, id: String, tier: String
        let rpm: Int, tpm: Int, rpd: Int
        let vision: Bool

        init(_ provider: String, _ id: String, _ tier: String, _ rpm: Int, _ tpm: Int, _ rpd: Int, vision: Bool = true) {
            (self.provider, self.id, self.tier, self.rpm, self.tpm, self.rpd, self.vision) = (provider, id, tier, rpm, tpm, rpd, vision)
        }
    }

    /// Loại việc.
    public enum Work: String, Sendable { case deep, chat, plan, step, tap, quick, mid, hard }

    /// Việc khó: Flash đời thấp trước, không được mới tới Helium và Hydrogen.
    private static let hardOrder = ["gemini-3-flash-preview", "gemini-3.6-flash", "gemini-3.8-flash", "gemini-helium", "gemini-4-hydrogen"]
    /// Model lập kế hoạch của Groq; bấm nút chừa lại ngần này lượt mỗi ngày của nó.
    private static let groqPlanner = "openai/gpt-oss-120b", planReserve = 20
    private static let agent: Set<Work> = [.plan, .step, .tap]
    /// Model mạnh theo `hardOrder`, không cần chừa lượt vì chỉ việc khó mới gọi tới trước.
    private static let rising: Set<Work> = agent.union([.quick, .mid, .hard])

    /// Chặng 0 thử ngay trên key này, 1 sau khi các key khác đã thử, 2 là model máy đếm đã đủ lượt trong ngày.
    struct Step: Equatable { let model: String, stage: Int }

    private struct Count: Codable { let day: String, count: Int }
    private struct Saved: Codable { var spent: [String: Count] = [:], blocked: [String: Double] = [:] }

    public static let auto = ["gemini": "gemini-auto", "groq": "groq-auto", "openrouter": "openrouter-auto"]
    /// Hạn mức Google Search tính riêng, hết lượt tìm kiếm thì model vẫn trò chuyện được.
    static let search = "+search"
    /// Gói miễn phí chỉ cho đời 2.5 tìm Google (key mới tạo có thể không có model này); đời mới hơn cần key trả tiền.
    static let freeSearch = "gemini-2.5-flash-lite"
    /// OpenRouter tự chọn một model miễn phí đang chạy.
    static let openRouterAny = "openrouter/free"
    /// Model còn phải nghỉ lâu hơn mức này thì bỏ qua, không gọi hụt.
    static let maxWait = 65.0
    static let busy = 30.0
    private static let window = 61.0
    /// Trò chuyện chừa lại ngần này lượt mỗi ngày của từng model mạnh cho việc khó.
    private static let chatReserve = 5
    private static let gemmaMaxTokens = 14_000
    /// Groq tính cả câu trả lời vào giới hạn token mỗi phút.
    private static let groqAnswerTokens = 1000

    static let models = [
        FreeModel("gemini", "gemini-helium", "strong", 5, 250_000, 20),
        FreeModel("gemini", "gemini-4-hydrogen", "strong", 5, 250_000, 20),
        FreeModel("gemini", "gemini-3.8-flash", "strong", 5, 250_000, 20),
        FreeModel("gemini", "gemini-3.6-flash", "strong", 5, 250_000, 20),
        FreeModel("gemini", "gemini-3-flash-preview", "strong", 5, 250_000, 20),
        FreeModel("gemini", "gemini-3.5-flash-lite", "lite", 15, 250_000, 500),
        FreeModel("gemini", "gemini-3.1-flash-lite", "lite", 15, 250_000, 500),
        FreeModel("gemini", freeSearch, "lite", 10, 250_000, 20),
        FreeModel("gemini", "gemma-4-31b-it", "small", 30, 16_000, 14_400),
        FreeModel("gemini", "gemma-4-26b-a4b-it", "small", 30, 16_000, 14_400),
        FreeModel("groq", "openai/gpt-oss-120b", "strong", 10, 8_000, 100, vision: false),
        FreeModel("groq", "qwen/qwen3.8-27b", "lite", 10, 8_000, 100),
        FreeModel("groq", "openai/gpt-oss-20b", "small", 10, 8_000, 100, vision: false),
        // Tài khoản từng nạp từ 10 credit được 1.000 lượt mỗi ngày, còn lại 50. OpenRouter không giới hạn token mỗi phút.
        FreeModel("openrouter", "z-ai/glm-5.3:free", "strong", 20, 1_000_000, 50, vision: false),
        FreeModel("openrouter", "nvidia/nemotron-3-ultra-550b-a55b:free", "strong", 20, 1_000_000, 50, vision: false),
        FreeModel("openrouter", "nvidia/nemotron-3.5-super-vl:free", "strong", 20, 1_000_000, 50),
        FreeModel("openrouter", "google/gemma-4-31b-it:free", "lite", 20, 1_000_000, 50),
        FreeModel("openrouter", "google/gemma-4-26b-a4b-it:free", "lite", 20, 1_000_000, 50),
        FreeModel("openrouter", openRouterAny, "small", 20, 1_000_000, 50),
    ]

    private var sent: [String: [(at: Double, tokens: Int)]] = [:]
    private var saved = Saved()

    public init() {}

    // MARK: Bảng và thang model

    public static func isAuto(_ model: String) -> Bool { auto.values.contains(model) }
    static func rotates(_ provider: String) -> Bool { auto[provider] != nil }
    static func of(_ provider: String) -> [FreeModel] { models.filter { $0.provider == provider } }
    private static func find(_ provider: String, _ model: String) -> FreeModel? { models.first { $0.provider == provider && $0.id == model } }
    private static func provider(of key: String) -> String { String(key.prefix { $0 != ":" }) }
    static func tier(_ provider: String, _ model: String) -> String { find(provider, model)?.tier ?? "strong" }

    /// Model này đọc được ảnh. Model lạ của Groq coi như không, vì Groq chỉ có một model đọc ảnh.
    static func canSee(_ provider: String, _ model: String) -> Bool {
        switch provider {
        case "gemini", "anthropic": return true
        case "groq", "openrouter": return find(provider, model)?.vision ?? (provider == "openrouter")
        default: return false
        }
    }

    /// Model miễn phí có ít lượt mỗi ngày, nên việc từng bước không dồn vào model mạnh của Gemini hay một model Groq người dùng
    /// chọn mà theo thang.
    static func savesPicked(_ provider: String, _ kind: Work, _ model: String) -> Bool {
        agent.contains(kind) && (provider == "gemini" ? hardOrder.contains(model) : provider == "groq" && find(provider, model) != nil)
    }

    private static let hardWords = "phan tich|chung minh|ke hoach|chien luoc|lap trinh|thuat toan|code|debug|sua loi|bai toan|giai bai|phuong trinh|" +
        "toi uu|nghien cuu|chuyen sau|danh gia|uu nhuoc diem|suy luan|tung buoc"
    private static let someWords = "viet bai|viet cho|viet mot|viet doan|viet thu|viet email|viet lai|soan|dich|tom tat|giai thich|vi sao|tai sao|so sanh|" +
        "khac nhau|huong dan|lam sao|the nao|cach|goi y|tu van|liet ke|danh sach|y tuong|nen"
    private static let social = "cam on|ok|chao|tam biet|thanks"
    /// Từ khóa chỉ tìm ở phần đầu (`askPart`), sau đó thường là nội dung tệp.
    private static let followUp = 24, longText = 160, hugeText = 4000, askPart = 400

    /// Độ khó của một câu; nil là câu nối tiếp thật ngắn như "chi tiết hơn".
    private static func level(_ text: String) -> Work? {
        let plain = LocalText.noTone(text).lowercased().replacingOccurrences(of: "[^a-z0-9]+", with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespaces)
        let head = String(plain.prefix(askPart)), count = plain.utf8.count
        func has(_ words: String) -> Bool { head.range(of: "\\b(\(words))\\b", options: .regularExpression) != nil }
        if text.contains("```") || count > hugeText || has(hardWords) { return .hard }
        if count > longText || has(someWords) { return .mid }
        return count > followUp || head.range(of: "^(\(social))\\b", options: .regularExpression) != nil ? .quick : nil
    }

    /// Độ khó của câu cuối trong `said` (các câu người dùng đã nhắn). Câu nối tiếp thật ngắn khó bằng câu trước.
    public static func chatKind(_ said: [String], think: Bool = false) -> Work {
        think ? .hard : said.reversed().lazy.compactMap(level).first ?? .quick
    }

    private static func order(_ provider: String, _ kind: Work, _ image: Bool) -> [String] {
        // Nhóm small của OpenRouter là để hãng chọn bừa một model nên đứng sau cùng.
        if (kind == .quick || kind == .mid) && provider == "openrouter" { return ["lite", "strong", "small"] }
        if kind == .mid || kind == .quick && image && provider == "gemini" { return ["lite", "small", "strong"] }
        if kind == .quick || kind == .tap && provider == "gemini" { return ["small", "lite", "strong"] }
        if kind == .tap && provider == "groq" { return ["small", "strong", "lite"] }
        return kind == .step && provider == "gemini" ? ["lite", "small", "strong"] : ["strong", "lite", "small"]
    }

    /// Các model nên thử cho loại việc này, theo thứ tự.
    static func ladder(_ provider: String, _ kind: Work, tokens: Int, web: Bool = false, image: Bool = false, spent: (String) -> Int) -> [Step] {
        let order = order(provider, kind, image)
        var first: [Step] = [], reserve: [Step] = [], tail: [Step] = [], full: [Step] = []
        // Model không có trong thứ tự bước khó đứng nguyên chỗ (sắp xếp ổn định theo vị trí trong bảng).
        let models = !rising.contains(kind) ? of(provider) : of(provider).enumerated().sorted {
            (hardOrder.firstIndex(of: $0.element.id) ?? -1, $0.offset) < (hardOrder.firstIndex(of: $1.element.id) ?? -1, $1.offset)
        }.map(\.element)
        for tier in order {
            for m in models where m.tier == tier {
                if image && !m.vision { continue }
                if provider == "gemini" && tier == "small" && (web || tokens > gemmaMaxTokens) { continue }
                // Gói miễn phí của Helium không có Google Search.
                if web && m.id == "gemini-helium" { continue }
                let used = spent(m.id)
                if used >= m.rpd - (kind == .tap && m.id == groqPlanner ? planReserve : 0) {
                    full.append(Step(model: m.id, stage: 2))
                } else if tier == order.last {
                    tail.append(Step(model: m.id, stage: 1))
                } else if kind == .chat && tier == "strong" && used >= m.rpd - chatReserve {
                    reserve.append(Step(model: m.id, stage: 0))
                } else {
                    first.append(Step(model: m.id, stage: 0))
                }
            }
        }
        let steps = first + reserve + tail + full
        let google = Step(model: freeSearch, stage: 0)
        return web && steps.contains(google) ? [google] + steps.filter { $0 != google } : steps
    }

    // MARK: Ngày của hãng và nội dung lỗi

    private static func calendar(_ provider: String) -> Calendar {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = provider == "gemini" ? TimeZone(identifier: "America/Los_Angeles") ?? TimeZone(secondsFromGMT: -8 * 3600)! : TimeZone(secondsFromGMT: 0)!
        return c
    }

    static func quotaDay(_ provider: String, _ now: Double) -> String {
        let d = calendar(provider).dateComponents([.year, .month, .day], from: Date(timeIntervalSince1970: now))
        return String(format: "%04d-%02d-%02d", d.year ?? 0, d.month ?? 0, d.day ?? 0)
    }

    /// Lúc hãng tính sang ngày mới.
    static func nextMidnight(_ provider: String, _ now: Double) -> Double {
        let c = calendar(provider), today = c.startOfDay(for: Date(timeIntervalSince1970: now))
        return (c.date(byAdding: .day, value: 1, to: today) ?? today.addingTimeInterval(86_400)).timeIntervalSince1970
    }

    private static func has(_ pattern: String, _ text: String) -> Bool {
        text.range(of: pattern, options: [.regularExpression, .caseInsensitive]) != nil
    }

    /// Lỗi 429 của Gemini: hết lượt trong ngày (hoặc model không có gói miễn phí), chờ vài giây cũng không có lại.
    static func isDaily(_ body: String) -> Bool { has("per[_ ]*day", body) || has(#"limit:\s*0\b"#, body) }

    /// Lỗi 429 của lượt có tìm Google: true là hết lượt tìm, false là chính model hết lượt.
    static func isSearchLimit(_ body: String) -> Bool {
        let own = has("permodel", body) && !has("search|ground", body)
        return !own || has(#"limit:\s*0\b"#, body)
    }

    /// Groq từ chối vì câu hỏi dài hơn hạn mức một phút: chờ hay đổi model cùng key cũng vậy.
    static func isTooLarge(_ body: String) -> Bool { has("request too large", body) }

    static func retrySec(_ body: String) -> Double? {
        let ns = body as NSString
        func groups(_ pattern: String) -> [String]? {
            guard let re = try? NSRegularExpression(pattern: pattern, options: .caseInsensitive),
                  let m = re.firstMatch(in: body, range: NSRange(location: 0, length: ns.length)) else { return nil }
            return (1..<m.numberOfRanges).map { m.range(at: $0).location == NSNotFound ? "" : ns.substring(with: m.range(at: $0)) }
        }
        if let g = groups(#""retryDelay"\s*:\s*"([0-9.]+)s""#) { return Double(g[0]) }
        // Groq ghi thời gian chờ dài theo dạng "2h14m8.5s".
        guard let g = groups(#"(?:retry|try again) in (?:(\d+)h)?(?:(\d+)m(?!s))?(?:([0-9.]+)\s*(ms|s))?"#),
              !(g[0] + g[1] + g[2]).isEmpty else { return nil }
        let hours = Double(g[0]) ?? 0, minutes = Double(g[1]) ?? 0, last = Double(g[2]) ?? 0
        let unit = g[3].lowercased() == "ms" ? 0.001 : 1.0
        return hours * 3600 + minutes * 60 + last * unit
    }

    // MARK: Đếm lượt và model đang nghỉ

    /// OpenRouter đếm chung mọi model miễn phí của tài khoản.
    private func counter(_ key: String, _ model: String) -> String {
        key + "|" + (Self.provider(of: key) == "openrouter" && Self.find("openrouter", model) != nil ? "*" : model)
    }

    mutating func load(_ data: Data?) { saved = data.flatMap { try? JSONDecoder().decode(Saved.self, from: $0) } ?? Saved() }

    /// Nội dung để lưu, đã bỏ phần hết hạn.
    mutating func snapshot(_ now: Double) -> Data {
        saved.blocked = saved.blocked.filter { $0.value > now }
        saved.spent = saved.spent.filter { $0.value.day == Self.quotaDay(Self.provider(of: $0.key), now) }
        return (try? JSONEncoder().encode(saved)) ?? Data()
    }

    func spent(_ key: String, _ model: String, _ now: Double) -> Int {
        guard let c = saved.spent[counter(key, model)], c.day == Self.quotaDay(Self.provider(of: key), now) else { return 0 }
        return c.count
    }

    /// Số giây model này còn phải nghỉ theo lời hãng.
    func blocked(_ key: String, _ model: String, _ now: Double) -> Double { max(0, (saved.blocked[key + "|" + model] ?? 0) - now) }

    private func recent(_ ref: String, _ now: Double) -> [(at: Double, tokens: Int)] {
        (sent[ref] ?? []).filter { $0.at > now - Self.window && $0.at <= now }
    }

    private func cost(_ key: String, _ tokens: Int) -> Int { tokens + (Self.provider(of: key) == "groq" ? Self.groqAnswerTokens : 0) }

    /// Số giây phải chờ để không vượt lượt và token mỗi phút của bảng.
    func minuteWait(_ key: String, _ model: String, _ tokens: Int, _ now: Double) -> Double {
        guard let limits = Self.find(Self.provider(of: key), model) else { return 0 }
        let log = recent(counter(key, model), now)
        var until = log.count >= limits.rpm ? log[log.count - limits.rpm].at + Self.window : 0
        var total = log.reduce(0) { $0 + $1.tokens }
        for e in log {
            if total <= limits.tpm - cost(key, tokens) { break }
            total -= e.tokens
            until = max(until, e.at + Self.window)
        }
        return max(0, until - now)
    }

    mutating func note(_ key: String, _ model: String, _ tokens: Int, _ now: Double) {
        let r = counter(key, model)
        sent[r] = recent(r, now) + [(now, cost(key, tokens))]
    }

    mutating func succeeded(_ key: String, _ model: String, _ now: Double) {
        saved.spent[counter(key, model)] = Count(day: Self.quotaDay(Self.provider(of: key), now), count: spent(key, model, now) + 1)
        saved.blocked[key + "|" + model] = nil
    }

    mutating func block(_ key: String, _ model: String, for sec: Double, _ now: Double) { saved.blocked[key + "|" + model] = now + sec }

    mutating func blockUntilTomorrow(_ key: String, _ model: String, _ now: Double) {
        saved.blocked[key + "|" + model] = Self.nextMidnight(Self.provider(of: key), now)
    }

    /// Hãng báo 429: ghi model nào phải nghỉ và nghỉ bao lâu.
    mutating func hitLimit(_ key: String, _ model: String, _ body: String, _ now: Double) {
        let provider = Self.provider(of: key), low = body.lowercased()
        // Hết lượt trong ngày mà hãng không nói bao giờ có lại thì một giờ sau mới hỏi lại.
        let wait = Self.retrySec(body) ?? (Self.isDaily(body) ? 3600 : 60)
        var rest = min(max(wait, 1) + 0.5, 86_400)
        if provider == "gemini" && Self.isDaily(body) {
            blockUntilTomorrow(key, model, now)
        } else if provider == "openrouter" && low.contains("free-models-per-") {
            if low.contains("per-day") { rest = Self.nextMidnight(provider, now) - now }
            for m in Set(Self.of(provider).map(\.id) + [model]) { block(key, m, for: rest, now) }
        } else if provider == "openrouter" && low.contains("credit") {
            block(key, model, for: 3600, now) // hết tiền cho model trả phí, hoặc tài khoản đang âm
        } else {
            block(key, model, for: rest, now)
        }
    }

    /// Google báo 429 cho lượt có tìm Google. Lượt tìm tính chung cho các model cùng đời, nên cả đời đó thôi tìm.
    mutating func hitSearch(_ key: String, _ model: String, _ body: String, _ now: Double) {
        guard Self.isSearchLimit(body) else { return hitLimit(key, model, body, now) }
        let group = Self.of("gemini").map(\.id).filter { ($0 == Self.freeSearch) == (model == Self.freeSearch) }
        for m in Set(group + [model]) { hitLimit(key, m + Self.search, body, now) }
    }

    /// Số giây tới khi key có lại ít nhất một model; 0 nếu key vẫn còn model dùng được.
    func keyOut(_ key: String, _ now: Double) -> Double { Self.of(Self.provider(of: key)).map { blocked(key, $0.id, now) }.min() ?? 0 }

    /// Người dùng bấm kiểm tra key: hỏi hãng lại từ đầu, vẫn giữ số lượt đã đếm.
    mutating func forgetBlocks(_ key: String) {
        saved.blocked = saved.blocked.filter { !$0.key.hasPrefix(key + "|") }
        sent = sent.filter { !$0.key.hasPrefix(key + "|") }
    }
}
