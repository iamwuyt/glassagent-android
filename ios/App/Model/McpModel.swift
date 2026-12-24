import GlassCore
import Observation

/// Các máy chủ MCP đang dùng được, cho trang Cài đặt và cho AI lúc trò chuyện.
@MainActor
@Observable
final class McpModel {
    private(set) var servers: [McpServer] = []

    @ObservationIgnored private unowned let app: AppModel
    @ObservationIgnored private var saved: [McpAddress]
    @ObservationIgnored private(set) var hub: McpHub!

    init(app: AppModel) {
        self.app = app
        saved = Keychain.load("mcp", as: [McpAddress].self) ?? []
        let (stream, input) = AsyncStream.makeStream(of: [McpServer].self, bufferingPolicy: .bufferingNewest(1))
        hub = McpHub(toPc: { [weak app] type, payload in await app?.link.sendMcp(type, payload) ?? false }, changed: { input.yield($0) })
        Task { [weak self] in for await list in stream { self?.servers = list } }
        Task { [hub, saved] in for a in saved { await hub!.add(a) } }
    }

    func add(name: String, url: String, token: String) throws {
        let a = try McpHub.address(name: name, url: url, token: token)
        saved = saved.filter { $0.name != a.name } + [a]
        Keychain.save("mcp", saved)
        Task { await hub.add(a) }
    }

    func remove(_ s: McpServer) {
        saved.removeAll { $0.name == s.name }
        Keychain.save("mcp", saved)
        Task { await hub.remove(s.name) }
    }

    func refresh() { Task { await hub.refresh() } }

    #if DEBUG
    func demo(_ list: [McpServer]) { servers = list }
    #endif
}
