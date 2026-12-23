import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

public struct PinError: Error, Equatable { public let message: String }

/// Ghép với PC bằng địa chỉ và mã PIN khi không quét được QR (tài liệu giao thức, mục 2.1b).
/// Lúc này chưa biết chứng chỉ của PC nên riêng kết nối đổi PIN chấp nhận chứng chỉ bất kỳ, và nội dung nhận về phải khớp
/// đúng chứng chỉ vừa thấy.
public enum PinPairing {
    /// "192.168.1.42" hoặc "192.168.1.42:3777"; nil nếu chưa đúng dạng.
    public static func address(_ raw: String) -> (host: String, port: Int)? {
        let parts = raw.trimmed.split(separator: ":", omittingEmptySubsequences: false)
        let octets = (parts.first ?? "").split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count <= 2, octets.count == 4, octets.allSatisfy({ (1...3).contains($0.count) && $0.allSatisfy(\.isASCII) && UInt8($0) != nil }) else { return nil }
        guard let port = parts.count == 2 ? Int(parts[1]) : 3777, (1...65533).contains(port) else { return nil }
        return (String(parts[0]), port)
    }

    /// Địa chỉ của iPhone khi nó ở lớp mạng khác PC, ví dụ hai bộ phát Wi-Fi tách rời hoặc Wi-Fi khách.
    public static func otherNetwork(_ host: String, own: [String] = Discovery.ownAddresses()) -> String? {
        func net(_ a: String) -> Substring { a.prefix(upTo: a.lastIndex(of: ".") ?? a.endIndex) }
        return own.contains { net($0) == net(host) } ? nil : own.first
    }

    /// `phone` rỗng nghĩa là iPhone chưa vào Wi-Fi nào, chỉ có mạng di động.
    public struct Apart: Equatable, Sendable { public let pc: String, phone: String }

    /// So với mọi địa chỉ PC đã biết; nil khi có ít nhất một địa chỉ cùng dải mạng.
    public static func apart(_ hosts: [String], own: [String] = Discovery.ownAddresses()) -> Apart? {
        let lan = hosts.filter { address($0) != nil }
        guard let pc = lan.first else { return nil }
        if !own.isEmpty, lan.contains(where: { otherNetwork($0, own: own) == nil }) { return nil }
        return Apart(pc: pc, phone: own.first ?? "")
    }

    static func unreachable(_ host: String, _ port: Int, own: [String]) -> PinError {
        if let other = otherNetwork(host, own: own) {
            return PinError(message: "iPhone ở mạng \(other), PC ở mạng \(host). Hãy nối cả hai vào cùng một Wi-Fi, không dùng Wi-Fi khách.")
        }
        return PinError(message: "Không tới được \(host). Trên PC, vào Cài đặt, Kết nối điện thoại rồi bấm “Tự mở cổng \(port)”. Trên iPhone, cho phép GlassAgent dùng Mạng cục bộ.")
    }

    /// Đọc câu trả lời của PC; `seen` là dấu chứng chỉ của máy vừa trả lời.
    static func read(_ text: String, seen: String) throws -> Pairing {
        let o = Json.object(text) ?? [:]
        let payload = o.obj("payload") ?? [:]
        guard o.str("type") == "pin_ok" else { throw PinError(message: payload.str("message", "Mã PIN không đúng.")) }
        guard let p = Pairing.parse(String(decoding: Json.data(payload), as: UTF8.self)), p.secure, p.fp == seen else {
            throw PinError(message: "Máy trả lời không phải PC vừa tạo mã PIN. Hãy kiểm tra lại địa chỉ.")
        }
        return p
    }

    public static func redeem(host: String, port: Int, pin: String, deviceName: String) async throws -> Pairing {
        guard let url = URL(string: "wss://\(host):\(port + 2)/mobile-bridge") else { throw PinError(message: "Địa chỉ không hợp lệ.") }
        let seen = SeenDelegate()
        let session = URLSession(configuration: .ephemeral, delegate: seen, delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        let ws = session.webSocketTask(with: url)
        ws.resume()
        let timeout = Task {
            try await Task.sleep(nanoseconds: 8_000_000_000)
            ws.cancel()
        }
        defer { timeout.cancel() }
        let reply: String
        do {
            try await ws.send(.string(BridgeMessage.frame("pin_hello", ["pin": pin, "deviceName": deviceName])))
            switch try await ws.receive() {
            case .string(let s): reply = s
            case .data(let d): reply = String(decoding: d, as: UTF8.self)
            @unknown default: reply = ""
            }
        } catch {
            throw unreachable(host, port, own: Discovery.ownAddresses())
        }
        return try read(reply, seen: seen.fingerprint)
    }
}

/// Chấp nhận mọi chứng chỉ nhưng nhớ lại dấu của nó để đối chiếu.
private final class SeenDelegate: NSObject, URLSessionDelegate, @unchecked Sendable {
    private let lock = NSLock()
    private var value = ""
    var fingerprint: String { lock.withLock { value } }

    func urlSession(
        _ session: URLSession, didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        #if canImport(Security)
        if challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust, let trust = challenge.protectionSpace.serverTrust,
           let leaf = (SecTrustCopyCertificateChain(trust) as? [SecCertificate])?.first {
            let fp = Pairing.fingerprint(SecCertificateCopyData(leaf) as Data)
            lock.withLock { value = fp }
            return completionHandler(.useCredential, URLCredential(trust: trust))
        }
        #endif
        completionHandler(.performDefaultHandling, nil)
    }
}
