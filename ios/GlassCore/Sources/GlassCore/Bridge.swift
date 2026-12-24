import Foundation

/// Thông tin ghép nối trong mã QR của PC (docs/giao-thuc-mobile-bridge.md, mục 2.1 và 7.1).
public struct Pairing: Codable, Equatable, Sendable {
    /// Mọi IP của PC, IP nên thử trước đứng đầu.
    public var hosts: [String]
    public var port: Int
    public var token: String
    public var pcName: String
    public var tlsPort: Int?
    /// SHA-256 của chứng chỉ PC, base64url không có "=". Có thì chỉ nối bằng TLS.
    public var fp: String?
    /// Địa chỉ card mạng của PC, để đánh thức máy khi đang tắt.
    public var mac: String?

    public var secure: Bool { fp != nil && tlsPort != nil }

    public static func parse(_ text: String) -> Pairing? {
        guard let o = Json.object(text.trimmed) else { return nil }
        var hosts: [String] = []
        for h in ([o.str("host")] + o.strings("hosts")).map(\.trimmed) where !h.isEmpty && !hosts.contains(h) { hosts.append(h) }
        let port = o.int("port", 3777)
        guard let first = hosts.first, (1...65535).contains(port), !o.str("token").isEmpty else { return nil }
        var p = Pairing(hosts: hosts, port: port, token: o.str("token"), pcName: o.str("pcName", first))
        p.adoptTLS(from: o)
        return p
    }

    /// Nhận cổng TLS và dấu chứng chỉ (từ QR hoặc auth_ok). Đã có dấu thì không bao giờ thay.
    mutating func adoptTLS(from o: JSONObject) {
        let f = o.str("fp").trimmed, t = o.int("tlsPort")
        guard fp == nil, !f.isEmpty, (1...65535).contains(t) else { return }
        fp = f
        tlsPort = t
    }

    mutating func prefer(_ host: String) { hosts = [host] + hosts.filter { $0 != host } }

    public static func fingerprint(_ der: Data) -> String {
        Data(Hash.sha256(der)).base64EncodedString()
            .replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }
}

/// Một máy khác đang nối với PC (hoặc chính PC, id "pc").
public struct Peer: Identifiable, Equatable, Sendable {
    public let id: String
    public let name: String
    public let platform: String
    public let caps: Set<String>
    public let secure: Bool

    public init(id: String, name: String, platform: String, caps: Set<String>, secure: Bool) {
        self.id = id
        self.name = name
        self.platform = platform
        self.caps = caps
        self.secure = secure
    }

    init(_ o: JSONObject) {
        self.init(id: o.str("id"), name: o.str("name", o.str("id")), platform: o.str("platform", "android"), caps: Set(o.strings("caps")), secure: o.bool("secure"))
    }
}

public struct Playbook: Identifiable, Equatable, Sendable {
    public let id: String
    public let title: String
    public let steps: [String]
    /// Kĩ Năng máy tính tự học, chạy lại không tốn AI.
    public var learned: Bool { id.hasPrefix("skill:") }
}

public struct RemoteSkill: Identifiable, Equatable, Sendable {
    public let id: String
    public let name: String
}

public enum CommandState: String, Sendable, Codable {
    case sent, queued, running, approval, paused, done, error, rejected
    public var finished: Bool { [.done, .error, .rejected].contains(self) }
}

public struct FilePush: Equatable, Sendable {
    public let id: String
    public let name: String
    public let size: Int64
    public let mime: String
    public let from: String
}

/// Gói tin nhận được từ PC, đã đọc thành kiểu rõ ràng.
public enum BridgeMessage: Equatable, Sendable {
    case ping(ts: Int)
    case pong(ts: Int)
    case peers([Peer])
    case playbooks([Playbook])
    case skills(from: String, [RemoteSkill])
    case skillRequest(from: String?)
    /// `local`: chỉ dùng bộ lệnh tại máy của bên nhận, không bao giờ chuyển cho AI.
    case command(id: String, prompt: String, from: String?, fromName: String, local: Bool = false)
    case status(id: String, CommandState, message: String, CommandProgress)
    case routeError(type: String, commandId: String, message: String)
    case clipboard(text: String, fromName: String)
    case keyRequest(from: String?)
    case keys(from: String, [KeyPair], refused: String?, bug: BugAccount? = nil)
    case filePush(FilePush)
    case fileCancel(id: String)
    case fileStatus(id: String, toName: String, state: String, message: String)
    /// Công cụ MCP đang nối trên PC, và kết quả một lượt gọi nhờ PC.
    case mcpList([McpServer])
    case mcpResult(McpPcReply)
    case ignored(String)

    public struct KeyPair: Equatable, Sendable {
        public let provider: String
        public let key: String
        public init(provider: String, key: String) {
            self.provider = provider
            self.key = key
        }
    }

    public static func parse(_ text: String) -> BridgeMessage {
        guard let o = Json.object(text) else { return .ignored("") }
        let p = o.obj("payload") ?? [:]
        let from = o["from"] as? String
        let name = o.str("fromName", "PC")
        switch o.str("type") {
        case "ping": return .ping(ts: p.int("ts"))
        case "pong": return .pong(ts: p.int("ts"))
        case "peer_list": return .peers(p.list("peers").map(Peer.init).filter { !$0.id.isEmpty })
        case "playbook_list":
            return .playbooks(p.list("playbooks").map { Playbook(id: $0.str("id"), title: $0.str("title"), steps: $0.strings("steps")) }.filter { !$0.title.isEmpty })
        case "skill_list": return .skills(from: from ?? "pc", p.list("skills").map { RemoteSkill(id: $0.str("id"), name: $0.str("name")) }.filter { !$0.id.isEmpty })
        case "skill_list_request": return .skillRequest(from: from)
        case "agent_dispatch": return .command(id: p.str("cmdId"), prompt: p.str("prompt").trimmed, from: from, fromName: name, local: p.bool("local"))
        case "cmd_status":
            guard let s = CommandState(rawValue: p.str("state")) else { return .ignored("cmd_status") }
            return .status(id: p.str("cmdId"), s, message: p.str("message"), CommandProgress(json: p))
        case "route_error": return .routeError(type: p.str("type"), commandId: p.str("cmdId"), message: p.str("message", "Không gửi được tới máy nhận."))
        case "clipboard_sync" where p.str("source", "pc") == "pc" && !p.str("text").isEmpty: return .clipboard(text: p.str("text"), fromName: name)
        case "key_sync_request": return .keyRequest(from: from)
        case "key_sync":
            let refused = p.bool("refused") ? p.str("message", "Máy kia từ chối đồng bộ key.") : nil
            return .keys(from: from ?? "pc", p.list("keys").prefix(KeySync.maxKeys).map { KeyPair(provider: $0.str("provider"), key: $0.str("key")) }, refused: refused, bug: refused == nil ? BugAccount(shared: p.obj("bugReport")) : nil)
        case "file_push" where !p.str("id").isEmpty:
            return .filePush(FilePush(id: p.str("id"), name: p.str("name"), size: (p["size"] as? NSNumber)?.int64Value ?? 0, mime: p.str("mime"), from: name))
        case "file_cancel": return .fileCancel(id: p.str("id"))
        case "file_status": return .fileStatus(id: p.str("id"), toName: p.str("toName"), state: p.str("state"), message: p.str("message"))
        case "mcp_list": return .mcpList(p.list("servers").map(McpServer.init(pc:)).filter { !$0.name.isEmpty })
        case "mcp_result": return .mcpResult(McpPcReply(id: p.str("id"), state: p.str("state"), text: p.str("text"), ask: p.str("ask")))
        default: return .ignored(o.str("type"))
        }
    }

    public static func frame(_ type: String, to: String? = nil, _ payload: JSONObject = [:]) -> String {
        var o: JSONObject = ["type": type, "payload": payload]
        if let to, to != "pc" { o["to"] = to }
        return Json.string(o)
    }
}

/// Đồng bộ API key: bên bấm thì lấy key của bên kia, chỉ thêm key chưa có, key đã có giữ nguyên.
public enum KeySync {
    public static let maxKeys = 200

    public struct Plan: Equatable {
        public var add: [BridgeMessage.KeyPair] = []
        public var skipped = 0
        public var unsupported: [String] = []

        public var summary: String {
            var s = "Đã thêm \(add.count) key mới, bỏ qua \(skipped) key trùng"
            if !unsupported.isEmpty { s += ", iPhone chưa hỗ trợ: " + unsupported.joined(separator: ", ") }
            return s + ". Key đã có giữ nguyên."
        }
    }

    public static func plan(_ incoming: [BridgeMessage.KeyPair], existing: [String: [String]]) -> Plan {
        var plan = Plan()
        var seen = Set(existing.flatMap { p, ks in ks.map { p + ":" + Providers.clean(key: $0) } })
        for k in incoming.prefix(maxKeys) {
            let provider = k.provider.trimmed.lowercased(), key = Providers.clean(key: k.key)
            if provider.isEmpty || key.isEmpty || key.count > 512 { continue }
            if !Providers.all.contains(provider) {
                if !plan.unsupported.contains(provider) { plan.unsupported.append(provider) }
            } else if seen.insert(provider + ":" + key).inserted {
                plan.add.append(.init(provider: provider, key: key))
            } else {
                plan.skipped += 1
            }
        }
        return plan
    }

    /// `bug`: kho góp ý của người dùng, gửi kèm để máy kia khỏi phải nhập lại.
    public static func payload(_ keys: [String: [String]], bug: BugAccount? = nil) -> JSONObject {
        let all = Providers.all.flatMap { p in (keys[p] ?? []).map { ["provider": p, "key": $0, "label": ""] } }
        var out: JSONObject = ["source": "ios", "keys": Array(all.prefix(maxKeys))]
        if let bug { out["bugReport"] = bug.shared }
        return out
    }
}
