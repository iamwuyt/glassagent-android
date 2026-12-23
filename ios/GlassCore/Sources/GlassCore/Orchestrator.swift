import Foundation

/// Một nhánh việc giao cho Sub-Agent.
public struct SubTask: Identifiable, Equatable, Sendable {
    public enum State: Equatable, Sendable { case running, done, failed(String) }
    public let id: Int
    public let title: String
    public let task: String
    public var state = State.running
    /// Key đã làm, ví dụ "Groq · openai/gpt-oss-120b".
    public var by = ""
}

/// Key Điều phối chia việc, tối đa 5 Sub-Agent làm song song, rồi Điều phối gộp kết quả.
/// Việc không cần chia thì Điều phối trả lời luôn, không gọi Sub-Agent.
public struct Orchestrator: Sendable {
    public static let maxBranches = KeyConfig.slotCount
    let gateway: LlmGateway

    public init(gateway: LlmGateway) { self.gateway = gateway }

    static let planner = ContextPacker.lumiCore + """


    NHIỆM VỤ: bạn là Điều phối của GlassAgent. Đọc yêu cầu mới nhất và quyết định có nên chia thành các phần độc lập để nhiều trợ lý làm song song không.
    Chỉ chia khi có từ 2 đến 5 phần thật sự độc lập và chia ra giúp kết quả tốt hơn. Câu hỏi thường, trò chuyện, việc tuần tự thì không chia.
    Trả về DUY NHẤT một đối tượng JSON:
    - Không chia: {"parts":[]}
    - Chia: {"parts":[{"title":"tên ngắn dưới 6 từ","task":"yêu cầu đầy đủ, tự hiểu được mà không cần đọc phần khác"}]}
    """ + ContextPacker.jsonGuard
    static let answerer = ContextPacker.lumiCore + ContextPacker.textGuard
    /// Tổng số token dành cho kết quả các phần khi gộp, để cả lượt gộp vẫn nằm trong 8.000.
    static let reportTokens = 3600

    public static func parsePlan(_ text: String) -> [SubTask] {
        let parts = (Json.embedded(in: text) ?? [:]).list("parts").filter { !$0.str("task").trimmed.isEmpty }
        guard parts.count >= 2 else { return [] }
        return parts.prefix(maxBranches).enumerated().map { i, p in
            let title = p.str("title").trimmed
            return SubTask(id: i, title: title.isEmpty ? "Phần \(i + 1)" : title, task: p.str("task").trimmed)
        }
    }

    public func run(
        preferred: String, turns: [ChatTurn], web: Bool = false, think: Bool = false,
        progress: @escaping @Sendable ([SubTask]) -> Void
    ) async throws -> Reply {
        let plan = try await gateway.complete(preferred: preferred, ChatRequest(turns: turns, system: Self.planner, json: true, fit: true))
        var tasks = Self.parsePlan(plan.text)
        guard !tasks.isEmpty else {
            return try await gateway.complete(preferred: preferred, ChatRequest(turns: turns, system: Self.answerer, web: web, think: think, fit: true))
        }
        progress(tasks)
        var results = [String](repeating: "", count: tasks.count)
        var errors: [Error] = []
        await withTaskGroup(of: (Int, Result<Reply, Error>).self) { group in
            for t in tasks {
                group.addTask {
                    do {
                        let request = ChatRequest(turns: [ChatTurn(.user, t.task)], system: Self.answerer, web: web, think: think, fit: true)
                        return (t.id, .success(try await gateway.complete(preferred: preferred, request, branch: t.id)))
                    } catch {
                        return (t.id, .failure(error))
                    }
                }
            }
            for await (i, r) in group {
                switch r {
                case .success(let reply):
                    results[i] = reply.text
                    tasks[i].state = .done
                    tasks[i].by = Providers.label(reply.provider) + " · " + reply.model
                case .failure(let e):
                    errors.append(e)
                    tasks[i].state = .failed(friendly(e))
                }
                progress(tasks)
            }
        }
        try Task.checkCancellation()
        guard results.contains(where: { !$0.isEmpty }) else {
            if errors.contains(where: { $0 is NoKeyError }) { throw NoKeyError() }
            throw AllKeysFailedError(
                reasons: ["Mọi Sub-Agent đều lỗi. " + friendly(errors[0])],
                causes: errors.flatMap { e in (e as? AllKeysFailedError)?.causes ?? [.init(provider: "", error: e)] }
            )
        }
        func report(_ limit: Int? = nil) -> String {
            tasks.map { t in
                let text = results[t.id].isEmpty ? "(Phần này bị lỗi, chưa có kết quả.)" : results[t.id]
                return "## \(t.title)\n" + (limit.map { TokenBudget.cut(text, $0) } ?? text)
            }.joined(separator: "\n\n")
        }
        let merge = "Kết quả từ các trợ lý phụ:\n\n\(report(Self.reportTokens / tasks.count))\n\nHãy gộp thành một câu trả lời hoàn chỉnh cho yêu cầu ở trên. Bỏ phần trùng, nói rõ phần nào bị lỗi nếu có."
        do {
            return try await gateway.complete(preferred: preferred, ChatRequest(turns: turns + [ChatTurn(.user, merge)], system: Self.answerer, think: think, fit: true))
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            // Gộp lỗi thì vẫn đưa kết quả từng phần, không bỏ công đã làm.
            return Reply(text: report())
        }
    }
}
