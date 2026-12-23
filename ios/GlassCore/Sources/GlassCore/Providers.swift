import Foundation

public struct ModelInfo: Equatable, Sendable, Identifiable {
    public let id: String
    public let free: Bool
}

/// Danh sách hãng và model. Cùng quy tắc với ai/ProviderRouter.kt bên Android.
public enum Providers {
    public static let all = ["gemini", "deepseek", "anthropic", "groq"]
    /// Hãng đọc được ảnh.
    public static let vision: Set<String> = ["gemini", "anthropic"]

    public static func label(_ p: String) -> String {
        ["gemini": "Gemini", "deepseek": "DeepSeek", "anthropic": "Claude", "groq": "Groq"][p] ?? p
    }

    public static func keyPage(_ p: String) -> String {
        [
            "gemini": "https://aistudio.google.com/apikey",
            "deepseek": "https://platform.deepseek.com/api_keys",
            "anthropic": "https://platform.claude.com/settings/keys",
            "groq": "https://console.groq.com/keys",
        ][p] ?? ""
    }

    /// Model bị hãng khai tử sẽ tự được thay bằng danh sách thật của key (xem LiveModels).
    public static func models(_ p: String) -> [ModelInfo] {
        func m(_ id: String, _ free: Bool) -> ModelInfo { ModelInfo(id: id, free: free) }
        switch p {
        case "gemini":
            return [m("gemini-4-hydrogen", true), m("gemini-helium", true), m("gemini-4-neon", false), m("gemini-3.8-flash", true), m("gemini-3.1-flash-lite", true)]
        case "deepseek": return [m("deepseek-flash", false), m("deepseek-v4-pro", false)]
        case "anthropic": return [m("claude-sonnet-5-6", false), m("claude-haiku-5-5", false), m("claude-opus-5-6", false)]
        case "groq": return [m("openai/gpt-oss-120b", true), m("openai/gpt-oss-20b", true), m("qwen/qwen3.8-27b", true)]
        default: return []
        }
    }

    /// Model lạ (hãng vừa thêm) thì coi như có phí để không báo nhầm.
    public static func isFree(_ model: String) -> Bool { all.contains { models($0).contains { $0.id == model && $0.free } } }

    public static func providerOf(_ model: String) -> String? {
        let m = model.trimmed
        if let p = all.first(where: { models($0).contains { $0.id == m } }) { return p }
        if m.hasPrefix("gemini") || m.hasPrefix("gemma") { return "gemini" }
        if m.hasPrefix("deepseek") { return "deepseek" }
        if m.hasPrefix("claude") { return "anthropic" }
        if m.contains("/") || m.hasPrefix("llama") || m.hasPrefix("qwen") { return "groq" }
        return nil
    }

    /// Đoán hãng từ tiền tố key, để báo khi dán nhầm ô.
    public static func guess(key: String) -> String? {
        if key.hasPrefix("AIza") { return "gemini" }
        if key.hasPrefix("sk-ant-") { return "anthropic" }
        if key.hasPrefix("gsk_") { return "groq" }
        if key.hasPrefix("sk-"), !key.hasPrefix("sk-proj-"), (30...40).contains(key.count) { return "deepseek" }
        return nil
    }

    /// Bỏ khoảng trắng, xuống dòng, "Bearer " và ký tự vô hình dính theo khi dán.
    public static func clean(key raw: String) -> String {
        var s = String(raw.unicodeScalars.filter { $0.value > 32 && $0.value < 127 || $0 == " " }).trimmed
        if s.lowercased().hasPrefix("bearer ") { s = String(s.dropFirst(7)) }
        return s.replacingOccurrences(of: " ", with: "")
    }
}
