import XCTest
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
@testable import GlassCore

/// Công cụ MCP trên iPhone: tầng an toàn (đối chiếu với PC), nối thẳng cả hai đời giao thức, gọi nhờ PC, và AI dùng trong lúc trò chuyện.
final class McpTests: XCTestCase {
    private static let token = "ghp_rat_bi_mat_123456"

    /// Máy chủ giả, nói một trong hai đời giao thức.
    private final class Fake: @unchecked Sendable {
        let modern: Bool
        let heads = Box<[URLRequest]>([])
        let sessions = Box<[String]>([])
        private let tools = Json.object("""
        {"all":[{"name":"search","description":"Tìm ghi chú. Dòng hai không cần.","annotations":{"readOnlyHint":true},"inputSchema":{"type":"object","required":["query"],"properties":{"query":{"type":"string","x-mcp-header":"Query"},"limit":{"type":"integer"}}}},
        {"name":"create_note","description":"Tạo ghi chú","inputSchema":{"type":"object","required":["text"],"properties":{"text":{"type":"string"}}}},
        {"name":"create_payment","description":"Chuyển tiền","inputSchema":{"type":"object"}},
        {"name":"get_bad","description":"Luôn hỏng","inputSchema":{"type":"object"}},
        {"name":"get_sai","description":"Khai báo sai","inputSchema":{"type":"object","x-mcp-header":"X"}}]}
        """)!.list("all")

        init(modern: Bool) { self.modern = modern }

        private func answer(_ code: Int, _ text: String = "", _ headers: [String: String] = [:]) -> McpAnswer {
            McpAnswer(code: code, headers: headers, body: AsyncThrowingStream { c in
                // Từng mẩu nhỏ, để cắt ngang cả dòng lẫn chữ có dấu.
                let all = Array(text.utf8)
                for i in stride(from: 0, to: all.count, by: 7) { c.yield(Data(all[i..<min(i + 7, all.count)])) }
                c.finish()
            })
        }

        func send(_ r: URLRequest) -> McpAnswer {
            heads.value += [r]
            guard r.value(forHTTPHeaderField: "Authorization") == "Bearer \(token)" else { return answer(401) }
            let msg = Json.object(r.httpBody!)!, params = msg.obj("params") ?? [:]
            var reply: JSONObject = ["jsonrpc": "2.0", "id": msg["id"] ?? NSNull()]
            switch msg.str("method") {
            case "server/discover":
                if modern { reply["result"] = ["supportedVersions": ["2026-07-28"]] } else { reply["error"] = ["code": -32601, "message": "không hiểu"] as JSONObject }
            case "initialize":
                sessions.value += ["phien-\(sessions.value.count)"]
                reply["result"] = ["protocolVersion": "2025-11-25"]
                return answer(200, Json.string(reply), ["mcp-session-id": sessions.value.last!])
            case "notifications/initialized": return answer(202)
            case "tools/list":
                reply["result"] = params["cursor"] != nil ? ["tools": Array(tools.dropFirst(2))] : ["tools": Array(tools.prefix(2)), "nextCursor": "2"] as JSONObject
            default:
                if !modern, !sessions.value.contains(r.value(forHTTPHeaderField: "Mcp-Session-Id") ?? "") { return answer(404) }
                let name = params.str("name")
                let text = name == "get_bad" ? "hỏng, mã \(token)" : "\(name): \(Json.string(params.obj("arguments") ?? [:]))"
                reply["result"] = ["content": [["type": "text", "text": text]], "isError": name == "get_bad"] as JSONObject
            }
            if modern { return answer(200, Json.string(reply), ["content-type": "application/json"]) }
            let noise = #"{"jsonrpc":"2.0","method":"notifications/message","params":{}}"#
            return answer(200, ": giữ\n\nevent: message\r\ndata: \(noise)\r\n\r\nevent: message\ndata: \(Json.string(reply))\n\n", ["content-type": "text/event-stream; charset=utf-8"])
        }
    }

    private func hub(_ fake: Fake?, _ toPc: @escaping @Sendable (String, JSONObject) async -> Bool = { _, _ in false }) -> McpHub {
        McpHub(send: { r in
            guard let fake else { throw URLError(.cannotConnectToHost) }
            return fake.send(r)
        }, toPc: toPc, changed: { _ in })
    }

    private func wait(_ what: String, _ ready: () async -> Bool) async throws {
        let end = Date().addingTimeInterval(5)
        while await !ready() {
            if Date() > end { throw ApiError(code: 0, detail: "Chờ quá lâu: \(what)") }
            try await Task.sleep(nanoseconds: 5_000_000)
        }
    }

    private func why(_ work: () async throws -> String) async -> String {
        do { return "xong: " + (try await work()) } catch { return friendly(error) }
    }

    private func same<T: Equatable>(_ got: T, _ want: T, _ note: String = "", line: UInt = #line) { XCTAssertEqual(got, want, note, line: line) }

    func testSameTiersAsThePc() throws {
        let file = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../lumi-doi-chieu/mcp.json").standardizedFileURL
        let data = try XCTUnwrap(Json.object(try Data(contentsOf: file)))
        XCTAssertGreaterThan(data.list("tools").count, 15)
        for t in data.list("tools") { same(McpSafety.tier(of: t.obj("tool")!), t.str("tier"), Json.string(t)) }
        for c in data.list("calls") { same(McpSafety.tier(ofCall: c.obj("tool")!, c.obj("args")!, askFirst: c.strings("ask_first")), c.str("tier"), Json.string(c)) }
    }

    private func both(_ fake: Fake) async throws -> McpHub {
        let hub = hub(fake)
        await hub.add(try McpHub.address(name: "Ghi chú", url: " https://ghichu.vn/mcp ", token: "Bearer \(Self.token)"))
        try await wait("nối") { await hub.servers.first?.state == "on" }
        let s = await hub.servers[0]
        same(s.tools.map(\.name), ["search", "create_note", "create_payment", "get_bad"], "công cụ khai báo sai bị bỏ")
        same(s.tools[0], McpTool(server: "Ghi chú", name: "search", description: "Tìm ghi chú.", args: ["query", "limit?"], tier: "green"))
        let known = await hub.tools
        XCTAssertFalse(known.contains { $0.name == "create_payment" }, "AI không biết công cụ Tầng Đỏ")
        let asked = Box<[String]>([]), never: McpHub.Allow = { asked.value += ["ngoài ý muốn: \($0)"]; return true }
        same(await why { try await hub.call("Ghi chú", "search", ["query": "mua sữa"], allow: never) }, #"xong: search: {"query":"mua sữa"}"#)
        let lacking = await why { try await hub.call("Ghi chú", "search", [:], allow: never) }
        XCTAssertTrue(lacking.hasPrefix("Công cụ search còn thiếu query. Lược đồ"), lacking)
        let paying = await why { try await hub.call("Ghi chú", "create_payment", [:], allow: never) }
        XCTAssertTrue(paying.hasPrefix("Công cụ này đụng tới tiền"), paying)
        let broken = await why { try await hub.call("Ghi chú", "get_bad", [:], allow: never) }
        XCTAssertTrue(broken.hasPrefix("hỏng, mã •••"), broken)
        same(asked.value, [])
        same(await why { try await hub.call("sai tên", "create_note", ["text": "a", "n": 2, "b": true]) { asked.value += [$0]; return true } }, #"xong: create_note: {"b":true,"n":2,"text":"a"}"#)
        same(asked.value, ["Dùng công cụ create_note của Ghi chú\nb: true\nn: 2\ntext: a"])
        same(await why { try await hub.call("Ghi chú", "create_note", ["text": "a"]) { _ in false } }, McpHub.notAllowed)
        return hub
    }

    func testModernServer() async throws {
        let fake = Fake(modern: true)
        _ = try await both(fake)
        let r = try XCTUnwrap(fake.heads.value.first { $0.value(forHTTPHeaderField: "Mcp-Name") == "search" })
        same(r.value(forHTTPHeaderField: "Mcp-Method"), "tools/call")
        same(r.value(forHTTPHeaderField: "MCP-Protocol-Version"), "2026-07-28")
        same(r.value(forHTTPHeaderField: "Mcp-Param-Query"), "=?base64?bXVhIHPhu69h?=")
    }

    func testLegacyServerForgetsTheSession() async throws {
        let fake = Fake(modern: false), hub = try await both(fake)
        fake.sessions.value = [] // máy chủ khởi động lại
        same(await why { try await hub.call("Ghi chú", "search", ["query": "x"]) { _ in false } }, #"xong: search: {"query":"x"}"#)
        fake.sessions.value = []
        same(await why { try await hub.call("Ghi chú", "create_note", ["text": "b"]) { _ in true } }, #"xong: create_note: {"text":"b"}"#, "chưa gửi tới nơi thì việc ghi cũng gọi lại được")
    }

    func testBadAddressesExplainThemselves() async throws {
        for bad in ["http://x.vn/mcp", "ftp://x", "abc", ""] { XCTAssertThrowsError(try McpHub.address(name: "a", url: bad, token: "")) { same(friendly($0), "Địa chỉ phải bắt đầu bằng https://") } }
        same(try McpHub.address(name: " ", url: "https://x.vn/mcp", token: " Bearer abc "), McpAddress(name: "x.vn", url: "https://x.vn/mcp", token: "abc"))
        for (fake, text) in [(Fake(modern: true), "Máy chủ MCP từ chối mã truy cập. Hãy kiểm tra lại mã."), (nil, "Không nối được tới máy chủ MCP. Hãy kiểm tra địa chỉ và mạng.")] {
            let hub = hub(fake)
            await hub.add(try McpHub.address(name: "a", url: "https://x.vn/mcp", token: "sai"))
            try await wait("báo lỗi") { await hub.servers.first?.state == "error" }
            same(await hub.servers[0].error, text)
            await hub.remove("a")
            same(await hub.servers, [])
        }
    }

    func testThroughThePc() async throws {
        let frames = Box<[JSONObject]>([])
        let hub = hub(nil) { type, p in
            if type == "mcp_call" { frames.value += [p] }
            return true
        }
        guard case .mcpList(let list) = BridgeMessage.parse(#"{"type":"mcp_list","payload":{"servers":[{"name":"Notion","state":"on","tools":[{"name":"search","description":"Tìm","args":["query"],"tier":"green"},{"name":"create_page","description":"Tạo","args":["title"],"tier":"orange"}]}]}}"#) else { return XCTFail("không đọc được gói") }
        await hub.pcList(list)
        same(await hub.servers.map(\.id), ["pc:Notion"])
        let said = Box("")
        let job = Task { await self.why { try await hub.call("Notion", "create_page", ["title": "Họp"]) { said.value = $0; return true } } }
        func reply(_ n: Int, _ state: String, _ text: String, _ ask: String = "") async throws {
            try await wait("gói \(n)") { frames.value.count == n }
            let raw = BridgeMessage.frame("mcp_result", ["id": frames.value[n - 1].str("id"), "state": state, "text": text, "ask": ask])
            guard case .mcpResult(let r) = BridgeMessage.parse(raw) else { return XCTFail(raw) }
            await hub.pcResult(r)
        }
        try await reply(1, "ask", "Dùng công cụ create_page của Notion\ntitle: Họp", "mã1")
        try await reply(2, "done", "đã tạo")
        same(await job.value, "xong: đã tạo")
        same(frames.value.map { $0.str("ask") }, ["", "mã1"])
        XCTAssertTrue(said.value.contains("title: Họp"))
        let lost = Task { await self.why { try await hub.call("Notion", "search", ["query": "a"]) { _ in true } } }
        try await wait("gói 3") { frames.value.count == 3 }
        await hub.pcGone()
        same(await lost.value, "Mất kết nối với máy tính.")
        same(await hub.servers, [])
    }

    func testAiUsesToolsWhileChatting() async throws {
        XCTAssertNil(McpTalk.read("Chào bạn"))
        XCTAssertNil(McpTalk.read(#"{"a":1}"#))
        same(McpTalk.read("```json\n{\"mcp\":{\"server\":\"x\",\"tool\":\"search\"}}\n```")?.str("tool"), "search")
        let many = (0..<60).map { McpTool(server: "s", name: "tool_\($0)", description: "Mô tả khá dài dòng của công cụ số \($0)", args: ["a"], tier: "green") }
            + [McpTool(server: "lịch", name: "find_meeting", description: "Tìm cuộc họp trong lịch", args: ["q"], tier: "green")]
        let list = McpTalk.list(many, for: "cuộc họp chiều nay mấy giờ")
        XCTAssertTrue(list.hasPrefix("- lịch | find_meeting(q)"), list)
        XCTAssertLessThan(list.split(separator: "\n").count, 60, "bị cắt cho vừa")

        let hub = try await both(Fake(modern: true)), tools = await hub.tools
        let asked = Box<[(String, [ChatTurn])]>([])
        func talk(_ tools: [McpTool], _ replies: String...) async throws -> String {
            asked.value = []
            return try await McpTalk.answer("Hệ thống", [ChatTurn(.user, "ghi chú mua sữa đâu")], tools: tools, run: { try await McpTalk.run($0, on: hub) { _ in true } }) { system, turns in
                asked.value += [(system, turns)]
                return Reply(text: replies[min(asked.value.count, replies.count) - 1])
            }.text
        }
        same(try await talk([], "xong"), "xong")
        same(asked.value[0].0, "Hệ thống", "chưa nối máy chủ nào thì không tốn thêm chữ")
        let use = #"{"mcp":{"server":"Ghi chú","tool":"search","arguments":{"query":"sữa"}}}"#
        same(try await talk(tools, use, "Ở trang 2"), "Ở trang 2")
        XCTAssertTrue(asked.value[0].0.contains("\n\nCÔNG CỤ MCP") && asked.value[0].0.contains("search(query, limit?)"), asked.value[0].0)
        XCTAssertTrue(asked.value[1].1.last!.text.hasPrefix("KẾT QUẢ CÔNG CỤ search:\nsearch: {"), asked.value[1].1.last!.text)
        let stuck = try await talk(tools, use)
        XCTAssertTrue(stuck.hasPrefix("Lumi đã dùng công cụ 4 lần"), stuck)
        same(asked.value.count, 5)
        same(try await talk(tools, #"{"mcp":{"server":"Ghi chú","tool":"khong_co"}}"#, "Chưa tìm được"), "Chưa tìm được")
        XCTAssertTrue(asked.value[1].1.last!.text.contains("Chưa làm được: Không có công cụ"))
    }
}
