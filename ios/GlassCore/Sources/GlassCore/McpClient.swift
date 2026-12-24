import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// Lỗi MCP kèm lời giải thích cho người dùng.
public struct McpError: LocalizedError, Equatable {
    enum Kind: Equatable {
        case plain
        /// Rớt kết nối hoặc máy chủ quên phiên. `sent`: yêu cầu có thể đã tới nơi.
        case lost(sent: Bool)
        case status(Int)
        case rpc(Int, versions: [String])
    }

    public let message: String
    let kind: Kind

    init(_ message: String, _ kind: Kind = .plain) {
        self.message = message
        self.kind = kind
    }

    public var errorDescription: String? { message }
}

/// Câu trả lời của máy chủ, phần thân tới dần từng đoạn.
public struct McpAnswer: Sendable {
    public let code: Int
    /// Tên viết thường.
    public let headers: [String: String]
    public let body: AsyncThrowingStream<Data, Error>

    public init(code: Int, headers: [String: String] = [:], body: AsyncThrowingStream<Data, Error>) {
        self.code = code
        self.headers = headers
        self.body = body
    }
}

/// Cách gửi một yêu cầu; bộ kiểm thử thay bằng bản giả.
public typealias McpSend = @Sendable (URLRequest) async throws -> McpAnswer

/// Đọc câu trả lời ngay khi từng đoạn về tới, vì máy chủ MCP có thể giữ kết nối mở sau khi đã trả lời xong.
public final class McpWire: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    public static let live: McpSend = { try await shared.open($0) }
    private static let shared = McpWire()

    private struct Job {
        var opened: CheckedContinuation<McpAnswer, Error>?
        let body: AsyncThrowingStream<Data, Error>
        let input: AsyncThrowingStream<Data, Error>.Continuation
    }

    private let lock = NSLock()
    private var jobs: [Int: Job] = [:]
    private lazy var session = URLSession(configuration: .ephemeral, delegate: self, delegateQueue: nil)

    private func job(_ task: URLSessionTask, _ change: (inout Job) -> Void = { _ in }) -> Job? {
        lock.withLock {
            guard var j = jobs[task.taskIdentifier] else { return nil }
            let before = j
            change(&j)
            jobs[task.taskIdentifier] = j
            return before
        }
    }

    private func open(_ req: URLRequest) async throws -> McpAnswer {
        let task = lock.withLock { session }.dataTask(with: req)
        let (body, input) = AsyncThrowingStream.makeStream(of: Data.self)
        input.onTermination = { _ in task.cancel() }
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { c in
                lock.withLock { jobs[task.taskIdentifier] = Job(opened: c, body: body, input: input) }
                task.resume()
            }
        } onCancel: { task.cancel() }
    }

    public func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse, completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        let http = response as? HTTPURLResponse
        var headers: [String: String] = [:]
        for (k, v) in http?.allHeaderFields ?? [:] { headers["\(k)".lowercased()] = "\(v)" }
        if let j = job(dataTask, { $0.opened = nil }) { j.opened?.resume(returning: McpAnswer(code: http?.statusCode ?? 0, headers: headers, body: j.body)) }
        completionHandler(.allow)
    }

    public func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) { job(dataTask)?.input.yield(data) }

    public func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let j = lock.withLock({ jobs.removeValue(forKey: task.taskIdentifier) }) else { return }
        j.opened?.resume(throwing: error ?? URLError(.badServerResponse))
        j.input.finish(throwing: error)
    }

    /// Mã truy cập đi kèm mỗi lượt gọi, nên chỉ theo chuyển hướng trong cùng máy chủ và vẫn là https.
    public func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        let from = task.originalRequest
        guard request.url?.scheme == "https", request.url?.host == from?.url?.host, request.httpMethod == "POST" else { return completionHandler(nil) }
        var next = request
        next.setValue(from?.value(forHTTPHeaderField: "Authorization"), forHTTPHeaderField: "Authorization")
        completionHandler(next)
    }
}

/// Nối một máy chủ MCP qua Streamable HTTP, nói được cả hai đời giao thức như backend/mcp/client.py: 2026-07-28 (không bắt tay, mỗi lượt gọi
/// tự khai phiên bản) và 2025-11-25 trở về trước (bắt tay bằng `initialize`).
actor McpClient {
    static let modernVersion = "2026-07-28", legacyVersion = "2025-11-25"
    private static let meta = "io.modelcontextprotocol", wrongVersion = -32022, maxPages = 20
    private static let modernErrors: Set = [-32020, -32021, wrongVersion]
    private static let me: JSONObject = ["name": "GlassAgent", "version": "1.4"]
    private static let timeout = 60.0

    private(set) var tools: [JSONObject] = []
    private let url: URL
    private let token: String
    private let wire: McpSend
    private var modern = false
    private var version = ""
    private var session = ""
    private var lastId = 0

    init(url: URL, token: String, send: @escaping McpSend) {
        self.url = url
        self.token = token
        wire = send
    }

    @discardableResult
    func connect() async throws -> [JSONObject] {
        if try await !discover() { try await initialize() }
        var found: [JSONObject] = [], cursor = ""
        for _ in 0..<Self.maxPages {
            let r = try await request("tools/list", cursor.isEmpty ? [:] : ["cursor": cursor])
            found += r.list("tools").filter { !$0.str("name").isEmpty && Self.headers($0["inputSchema"]) != nil }
            cursor = r.str("nextCursor")
            if cursor.isEmpty { break }
        }
        tools = found
        return found
    }

    func call(_ tool: String, _ arguments: JSONObject) async throws -> JSONObject {
        let r = try await request("tools/call", ["name": tool, "arguments": arguments])
        if r.str("resultType") == "input_required" { throw McpError("Công cụ này cần hỏi thêm thông tin theo cách GlassAgent chưa hỗ trợ.") }
        return r
    }

    /// Hỏi thử kiểu mới. False: máy chủ chỉ hiểu kiểu cũ.
    private func discover() async throws -> Bool {
        modern = true
        version = Self.modernVersion
        for _ in 0..<2 {
            var all: [String]
            do {
                all = try await request("server/discover", [:]).strings("supportedVersions")
            } catch let e as McpError {
                switch e.kind {
                case .rpc(Self.wrongVersion, let versions): all = versions
                case .rpc: return false
                case .status(let code) where code != 401 && code != 403: return false
                default: throw e
                }
            }
            if all.contains(version) { return true }
            guard let next = all.first(where: { $0 >= Self.modernVersion }) else { return false }
            version = next
        }
        return false
    }

    private func initialize() async throws {
        modern = false
        version = ""
        do {
            let r = try await request("initialize", ["protocolVersion": Self.legacyVersion, "capabilities": JSONObject(), "clientInfo": Self.me])
            version = r.str("protocolVersion", Self.legacyVersion)
        } catch let e as McpError {
            if case .status(let code) = e.kind, [400, 404, 405].contains(code) { throw McpError("Địa chỉ này không phải máy chủ MCP.") }
            throw e
        }
        await notify(["jsonrpc": "2.0", "method": "notifications/initialized"])
    }

    private func request(_ method: String, _ given: JSONObject) async throws -> JSONObject {
        lastId += 1
        let id = lastId
        var params = given, head: [String: String] = [:]
        if modern {
            params["_meta"] = ["\(Self.meta)/protocolVersion": version, "\(Self.meta)/clientInfo": Self.me, "\(Self.meta)/clientCapabilities": JSONObject()] as JSONObject
            head["Mcp-Method"] = method
            if method == "tools/call" {
                let name = params.str("name")
                head["Mcp-Name"] = Self.headerValue(name)
                for (h, path) in Self.headers(tools.first { $0.str("name") == name }?["inputSchema"]) ?? [:] {
                    let value = path.reduce(params["arguments"]) { ($0 as? JSONObject)?[$1] }
                    if let value, !(value is NSNull) { head["Mcp-Param-\(h)"] = Self.headerValue(Json.text(value)) }
                }
            }
        }
        let got = try await post(["jsonrpc": "2.0", "id": id, "method": method, "params": params], id, head)
        if let e = got.obj("error") { throw Self.rpc(e) }
        return got.obj("result") ?? [:]
    }

    private static func rpc(_ e: JSONObject) -> McpError {
        let m = e.str("message")
        return McpError(m.isEmpty ? "Máy chủ MCP báo lỗi." : m, .rpc(e.int("code"), versions: e.obj("data")?.strings("supported") ?? []))
    }

    private func send(_ msg: JSONObject, _ head: [String: String] = [:]) async throws -> McpAnswer {
        var r = URLRequest(url: url, timeoutInterval: Self.timeout)
        r.httpMethod = "POST"
        r.httpBody = Json.data(msg)
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.setValue("application/json, text/event-stream", forHTTPHeaderField: "Accept")
        if !token.isEmpty { r.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if !version.isEmpty { r.setValue(version, forHTTPHeaderField: "MCP-Protocol-Version") }
        if !session.isEmpty { r.setValue(session, forHTTPHeaderField: "Mcp-Session-Id") }
        head.forEach { r.setValue($1, forHTTPHeaderField: $0) }
        return try await wire(r)
    }

    private func notify(_ msg: JSONObject) async { _ = try? await send(msg) }

    private func post(_ msg: JSONObject, _ id: Int, _ head: [String: String]) async throws -> JSONObject {
        do {
            let r = try await send(msg, head)
            if r.code >= 300 {
                let error = Json.object(try await Self.whole(r.body))?.obj("error")
                if let error, Self.modernErrors.contains(error.int("code")) { throw Self.rpc(error) }
                if r.code == 404, !session.isEmpty { throw McpError("Máy chủ MCP đã quên phiên này.", .lost(sent: false)) }
                throw McpError([401, 403].contains(r.code) ? "Máy chủ MCP từ chối mã truy cập. Hãy kiểm tra lại mã." : "Máy chủ MCP báo lỗi \(r.code).", .status(r.code))
            }
            if let s = r.headers["mcp-session-id"] { session = s }
            if r.headers["content-type"]?.contains("text/event-stream") == true { return try await fromStream(r.body, id) }
            guard let o = Json.object(try await Self.whole(r.body)) else { throw McpError("Địa chỉ này không phải máy chủ MCP.") }
            return o
        } catch let e as URLError {
            switch e.code {
            case .cancelled: throw CancellationError()
            case .timedOut: throw McpError("Máy chủ MCP không trả lời.")
            case .cannotConnectToHost, .cannotFindHost, .dnsLookupFailed, .notConnectedToInternet, .secureConnectionFailed:
                throw McpError("Không nối được tới máy chủ MCP. Hãy kiểm tra địa chỉ và mạng.", .lost(sent: false))
            default: throw McpError("Đường truyền tới máy chủ MCP bị ngắt giữa chừng.", .lost(sent: true))
            }
        }
    }

    private static func whole(_ body: AsyncThrowingStream<Data, Error>) async throws -> Data {
        var all = Data()
        for try await d in body { all += d }
        try Task.checkCancellation()
        return all
    }

    /// Đọc luồng SSE tới khi gặp câu trả lời của yêu cầu `id`.
    private func fromStream(_ body: AsyncThrowingStream<Data, Error>, _ id: Int) async throws -> JSONObject {
        var rest = Data(), data: [String] = []
        for try await chunk in body {
            rest += chunk
            while let end = rest.firstIndex(of: 0x0A) {
                var line = String(decoding: rest[rest.startIndex..<end], as: UTF8.self)
                rest = Data(rest[rest.index(after: end)...])
                if line.last == "\r" { line.removeLast() }
                if line.hasPrefix("data:") { data.append(String(line.dropFirst(line.hasPrefix("data: ") ? 6 : 5))) }
                guard line.isEmpty, !data.isEmpty else { continue }
                let got = Json.object(data.joined(separator: "\n"))
                data = []
                guard let got else { continue }
                if got["method"] != nil {
                    if let q = got["id"] { await notify(Self.answer(got.str("method"), q)) } // máy chủ đời cũ hỏi ngược lại
                } else if got["id"].map(Json.text) == "\(id)" { return got }
            }
        }
        try Task.checkCancellation()
        throw McpError("Máy chủ MCP ngắt giữa chừng, chưa trả kết quả.", .lost(sent: true))
    }

    private static func answer(_ method: String, _ id: Any) -> JSONObject {
        method == "ping" ? ["jsonrpc": "2.0", "id": id, "result": JSONObject()]
            : ["jsonrpc": "2.0", "id": id, "error": ["code": -32601, "message": "Not supported"] as JSONObject]
    }

    static func headerValue(_ text: String) -> String {
        let plain = text.unicodeScalars.allSatisfy { $0.value == 9 || (0x20...0x7E).contains($0.value) }
        if plain, text == text.trimmed, !(text.hasPrefix("=?base64?") && text.hasSuffix("?=")) { return text }
        return "=?base64?" + Data(text.utf8).base64EncodedString() + "?="
    }

    /// Tham số mà máy chủ muốn nhắc lại ở phần đầu yêu cầu: tên và đường tới tham số. Khai báo sai thì nil, bỏ công cụ đó.
    static func headers(_ schema: Any?) -> [String: [String]]? {
        var found: [String: [String]] = [:]
        func walk(_ node: Any?, _ path: [String], _ reachable: Bool) -> Bool {
            if let list = node as? [Any] { return list.allSatisfy { walk($0, path, false) } }
            guard let node = node as? JSONObject else { return true }
            if let given = node["x-mcp-header"] {
                guard reachable, !path.isEmpty, let name = given as? String, name.range(of: "^[!#$%&'*+.^_`|~0-9A-Za-z-]+$", options: .regularExpression) != nil,
                      ["string", "integer", "boolean"].contains(node.str("type")), !found.keys.contains(where: { $0.lowercased() == name.lowercased() }) else { return false }
                found[name] = path
            }
            return node.allSatisfy { key, inner in
                if key == "properties", let props = inner as? JSONObject { return props.allSatisfy { walk($0.value, path + [$0.key], reachable) } }
                return ["default", "enum", "const", "examples", "x-mcp-header"].contains(key) || walk(inner, path, false)
            }
        }
        return walk(schema, [], true) ? found : nil
    }
}
