import Foundation

public struct MadeImage: Sendable {
    public let data: Data
    /// Nguồn đã vẽ ra ảnh này.
    public let source: String
    /// Có nguồn đứng trước bị lỗi nên phải chuyển.
    public let fellBack: Bool
}

/// Tạo ảnh, cùng thứ tự nguồn và cùng cách gọi với ai/ImageFallbackClient.kt bên Android.
public enum ImageMaker {
    public static let ratios = [("9:16", "Dọc"), ("1:1", "Vuông"), ("16:9", "Ngang"), ("4:5", "Chân dung")]
    public static let styles = ["Điện ảnh", "3D Kính", "Anime", "Tối giản"]
    public static let models = ["pollinations-flux", "ai-horde-sdxl", "gemini-3.1-flash-image", "gemini-3.1-flash-lite-image"]

    public static func label(_ model: String) -> String { isGemini(model) ? model : model + " (miễn phí)" }

    public static func isGemini(_ model: String) -> Bool { model.hasPrefix("gemini") }

    static func size(_ ratio: String) -> (width: Int, height: Int) {
        switch ratio {
        case "1:1": return (768, 768)
        case "16:9": return (1024, 576)
        case "4:5": return (768, 960)
        default: return (576, 1024)
        }
    }

    static func prompt(_ text: String, style: String) -> String {
        switch style {
        case "3D Kính": return "3D glass render, translucent glassmorphism, soft studio light, " + text
        case "Anime": return "anime illustration, clean line art, vibrant colors, " + text
        case "Tối giản": return "minimalist composition, clean negative space, soft palette, " + text
        default: return "cinematic lighting, film still, shallow depth of field, " + text
        }
    }

    /// Nguồn đã chọn đứng đầu, sau đó tới các nguồn dự phòng. Chỉ Gemini đọc được ảnh tham chiếu nên có ảnh thì Gemini lên trước.
    static func chain(selected: String, hasGemini: Bool, hasReference: Bool = false) -> [String] {
        var out: [String] = []
        let first = hasReference && hasGemini && !isGemini(selected) ? ["gemini-3.1-flash-image"] : []
        let all = first + (isGemini(selected) && !hasGemini ? [] : [selected]) + ["pollinations-flux", "ai-horde-sdxl"] + (hasGemini ? ["gemini-3.1-flash-image"] : [])
        for m in all where !out.contains(m) { out.append(m) }
        return out
    }

    /// `gemini` gọi Gemini bằng key đang có; nil khi chưa có key Gemini.
    static func make(
        _ send: HTTPSend, selected: String, prompt text: String, ratio: String, style: String, hasReference: Bool = false,
        sleep: (Double) async throws -> Void, gemini: ((_ model: String, _ prompt: String) async throws -> Data?)?
    ) async throws -> MadeImage {
        let full = prompt(text, style: style)
        let (w, h) = size(ratio)
        var notes: [String] = [], errors: [Error] = []
        for m in chain(selected: selected, hasGemini: gemini != nil, hasReference: hasReference) {
            try Task.checkCancellation()
            do {
                let data: Data?
                switch m {
                case "pollinations-flux": data = try await pollinations(send, full, w, h)
                case "ai-horde-sdxl": data = try await horde(send, full, w, h, sleep)
                default: data = try await gemini?(m, full)
                }
                if let data, data.count > 500 { return MadeImage(data: data, source: m, fellBack: !notes.isEmpty) }
                notes.append("\(m) không trả ảnh")
            } catch is CancellationError {
                throw CancellationError()
            } catch let e as URLError where e.code == .cancelled {
                throw CancellationError()
            } catch {
                notes.append("\(m): \(friendly(error))")
                errors.append(error)
            }
        }
        // Mọi nguồn đều không tới được là do mạng, báo đúng như vậy để app tự thử lại.
        if errors.count == notes.count, let e = errors.first, errors.allSatisfy({ $0 is URLError }) { throw e }
        throw ApiError(code: 0, detail: "Mọi nguồn tạo ảnh đều lỗi: " + notes.joined(separator: "; "))
    }

    private static func bytes(_ send: HTTPSend, _ url: String) async throws -> Data {
        let (data, code, _) = try await send(Http.request(url, headers: [:]))
        guard (200..<300).contains(code) else { throw ApiError(code: code, detail: Http.errorMessage(String(decoding: data.prefix(2000), as: UTF8.self))) }
        return data
    }

    private static func pollinations(_ send: HTTPSend, _ prompt: String, _ w: Int, _ h: Int) async throws -> Data {
        let plain = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.")
        let q = prompt.addingPercentEncoding(withAllowedCharacters: plain) ?? ""
        return try await bytes(send, "https://image.pollinations.ai/prompt/\(q)?width=\(w)&height=\(h)&nologo=true&model=flux&seed=\(Int.random(in: 0..<100_000))")
    }

    private static func horde(_ send: HTTPSend, _ prompt: String, _ w: Int, _ h: Int, _ sleep: (Double) async throws -> Void) async throws -> Data? {
        let base = "https://aihorde.net/api/v2/generate/"
        // Khóa ẩn danh mà AI Horde cho mọi người dùng.
        let headers = ["apikey": "0000000000", "Client-Agent": "glassagent-ios:1.0:unknown"]
        let sent = try await Http.json(send, Http.request(base + "async", headers: headers, body: [
            "prompt": prompt, "params": ["width": w, "height": h, "steps": 20, "n": 1] as JSONObject, "nsfw": false, "models": ["SDXL 1.0"],
        ]))
        let id = sent.str("id")
        guard !id.isEmpty else { throw ApiError(code: 0, detail: "AI Horde không nhận yêu cầu") }
        for _ in 0..<45 {
            try await sleep(2.5)
            if try await Http.json(send, Http.request(base + "check/" + id, headers: headers)).bool("done") { break }
        }
        let done = try await Http.json(send, Http.request(base + "status/" + id, headers: headers))
        let img = done.list("generations").first?.str("img") ?? ""
        if img.hasPrefix("http") { return try await bytes(send, img) }
        return Data(base64Encoded: img)
    }

    /// Gemini vẽ ảnh, có thể kèm một ảnh JPEG tham chiếu.
    static func gemini(_ send: HTTPSend, key: String, model: String, prompt: String, ratio: String, reference: Data?) async throws -> Data? {
        var parts: [JSONObject] = [["text": prompt]]
        if let reference { parts.append(["inline_data": ["mime_type": "image/jpeg", "data": reference.base64EncodedString()]]) }
        let body: JSONObject = [
            "contents": [["role": "user", "parts": parts] as JSONObject],
            "generationConfig": ["responseModalities": ["TEXT", "IMAGE"], "imageConfig": ["aspectRatio": ratio]] as JSONObject,
        ]
        let res = try await Http.json(send, Http.request("\(ChatClients.gemini)/models/\(model):generateContent", headers: ChatClients.headers("gemini", key), body: body))
        for p in (res.list("candidates").first?.obj("content") ?? [:]).list("parts") {
            if let d = (p.obj("inlineData") ?? p.obj("inline_data"))?.str("data"), !d.isEmpty { return Data(base64Encoded: d) }
        }
        return nil
    }
}

/// Trang web do AI viết trong chế độ Code Web.
public enum WebPage {
    public static let system = "Bạn là chuyên gia viết website. Trả lời bằng tiếng Việt, kèm đúng một khối mã html đầy đủ dạng ```html ... ``` "
        + "gồm HTML, CSS, JS trong một tệp duy nhất, responsive cho điện thoại, không phụ thuộc tệp ngoài. Không dùng emoji."

    /// Tách mã trang ra khỏi câu trả lời; `html` là nil nếu câu trả lời không có trang nào.
    public static func split(_ reply: String) -> (html: String?, text: String) {
        if let open = reply.range(of: "```html", options: .caseInsensitive) {
            // Trang dài bị cắt giữa chừng thì thiếu dấu đóng, vẫn lấy phần đã có.
            let close = reply.range(of: "```", range: open.upperBound..<reply.endIndex)
            let html = String(reply[open.upperBound..<(close?.lowerBound ?? reply.endIndex)]).trimmed
            let rest = (String(reply[..<open.lowerBound]) + String(reply[(close?.upperBound ?? reply.endIndex)...])).trimmed
            if !html.isEmpty { return (html, rest) }
        }
        let t = reply.trimmed, head = t.prefix(9).lowercased()
        return head == "<!doctype" || head.hasPrefix("<html") ? (t, "") : (nil, t)
    }
}
