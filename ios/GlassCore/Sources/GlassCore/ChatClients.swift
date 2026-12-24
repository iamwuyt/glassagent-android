import Foundation

public struct ChatTurn: Equatable, Sendable {
    public enum Role: String, Sendable { case user, assistant }
    public let role: Role
    public var text: String
    /// Ảnh JPEG dạng base64.
    public var images: [String]

    public init(_ role: Role, _ text: String, images: [String] = []) {
        self.role = role
        self.text = text
        self.images = images
    }

    /// Các hãng báo lỗi 400 nếu tin đầu là của trợ lý, có 2 tin liền nhau cùng vai, hoặc có tin rỗng.
    public static func normalize(_ turns: [ChatTurn]) -> [ChatTurn] {
        var out: [ChatTurn] = []
        for var t in turns {
            t.text = t.text.trimmed
            if t.text.isEmpty && t.images.isEmpty { continue }
            if out.isEmpty && t.role == .assistant { continue }
            if let last = out.last, last.role == t.role {
                out[out.count - 1].text = (last.text + "\n\n" + t.text).trimmed
                out[out.count - 1].images += t.images
            } else {
                out.append(t)
            }
        }
        return out
    }
}

public struct Reply: Equatable, Sendable {
    public var text: String
    public var thinking: String?
    public var sources: [String] = []
    /// Hãng, model và vai của key đã trả lời (điền bởi LlmGateway).
    public var provider = ""
    public var model = ""
    public var role = ""

    public init(text: String, thinking: String? = nil, sources: [String] = []) {
        self.text = text
        self.thinking = thinking
        self.sources = sources
    }
}

public struct ChatRequest: Sendable {
    public var turns: [ChatTurn]
    public var system: String?
    /// Tìm kiếm Google (chỉ Gemini).
    public var web: Bool
    public var think: Bool
    /// Câu trả lời phải là 1 đối tượng JSON: bật chế độ JSON của hãng nào có.
    public var json: Bool
    /// Gói hội thoại vào 8.000 token theo từng hãng.
    public var fit: Bool
    /// Loại việc để chọn model (xem ModelQuota); nil thì tự suy ra.
    public var kind: ModelQuota.Work?

    var work: ModelQuota.Work { kind ?? (think ? .deep : json ? .step : .chat) }

    public init(
        turns: [ChatTurn], system: String? = nil, web: Bool = false, think: Bool = false, json: Bool = false, fit: Bool = false, kind: ModelQuota.Work? = nil
    ) {
        self.turns = turns
        self.system = system
        self.web = web
        self.think = think
        self.json = json
        self.fit = fit
        self.kind = kind
    }
}

/// Gọi API trò chuyện của từng hãng. Cùng định dạng với bản Android.
enum ChatClients {
    static let gemini = "https://generativelanguage.googleapis.com/v1beta"
    static let anthropic = "https://api.anthropic.com/v1"
    static let deepseek = "https://api.deepseek.com"
    static let groq = "https://api.groq.com/openai/v1"
    static let openrouter = "https://openrouter.ai/api/v1"
    static let empty = "(Mô hình không trả về nội dung)"

    static func headers(_ provider: String, _ key: String) -> [String: String] {
        switch provider {
        case "gemini": return ["x-goog-api-key": key]
        case "anthropic": return ["x-api-key": key, "anthropic-version": "2023-06-01"]
        default: return ["Authorization": "Bearer " + key]
        }
    }

    static func chat(_ send: HTTPSend, provider: String, key: String, model: String, request: ChatRequest) async throws -> Reply {
        let h = headers(provider, key)
        let turns = ChatTurn.normalize(request.turns)
        let system = request.system ?? ""
        func post(_ url: String, _ body: JSONObject) async throws -> JSONObject {
            try await Http.json(send, Http.request(url, headers: h, body: body))
        }
        switch provider {
        case "gemini":
            // Gemma nhận lời dặn chung trong tin đầu và không có chế độ JSON, giống cách gọi của PC.
            let gemma = model.hasPrefix("gemma")
            var body: JSONObject = ["contents": turns.enumerated().map { i, t in
                [
                    "role": t.role == .assistant ? "model" : "user",
                    "parts": (gemma && i == 0 && !system.isEmpty ? [["text": system]] : []) + (t.text.isEmpty ? [] : [["text": t.text]]) + t.images.map { ["inline_data": ["mime_type": "image/jpeg", "data": $0]] as JSONObject },
                ] as JSONObject
            }]
            if !gemma && !system.isEmpty { body["systemInstruction"] = ["parts": [["text": system]]] }
            // Gemma tự suy nghĩ 5 đến 14 giây nếu không tắt, mà chỉ nhận "minimal" hoặc "high". Gemma chỉ làm việc nhẹ nên luôn tắt.
            if gemma { body["generationConfig"] = ["thinkingConfig": ["thinkingLevel": "minimal"]] }
            if !gemma && request.json { body["generationConfig"] = ["responseMimeType": "application/json"] }
            if request.web { body["tools"] = [["google_search": JSONObject()]] }
            return geminiReply(try await post("\(gemini)/models/\(model):generateContent", body))
        case "anthropic":
            var body: JSONObject = [
                "model": model, "max_tokens": request.think ? 16000 : 8192,
                "messages": turns.map { t in
                    [
                        "role": t.role.rawValue,
                        "content": t.images.map { ["type": "image", "source": ["type": "base64", "media_type": "image/jpeg", "data": $0]] as JSONObject }
                            + [["type": "text", "text": t.text.isEmpty ? "(ảnh)" : t.text]],
                    ] as JSONObject
                },
            ]
            if !system.isEmpty { body["system"] = system }
            let blocks = try await post("\(anthropic)/messages", body).list("content")
            func joined(_ type: String, _ field: String) -> String {
                blocks.filter { $0.str("type") == type }.map { $0.str(field) }.joined().trimmed
            }
            let text = joined("text", "text"), thinking = joined("thinking", "thinking")
            return Reply(text: text.isEmpty ? empty : text, thinking: thinking.isEmpty ? nil : thinking)
        default:
            var messages: [JSONObject] = system.isEmpty ? [] : [["role": "system", "content": system]]
            let sees = ModelQuota.canSee(provider, model)
            messages += turns.map { t in
                let text = t.text.isEmpty ? "(ảnh)" : t.text
                if !sees || t.images.isEmpty { return ["role": t.role.rawValue, "content": text] }
                let images = t.images.map { ["type": "image_url", "image_url": ["url": "data:image/jpeg;base64," + $0]] as JSONObject }
                return ["role": t.role.rawValue, "content": [["type": "text", "text": text] as JSONObject] + images]
            }
            var body: JSONObject = ["model": model, "messages": messages]
            // DeepSeek bật suy luận mặc định, phải tắt rõ ràng để trả lời nhanh và rẻ.
            if provider == "deepseek" { body["thinking"] = ["type": request.think ? "enabled" : "disabled"] }
            if request.json { body["response_format"] = ["type": "json_object"] }
            let res = try await post((["deepseek": deepseek, "openrouter": openrouter][provider] ?? groq) + "/chat/completions", body)
            let msg = res.list("choices").first?.obj("message") ?? [:]
            let text = msg.str("content").trimmed
            let thinking = msg.str("reasoning_content", msg.str("reasoning")).trimmed
            return Reply(text: text.isEmpty ? empty : text, thinking: thinking.isEmpty ? nil : thinking)
        }
    }

    private static func geminiReply(_ res: JSONObject) -> Reply {
        let cand = res.list("candidates").first ?? [:]
        let text = (cand.obj("content") ?? [:]).list("parts").filter { !$0.bool("thought") }.map { $0.str("text") }.joined().trimmed
        var sources: [String] = []
        for c in (cand.obj("groundingMetadata") ?? [:]).list("groundingChunks") {
            let t = (c.obj("web") ?? [:]).str("title")
            if !t.isEmpty && !sources.contains(t) { sources.append(t) }
        }
        let blocked = (res.obj("promptFeedback") ?? [:]).str("blockReason")
        let none = !blocked.isEmpty ? "(Gemini từ chối câu hỏi: \(blocked))"
            : cand.str("finishReason") == "SAFETY" ? "(Gemini dừng vì bộ lọc an toàn)" : empty
        return Reply(text: text.isEmpty ? none : text, sources: Array(sources.prefix(5)))
    }
}

/// Danh sách model thật mà key gọi được; dùng khi model cài sẵn bị hãng khai tử.
public enum LiveModels {
    static func fetch(_ send: HTTPSend, provider: String, key: String) async throws -> [String] {
        let h = ChatClients.headers(provider, key)
        let base = ["gemini": ChatClients.gemini + "/models?pageSize=200", "anthropic": ChatClients.anthropic + "/models?limit=100",
                    "deepseek": ChatClients.deepseek + "/models", "openrouter": ChatClients.openrouter + "/models"][provider] ?? ChatClients.groq + "/models"
        let res = try await Http.json(send, Http.request(base, headers: h))
        if provider == "gemini" {
            return res.list("models").filter { m in
                let methods = m.strings("supportedGenerationMethods")
                return methods.isEmpty || methods.contains("generateContent")
            }.map { $0.str("name").replacingOccurrences(of: "models/", with: "") }
        }
        let ids = res.list("data").map { $0.str("id") }.filter { !$0.isEmpty }
        // Danh sách của OpenRouter có hàng trăm model trả phí, điện thoại chỉ hiện model miễn phí.
        return provider == "openrouter" ? ids.filter { $0.hasSuffix(":free") || $0 == ModelQuota.openRouterAny } : ids
    }

    private static let notChat = [
        "embed", "tts", "live", "image", "transcribe", "whisper", "guard", "orpheus", "aqa", "imagen", "veo", "lyria", "genie", "omni", "translate", "audio",
    ]

    public static func isChat(_ id: String) -> Bool {
        let l = id.lowercased()
        return !notChat.contains { l.contains($0) }
    }

    /// Ưu tiên model cài sẵn còn sống, rồi model trò chuyện phù hợp đầu tiên.
    static func pick(_ provider: String, from ids: [String], broken: String = "") -> String? {
        let usable = ids.filter { $0 != broken && isChat($0) }
        // Ưu tiên model nhẹ, đừng tốn 20 lượt mỗi ngày của model Gemini mạnh cho việc kiểm tra key.
        for tier in ["lite", "small", "strong"] {
            if let m = ModelQuota.of(provider).first(where: { $0.tier == tier && usable.contains($0.id) }) { return m.id }
        }
        if let m = Providers.models(provider).first(where: { usable.contains($0.id) }) { return m.id }
        let hints = ["anthropic": ["sonnet", "haiku", "opus"], "gemini": ["flash", "hydrogen", "helium", "neon", "pro"],
                     "deepseek": ["flash", "chat", "pro"], "openrouter": [ModelQuota.openRouterAny, "glm", "nemotron", "gemma", "qwen"]][provider] ?? ["gpt-oss", "qwen", "llama"]
        for h in hints { if let m = usable.first(where: { $0.contains(h) }) { return m } }
        return usable.first
    }
}
