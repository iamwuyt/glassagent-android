import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

public struct ApiError: Error, Equatable {
    public let code: Int
    public let detail: String
    /// Số giây hãng yêu cầu chờ; nil nếu không có.
    public var retryAfter: Double?
    /// Nội dung lỗi gần như nguyên vẹn: Gemini ghi loại hạn mức và số giây phải chờ ở phần cuối.
    public let body: String

    public init(code: Int, detail: String, retryAfter: Double? = nil, body: String? = nil) {
        self.code = code
        self.detail = detail
        self.retryAfter = retryAfter
        self.body = body ?? detail
    }

    private func has(_ s: String) -> Bool { detail.range(of: s, options: .caseInsensitive) != nil }

    var badKeyText: Bool { has("api key") && (has("not valid") || has("invalid")) }

    /// Key sai, bị thu hồi hoặc không có quyền.
    public var isAuth: Bool { badKeyText || code == 401 || (code == 403 && !has("region") && !has("location")) }

    /// Hết hạn mức tạm thời hoặc hết tiền.
    public var isQuota: Bool { code == 429 || code == 402 || has("quota") || has("rate limit") || has("resource_exhausted") }

    public var isBusy: Bool { [500, 502, 503, 504, 529].contains(code) || has("overloaded") }

    /// Model không nhận chế độ JSON, hoặc Groq báo câu trả lời không phải JSON (json_validate_failed).
    var isJsonModeRejected: Bool {
        (code == 400 || code == 422) && !isAuth && (has("json") || has("response_format") || has("mime"))
    }

    /// Model đã bị hãng khai tử hoặc gõ sai tên.
    public var isModelMissing: Bool {
        if code == 404 { return true }
        guard code == 400 else { return false }
        return has("decommission") || has("model_not_found") || has("not exist")
            || (has("model") && (has("not found") || has("not supported") || has("invalid") || has("no longer")))
    }
}

public struct NoKeyError: Error { public init() {} }

/// Mọi key đều lỗi: gom lý do từng key để người dùng biết sửa chỗ nào.
public struct AllKeysFailedError: Error {
    public struct Cause: Sendable {
        public let provider: String
        public let error: Error
        public init(provider: String, error: Error) {
            self.provider = provider
            self.error = error
        }
    }

    public let reasons: [String]
    /// Lỗi gốc của từng lần thử.
    public let causes: [Cause]

    public init(reasons: [String], causes: [Cause] = []) {
        self.reasons = reasons
        self.causes = causes
    }
}

/// Câu báo lỗi dễ hiểu cho người dùng.
public func friendly(_ error: Error) -> String {
    if error is NoKeyError { return "Chưa có API Key. Mở Cài đặt, mục API Key để thêm." }
    if let e = error as? AllKeysFailedError { return "Không gọi được AI:\n" + e.reasons.joined(separator: "\n") }
    if let e = error as? ApiError {
        if e.badKeyText { return "Key sai hoặc không hợp lệ (HTTP \(e.code)). Kiểm tra đã dán đúng key của hãng này chưa." }
        if e.isAuth { return "Key sai, hết hạn hoặc bị thu hồi (HTTP \(e.code)). Tạo key mới rồi dán lại." }
        switch e.code {
        case 403: return "Hãng chặn truy cập từ khu vực này (HTTP 403)."
        case 402: return "Tài khoản hết tiền hoặc chưa nạp (HTTP 402)."
        case 429: return "Hết hạn mức gọi (HTTP 429). Đợi 1 phút hoặc thêm key khác."
        default: break
        }
        if e.isModelMissing { return "Model không còn được hỗ trợ (HTTP \(e.code)). Chọn model khác trong Cài đặt." }
        if e.code >= 500 { return "Máy chủ của hãng đang lỗi (HTTP \(e.code)). Thử lại sau." }
        return e.code > 0 ? "HTTP \(e.code): \(e.detail)" : e.detail
    }
    if let e = error as? URLError {
        switch e.code {
        case .notConnectedToInternet, .cannotFindHost, .dnsLookupFailed: return "Không có mạng hoặc không tìm thấy máy chủ."
        case .timedOut: return "Quá thời gian chờ phản hồi."
        case .networkConnectionLost: return "Mất mạng giữa chừng."
        case .cannotConnectToHost: return "Không kết nối được máy chủ."
        default: break
        }
    }
    return String(error.localizedDescription.prefix(200))
}

/// Cách gửi một yêu cầu HTTP; bộ kiểm thử thay bằng bản giả.
public typealias HTTPSend = @Sendable (URLRequest) async throws -> (Data, Int, [String: String])

public enum Http {
    public static let live: HTTPSend = { req in
        let (data, res) = try await URLSession.shared.data(for: req)
        let http = res as? HTTPURLResponse
        var headers: [String: String] = [:]
        for (k, v) in http?.allHeaderFields ?? [:] { headers["\(k)".lowercased()] = "\(v)" }
        return (data, http?.statusCode ?? 0, headers)
    }

    public static func request(_ url: String, headers: [String: String], body: JSONObject? = nil) throws -> URLRequest {
        guard let u = URL(string: url) else { throw ApiError(code: 0, detail: "Địa chỉ không hợp lệ") }
        var r = URLRequest(url: u, timeoutInterval: 120)
        headers.forEach { r.setValue($1, forHTTPHeaderField: $0) }
        if let body {
            r.httpMethod = "POST"
            r.setValue("application/json", forHTTPHeaderField: "Content-Type")
            r.httpBody = Json.data(body)
        }
        return r
    }

    public static func json(_ send: HTTPSend, _ req: URLRequest) async throws -> JSONObject {
        let (data, code, headers) = try await send(req)
        guard (200..<300).contains(code) else {
            let raw = String(decoding: data, as: UTF8.self)
            throw ApiError(code: code, detail: errorMessage(raw), retryAfter: retryAfter(header: headers["retry-after"], body: raw), body: String(raw.prefix(8000)))
        }
        guard let o = Json.object(data) else { throw ApiError(code: code, detail: "Phản hồi không phải JSON") }
        return o
    }

    static func errorMessage(_ raw: String) -> String {
        let e = Json.object(raw)?["error"]
        let text = (e as? JSONObject)?.str("message", raw) ?? (e as? String) ?? raw
        return String(text.prefix(300))
    }

    public static func retryAfter(header: String?, body: String) -> Double? {
        if let h = header.flatMap({ Double($0.trimmed) }) { return h }
        // Groq ghi thời gian chờ dài theo dạng "2h14m8.5s".
        if let r = body.range(of: #"try again in (\d+h)?(\d+m(?!s))?([0-9.]+s)?"#, options: [.regularExpression, .caseInsensitive]) {
            var total = 0.0, digits = "", long = false
            for ch in body[r].lowercased().dropFirst("try again in ".count) {
                switch ch {
                case "h": total += (Double(digits) ?? 0) * 3600; digits = ""; long = true
                case "m": total += (Double(digits) ?? 0) * 60; digits = ""; long = true
                case "s": total += Double(digits) ?? 0; digits = ""
                default: digits.append(ch)
                }
            }
            if long { return total }
        }
        let patterns = [#"try again in ([0-9.]+)\s*(ms|s)"#, #""retryDelay"\s*:\s*"([0-9.]+)(s)""#, #"retry after ([0-9.]+)\s*(ms|s)?"#]
        let ns = body as NSString
        for p in patterns {
            guard let re = try? NSRegularExpression(pattern: p, options: .caseInsensitive),
                  let m = re.firstMatch(in: body, range: NSRange(location: 0, length: ns.length)),
                  let v = Double(ns.substring(with: m.range(at: 1))) else { continue }
            let unit = m.range(at: 2).location == NSNotFound ? "s" : ns.substring(with: m.range(at: 2)).lowercased()
            return unit == "ms" ? v / 1000 : v
        }
        return nil
    }
}
