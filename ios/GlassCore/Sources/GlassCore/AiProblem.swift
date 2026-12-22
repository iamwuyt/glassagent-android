import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// Lỗi nguồn AI nói theo cách người dùng xử lý được; cùng cách phân loại với AiProblem.kt của Android và ai_problems.py của PC.
public struct AiProblem: Equatable, Sendable {
    public enum Kind: Sendable, CaseIterable { case quota, auth, busy, network, other, noKey }

    public let kind: Kind
    public let title: String
    public let body: String
    /// Hãng nên thay key; rỗng khi không phải lỗi của một hãng.
    public var provider = ""
    /// Lúc có lượt mới, theo lời hãng.
    public var retryAt: Date?

    /// Chờ bao nhiêu giây trước mỗi lần tự thử lại khi mất mạng.
    public static let networkRetry: [Double] = [5, 15, 30]

    private static func classify(_ e: Error) -> Kind {
        if let e = e as? ApiError { return e.isAuth ? .auth : e.isQuota ? .quota : e.isBusy ? .busy : .other }
        return e is URLError ? .network : .other
    }

    private static func short(_ k: Kind) -> String {
        switch k {
        case .quota: return "hết lượt"
        case .auth: return "sai key"
        case .busy: return "đang bận"
        case .network: return "không kết nối được"
        case .other, .noKey: return "bị lỗi"
        }
    }

    public static func of(_ error: Error, now: Date = Date()) -> AiProblem {
        if error is NoKeyError {
            return AiProblem(kind: .noKey, title: "Chưa có key AI nào", body: "Dán một key vào ô bên dưới để bắt đầu. Groq và Gemini có gói miễn phí.", provider: "groq")
        }
        var causes = (error as? AllKeysFailedError)?.causes ?? []
        if causes.isEmpty { causes = [.init(provider: "", error: error)] }
        // Nhiều nguồn cùng lỗi thì nói về lỗi người dùng xử lý được dễ nhất.
        let kinds = causes.map { classify($0.error) }
        let kind = Kind.allCases.first(where: kinds.contains) ?? .other
        let same = zip(causes, kinds).filter { $0.1 == kind }.map(\.0)
        var names: [String] = [], others = ""
        for c in same where !c.provider.isEmpty && !names.contains(c.provider) { names.append(c.provider) }
        for (c, k) in zip(causes, kinds) where k != kind && !c.provider.isEmpty {
            let note = " \(Providers.label(c.provider)) \(short(k))."
            if !others.contains(note) { others += note }
        }
        let who = names.count == 1 ? Providers.label(names[0]) : nil
        let first = names.first ?? ""
        switch kind {
        case .quota:
            let wait = same.compactMap { ($0.error as? ApiError)?.retryAfter }.min()
            return AiProblem(
                kind: kind, title: who.map { "\($0) đã hết lượt dùng" } ?? "Các nguồn AI đều đã hết lượt",
                body: "Lumi giữ nguyên cuộc trò chuyện. Bạn có thể thêm một key khác hoặc chờ có lượt mới." + others,
                provider: first, retryAt: wait.map { now.addingTimeInterval($0) }
            )
        case .auth:
            return AiProblem(
                kind: kind, title: who.map { "Key \($0) không dùng được" } ?? "Các key đều không dùng được",
                body: "Key có thể đã hết hạn, bị thu hồi hoặc dán thiếu ký tự. Dán key mới rồi kiểm tra." + others, provider: first
            )
        case .busy:
            return AiProblem(kind: kind, title: "\(who ?? "Các nguồn AI") đang quá tải", body: "Máy chủ của hãng đang bận, thường chỉ vài phút là hết." + others, provider: first)
        case .network:
            return AiProblem(kind: kind, title: "Mất kết nối tới máy chủ AI", body: "Lumi giữ nguyên yêu cầu và tự thử lại. Bạn nên kiểm tra Wi-Fi hoặc dữ liệu di động.")
        case .other, .noKey:
            return AiProblem(kind: .other, title: "Lumi chưa trả lời được", body: friendly(same[0].error), provider: first)
        }
    }
}
