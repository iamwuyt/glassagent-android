import Foundation
#if canImport(Darwin)
import Darwin
#else
import Glibc
#endif

/// Tìm lại PC khi IP đã đổi. iOS chặn UDP broadcast nếu không có quyền riêng của Apple,
/// nên gửi gói hỏi tới từng địa chỉ trong cùng dải mạng /24.
public enum Discovery {
    public struct Found: Equatable, Sendable {
        public let hosts: [String]
        public let port: Int
    }

    static func parse(_ text: String, source: String) -> Found? {
        guard let o = Json.object(text), o.str("type") == "discover_reply", (1...65535).contains(o.int("port")) else { return nil }
        var hosts: [String] = []
        for h in [source] + o.strings("hosts") where !h.isEmpty && !hosts.contains(h) { hosts.append(h) }
        return Found(hosts: hosts, port: o.int("port"))
    }

    /// Mọi địa chỉ cần hỏi: dải /24 của điện thoại và của các IP PC đã biết.
    static func targets(_ known: [String], own: [String]) -> [String] {
        var nets: [String] = []
        for ip in own + known {
            let parts = ip.split(separator: ".")
            guard parts.count == 4, parts.allSatisfy({ UInt8($0) != nil }), parts[0] != "127" else { continue }
            let net = parts.prefix(3).joined(separator: ".")
            if !nets.contains(net) { nets.append(net) }
        }
        return nets.prefix(4).flatMap { n in (1...254).map { "\(n).\($0)" } }
    }

    public static func ownAddresses() -> [String] {
        var list: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&list) == 0 else { return [] }
        defer { freeifaddrs(list) }
        var out: [String] = []
        var p = list
        while let i = p {
            if let a = i.pointee.ifa_addr, a.pointee.sa_family == sa_family_t(AF_INET) {
                let name = String(cString: i.pointee.ifa_name)
                // en*: Wi-Fi, bridge*: điểm truy cập cá nhân. Bỏ mạng di động (pdp_ip).
                if name.hasPrefix("en") || name.hasPrefix("eth") || name.hasPrefix("bridge") {
                    out.append(a.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { ip($0.pointee) })
                }
            }
            p = i.pointee.ifa_next
        }
        return out
    }

    private static func ip(_ a: sockaddr_in) -> String {
        var addr = a.sin_addr
        var buf = [CChar](repeating: 0, count: Int(INET_ADDRSTRLEN))
        inet_ntop(AF_INET, &addr, &buf, socklen_t(INET_ADDRSTRLEN))
        return String(cString: buf)
    }

    public static func search(known: [String], udpPort: Int, seconds: Double = 2) async -> [Found] {
        await withCheckedContinuation { done in
            DispatchQueue.global(qos: .userInitiated).async {
                done.resume(returning: scan(targets(known, own: ownAddresses()), udpPort: udpPort, seconds: seconds))
            }
        }
    }

    static func scan(_ targets: [String], udpPort: Int, seconds: Double) -> [Found] {
        #if canImport(Darwin)
        let fd = socket(AF_INET, SOCK_DGRAM, 0)
        #else
        let fd = socket(AF_INET, Int32(SOCK_DGRAM.rawValue), 0)
        #endif
        guard fd >= 0 else { return [] }
        defer { close(fd) }
        var tv = timeval(tv_sec: 0, tv_usec: 100_000)
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, socklen_t(MemoryLayout<timeval>.size))
        let magic = Array("GLASSAGENT_DISCOVER".utf8)
        for (n, t) in targets.enumerated() {
            var to = sockaddr_in()
            to.sin_family = sa_family_t(AF_INET)
            to.sin_port = in_port_t(UInt16(udpPort)).bigEndian
            guard inet_pton(AF_INET, t, &to.sin_addr) == 1 else { continue }
            _ = withUnsafePointer(to: &to) {
                $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { sendto(fd, magic, magic.count, 0, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) }
            }
            // Gửi từ từ để bảng ARP của điện thoại không bị tràn.
            if n % 32 == 31 { usleep(10_000) }
        }
        var found: [Found] = []
        var buf = [UInt8](repeating: 0, count: 4096)
        let deadline = Date().addingTimeInterval(seconds)
        while Date() < deadline {
            var src = sockaddr_in()
            var len = socklen_t(MemoryLayout<sockaddr_in>.size)
            let n = withUnsafeMutablePointer(to: &src) {
                $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { recvfrom(fd, &buf, buf.count, 0, $0, &len) }
            }
            if n > 0, let f = parse(String(decoding: buf[..<n], as: UTF8.self), source: ip(src)), !found.contains(f) { found.append(f) }
        }
        return found
    }
}
