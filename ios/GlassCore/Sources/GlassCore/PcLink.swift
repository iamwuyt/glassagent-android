import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

public enum LinkState: Equatable, Sendable {
    case off
    case connecting
    case online(host: String, secure: Bool)
    /// Rớt mạng, đang tự nối lại.
    case retrying(String)
    /// Dừng hẳn, cần người dùng làm gì đó.
    case stopped(String)

    public var isOnline: Bool { if case .online = self { return true } else { return false } }
}

public enum LinkEvent: Sendable {
    case state(LinkState)
    /// Thông tin ghép nối đổi (IP tốt hơn, có thêm TLS), cần lưu lại.
    case pairing(Pairing)
    case latency(ms: Int)
    case message(BridgeMessage)
}

public struct DeviceInfo: Sendable {
    public let key: String
    public let name: String
    public let osVersion: String
    public let caps: [String]

    public init(key: String, name: String, osVersion: String, caps: [String]) {
        self.key = key
        self.name = name
        self.osVersion = osVersion
        self.caps = caps
    }
}

/// Một kết nối WebSocket tới PC, tự nối lại khi rớt (giao thức v2, máy v1 vẫn dùng được).
public actor PcLink {
    static let badToken = "Sai mã ghép nối. Hãy quét lại mã QR trên PC."
    private static let backoff: [Double] = [1, 2, 4, 8, 15, 30]

    private enum Outcome {
        /// Không mở được ở địa chỉ này.
        case unreachable
        /// Đã nối rồi rớt.
        case dropped(String)
        /// Nối lại ngay bằng TLS.
        case upgrade
        case stop(String)
    }

    private let device: DeviceInfo
    private let emit: @Sendable (LinkEvent) -> Void
    private var loop: Task<Void, Never>?
    private var pause: Task<Void, Never>?
    private var socket: URLSessionWebSocketTask?
    public private(set) var pairing: Pairing?
    public private(set) var deviceId = ""
    /// Địa chỉ gốc http(s) để chuyển tệp.
    public private(set) var baseURL: String?
    /// PC hiểu giao thức v2 (chuyển tiếp, trả kết quả lệnh).
    public private(set) var modern = false
    /// Gói đo tốc độ đang chờ PC trả lời; gói này nặng nên không tính vào độ trễ.
    private var echo: (ts: Int, done: CheckedContinuation<Bool, Never>)?
    private static let speedRounds = 16, speedBytes = 256 * 1024

    public init(device: DeviceInfo, emit: @escaping @Sendable (LinkEvent) -> Void) {
        self.device = device
        self.emit = emit
    }

    public func connect(_ p: Pairing) {
        close()
        pairing = p
        emit(.state(.connecting))
        loop = Task { await self.run() }
    }

    public func disconnect() {
        close()
        emit(.state(.off))
    }

    /// Thử lại ngay (app vào tiền cảnh hoặc có mạng trở lại).
    public func wake() { pause?.cancel() }

    private func close() {
        loop?.cancel()
        loop = nil
        pause?.cancel()
        socket?.cancel(with: .normalClosure, reason: nil)
        reset()
    }

    private func reset() {
        socket = nil
        baseURL = nil
        deviceId = ""
        modern = false
        answer(false)
    }

    /// API key chỉ được đi qua kết nối TLS.
    public var secure: Bool { baseURL?.hasPrefix("https") ?? false }

    @discardableResult
    public func send(_ type: String, to: String? = nil, _ payload: JSONObject = [:]) async -> Bool {
        guard let socket, baseURL != nil else { return false }
        return (try? await socket.send(.string(BridgeMessage.frame(type, to: to, payload)))) != nil
    }

    /// Số byte mỗi giây truyền được tới PC, đo bằng nhiều gói lớn nối tiếp nhau; nil nếu PC không trả lời.
    public func speed() async -> Double? {
        guard echo == nil else { return nil }
        let pad = String(repeating: "0", count: Self.speedBytes), from = Date(), stamp = Self.now()
        for i in 0..<Self.speedRounds {
            guard await bounce(stamp + i, pad) else { return nil }
        }
        return Double(Self.speedBytes * Self.speedRounds) / max(0.001, Date().timeIntervalSince(from))
    }

    private func bounce(_ ts: Int, _ pad: String) async -> Bool {
        guard baseURL != nil else { return false }
        return await withCheckedContinuation { c in
            echo = (ts, c)
            Task {
                if await send("ping", ["ts": ts, "pad": pad]) { try? await Task.sleep(nanoseconds: 8_000_000_000) }
                answer(false, ts)
            }
        }
    }

    /// `ts` khác gói đang chờ thì bỏ qua.
    @discardableResult
    private func answer(_ ok: Bool, _ ts: Int? = nil) -> Bool {
        guard let e = echo, ts == nil || ts == e.ts else { return false }
        echo = nil
        e.done.resume(returning: ok)
        return true
    }

    private func run() async {
        var failures = 0
        while !Task.isCancelled {
            let outcome = await attempt()
            if Task.isCancelled { return }
            reset()
            var message = "Không tìm thấy \(pairing?.pcName ?? "PC"). Kiểm tra PC đang mở GlassAgent và cùng mạng Wi-Fi."
            switch outcome {
            case .upgrade: continue
            case .stop(let m):
                emit(.state(.stopped(m)))
                return
            case .dropped(let m):
                failures = 0
                message = m
            case .unreachable: break
            }
            emit(.state(.retrying(message)))
            let delay = Self.backoff[min(failures, Self.backoff.count - 1)]
            failures += 1
            let nap = Task { _ = try? await Task.sleep(nanoseconds: UInt64(delay * 1e9)) }
            pause = nap
            await nap.value
        }
    }

    /// Thử mọi IP đã biết, rồi tìm PC trong mạng và thử IP mới.
    private func attempt() async -> Outcome {
        guard let p = pairing else { return .stop("Chưa ghép nối") }
        for h in p.hosts {
            let r = await open(h)
            if case .unreachable = r { continue }
            return r
        }
        for f in await Discovery.search(known: p.hosts, udpPort: p.port + 1) {
            for h in f.hosts where !p.hosts.contains(h) {
                if Task.isCancelled { return .unreachable }
                let r = await open(h)
                if case .unreachable = r { continue }
                return r
            }
        }
        return .unreachable
    }

    private func open(_ host: String) async -> Outcome {
        guard let p = pairing, !Task.isCancelled else { return .unreachable }
        let port = p.secure ? p.tlsPort! : p.port
        guard let url = URL(string: "\(p.secure ? "wss" : "ws")://\(host):\(port)/mobile-bridge") else { return .unreachable }
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 60
        let session = URLSession(configuration: config, delegate: PinDelegate(fingerprint: p.fp), delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        let ws = session.webSocketTask(with: url)
        ws.maximumMessageSize = 16 * 1024 * 1024
        ws.resume()

        // Mở kết nối và xác thực: tối đa 5 giây cho mỗi IP.
        let hello = BridgeMessage.frame("auth_hello", [
            "token": p.token, "proto": 2, "deviceKey": device.key, "platform": "ios",
            "deviceName": device.name, "osVersion": device.osVersion, "caps": device.caps,
        ])
        let timeout = Task {
            try await Task.sleep(nanoseconds: 5_000_000_000)
            ws.cancel()
        }
        let first: JSONObject
        do {
            try await ws.send(.string(hello))
            first = Json.object(try await Self.text(ws)) ?? [:]
            timeout.cancel()
        } catch {
            timeout.cancel()
            return ws.closeCode.rawValue == 4401 ? .stop(Self.badToken) : .unreachable
        }
        let ok = first.obj("payload") ?? [:]
        if first.str("type") == "auth_error" {
            ws.cancel(with: .normalClosure, reason: nil)
            return .stop(ok.str("message", Self.badToken))
        }
        guard first.str("type") == "auth_ok", !Task.isCancelled else { return .unreachable }

        var saved = p
        saved.prefer(host)
        saved.pcName = ok.str("pcName", p.pcName)
        saved.adoptTLS(from: ok)
        if WakeLan.packet(ok.str("mac")) != nil { saved.mac = ok.str("mac") }
        pairing = saved
        if saved != p { emit(.pairing(saved)) }
        if saved.secure && !p.secure {
            ws.cancel(with: .normalClosure, reason: nil)
            return .upgrade
        }
        socket = ws
        deviceId = ok.str("deviceId")
        modern = ok.int("proto", 1) >= 2
        baseURL = "\(p.secure ? "https" : "http")://\(host):\(port)"
        emit(.state(.online(host: host, secure: p.secure)))
        return await listen(ws)
    }

    private func listen(_ ws: URLSessionWebSocketTask) async -> Outcome {
        let seen = Clock()
        let pinger = Task {
            while !Task.isCancelled {
                try? await ws.send(.string(BridgeMessage.frame("ping", ["ts": Self.now()])))
                try await Task.sleep(nanoseconds: 4_000_000_000)
                // PC luôn trả lời ping; im lặng quá lâu nghĩa là mạng đã đứt mà hệ thống chưa báo.
                if seen.age > 15 { ws.cancel() }
            }
        }
        defer { pinger.cancel() }
        while true {
            let text: String
            do {
                text = try await Self.text(ws)
            } catch {
                switch ws.closeCode.rawValue {
                case 4401: return .stop(Self.badToken)
                case 4409: return .stop("iPhone này vừa kết nối ở nơi khác.")
                case 1001: return .dropped("PC đã tắt cầu nối")
                default: return .dropped("Mất kết nối với PC")
                }
            }
            seen.touch()
            switch BridgeMessage.parse(text) {
            case .ping(let ts): try? await ws.send(.string(BridgeMessage.frame("pong", ["ts": ts])))
            case .pong(let ts): if !answer(true, ts) { emit(.latency(ms: max(1, Self.now() - ts))) }
            case .ignored: break
            case let m: emit(.message(m))
            }
        }
    }

    private static func now() -> Int { Int(Date().timeIntervalSince1970 * 1000) }

    private static func text(_ ws: URLSessionWebSocketTask) async throws -> String {
        switch try await ws.receive() {
        case .string(let s): return s
        case .data(let d): return String(decoding: d, as: UTF8.self)
        @unknown default: return ""
        }
    }
}

/// Mốc lần cuối nhận được gói tin.
private final class Clock: @unchecked Sendable {
    private let lock = NSLock()
    private var last = Date()
    func touch() { lock.withLock { last = Date() } }
    var age: Double { lock.withLock { Date().timeIntervalSince(last) } }
}
