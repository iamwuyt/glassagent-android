import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// Không gửi được, kèm lời giải thích cho người dùng.
public struct BugError: Error, Equatable {
    public let text: String
    /// Lỗi mạng: giữ lại, lát nữa tự gửi.
    public var offline = false

    public init(_ text: String, offline: Bool = false) {
        self.text = text
        self.offline = offline
    }
}

/// Mã truy cập và kho góp ý của người dùng, nằm trong Keychain.
public struct BugAccount: Codable, Equatable, Sendable {
    public let token: String
    public let repo: String

    public init(token: String, repo: String) {
        self.token = token
        self.repo = repo
    }

    /// Đọc phần `bugReport` trong gói đồng bộ key; nil nếu thiếu hoặc không hợp lệ.
    public init?(shared: JSONObject?) {
        guard let o = shared else { return nil }
        let token = o.str("token"), repo = o.str("repo")
        guard (20...512).contains(token.unicodeScalars.count), Self.clean(token), repo.range(of: #"^[\w.-]+/[\w.-]+$"#, options: .regularExpression) != nil else { return nil }
        self.init(token: token, repo: repo)
    }

    public var shared: JSONObject { ["token": token, "repo": repo] }

    static func clean(_ token: String) -> Bool { token.unicodeScalars.allSatisfy { (0x21...0x7E).contains($0.value) } }
}

/// Một báo lỗi. Ba app viết cùng một mẫu (lumi-doi-chieu/bug_pages.json).
public struct BugReport: Codable, Equatable, Sendable {
    public static let repo = "glassagent-gop-y"
    public static let maxImages = 6
    public static let maxText = 8000
    static let maxLog = 20_000

    public var id = ""
    public var kind = "bug"
    public let title: String
    public let text: String
    public var images: [String] = []
    public var app = "iPhone"
    public let version: String
    public let device: String
    public let at: String
    public var log = ""
    public var error = ""

    public init(idea: Bool, text: String, version: String, device: String, log: String = "", now: Date = Date()) {
        let words = text.trimmed
        id = VoiceRouter.formatter(.current, "yyyyMMdd-HHmmss").string(from: now) + String(format: "-ios-%04x", UInt32.random(in: 0...0xFFFF))
        kind = idea ? "idea" : "bug"
        title = Self.title(words)
        self.text = String(String.UnicodeScalarView(words.unicodeScalars.prefix(Self.maxText)))
        self.version = version
        self.device = device
        at = VoiceRouter.formatter(.current, "yyyy-MM-dd HH:mm:ss Z").string(from: now)
        self.log = String(log.suffix(Self.maxLog))
    }

    public static func title(_ text: String) -> String {
        let line = text.components(separatedBy: .whitespacesAndNewlines).filter { !$0.isEmpty }.joined(separator: " ")
        return String(String.UnicodeScalarView(line.unicodeScalars.prefix(70)))
    }

    var heading: String { (kind == "idea" ? "Góp ý" : "Lỗi") + ": " + title }

    /// Nội dung bao-loi.md.
    var page: String {
        var lines = ["# \(heading)", "", "- Ứng dụng: \(app)", "- Phiên bản: \(version)", "- Máy: \(device)", "- Lúc gửi: \(at)", "", "## Mô tả", "", text]
        if !images.isEmpty { lines += ["", "## Ảnh", ""] + images.map { "![\($0)](\($0))" } }
        if !log.isEmpty { lines += ["", "## Nhật ký lượt chạy", "", "```", log.replacingOccurrences(of: "```", with: "'''"), "```"] }
        return lines.joined(separator: "\n") + "\n"
    }
}

/// Kho góp ý trên GitHub, cùng cách ghi với PC (backend/bug_report.py) và Android (BugHub.kt).
struct BugHub: Sendable {
    let token: String
    var api = "https://api.github.com"
    let send: HTTPSend

    private static let noWrite = "Mã truy cập chưa có quyền ghi. Khi tạo mã, chọn Contents: Read and write."
    private static let odd = BugError("GitHub trả lời lạ. Mình giữ lại và tự gửi sau ít phút.", offline: true)
    private static let readme = "# Góp ý và báo lỗi GlassAgent\n\nMỗi báo lỗi nằm ở một nhánh riêng tên `loi/<mã>`, trong thư mục `bao-loi/<mã>/`: tệp `bao-loi.md` và các ảnh.\n"
        + "Nhánh nào đã sửa xong thì xóa đi.\n"

    /// nil khi GitHub trả một mã nằm trong `allow`.
    @discardableResult
    private func call(_ method: String, _ path: String, _ body: JSONObject? = nil, allow: Set<Int> = []) async throws -> JSONObject? {
        var req = try Http.request(api + path, headers: [
            "Authorization": "Bearer \(token)", "Accept": "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28", "User-Agent": "GlassAgent",
        ], body: body)
        req.httpMethod = method
        // Kho đổi sang công khai phải thấy ngay, không dùng câu trả lời cũ.
        req.cachePolicy = .reloadIgnoringLocalCacheData
        let (data, code, headers): (Data, Int, [String: String])
        do { (data, code, headers) = try await send(req) } catch {
            throw BugError("Chưa ra được GitHub. Mình giữ lại và tự gửi khi có mạng.", offline: true)
        }
        if (200..<300).contains(code) { return Json.object(data) ?? [:] }
        if allow.contains(code) { return nil }
        if code >= 500 || code == 429 || code == 403 && headers["x-ratelimit-remaining"] == "0" {
            throw BugError("GitHub đang bận. Mình giữ lại và tự gửi sau ít phút.", offline: true)
        }
        switch code {
        case 401: throw BugError("Mã truy cập GitHub sai hoặc đã hết hạn. Bạn tạo mã mới rồi dán lại nhé.")
        case 403: throw BugError(Self.noWrite)
        case 404: throw BugError("Không thấy kho góp ý. Kiểm tra tên kho và mã truy cập có được chọn đúng kho đó không.")
        default: throw BugError("GitHub từ chối (mã \(code)).")
        }
    }

    private func need(_ o: JSONObject?, _ key: String) throws -> String {
        guard let s = o?.str(key), !s.isEmpty else { throw Self.odd }
        return s
    }

    /// Tìm kho, chắc chắn kho riêng tư và ghi được. Kho còn trống thì viết tệp giới thiệu để có nhánh chính.
    func check(_ name: String) async throws -> (repo: String, main: String) {
        let full = name.contains("/") ? name : try need(await call("GET", "/user"), "login") + "/" + name
        let info = try await call("GET", "/repos/\(full)") ?? [:]
        guard info.bool("private") else { throw BugError("Kho này đang công khai, ai cũng xem được ảnh bạn gửi. Hãy đổi kho sang Private rồi thử lại.") }
        guard info.obj("permissions")?.bool("push", true) != false else { throw BugError(Self.noWrite) }
        let repo = try need(info, "full_name"), branch = info.str("default_branch")
        let main = branch.isEmpty ? "main" : branch
        if try await call("GET", "/repos/\(repo)/git/ref/heads/\(main)", allow: [404, 409]) == nil {
            try await call("PUT", "/repos/\(repo)/contents/README.md", ["message": "Tạo kho góp ý", "content": Data(Self.readme.utf8).base64EncodedString()])
        }
        return (repo, main)
    }

    /// Một nhánh mới, một commit, đủ tệp. Gửi lại cùng mã thì không tạo thêm. Trả về địa chỉ xem.
    func push(_ name: String, key: String, title: String, files: [(String, Data)]) async throws -> String {
        let (repo, main) = try await check(name)
        let root = "/repos/\(repo)/git"
        let url = "https://github.com/\(repo)/tree/loi/\(key)/bao-loi/\(key)"
        if try await call("GET", "\(root)/ref/heads/loi/\(key)", allow: [404]) != nil { return url }
        let parent = try need(await call("GET", "\(root)/ref/heads/\(main)")?.obj("object"), "sha")
        let base = try need(await call("GET", "\(root)/commits/\(parent)")?.obj("tree"), "sha")
        var tree: [JSONObject] = []
        for (file, data) in files {
            let blob = try need(await call("POST", "\(root)/blobs", ["content": data.base64EncodedString(), "encoding": "base64"]), "sha")
            tree.append(["path": "bao-loi/\(key)/\(file)", "mode": "100644", "type": "blob", "sha": blob])
        }
        let made = try need(await call("POST", "\(root)/trees", ["base_tree": base, "tree": tree]), "sha")
        let commit = try need(await call("POST", "\(root)/commits", ["message": title, "tree": made, "parents": [parent]]), "sha")
        try await call("POST", "\(root)/refs", ["ref": "refs/heads/loi/\(key)", "sha": commit], allow: [422])
        return url
    }
}

/// Báo lỗi và góp ý: mỗi lần gửi là một nhánh riêng trong một kho GitHub riêng tư, để Claude đọc khi người dùng yêu cầu.
/// Báo lỗi được cất trên máy trước rồi mới gửi, nên mất mạng hay tắt app giữa chừng cũng không mất.
public actor BugBox {
    public struct Sent: Codable, Equatable, Identifiable, Sendable {
        public let id, title, url: String

        public init(id: String, title: String, url: String) {
            self.id = id
            self.title = title
            self.url = url
        }
    }

    public struct State: Equatable, Sendable {
        public var repo = ""
        public var waiting: [BugReport] = []
        public var sent: [Sent] = []
        public init() {}
    }

    private static let maxWaiting = 30
    private static let keepSent = 20
    private static let file = "bao-loi.json"

    private let root: URL
    private let api: String
    private let send: HTTPSend
    private let files = FileManager.default
    private var account: BugAccount?
    /// Lượt gửi đang chạy; mỗi lúc chỉ có một để không gửi trùng.
    private var sending: Task<Bool, Never>?

    public init(root: URL, account: BugAccount?, api: String = "https://api.github.com", send: @escaping HTTPSend = Http.live) {
        self.root = root
        self.account = account
        self.api = api
        self.send = send
    }

    // MARK: Kho

    /// Kiểm tra mã và kho. Trả về tài khoản để app cất vào Keychain.
    public func connect(token: String, repo: String) async throws -> BugAccount {
        let clean = token.filter { !$0.isWhitespace }
        guard clean.unicodeScalars.count >= 20, BugAccount.clean(clean) else { throw BugError("Mã truy cập GitHub chưa đúng. Mã thường bắt đầu bằng github_pat_.") }
        var name = repo.trimmed.replacingOccurrences(of: #"^https?://github\.com/|\.git$|/$"#, with: "", options: .regularExpression)
        if name.isEmpty { name = BugReport.repo }
        guard name.range(of: #"^[\w.-]+(?:/[\w.-]+)?$"#, options: .regularExpression) != nil else { throw BugError("Tên kho chưa đúng, ví dụ: \(BugReport.repo).") }
        let found = try await BugHub(token: clean, api: api, send: send).check(name)
        let made = BugAccount(token: clean, repo: found.repo)
        account = made
        return made
    }

    public func use(_ new: BugAccount?) { account = new }

    // MARK: Hàng chờ

    private var queue: URL { root.appendingPathComponent("cho-gui") }

    private func folders() -> [URL] {
        ((try? files.contentsOfDirectory(at: queue, includingPropertiesForKeys: nil)) ?? [])
            .filter { files.fileExists(atPath: $0.appendingPathComponent(Self.file).path) }.sorted { $0.lastPathComponent < $1.lastPathComponent }
    }

    private func read(_ folder: URL) -> BugReport? {
        (try? Data(contentsOf: folder.appendingPathComponent(Self.file))).flatMap { try? JSONDecoder().decode(BugReport.self, from: $0) }
    }

    private func write<T: Encodable>(_ value: T, _ url: URL) throws { try JSONEncoder().encode(value).write(to: url, options: .atomic) }

    private var sentFile: URL { root.appendingPathComponent("da-gui.json") }

    private func sentList() -> [Sent] { (try? Data(contentsOf: sentFile)).flatMap { try? JSONDecoder().decode([Sent].self, from: $0) } ?? [] }

    public func state() -> State {
        var s = State()
        s.repo = account?.repo ?? ""
        s.waiting = folders().compactMap(read)
        s.sent = sentList()
        return s
    }

    /// Cất một báo lỗi kèm ảnh JPEG, chưa gửi. Trả về mã của báo lỗi.
    public func keep(_ report: BugReport, images: [Data]) throws -> String {
        guard !report.text.isEmpty else { throw BugError("Bạn viết vài chữ mô tả vấn đề nhé.") }
        guard folders().count < Self.maxWaiting else { throw BugError("Đang có \(Self.maxWaiting) báo lỗi chờ gửi. Kiểm tra lại kết nối GitHub trước nhé.") }
        var r = report
        let folder = queue.appendingPathComponent(r.id)
        do {
            try files.createDirectory(at: folder, withIntermediateDirectories: true)
            r.images = []
            for (i, d) in images.prefix(BugReport.maxImages).enumerated() {
                let name = "anh-\(i + 1).jpg"
                try d.write(to: folder.appendingPathComponent(name))
                r.images.append(name)
            }
            try write(r, folder.appendingPathComponent(Self.file))
        } catch {
            try? files.removeItem(at: folder)
            throw BugError("Không cất được báo lỗi. Kiểm tra dung lượng trống của máy.")
        }
        return r.id
    }

    public func discard(_ id: String) async {
        _ = await sending?.value
        if let f = folders().first(where: { $0.lastPathComponent == id }) { try? files.removeItem(at: f) }
    }

    /// Gửi mọi báo lỗi đang chờ. Lý do chưa gửi được ghi vào chính báo lỗi đó. Trả về true khi còn kẹt vì mạng, cần gửi lại sau.
    @discardableResult
    public func flush() async -> Bool {
        while let running = sending { _ = await running.value }
        let job = Task {
            let stuck = await sendAll()
            sending = nil
            return stuck
        }
        sending = job
        return await job.value
    }

    private func sendAll() async -> Bool {
        guard let account else { return false }
        let hub = BugHub(token: account.token, api: api, send: send)
        for folder in folders() {
            guard var r = read(folder) else { continue }
            var parts = [("bao-loi.md", Data(r.page.utf8))]
            for name in r.images { if let d = try? Data(contentsOf: folder.appendingPathComponent(name)) { parts.append((name, d)) } }
            do {
                let url = try await hub.push(account.repo, key: r.id, title: r.heading, files: parts)
                try write(Array(([Sent(id: r.id, title: r.title, url: url)] + sentList()).prefix(Self.keepSent)), sentFile)
                try files.removeItem(at: folder)
            } catch let e as BugError {
                r.error = e.text
                try? write(r, folder.appendingPathComponent(Self.file))
                if e.offline { return true }
            } catch {
                // Đĩa đầy: để nguyên, báo lỗi khác vẫn gửi được.
            }
        }
        return false
    }
}
