import XCTest
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
@testable import GlassCore

private let token = "github_pat_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

/// Kho GitHub giả, cùng luật với backend/tests/fake_github.py của PC.
private final class FakeHub: @unchecked Sendable {
    private let lock = NSLock()
    var isPrivate = true, push = true, broken = false, cut = false
    var refs = ["heads/main": "c0"]
    var blobs: [String: Data] = [:]
    var trees: [String: [String: Data]] = ["t0": [:]]
    var commits = ["c0": "t0"]
    var writes = 0

    func answer(_ req: URLRequest) throws -> (Data, Int, [String: String]) {
        lock.lock()
        defer { lock.unlock() }
        func out(_ code: Int, _ o: JSONObject = [:]) -> (Data, Int, [String: String]) { (Json.data(o), code, [:]) }
        if cut { throw URLError(.notConnectedToInternet) }
        if broken { return out(502) }
        guard req.value(forHTTPHeaderField: "Authorization") == "Bearer " + token else { return out(401) }
        let full = req.url!.path, root = "/repos/quyt/glassagent-gop-y"
        if full == "/user" { return out(200, ["login": "quyt"]) }
        guard full.hasPrefix(root) else { return out(404) }
        let path = String(full.dropFirst(root.count))
        if req.httpMethod == "GET" {
            if path.isEmpty { return out(200, ["full_name": "quyt/glassagent-gop-y", "private": isPrivate, "default_branch": "main", "permissions": ["push": push]]) }
            if path.hasPrefix("/git/ref/") {
                return refs[String(path.dropFirst(9))].map { out(200, ["object": ["sha": $0]]) } ?? out(refs.isEmpty ? 409 : 404)
            }
            return out(200, ["tree": ["sha": commits[String(path.dropFirst(13))]!]])
        }
        writes += 1
        let sha = "s\(writes)", body = Json.object(req.httpBody ?? Data()) ?? [:]
        switch path {
        case "/contents/README.md": refs["heads/main"] = "c0"
        case "/git/blobs": blobs[sha] = Data(base64Encoded: body.str("content"))
        case "/git/trees":
            var t = trees[body.str("base_tree")]!
            for f in body.list("tree") { t[f.str("path")] = blobs[f.str("sha")] }
            trees[sha] = t
        case "/git/commits": commits[sha] = body.str("tree")
        case "/git/refs": refs[String(body.str("ref").dropFirst(5))] = body.str("sha")
        default: return out(404)
        }
        return out(201, ["sha": sha])
    }

    func branch(_ id: String) -> [String: Data] { trees[commits[refs["heads/loi/" + id] ?? ""] ?? ""] ?? [:] }
}

final class BugReportTests: XCTestCase {
    private let hub = FakeHub()
    private var root = URL(fileURLWithPath: "/")

    override func setUp() { root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString) }
    override func tearDown() { try? FileManager.default.removeItem(at: root) }

    private func box(_ account: BugAccount? = nil) -> BugBox { BugBox(root: root, account: account) { [hub] in try hub.answer($0) } }
    private func report(_ text: String, idea: Bool = false) -> BugReport { BugReport(idea: idea, text: text, version: "1.0 (57)", device: "iPhone17,1, iOS 26.2") }

    private func refused(_ job: () async throws -> Void) async -> String {
        do { try await job() } catch { return (error as? BugError)?.text ?? "\(error)" }
        return ""
    }

    func testPageMatchesThePc() throws {
        let file = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../lumi-doi-chieu/bug_pages.json")
        let data = try XCTUnwrap(Json.object(try Data(contentsOf: file)))
        XCTAssertEqual(data.list("pages").count, 2)
        for row in data.list("pages") {
            var o = row.obj("report")!
            o.merge(["id": "", "images": row.strings("images"), "error": ""]) { $1 }
            let r = try JSONDecoder().decode(BugReport.self, from: Json.data(o))
            XCTAssertEqual(r.page, row.str("out"))
        }
        for t in data["titles"] as! [[String]] { XCTAssertEqual(BugReport.title(t[0]), t[1]) }
    }

    func testReportWithPictureBecomesItsOwnBranch() async throws {
        let b = box()
        let made = try await b.connect(token: " \(token)\n", repo: "https://github.com/quyt/glassagent-gop-y")
        XCTAssertEqual(made, BugAccount(token: token, repo: "quyt/glassagent-gop-y"))
        let id = try await b.keep(report("Nút gửi bị lệch"), images: [Data([1, 2, 3])])
        XCTAssertNotNil(id.range(of: #"^\d{8}-\d{6}-ios-[0-9a-f]{4}$"#, options: .regularExpression), id)
        let stuck = await b.flush()
        XCTAssertFalse(stuck)
        let s = await b.state()
        XCTAssertEqual(s.waiting, [])
        XCTAssertEqual(s.sent.map(\.url), ["https://github.com/quyt/glassagent-gop-y/tree/loi/\(id)/bao-loi/\(id)"])
        let files = hub.branch(id)
        XCTAssertEqual(Set(files.keys), ["bao-loi/\(id)/bao-loi.md", "bao-loi/\(id)/anh-1.jpg"])
        XCTAssertEqual(files["bao-loi/\(id)/anh-1.jpg"], Data([1, 2, 3]))
        let page = String(decoding: files["bao-loi/\(id)/bao-loi.md"]!, as: UTF8.self)
        XCTAssertTrue(page.hasPrefix("# Lỗi: Nút gửi bị lệch\n") && page.contains("- Ứng dụng: iPhone\n") && page.contains("![anh-1.jpg](anh-1.jpg)"), page)
    }

    func testWaitsWithoutAccountOrNetworkAndIsSentOnce() async throws {
        let b = box()
        _ = try await b.keep(report("Thêm nút chép nhanh", idea: true), images: [])
        await b.flush()
        var s = await b.state()
        XCTAssertEqual(s.waiting.map(\.title), ["Thêm nút chép nhanh"])
        hub.cut = true
        let why = await refused { _ = try await b.connect(token: token, repo: "") }
        XCTAssertTrue(why.hasPrefix("Chưa ra được GitHub"), why)
        hub.cut = false
        _ = try await b.connect(token: token, repo: "")
        // Hai lượt gửi cùng lúc cũng chỉ tạo một nhánh.
        async let one = b.flush()
        async let two = b.flush()
        _ = await (one, two)
        XCTAssertEqual(hub.refs.count, 2)
        hub.broken = true
        _ = try await b.keep(report("Mất mạng"), images: [])
        let stuck = await b.flush()
        XCTAssertTrue(stuck)
        // Mở lại app: báo lỗi vẫn còn, kèm lý do.
        let again = box(BugAccount(token: token, repo: "quyt/glassagent-gop-y"))
        s = await again.state()
        XCTAssertEqual(s.waiting.first?.error, "GitHub đang bận. Mình giữ lại và tự gửi sau ít phút.")
        hub.broken = false
        await again.flush()
        s = await again.state()
        XCTAssertEqual(s.sent.map(\.title), ["Mất mạng", "Thêm nút chép nhanh"])
        let writes = hub.writes
        await again.flush()
        XCTAssertEqual(hub.writes, writes)
    }

    func testEmptyRepoGetsAFirstPage() async throws {
        hub.refs = [:]
        _ = try await box().connect(token: token, repo: BugReport.repo)
        XCTAssertEqual(hub.refs["heads/main"], "c0")
    }

    func testUnsafePlacesAreRefused() async throws {
        let b = box()
        var why = await refused { _ = try await b.connect(token: "ngan", repo: "") }
        XCTAssertTrue(why.hasPrefix("Mã truy cập GitHub chưa đúng"), why)
        why = await refused { _ = try await b.connect(token: token, repo: "a b") }
        XCTAssertTrue(why.hasPrefix("Tên kho chưa đúng"), why)
        why = await refused { _ = try await b.connect(token: token.replacingOccurrences(of: "a", with: "b"), repo: "") }
        XCTAssertTrue(why.contains("sai hoặc đã hết hạn"), why)
        hub.push = false
        why = await refused { _ = try await b.connect(token: token, repo: "") }
        XCTAssertTrue(why.contains("chưa có quyền ghi"), why)
        hub.push = true
        _ = try await b.connect(token: token, repo: "")
        // Kho bị đổi sang công khai sau khi đã nối thì không gửi gì lên nữa.
        hub.isPrivate = false
        why = await refused { _ = try await b.connect(token: token, repo: "") }
        XCTAssertTrue(why.contains("công khai"), why)
        why = await refused { _ = try await b.keep(self.report("  "), images: []) }
        XCTAssertTrue(why.hasPrefix("Bạn viết vài chữ"), why)
        let id = try await b.keep(report("Chuyện riêng"), images: [])
        await b.flush()
        XCTAssertEqual(hub.writes, 0)
        await b.discard(id)
        let s = await b.state()
        XCTAssertEqual(s.waiting, [])
    }

    func testSharedAccountIsChecked() {
        for bad in [nil, [:], ["token": token, "repo": "../a/b"], ["token": "x", "repo": "a/b"], ["token": token + " x", "repo": "a/b"]] as [JSONObject?] {
            XCTAssertNil(BugAccount(shared: bad))
        }
        let a = BugAccount(shared: ["token": token, "repo": "quyt/glassagent-gop-y"])
        XCTAssertEqual(BugAccount(shared: a?.shared), a)
    }
}
